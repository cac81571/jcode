package com.jcode.ui.explorer;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.service.RecentItems;
import com.jcode.service.SearchHistory;
import com.jcode.service.WorkspaceFiles;
import com.jcode.ui.UiFonts;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.text.JTextComponent;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Frame;
import java.awt.event.ActionEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * VS Code-like Quick Open: partial path match over workspace files.
 */
public final class QuickOpenDialog extends JDialog {

    private static final int RESULT_LIMIT = 80;

    private final DefaultComboBoxModel<ProjectEntry> projectModel = new DefaultComboBoxModel<>();
    private final JComboBox<ProjectEntry> projectField = new JComboBox<>(projectModel);
    private final DefaultComboBoxModel<String> queryHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> folderHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> extensionHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> queryField = new JComboBox<>(queryHistory);
    private final JComboBox<String> folderField = new JComboBox<>(folderHistory);
    private final JComboBox<String> extensionField = new JComboBox<>(extensionHistory);
    private final DefaultListModel<WorkspaceFiles.Hit> model = new DefaultListModel<>();
    private final JList<WorkspaceFiles.Hit> list = new JList<>(model);
    private final JLabel status = new JLabel(" ");
    private final Consumer<Path> onOpen;

    private Path workspaceRoot;
    private List<Path> indexed = List.of();
    private int filterSeq;
    private int indexSeq;
    private boolean syncingProject;

