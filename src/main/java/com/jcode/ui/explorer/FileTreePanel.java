package com.jcode.ui.explorer;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.service.ExternalOpener;
import com.jcode.service.RecentItems;
import com.jcode.service.SakuraLauncher;
import com.jcode.service.SearchHistory;
import com.jcode.ui.ClipboardPaths;
import com.jcode.ui.RowSelection;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

public final class FileTreePanel extends JPanel {

    private static final Set<String> HIDDEN = Set.of(
            ".git", "node_modules", "target", ".idea", "out", "dist"
    );
    private static final int TAB_PROJECTS = 0;
    private static final int TAB_FILES = 1;

    private final JTabbedPane tabs = new JTabbedPane();
    private final DefaultComboBoxModel<String> projectChooserHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> projectChooser = new JComboBox<>(projectChooserHistory);
    private final DefaultComboBoxModel<String> projectFilterHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> fileFilterHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> projectFilterField = new JComboBox<>(projectFilterHistory);
    private final JComboBox<String> fileFilterField = new JComboBox<>(fileFilterHistory);
    private final DefaultListModel<ProjectEntry> projectModel = new DefaultListModel<>();
    private final JList<ProjectEntry> projectList = new JList<>(projectModel);
    private final JButton browseProjectBtn = new JButton("フォルダを開く…");
    private final JButton removeProjectBtn = new JButton("削除");
    private final JTree tree = new JTree();

    private Path root;
    private Path pendingReveal;
    private List<ProjectEntry> allProjects = List.of();
    private DefaultMutableTreeNode fullTreeRoot;
    private int treeBuildSeq;
    private boolean syncingProjectChooser;

    private Consumer<Path> onOpenFile = p -> {
    };
    private Consumer<Path> onPreviewFile = p -> {
    };
    private Consumer<Path> onShowFileHistory = p -> {
    };
    private Consumer<Path> onSearchDirectory = p -> {
    };
    private Consumer<Path> onSelectProject = p -> {
    };
    private Runnable onBrowseFolder = () -> {
    };
    private Consumer<Path> onForgetProject = p -> {
    };

