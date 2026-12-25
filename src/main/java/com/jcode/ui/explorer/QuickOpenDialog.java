package com.jcode.ui.explorer;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.service.SearchHistory;
import com.jcode.service.WorkspaceFiles;
import com.jcode.ui.UiFonts;

import javax.swing.AbstractAction;
import javax.swing.AbstractListModel;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.Timer;
import javax.swing.text.JTextComponent;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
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
import java.util.List;
import java.util.function.Consumer;

/**
 * VS Code-like Quick Open: partial path match over workspace files.
 */
public final class QuickOpenDialog extends JDialog {

    static final int DISPLAY_LIMIT = 400;
    private static final int FILTER_DELAY_MS = 60;

    private final DefaultComboBoxModel<String> queryHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> folderHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> extensionHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> queryField = new JComboBox<>(queryHistory);
    private final JComboBox<String> folderField = new JComboBox<>(folderHistory);
    private final JComboBox<String> extensionField = new JComboBox<>(extensionHistory);
    private final HitListModel model = new HitListModel();
    private final JList<WorkspaceFiles.Hit> list = new JList<>(model);
    private final JLabel status = new JLabel(" ");
    private final Consumer<Path> onOpen;
    private final Timer filterTimer;

    private Path workspaceRoot;
    private List<WorkspaceFiles.IndexedFile> indexed = List.of();
    private int filterSeq;
    private int indexSeq;
    private boolean closed;