    public QuickOpenDialog(Frame owner, Path initialProject, Consumer<Path> onOpen) {
        super(owner, "ファイルを開く", true);
        this.workspaceRoot = initialProject == null ? null : initialProject.toAbsolutePath().normalize();
        this.onOpen = onOpen;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(640, 420);
        setLocationRelativeTo(owner);
        setMinimumSize(new Dimension(420, 280));

        configureProjectField();
        configureHistoryCombo(
                queryField,
                queryHistory,
                SearchHistory.Kind.QUICK_OPEN_FILENAME,
                "ファイル名の一部を入力…",
                "ファイル名・パスの一部。履歴から選択可",
                "ファイル名履歴をクリア");
        editorOf(queryField).setFont(UiFonts.ui(14f));
        configureHistoryCombo(
                folderField,
                folderHistory,
                SearchHistory.Kind.QUICK_OPEN_FOLDER,
                "例: src/main, com/jcode",
                "相対パスに含まれるフォルダ。カンマ区切りで複数（いずれかに一致）。履歴から選択可",
                "フォルダ履歴をクリア");
        configureHistoryCombo(
                extensionField,
                extensionHistory,
                SearchHistory.Kind.QUICK_OPEN_EXTENSION,
                "例: java, xml",
                "拡張子。カンマ区切りで複数（ドットは不要）。履歴から選択可",
                "拡張子履歴をクリア");
        showLastValue(queryField, SearchHistory.Kind.QUICK_OPEN_FILENAME);
        showLastValue(folderField, SearchHistory.Kind.QUICK_OPEN_FOLDER);
        showLastValue(extensionField, SearchHistory.Kind.QUICK_OPEN_EXTENSION);
        extensionField.setPreferredSize(new Dimension(180, extensionField.getPreferredSize().height));

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFont(UiFonts.ui(13f));
        list.setCellRenderer(new HitRenderer());
        list.setFixedCellHeight(28);

        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        status.setFont(UiFonts.ui(11.5f));

        JPanel projectRow = labeledField("プロジェクト", projectField);
        JPanel folderRow = labeledField("フォルダ", folderField);
        JPanel extensionRow = labeledField("拡張子", extensionField);
        JPanel filters = new JPanel(new BorderLayout(8, 0));
        filters.add(folderRow, BorderLayout.CENTER);
        filters.add(extensionRow, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout(0, 6));
        north.setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));
        north.add(projectRow, BorderLayout.NORTH);
        JPanel queryAndFilters = new JPanel(new BorderLayout(0, 6));
        queryAndFilters.add(queryField, BorderLayout.NORTH);
        queryAndFilters.add(filters, BorderLayout.CENTER);
        north.add(queryAndFilters, BorderLayout.CENTER);

        JPanel root = new JPanel(new BorderLayout());
        root.add(north, BorderLayout.NORTH);
        root.add(new JScrollPane(list), BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);
        setContentPane(root);

        bindKeys();
        watchText(editorOf(queryField));
        watchText(editorOf(folderField));
        watchText(editorOf(extensionField));
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    openSelected();
                }
            }
        });

        indexFiles();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                editorOf(queryField).requestFocusInWindow();
            }

            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                SearchHistory.rememberLast(SearchHistory.Kind.QUICK_OPEN_FILENAME, comboText(queryField));
                SearchHistory.rememberLast(SearchHistory.Kind.QUICK_OPEN_FOLDER, comboText(folderField));
                SearchHistory.rememberLast(SearchHistory.Kind.QUICK_OPEN_EXTENSION, comboText(extensionField));
            }
        });
    }

    private void configureProjectField() {
        projectField.setToolTipText("検索対象のプロジェクト（フォルダ）");
        projectField.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus
            ) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof ProjectEntry entry) {
                    setText(entry.label());
                    setToolTipText(entry.path().toString());
                }
                return this;
            }
        });
        rebuildProjectModel(workspaceRoot);
        projectField.addActionListener(e -> {
            if (syncingProject) {
                return;
            }
            Object selected = projectField.getSelectedItem();
            if (!(selected instanceof ProjectEntry entry)) {
                return;
            }
            Path next = entry.path().toAbsolutePath().normalize();
            if (workspaceRoot != null && workspaceRoot.equals(next)) {
                return;
            }
            workspaceRoot = next;
            indexFiles();
        });
    }

    private void rebuildProjectModel(Path preferred) {
        LinkedHashSet<Path> folders = new LinkedHashSet<>();
        if (preferred != null && Files.isDirectory(preferred)) {
            folders.add(preferred.toAbsolutePath().normalize());
        }
        folders.addAll(RecentItems.folders());

        List<ProjectEntry> entries = new ArrayList<>();
        for (Path folder : folders) {
            entries.add(new ProjectEntry(folder, projectLabel(folder)));
        }
        entries.sort(Comparator
                .comparing(QuickOpenDialog::projectSortKey, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(e -> e.path().toString(), String.CASE_INSENSITIVE_ORDER));

        syncingProject = true;
        try {
            projectModel.removeAllElements();
            for (ProjectEntry entry : entries) {
                projectModel.addElement(entry);
            }
            Path select = preferred != null ? preferred.toAbsolutePath().normalize() : null;
            if (select != null) {
                for (int i = 0; i < projectModel.getSize(); i++) {
                    if (select.equals(projectModel.getElementAt(i).path())) {
                        projectField.setSelectedIndex(i);
                        workspaceRoot = select;
                        return;
                    }
                }
            }
            if (projectModel.getSize() > 0) {
                projectField.setSelectedIndex(0);
                workspaceRoot = projectModel.getElementAt(0).path();
            }
        } finally {
            syncingProject = false;
        }
    }

    private static String projectSortKey(ProjectEntry entry) {
        Path name = entry.path().getFileName();
        return name == null ? entry.path().toString() : name.toString();
    }

    private static String projectLabel(Path folder) {
        Path name = folder.getFileName();
        if (name == null) {
            return folder.toString();
        }
        return name + " - " + folder;
    }

    private void bindKeys() {
        JComponent content = (JComponent) getContentPane();
        content.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "close");
        content.getActionMap().put("close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                dispose();
            }
        });

    }

    private KeyAdapter listNavigationKeys() {
        return new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                int size = model.getSize();
                if (size == 0) {
                    if (e.getKeyCode() == KeyEvent.VK_ESCAPE) {
                        dispose();
                    }
                    return;
                }
                int idx = list.getSelectedIndex();
                if (projectField.isPopupVisible()
                        || queryField.isPopupVisible()
                        || folderField.isPopupVisible()
                        || extensionField.isPopupVisible()) {
                    return;
                }
                switch (e.getKeyCode()) {
                    case KeyEvent.VK_DOWN -> {
                        list.setSelectedIndex(Math.min(size - 1, Math.max(0, idx) + 1));
                        list.ensureIndexIsVisible(list.getSelectedIndex());
                        e.consume();
                    }
                    case KeyEvent.VK_UP -> {
                        list.setSelectedIndex(Math.max(0, (idx < 0 ? 0 : idx) - 1));
                        list.ensureIndexIsVisible(list.getSelectedIndex());
                        e.consume();
                    }
                    case KeyEvent.VK_ENTER -> {
                        openSelected();
                        e.consume();
                    }
                    default -> {
                    }
                }
            }
        };
    }

    private static JPanel labeledField(String labelText, JComponent field) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.add(new JLabel(labelText), BorderLayout.WEST);
        row.add(field, BorderLayout.CENTER);
        return row;
    }

    private void configureHistoryCombo(
            JComboBox<String> combo,
            DefaultComboBoxModel<String> model,
            SearchHistory.Kind kind,
            String placeholder,
            String tip,
            String clearLabel
    ) {
        combo.setEditable(true);
        combo.setToolTipText(tip);
        setComboPlaceholder(combo, placeholder);
        reloadHistory(combo, model, kind);
        JTextComponent editor = editorOf(combo);
        JPopupMenu menu = new JPopupMenu();
        JMenuItem clear = new JMenuItem(clearLabel);
        clear.addActionListener(e -> {
            SearchHistory.clear(kind);
            setComboEditorText(combo, "");
            reloadHistory(combo, model, kind);
            status.setText(clearLabel.replace("をクリア", "をクリアしました"));
        });
        menu.add(clear);
        combo.setComponentPopupMenu(menu);
        editor.setComponentPopupMenu(menu);
    }

    private void watchText(JTextComponent field) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                scheduleFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                scheduleFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                scheduleFilter();
            }
        });
        field.addKeyListener(listNavigationKeys());
    }

    private static void reloadHistory(
            JComboBox<String> combo,
            DefaultComboBoxModel<String> model,
            SearchHistory.Kind kind
    ) {
        String current = comboText(combo);
        model.removeAllElements();
        for (String item : SearchHistory.all(kind)) {
            model.addElement(item);
        }
        setComboEditorText(combo, current);
    }

    private static void showLastValue(JComboBox<String> combo, SearchHistory.Kind kind) {
        setComboEditorText(combo, SearchHistory.last(kind));
    }

    private static void setComboPlaceholder(JComboBox<String> combo, String placeholder) {
        combo.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        editorOf(combo).putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
    }

    /** Sets editor text without leaving a history item selected when blank (so placeholder shows). */
    private static void setComboEditorText(JComboBox<String> combo, String text) {
        String value = text == null ? "" : text;
        combo.getEditor().setItem(value);
        if (value.isBlank()) {
            combo.setSelectedIndex(-1);
            combo.getEditor().setItem("");
        }
    }

    private static JTextComponent editorOf(JComboBox<String> combo) {
        return (JTextComponent) combo.getEditor().getEditorComponent();
    }

    private static String comboText(JComboBox<String> combo) {
        Object item = combo.getEditor().getItem();
        if (item == null) {
            item = combo.getSelectedItem();
        }
        return item == null ? "" : item.toString();
    }

    private void indexFiles() {
        Path root = workspaceRoot;
        if (root == null || !Files.isDirectory(root)) {
            indexed = List.of();
            model.clear();
            status.setText("プロジェクトを選択してください");
            return;
        }
        int seq = ++indexSeq;
        status.setText("ファイル一覧を収集中…");
        new SwingWorker<List<Path>, Void>() {
            @Override
            protected List<Path> doInBackground() throws Exception {
                return WorkspaceFiles.listFiles(root);
            }

            @Override
            protected void done() {
                if (seq != indexSeq) {
                    return;
                }
                try {
                    indexed = get();
                    status.setText(indexed.size() + " ファイル");
                    scheduleFilter();
                } catch (Exception ex) {
                    status.setText("一覧取得に失敗: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private void scheduleFilter() {
        Path root = workspaceRoot;
        if (root == null) {
            return;
        }
        int seq = ++filterSeq;
        String query = comboText(queryField);
        String folders = comboText(folderField);
        String extensions = comboText(extensionField);
        SwingUtilities.invokeLater(() -> {
            if (seq != filterSeq || workspaceRoot == null || !workspaceRoot.equals(root)) {
                return;
            }
            List<WorkspaceFiles.Hit> hits = WorkspaceFiles.filter(
                    root, indexed, query, folders, extensions, RESULT_LIMIT);
            model.clear();
            for (WorkspaceFiles.Hit hit : hits) {
                model.addElement(hit);
            }
            if (!hits.isEmpty()) {
                list.setSelectedIndex(0);
            }
            String shown = hits.size() + (hits.size() >= RESULT_LIMIT ? "+" : "") + " 件";
            String scope = scopeText(folders, extensions);
            if (query.isBlank() && scope.isEmpty()) {
                status.setText(indexed.size() + " ファイル · 絞り込みなし");
            } else if (query.isBlank()) {
                status.setText(shown + " · " + scope);
            } else {
                status.setText(shown + " · 「" + query.trim() + "」" + (scope.isEmpty() ? "" : " · " + scope));
            }
        });
    }

    private static String scopeText(String folders, String extensions) {
        String folder = folders == null ? "" : folders.trim();
        String extension = extensions == null ? "" : extensions.trim();
        if (folder.isEmpty() && extension.isEmpty()) {
            return "";
        }
        if (folder.isEmpty()) {
            return "拡張子 " + extension;
        }
        if (extension.isEmpty()) {
            return "フォルダ " + folder;
        }
        return "フォルダ " + folder + " · 拡張子 " + extension;
    }

    private void openSelected() {
        WorkspaceFiles.Hit hit = list.getSelectedValue();
        if (hit == null && model.getSize() > 0) {
            hit = model.getElementAt(0);
        }
        if (hit == null) {
            return;
        }
        dispose();
        onOpen.accept(hit.file());
    }

    private static final class HitRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus
        ) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof WorkspaceFiles.Hit hit) {
                String dir = hit.directory();
                label.setText(dir.isEmpty()
                        ? hit.fileName()
                        : hit.fileName() + "  —  " + dir);
                label.setToolTipText(hit.relative());
                Font base = label.getFont();
                label.setFont(base.deriveFont(Font.PLAIN, 13f));
            }
            return label;
        }
    }

    private record ProjectEntry(Path path, String label) {
        @Override
        public String toString() {
            return label;
        }
    }
}