    public FileTreePanel() {
        super(new BorderLayout());
        configureTree();
        configureProjectList();
        configureHistoryCombo(
                projectChooser,
                projectChooserHistory,
                SearchHistory.Kind.EXPLORER_FILE_PROJECT,
                "プロジェクト名 - パス…",
                "プロジェクト名 - パス。履歴から選択可 / Enter で開く",
                "プロジェクト履歴をクリア",
                () -> {
                });
        configureProjectChooserActions();
        configureHistoryCombo(
                projectFilterField,
                projectFilterHistory,
                SearchHistory.Kind.EXPLORER_PROJECT_FILTER,
                "プロジェクトをフィルタ…",
                "フォルダ名・パスで絞り込み。履歴から選択可",
                "プロジェクトフィルタ履歴をクリア",
                this::rebuildProjectList);
        configureHistoryCombo(
                fileFilterField,
                fileFilterHistory,
                SearchHistory.Kind.EXPLORER_FILE_FILTER,
                "ファイルをフィルタ…",
                "ファイル名・パスで絞り込み。履歴から選択可",
                "ファイルフィルタ履歴をクリア",
                this::showTreeFromFullModel);
        showLastValue(projectFilterField, SearchHistory.Kind.EXPLORER_PROJECT_FILTER);
        showLastValue(fileFilterField, SearchHistory.Kind.EXPLORER_FILE_FILTER);

        JPanel projectActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        projectActions.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        browseProjectBtn.setMargin(new Insets(2, 8, 2, 8));
        removeProjectBtn.setMargin(new Insets(2, 8, 2, 8));
        browseProjectBtn.setToolTipText("フォルダを選んでプロジェクトとして開く");
        removeProjectBtn.setToolTipText("選択中のフォルダを一覧から削除");
        browseProjectBtn.setFocusable(false);
        removeProjectBtn.setFocusable(false);
        browseProjectBtn.addActionListener(e -> onBrowseFolder.run());
        removeProjectBtn.addActionListener(e -> forgetSelectedProject());
        projectActions.add(browseProjectBtn);
        projectActions.add(removeProjectBtn);

        JPanel projectFilterRow = new JPanel(new BorderLayout());
        projectFilterRow.setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        projectFilterRow.add(projectFilterField, BorderLayout.CENTER);

        JPanel projectTab = new JPanel(new BorderLayout());
        projectTab.add(projectFilterRow, BorderLayout.NORTH);
        projectTab.add(new JScrollPane(projectList), BorderLayout.CENTER);
        projectTab.add(projectActions, BorderLayout.SOUTH);

        JPanel projectChooserRow = new JPanel(new BorderLayout());
        projectChooserRow.setBorder(BorderFactory.createEmptyBorder(6, 6, 0, 6));
        projectChooserRow.add(projectChooser, BorderLayout.CENTER);

        JPanel fileFilterRow = new JPanel(new BorderLayout());
        fileFilterRow.setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        fileFilterRow.add(fileFilterField, BorderLayout.CENTER);

        JPanel fileNorth = new JPanel(new BorderLayout());
        fileNorth.add(projectChooserRow, BorderLayout.NORTH);
        fileNorth.add(fileFilterRow, BorderLayout.CENTER);

        JPanel fileTab = new JPanel(new BorderLayout());
        fileTab.add(fileNorth, BorderLayout.NORTH);
        fileTab.add(new JScrollPane(tree), BorderLayout.CENTER);

        tabs.addTab("プロジェクト", projectTab);
        tabs.addTab("ファイル", fileTab);

        add(tabs, BorderLayout.CENTER);
        refreshProjects(null);
        setEmpty();
        rebuildProjectList();
        tabs.setSelectedIndex(TAB_PROJECTS);
        updateRemoveProjectEnabled();
    }