    public QuickOpenDialog(Frame owner, Path initialProject, Consumer<Path> onOpen) {
        super(owner, "Quick Open File", true);
        this.workspaceRoot = initialProject == null ? null : initialProject.toAbsolutePath().normalize();
        this.onOpen = onOpen;
        this.filterTimer = new Timer(FILTER_DELAY_MS, e -> runFilter());
        this.filterTimer.setRepeats(false);

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(640, 420);
        setLocationRelativeTo(owner);
        setMinimumSize(new Dimension(420, 280));

        configureHistoryCombo(
                queryField,
                queryHistory,
                SearchHistory.Kind.QUICK_OPEN_FILENAME,
                "Type part of a file name…",
                "Part of a file name or path. Select from history",
                "Clear file name history");
        editorOf(queryField).setFont(UiFonts.ui(14f));
        configureHistoryCombo(
                folderField,
                folderHistory,
                SearchHistory.Kind.QUICK_OPEN_FOLDER,
                "e.g. src/main, com/jcode",
                "Folder in the relative path. Comma-separated (match any). Select from history",
                "Clear folder history");
        configureHistoryCombo(
                extensionField,
                extensionHistory,
                SearchHistory.Kind.QUICK_OPEN_EXTENSION,
                "e.g. java, xml",
                "File extensions. Comma-separated (no dots). Select from history",
                "Clear extension history");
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

        JPanel folderRow = labeledField("Folder", folderField);
        JPanel extensionRow = labeledField("Extension", extensionField);
        JPanel filterRow = new JPanel(new BorderLayout(8, 0));
        filterRow.add(folderRow, BorderLayout.CENTER);
        filterRow.add(extensionRow, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout(0, 6));
        north.setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));
        north.add(filterRow, BorderLayout.NORTH);
        north.add(queryField, BorderLayout.CENTER);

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
                JTextComponent editor = editorOf(queryField);
                editor.requestFocusInWindow();
                editor.selectAll();
            }

            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                closed = true;
                filterTimer.stop();
                indexSeq++;
                filterSeq++;
                SearchHistory.rememberLast(SearchHistory.Kind.QUICK_OPEN_FILENAME, comboText(queryField));
                SearchHistory.rememberLast(SearchHistory.Kind.QUICK_OPEN_FOLDER, comboText(folderField));
                SearchHistory.rememberLast(SearchHistory.Kind.QUICK_OPEN_EXTENSION, comboText(extensionField));
            }
        });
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
                if (queryField.isPopupVisible()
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
            status.setText(clearLabel.replaceFirst("^Clear ", "") + " cleared");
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
            model.setHits(List.of());
            status.setText("Please select a project");
            return;
        }
        List<WorkspaceFiles.IndexedFile> cached = WorkspaceFiles.cachedIndex(root);
        if (cached != null) {
            indexed = cached;
            status.setText(indexed.size() + " files");
            scheduleFilter();
        } else {
            status.setText("Indexing files…");
        }
        int seq = ++indexSeq;
        new SwingWorker<List<WorkspaceFiles.IndexedFile>, Void>() {
            @Override
            protected List<WorkspaceFiles.IndexedFile> doInBackground() throws Exception {
                return WorkspaceFiles.index(root);
            }

            @Override
            protected void done() {
                if (seq != indexSeq || closed) {
                    return;
                }
                try {
                    indexed = get();
                    scheduleFilter();
                } catch (Exception ex) {
                    if (indexed.isEmpty()) {
                        status.setText("Failed to list files: " + ex.getMessage());
                    }
                }
            }
        }.execute();
    }

    private void scheduleFilter() {
        if (workspaceRoot == null) {
            return;
        }
        filterTimer.restart();
    }

    private void runFilter() {
        Path root = workspaceRoot;
        if (root == null) {
            return;
        }
        int seq = ++filterSeq;
        List<WorkspaceFiles.IndexedFile> snapshot = indexed;
        String query = comboText(queryField);
        String folders = comboText(folderField);
        String extensions = comboText(extensionField);
        new SwingWorker<List<WorkspaceFiles.Hit>, Void>() {
            @Override
            protected List<WorkspaceFiles.Hit> doInBackground() {
                return WorkspaceFiles.filterIndexed(snapshot, query, folders, extensions, 0);
            }

            @Override
            protected void done() {
                if (seq != filterSeq || closed || workspaceRoot == null || !workspaceRoot.equals(root)) {
                    return;
                }
                try {
                    List<WorkspaceFiles.Hit> hits = get();
                    int matched = hits.size();
                    List<WorkspaceFiles.Hit> shown = matched > DISPLAY_LIMIT
                            ? List.copyOf(hits.subList(0, DISPLAY_LIMIT))
                            : hits;
                    model.setHits(shown);
                    if (!shown.isEmpty()) {
                        list.setSelectedIndex(0);
                    }
                    status.setText(filterStatus(snapshot.size(), matched, shown.size(), query, folders, extensions));
                } catch (Exception ex) {
                    status.setText("Filter failed: " + ex.getMessage());
                }
            }
        }.execute();
    }

    private static String filterStatus(
            int indexedCount,
            int matched,
            int shown,
            String query,
            String folders,
            String extensions
    ) {
        String count = shown < matched
                ? "showing " + shown + " of " + matched
                : matched + " results";
        String scope = scopeText(folders, extensions);
        if ((query == null || query.isBlank()) && scope.isEmpty()) {
            if (shown < matched) {
                return indexedCount + " files · showing " + shown;
            }
            return indexedCount + " files · no filter";
        }
        if (query == null || query.isBlank()) {
            return count + " · " + scope;
        }
        return count + " · \"" + query.trim() + "\"" + (scope.isEmpty() ? "" : " · " + scope);
    }

    private static String scopeText(String folders, String extensions) {
        String folder = folders == null ? "" : folders.trim();
        String extension = extensions == null ? "" : extensions.trim();
        if (folder.isEmpty() && extension.isEmpty()) {
            return "";
        }
        if (folder.isEmpty()) {
            return "ext " + extension;
        }
        if (extension.isEmpty()) {
            return "folder " + folder;
        }
        return "folder " + folder + " · ext " + extension;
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

    private static final class HitListModel extends AbstractListModel<WorkspaceFiles.Hit> {
        private List<WorkspaceFiles.Hit> hits = List.of();

        void setHits(List<WorkspaceFiles.Hit> next) {
            int previous = hits.size();
            hits = next == null ? List.of() : List.copyOf(next);
            int last = Math.max(previous, hits.size()) - 1;
            if (last >= 0) {
                fireContentsChanged(this, 0, last);
            }
        }

        @Override
        public int getSize() {
            return hits.size();
        }

        @Override
        public WorkspaceFiles.Hit getElementAt(int index) {
            return hits.get(index);
        }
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
}