    private void configureProjectChooserActions() {
        JTextComponent editor = editorOf(projectChooser);
        if (editor instanceof JTextField textField) {
            textField.setHorizontalAlignment(SwingConstants.LEFT);
        }
        editor.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && !projectChooser.isPopupVisible()) {
                    applyProjectChooser();
                    e.consume();
                }
            }
        });
        projectChooser.addActionListener(e -> {
            if (syncingProjectChooser || !"comboBoxChanged".equals(e.getActionCommand())) {
                return;
            }
            if (projectChooser.isPopupVisible()) {
                return;
            }
            applyProjectChooser();
        });
    }

    private void applyProjectChooser() {
        if (syncingProjectChooser) {
            return;
        }
        Path path = ProjectLabels.parseDirectory(comboText(projectChooser));
        if (path == null) {
            return;
        }
        setProjectChooserPath(path);
        rememberFilter(projectChooser, projectChooserHistory, SearchHistory.Kind.EXPLORER_FILE_PROJECT);
        setProjectChooserPath(path);
        if (root != null && root.equals(path)) {
            return;
        }
        onSelectProject.accept(path);
    }

    private void setProjectChooserPath(Path folder) {
        syncingProjectChooser = true;
        try {
            String value = ProjectLabels.display(folder);
            setComboEditorText(projectChooser, value);
            JTextComponent editor = editorOf(projectChooser);
            if (editor instanceof JTextField textField) {
                textField.setHorizontalAlignment(SwingConstants.LEFT);
            }
            if (!value.isEmpty()) {
                editor.setCaretPosition(0);
            }
            if (folder != null) {
                projectChooser.setToolTipText(folder.toAbsolutePath().normalize().toString());
            } else {
                projectChooser.setToolTipText("プロジェクト名 - パス。履歴から選択可 / Enter で開く");
            }
        } finally {
            syncingProjectChooser = false;
        }
    }

    private void configureHistoryCombo(
            JComboBox<String> combo,
            DefaultComboBoxModel<String> model,
            SearchHistory.Kind kind,
            String placeholder,
            String tip,
            String clearLabel,
            Runnable onChanged
    ) {
        combo.setEditable(true);
        combo.setToolTipText(tip);
        setComboPlaceholder(combo, placeholder);
        reloadHistory(combo, model, kind);
        JTextComponent editor = editorOf(combo);
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onChanged.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onChanged.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onChanged.run();
            }
        });
        editor.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                rememberFilter(combo, model, kind);
            }
        });
        editor.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && !combo.isPopupVisible()) {
                    rememberFilter(combo, model, kind);
                    e.consume();
                }
            }
        });
        combo.addActionListener(e -> {
            if ("comboBoxChanged".equals(e.getActionCommand()) && !combo.isPopupVisible()) {
                onChanged.run();
            }
        });

        JPopupMenu menu = new JPopupMenu();
        JMenuItem clear = new JMenuItem(clearLabel);
        clear.addActionListener(e -> {
            SearchHistory.clear(kind);
            setComboEditorText(combo, "");
            reloadHistory(combo, model, kind);
            onChanged.run();
        });
        menu.add(clear);
        combo.setComponentPopupMenu(menu);
        editor.setComponentPopupMenu(menu);
    }

    private static void rememberFilter(
            JComboBox<String> combo,
            DefaultComboBoxModel<String> model,
            SearchHistory.Kind kind
    ) {
        SearchHistory.rememberLast(kind, comboText(combo));
        reloadHistory(combo, model, kind);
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
        JTextComponent editor = editorOf(combo);
        editor.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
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
        return item == null ? "" : item.toString().trim();
    }

    private void configureProjectList() {
        projectList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        projectList.setVisibleRowCount(12);
        projectList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus
            ) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof ProjectEntry entry) {
                    setText(entry.label());
                    setToolTipText(entry.path() != null ? entry.path().toString() : null);
                }
                return this;
            }
        });
        projectList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateRemoveProjectEnabled();
            }
        });
        projectList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) {
                    openSelectedProject();
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowProjectPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowProjectPopup(e);
            }
        });
        projectList.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    openSelectedProject();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DELETE) {
                    forgetSelectedProject();
                    e.consume();
                }
            }
        });
        projectList.getInputMap(JComponent.WHEN_FOCUSED)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openProject");
        projectList.getActionMap().put("openProject", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                openSelectedProject();
            }
        });
    }

    private void configureTree() {
        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new DefaultTreeCellRenderer() {
            @Override
            public Component getTreeCellRendererComponent(
                    JTree tree, Object value, boolean sel, boolean expanded,
                    boolean leaf, int row, boolean hasFocus
            ) {
                super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
                if (value instanceof DefaultMutableTreeNode node
                        && node.getUserObject() instanceof PathNode pn) {
                    setText(pn.label());
                }
                return this;
            }
        });
        RowSelection.install(tree);

        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1 || e.isPopupTrigger()) {
                    return;
                }
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path != null) {
                    tree.setSelectionPath(path);
                }
                Path file = selectedFile();
                if (file == null || !Files.isRegularFile(file)) {
                    return;
                }
                if (e.getClickCount() != 1) {
                    return;
                }
                onPreviewFile.accept(file);
                onOpenFile.accept(file);
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowTreePopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowTreePopup(e);
            }
        });

        ClipboardPaths.install(tree, this::selectedFile);
    }

    private void maybeShowProjectPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int index = projectList.locationToIndex(e.getPoint());
        if (index >= 0) {
            projectList.setSelectedIndex(index);
        }
        ProjectEntry selected = projectList.getSelectedValue();
        if (selected == null || selected.path() == null) {
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem open = new JMenuItem("開く");
        open.addActionListener(ev -> openSelectedProject());
        menu.add(open);
        JMenuItem explorer = new JMenuItem("エクスプローラーで開く");
        Path folder = selected.path();
        explorer.addActionListener(ev -> openExternally(folder));
        menu.add(explorer);
        JMenuItem remove = new JMenuItem("一覧から削除");
        remove.addActionListener(ev -> forgetSelectedProject());
        menu.add(remove);
        menu.show(projectList, e.getX(), e.getY());
    }

    private void maybeShowTreePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        TreePath path = tree.getPathForLocation(e.getX(), e.getY());
        if (path != null) {
            tree.setSelectionPath(path);
        }
        Path selected = selectedFile();
        if (selected == null) {
            return;
        }
        showContextMenu(e.getX(), e.getY(), selected);
    }

    private void openSelectedProject() {
        ProjectEntry entry = projectList.getSelectedValue();
        if (entry == null || entry.path() == null) {
            return;
        }
        if (root == null || !root.equals(entry.path())) {
            onSelectProject.accept(entry.path());
        }
        tabs.setSelectedIndex(TAB_FILES);
    }

    private void forgetSelectedProject() {
        ProjectEntry entry = projectList.getSelectedValue();
        if (entry == null || entry.path() == null) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(
                this,
                "一覧から削除しますか？\n" + entry.path(),
                "プロジェクトを削除",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE
        );
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        onForgetProject.accept(entry.path());
    }

    private void updateRemoveProjectEnabled() {
        ProjectEntry selected = projectList.getSelectedValue();
        removeProjectBtn.setEnabled(selected != null && selected.path() != null);
    }

    private void showContextMenu(int x, int y, Path selected) {
        JPopupMenu menu = new JPopupMenu();
        boolean isFile = Files.isRegularFile(selected);
        boolean isDir = Files.isDirectory(selected);
        TreePath selection = tree.getSelectionPath();

        JMenuItem external = new JMenuItem(isFile ? "外部エディタで開く" : "エクスプローラーで開く");
        external.addActionListener(e -> openExternally(selected));
        menu.add(external);

        if (isFile) {
            JMenuItem sakura = new JMenuItem("サクラエディタで開く");
            sakura.addActionListener(e -> openInSakura(selected));
            menu.add(sakura);
            JMenuItem history = new JMenuItem("変更履歴…");
            history.addActionListener(e -> onShowFileHistory.accept(selected));
            menu.add(history);
        }

        if (isDir) {
            JMenuItem searchHere = new JMenuItem("このフォルダを検索");
            searchHere.addActionListener(e -> onSearchDirectory.accept(selected));
            menu.add(searchHere);
        }

        if (isDir && selection != null) {
            menu.addSeparator();
            JMenuItem expandAll = new JMenuItem("配下をすべて展開");
            expandAll.addActionListener(e -> expandAllUnder(selection));
            menu.add(expandAll);
            JMenuItem collapseChildren = new JMenuItem("直下のフォルダを折りたたむ");
            collapseChildren.addActionListener(e -> collapseImmediateChildFolders(selection));
            menu.add(collapseChildren);
        }

        menu.addSeparator();
        JMenuItem copyName = new JMenuItem("ファイル名をコピー");
        copyName.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK));
        copyName.addActionListener(e -> ClipboardPaths.copyFileName(selected));
        menu.add(copyName);
        JMenuItem copyPath = new JMenuItem("パスをコピー");
        copyPath.setAccelerator(KeyStroke.getKeyStroke(
                KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
        copyPath.addActionListener(e -> ClipboardPaths.copyAbsolutePath(selected));
        menu.add(copyPath);

        menu.show(tree, x, y);
    }

    private void expandAllUnder(TreePath path) {
        if (path == null || !(path.getLastPathComponent() instanceof DefaultMutableTreeNode node)) {
            return;
        }
        expandRecursive(node);
    }

    private void expandRecursive(DefaultMutableTreeNode node) {
        tree.expandPath(new TreePath(node.getPath()));
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            if (!child.isLeaf()) {
                expandRecursive(child);
            }
        }
    }

    /** Collapses each immediate child folder of {@code path}; the selected folder stays expanded. */
    private void collapseImmediateChildFolders(TreePath path) {
        if (path == null || !(path.getLastPathComponent() instanceof DefaultMutableTreeNode node)) {
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            if (child.isLeaf()) {
                continue;
            }
            Object user = child.getUserObject();
            if (user instanceof PathNode pn && !Files.isDirectory(pn.path())) {
                continue;
            }
            tree.collapsePath(new TreePath(child.getPath()));
        }
    }

    private void openExternally(Path path) {
        try {
            ExternalOpener.open(path);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                    "外部アプリで開けませんでした:\n" + ex.getMessage(),
                    "外部エディタで開く", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openInSakura(Path path) {
        try {
            SakuraLauncher.open(path);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                    ex.getMessage(),
                    "サクラエディタで開く", JOptionPane.ERROR_MESSAGE);
        }
    }

    public void setOnOpenFile(Consumer<Path> onOpenFile) {
        this.onOpenFile = onOpenFile != null ? onOpenFile : p -> {
        };
    }

    public void setOnPreviewFile(Consumer<Path> onPreviewFile) {
        this.onPreviewFile = onPreviewFile != null ? onPreviewFile : p -> {
        };
    }

    public void setOnShowFileHistory(Consumer<Path> onShowFileHistory) {
        this.onShowFileHistory = onShowFileHistory != null ? onShowFileHistory : p -> {
        };
    }

    public void setOnSearchDirectory(Consumer<Path> onSearchDirectory) {
        this.onSearchDirectory = onSearchDirectory != null ? onSearchDirectory : p -> {
        };
    }

    public void setOnSelectProject(Consumer<Path> onSelectProject) {
        this.onSelectProject = onSelectProject != null ? onSelectProject : p -> {
        };
    }

    public void setOnBrowseFolder(Runnable onBrowseFolder) {
        this.onBrowseFolder = onBrowseFolder != null ? onBrowseFolder : () -> {
        };
    }

    public void setOnForgetProject(Consumer<Path> onForgetProject) {
        this.onForgetProject = onForgetProject != null ? onForgetProject : p -> {
        };
    }

    public void setRoot(Path root) {
        this.root = root == null ? null : root.toAbsolutePath().normalize();
        refreshProjects(this.root);
        refresh();
        tabs.setSelectedIndex(this.root == null ? TAB_PROJECTS : TAB_FILES);
    }

    /**
     * Rebuilds the project list from {@link RecentItems} and selects {@code current}.
     */
    public void refreshProjects(Path current) {
        Path selected = current == null ? null : current.toAbsolutePath().normalize();
        LinkedHashSet<Path> folders = new LinkedHashSet<>();
        if (selected != null && Files.isDirectory(selected)) {
            folders.add(selected);
        }
        folders.addAll(RecentItems.folders());

        List<ProjectEntry> entries = new ArrayList<>();
        for (Path folder : folders) {
            entries.add(new ProjectEntry(folder, folderLabel(folder)));
        }
        entries.sort(Comparator
                .comparing(FileTreePanel::folderSortKey, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(e -> e.path().toString(), String.CASE_INSENSITIVE_ORDER));
        allProjects = List.copyOf(entries);
        rebuildProjectList();

        if (selected != null) {
            for (int i = 0; i < projectModel.getSize(); i++) {
                ProjectEntry entry = projectModel.getElementAt(i);
                if (entry.path() != null && selected.equals(entry.path())) {
                    projectList.setSelectedIndex(i);
                    SearchHistory.rememberLast(
                            SearchHistory.Kind.EXPLORER_FILE_PROJECT, ProjectLabels.display(selected));
                    reloadHistory(projectChooser, projectChooserHistory, SearchHistory.Kind.EXPLORER_FILE_PROJECT);
                    setProjectChooserPath(selected);
                    updateRemoveProjectEnabled();
                    return;
                }
            }
            SearchHistory.rememberLast(
                    SearchHistory.Kind.EXPLORER_FILE_PROJECT, ProjectLabels.display(selected));
            reloadHistory(projectChooser, projectChooserHistory, SearchHistory.Kind.EXPLORER_FILE_PROJECT);
            setProjectChooserPath(selected);
        } else {
            projectList.clearSelection();
            setProjectChooserPath(null);
        }
        updateRemoveProjectEnabled();
    }

    /**
     * Project-tab selection if any, otherwise the open workspace root.
     * Used as the initial project in Quick Open.
     */
    public Path preferredProjectPath() {
        ProjectEntry selected = projectList.getSelectedValue();
        if (selected != null && selected.path() != null) {
            return selected.path();
        }
        return root;
    }

    private static String folderSortKey(ProjectEntry entry) {
        Path name = entry.path().getFileName();
        return name == null ? entry.path().toString() : name.toString();
    }

    private void rebuildProjectList() {
        String filter = comboText(projectFilterField).toLowerCase(Locale.ROOT);
        ProjectEntry previous = projectList.getSelectedValue();
        projectModel.clear();
        for (ProjectEntry entry : allProjects) {
            if (filter.isEmpty() || matchesProject(entry, filter)) {
                projectModel.addElement(entry);
            }
        }
        if (previous != null) {
            for (int i = 0; i < projectModel.getSize(); i++) {
                if (sameProject(previous, projectModel.getElementAt(i))) {
                    projectList.setSelectedIndex(i);
                    break;
                }
            }
        }
        updateRemoveProjectEnabled();
    }

    private static boolean matchesProject(ProjectEntry entry, String filterLower) {
        if (entry.path() != null && entry.path().toString().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        return entry.label().toLowerCase(Locale.ROOT).contains(filterLower);
    }

    private static boolean sameProject(ProjectEntry a, ProjectEntry b) {
        if (a.path() == null || b.path() == null) {
            return false;
        }
        return a.path().equals(b.path());
    }

    private static String folderLabel(Path folder) {
        return ProjectLabels.display(folder);
    }

    public Path getRoot() {
        return root;
    }

    public void refresh() {
        fullTreeRoot = null;
        if (root == null || !Files.isDirectory(root)) {
            setEmpty();
            return;
        }
        Path buildRoot = root;
        DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode(
                new PathNode(buildRoot, buildRoot.getFileName().toString()));
        int seq = ++treeBuildSeq;
        new SwingWorker<DefaultMutableTreeNode, Void>() {
            @Override
            protected DefaultMutableTreeNode doInBackground() {
                populate(rootNode, buildRoot);
                return rootNode;
            }

            @Override
            protected void done() {
                if (seq != treeBuildSeq) {
                    return;
                }
                try {
                    fullTreeRoot = get();
                } catch (Exception ex) {
                    setEmpty();
                    return;
                }
                showTreeFromFullModel();
                if (pendingReveal != null) {
                    reveal(pendingReveal);
                }
            }
        }.execute();
    }

    private void showTreeFromFullModel() {
        if (fullTreeRoot == null) {
            if (root == null || !Files.isDirectory(root)) {
                setEmpty();
            }
            return;
        }
        String filter = comboText(fileFilterField);
        DefaultMutableTreeNode shown = filter.isEmpty()
                ? copyNode(fullTreeRoot)
                : filterNode(fullTreeRoot, filter.toLowerCase(Locale.ROOT));
        if (shown == null) {
            shown = new DefaultMutableTreeNode(new PathNode(root, root.getFileName().toString()));
        }
        tree.setModel(new DefaultTreeModel(shown));
        if (!filter.isEmpty()) {
            expandRecursive(shown);
        } else {
            tree.expandPath(new TreePath(shown.getPath()));
        }
    }

    private DefaultMutableTreeNode filterNode(DefaultMutableTreeNode source, String filterLower) {
        Object user = source.getUserObject();
        if (!(user instanceof PathNode pn)) {
            return null;
        }
        List<DefaultMutableTreeNode> keptChildren = new ArrayList<>();
        for (int i = 0; i < source.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) source.getChildAt(i);
            DefaultMutableTreeNode filtered = filterNode(child, filterLower);
            if (filtered != null) {
                keptChildren.add(filtered);
            }
        }
        boolean selfMatch = matchesPath(pn.path(), filterLower);
        if (!selfMatch && keptChildren.isEmpty()) {
            return null;
        }
        DefaultMutableTreeNode copy = new DefaultMutableTreeNode(pn);
        for (DefaultMutableTreeNode child : keptChildren) {
            copy.add(child);
        }
        return copy;
    }

    private boolean matchesPath(Path path, String filterLower) {
        if (path.getFileName() != null
                && path.getFileName().toString().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        if (root != null) {
            try {
                Path relative = root.relativize(path.toAbsolutePath().normalize());
                return relative.toString().toLowerCase(Locale.ROOT).contains(filterLower);
            } catch (IllegalArgumentException ignored) {
                // not under root
            }
        }
        return path.toString().toLowerCase(Locale.ROOT).contains(filterLower);
    }

    private static DefaultMutableTreeNode copyNode(DefaultMutableTreeNode source) {
        DefaultMutableTreeNode copy = new DefaultMutableTreeNode(source.getUserObject());
        for (int i = 0; i < source.getChildCount(); i++) {
            copy.add(copyNode((DefaultMutableTreeNode) source.getChildAt(i)));
        }
        return copy;
    }

    /**
     * Select and scroll to {@code file} in the tree (VS Code-style explorer sync).
     */
    public void reveal(Path file) {
        if (file == null || root == null) {
            return;
        }
        Path target = file.toAbsolutePath().normalize();
        pendingReveal = target;
        if (!target.startsWith(root)) {
            return;
        }
        tabs.setSelectedIndex(TAB_FILES);
        Object modelRoot = tree.getModel().getRoot();
        if (!(modelRoot instanceof DefaultMutableTreeNode rootNode)) {
            return;
        }
        DefaultMutableTreeNode found = findNode(rootNode, target);
        if (found == null) {
            return;
        }
        TreePath path = new TreePath(found.getPath());
        tree.expandPath(path.getParentPath());
        tree.setSelectionPath(path);
        tree.scrollPathToVisible(path);
    }

    private static DefaultMutableTreeNode findNode(DefaultMutableTreeNode node, Path target) {
        Object user = node.getUserObject();
        if (user instanceof PathNode pn && pn.path().toAbsolutePath().normalize().equals(target)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            DefaultMutableTreeNode hit = findNode(child, target);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private void setEmpty() {
        fullTreeRoot = null;
        DefaultMutableTreeNode empty = new DefaultMutableTreeNode("フォルダを開いてください…");
        tree.setModel(new DefaultTreeModel(empty));
        pendingReveal = null;
    }

    private Path selectedFile() {
        TreePath path = tree.getSelectionPath();
        if (path == null) {
            return null;
        }
        Object last = path.getLastPathComponent();
        if (last instanceof DefaultMutableTreeNode node
                && node.getUserObject() instanceof PathNode pn) {
            return pn.path();
        }
        return null;
    }

    private void populate(DefaultMutableTreeNode parent, Path dir) {
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                String name = child.getFileName().toString();
                if (HIDDEN.contains(name)) {
                    continue;
                }
                if (name.startsWith(".") && !name.equals(".gitignore")) {
                    continue;
                }
                children.add(child);
            }
        } catch (IOException ignored) {
            return;
        }

        children.sort(Comparator
                .comparing((Path p) -> !Files.isDirectory(p))
                .thenComparing(p -> p.getFileName().toString(), String.CASE_INSENSITIVE_ORDER));

        for (Path child : children) {
            DefaultMutableTreeNode node = new DefaultMutableTreeNode(
                    new PathNode(child, child.getFileName().toString())
            );
            parent.add(node);
            if (Files.isDirectory(child)) {
                populate(node, child);
            }
        }
    }

    private record PathNode(Path path, String label) {
        @Override
        public String toString() {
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
