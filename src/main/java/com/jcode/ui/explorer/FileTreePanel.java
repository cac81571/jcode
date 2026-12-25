package com.jcode.ui.explorer;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.service.ExternalOpener;
import com.jcode.service.FileSetStore;
import com.jcode.service.ProjectCatalog;
import com.jcode.service.SearchHistory;
import com.jcode.ui.ClipboardPaths;
import com.jcode.ui.RowSelection;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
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
import java.awt.Rectangle;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public final class FileTreePanel extends JPanel {

    private static final Set<String> HIDDEN = Set.of(
            ".git", "node_modules", "target", ".idea", "out", "dist"
    );
    private static final int TAB_FILES = 0;
    private static final int TAB_OPEN = 1;
    private static final int TAB_FILESET = 2;

    private final JTabbedPane tabs = new JTabbedPane();
    private final DefaultComboBoxModel<String> fileFilterHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> openFilterHistory = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> fileSetFilterHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> fileFilterField = new JComboBox<>(fileFilterHistory);
    private final JComboBox<String> openFilterField = new JComboBox<>(openFilterHistory);
    private final JComboBox<String> fileSetFilterField = new JComboBox<>(fileSetFilterHistory);
    private final FileSetTableModel fileSetTableModel = new FileSetTableModel();
    private final JTable fileSetTable = new JTable(fileSetTableModel);
    private final JTree fileSetFilesTree = new JTree() {
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return getParent() != null;
        }
    };
    private final JScrollPane fileSetFilesScroll = new JScrollPane(fileSetFilesTree);
    private final JButton saveFileSetBtn = new JButton("Save File Set");
    private final JButton saveFileSetOnTabBtn = new JButton("Save File Set");
    private final JButton addFileSetBtn = new JButton("Add");
    private final JButton removeFileSetFileBtn = new JButton("Remove");
    private final JButton openFileSetBtn = new JButton("Open");
    private final JButton renameFileSetBtn = new JButton("Rename");
    private final JButton deleteFileSetBtn = new JButton("Delete");
    private final JTree tree = new JTree();
    private final JTree openEditorsTree = new JTree() {
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return getParent() != null;
        }
    };
    private final JScrollPane openEditorsScroll = new JScrollPane(openEditorsTree);

    private Path root;
    private Path pendingReveal;
    private List<Path> openEditorFiles = List.of();
    private Path highlightedOpenEditor;
    /** File set whose files are currently shown in {@link #fileSetFilesTree}. */
    private String fileSetFilesShownName;
    private DefaultMutableTreeNode fullTreeRoot;
    private int treeBuildSeq;

    private Consumer<Path> onOpenFile = p -> {
    };
    private Consumer<Path> onCloseFile = p -> {
    };
    private Consumer<Path> onPreviewFile = p -> {
    };
    private Consumer<Path> onShowFileHistory = p -> {
    };
    private Consumer<Path> onSearchDirectory = p -> {
    };
    private Consumer<List<Path>> onOpenFileSet = files -> {
    };
    private Runnable onFileSetsChanged = () -> {
    };

    public FileTreePanel() {
        super(new BorderLayout());
        configureTree();
        configureOpenEditorsTree();
        configureFileSetTable();
        configureFileSetFilesTree();
        configureHistoryCombo(
                fileFilterField,
                fileFilterHistory,
                SearchHistory.Kind.EXPLORER_FILE_FILTER,
                "Filter files…",
                "Filter by file name or path. Select from history",
                "Clear file filter history",
                this::showTreeFromFullModel);
        configureHistoryCombo(
                openFilterField,
                openFilterHistory,
                SearchHistory.Kind.EXPLORER_OPEN_FILTER,
                "Filter OpenFiles…",
                "Filter by file name. Select from history",
                "Clear OpenFiles filter history",
                this::rebuildOpenEditorsTree);
        configureHistoryCombo(
                fileSetFilterField,
                fileSetFilterHistory,
                SearchHistory.Kind.EXPLORER_FILESET_FILTER,
                "Filter FileSet…",
                "Filter by file set name. Select from history",
                "Clear FileSet filter history",
                this::refreshFileSets);
        showLastValue(fileFilterField, SearchHistory.Kind.EXPLORER_FILE_FILTER);
        showLastValue(openFilterField, SearchHistory.Kind.EXPLORER_OPEN_FILTER);
        showLastValue(fileSetFilterField, SearchHistory.Kind.EXPLORER_FILESET_FILTER);

        JPanel fileNorth = new JPanel(new BorderLayout(8, 0));
        fileNorth.setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        fileNorth.add(fileFilterField, BorderLayout.CENTER);

        JPanel fileTab = new JPanel(new BorderLayout());
        fileTab.add(fileNorth, BorderLayout.NORTH);
        fileTab.add(new JScrollPane(tree), BorderLayout.CENTER);

        JPanel openFilterRow = new JPanel(new BorderLayout());
        openFilterRow.setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        openFilterRow.add(openFilterField, BorderLayout.CENTER);

        openEditorsScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        openEditorsScroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);

        styleSaveFileSetButton(saveFileSetBtn);
        styleSaveFileSetButton(saveFileSetOnTabBtn);
        JPanel openActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        openActions.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        openActions.add(saveFileSetBtn);

        JPanel openEditorsTab = new JPanel(new BorderLayout());
        openEditorsTab.add(openFilterRow, BorderLayout.NORTH);
        openEditorsTab.add(openEditorsScroll, BorderLayout.CENTER);
        openEditorsTab.add(openActions, BorderLayout.SOUTH);

        addFileSetBtn.setMargin(new Insets(2, 8, 2, 8));
        removeFileSetFileBtn.setMargin(new Insets(2, 8, 2, 8));
        openFileSetBtn.setMargin(new Insets(2, 8, 2, 8));
        renameFileSetBtn.setMargin(new Insets(2, 8, 2, 8));
        deleteFileSetBtn.setMargin(new Insets(2, 8, 2, 8));
        addFileSetBtn.setFocusable(false);
        removeFileSetFileBtn.setFocusable(false);
        openFileSetBtn.setFocusable(false);
        renameFileSetBtn.setFocusable(false);
        deleteFileSetBtn.setFocusable(false);
        addFileSetBtn.setToolTipText("Add the current editor file to the selected file set");
        removeFileSetFileBtn.setToolTipText("Remove the selected files from this file set");
        openFileSetBtn.setToolTipText("Open files in the selected file set");
        renameFileSetBtn.setToolTipText("Rename the selected file set");
        deleteFileSetBtn.setToolTipText("Delete the selected file set");
        addFileSetBtn.addActionListener(e -> addCurrentFileToSelectedFileSet());
        removeFileSetFileBtn.addActionListener(e -> removeSelectedFileSetFiles());
        openFileSetBtn.addActionListener(e -> openSelectedFileSet());
        renameFileSetBtn.addActionListener(e -> renameSelectedFileSet());
        deleteFileSetBtn.addActionListener(e -> deleteSelectedFileSet());
        JPanel fileSetActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        fileSetActions.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        fileSetActions.add(saveFileSetOnTabBtn);
        fileSetActions.add(addFileSetBtn);
        fileSetActions.add(removeFileSetFileBtn);
        fileSetActions.add(openFileSetBtn);
        fileSetActions.add(renameFileSetBtn);
        fileSetActions.add(deleteFileSetBtn);

        JPanel fileSetFilterRow = new JPanel(new BorderLayout());
        fileSetFilterRow.setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        fileSetFilterRow.add(fileSetFilterField, BorderLayout.CENTER);

        JPanel fileSetTop = new JPanel(new BorderLayout());
        fileSetTop.add(fileSetFilterRow, BorderLayout.NORTH);
        fileSetTop.add(new JScrollPane(fileSetTable), BorderLayout.CENTER);

        fileSetFilesScroll.setBorder(BorderFactory.createEmptyBorder());
        fileSetFilesScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        fileSetFilesScroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);

        JSplitPane fileSetSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, fileSetTop, fileSetFilesScroll);
        fileSetSplit.setResizeWeight(0.45);
        fileSetSplit.setContinuousLayout(true);
        fileSetSplit.setBorder(BorderFactory.createEmptyBorder());
        SwingUtilities.invokeLater(() -> fileSetSplit.setDividerLocation(0.45));

        JPanel fileSetTab = new JPanel(new BorderLayout());
        fileSetTab.add(fileSetSplit, BorderLayout.CENTER);
        fileSetTab.add(fileSetActions, BorderLayout.SOUTH);

        tabs.addTab("Files", fileTab);
        tabs.addTab("OpenFiles", openEditorsTab);
        tabs.addTab("FileSet", fileSetTab);

        add(tabs, BorderLayout.CENTER);
        setEmpty();
        rebuildOpenEditorsTree();
        refreshFileSets();
        tabs.setSelectedIndex(TAB_FILES);
        updateFileSetActionsEnabled();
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

    private void configureFileSetTable() {
        fileSetTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileSetTable.setRowHeight(22);
        fileSetTable.setFillsViewportHeight(true);
        fileSetTable.setAutoCreateRowSorter(true);
        fileSetTable.getTableHeader().setReorderingAllowed(false);
        fileSetTable.setShowGrid(false);
        fileSetTable.setIntercellSpacing(new java.awt.Dimension(0, 0));
        fileSetTable.getColumnModel().getColumn(0).setPreferredWidth(180);
        fileSetTable.getColumnModel().getColumn(1).setPreferredWidth(80);
        fileSetTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateFileSetActionsEnabled();
                refreshFileSetFiles();
            }
        });
        fileSetTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) {
                    int viewRow = fileSetTable.rowAtPoint(e.getPoint());
                    if (viewRow >= 0) {
                        fileSetTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
                        openSelectedFileSet();
                    }
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowFileSetPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowFileSetPopup(e);
            }
        });
        fileSetTable.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    openSelectedFileSet();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DELETE) {
                    deleteSelectedFileSet();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_F2) {
                    renameSelectedFileSet();
                    e.consume();
                }
            }
        });
    }

    private void configureFileSetFilesTree() {
        fileSetFilesTree.setRootVisible(false);
        fileSetFilesTree.setShowsRootHandles(true);
        fileSetFilesTree.getSelectionModel().setSelectionMode(
                TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        fileSetFilesTree.setToolTipText("Files in the selected File Set");
        fileSetFilesTree.setCellRenderer(new DefaultTreeCellRenderer() {
            {
                setBackgroundSelectionColor(RowSelection.BACKGROUND);
                setTextSelectionColor(RowSelection.FOREGROUND);
                setBorderSelectionColor(RowSelection.BACKGROUND);
            }

            @Override
            public Component getTreeCellRendererComponent(
                    JTree tree, Object value, boolean sel, boolean expanded,
                    boolean leaf, int row, boolean hasFocus
            ) {
                boolean rowHighlight = sel && isFileSetFilesSelectable(value);
                super.getTreeCellRendererComponent(
                        tree, value, rowHighlight, expanded, leaf, row, rowHighlight);
                setBackgroundSelectionColor(RowSelection.BACKGROUND);
                setTextSelectionColor(RowSelection.FOREGROUND);
                setBorderSelectionColor(RowSelection.BACKGROUND);
                if (value instanceof DefaultMutableTreeNode node) {
                    Object user = node.getUserObject();
                    if (user instanceof OpenProjectNode projectNode) {
                        setText(projectNode.label());
                        setToolTipText(projectNode.path() == null
                                ? null
                                : projectNode.path().toString());
                    } else if (user instanceof OpenFileNode fileNode) {
                        setText(fileNode.label());
                        setToolTipText(fileNode.path().toString());
                    }
                }
                return this;
            }
        });
        RowSelection.install(fileSetFilesTree);
        fileSetFilesTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1 || e.isPopupTrigger()) {
                    return;
                }
                if (e.isControlDown() || e.isShiftDown() || e.isMetaDown()) {
                    fileSetFilesTree.repaint();
                    return;
                }
                TreePath path = fileSetFilesTree.getPathForLocation(e.getX(), e.getY());
                if (path != null) {
                    fileSetFilesTree.setSelectionPath(path);
                }
                Path file = selectedFileSetFile();
                if (file == null || !Files.isRegularFile(file)) {
                    return;
                }
                onPreviewFile.accept(file);
                onOpenFile.accept(file);
                restoreFileSetFileSelection(List.of(file));
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowFileSetFilesPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowFileSetFilesPopup(e);
            }
        });
        fileSetFilesTree.addTreeSelectionListener(e -> updateFileSetActionsEnabled());
        fileSetFilesTree.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    openSelectedFileSetFile();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DELETE) {
                    removeSelectedFileSetFiles();
                    e.consume();
                }
            }
        });
        ClipboardPaths.install(fileSetFilesTree, this::selectedFileSetFile);
        refreshFileSetFiles();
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

    private void configureOpenEditorsTree() {
        openEditorsTree.setRootVisible(false);
        openEditorsTree.setShowsRootHandles(true);
        openEditorsTree.getSelectionModel().setSelectionMode(
                TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        openEditorsTree.setCellRenderer(new DefaultTreeCellRenderer() {
            {
                setBackgroundSelectionColor(RowSelection.BACKGROUND);
                setTextSelectionColor(RowSelection.FOREGROUND);
                setBorderSelectionColor(RowSelection.BACKGROUND);
            }

            @Override
            public Component getTreeCellRendererComponent(
                    JTree tree, Object value, boolean sel, boolean expanded,
                    boolean leaf, int row, boolean hasFocus
            ) {
                boolean rowHighlight = isHighlightedOpenEditor(value)
                        || (sel && isOpenEditorsSelectable(value));
                // hasFocus=true keeps FlatLaf full-row selection colors after editor takes focus.
                super.getTreeCellRendererComponent(
                        tree, value, rowHighlight, expanded, leaf, row, rowHighlight);
                setBackgroundSelectionColor(RowSelection.BACKGROUND);
                setTextSelectionColor(RowSelection.FOREGROUND);
                setBorderSelectionColor(RowSelection.BACKGROUND);
                if (value instanceof DefaultMutableTreeNode node) {
                    Object user = node.getUserObject();
                    if (user instanceof OpenProjectNode projectNode) {
                        setText(projectNode.label());
                        setToolTipText(projectNode.path() == null
                                ? null
                                : projectNode.path().toString());
                    } else if (user instanceof OpenFileNode fileNode) {
                        setText(fileNode.label());
                        setToolTipText(fileNode.path().toString());
                    }
                }
                return this;
            }
        });
        RowSelection.install(openEditorsTree);
        openEditorsTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1 || e.isPopupTrigger()) {
                    return;
                }
                // Ctrl/Shift/Meta keep multi-selection; do not activate or collapse selection.
                if (e.isControlDown() || e.isShiftDown() || e.isMetaDown()) {
                    openEditorsTree.repaint();
                    return;
                }
                TreePath path = openEditorsTree.getPathForLocation(e.getX(), e.getY());
                if (path != null) {
                    openEditorsTree.setSelectionPath(path);
                }
                if (selectedOpenProjectNode() != null) {
                    openEditorsTree.repaint();
                    return;
                }
                Path file = selectedOpenEditorFile();
                if (file == null || !Files.isRegularFile(file)) {
                    restoreOpenEditorHighlight();
                    return;
                }
                highlightedOpenEditor = file.toAbsolutePath().normalize();
                onPreviewFile.accept(file);
                onOpenFile.accept(file);
                restoreOpenEditorHighlight();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowOpenEditorsPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowOpenEditorsPopup(e);
            }
        });
        ClipboardPaths.install(openEditorsTree, this::selectedOpenEditorFile);
    }

    private void maybeShowOpenEditorsPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        TreePath path = openEditorsTree.getPathForLocation(e.getX(), e.getY());
        if (path != null && !openEditorsTree.isPathSelected(path)) {
            openEditorsTree.setSelectionPath(path);
        }
        List<Path> files = selectedOpenEditorFiles();
        if (files.isEmpty()) {
            return;
        }
        boolean onlyProjects = selectionIsOnlyOpenProjects();
        String label = onlyProjects
                ? "Close All"
                : files.size() == 1 ? "Close" : "Close (" + files.size() + ")";
        JPopupMenu menu = new JPopupMenu();
        JMenuItem close = new JMenuItem(label);
        close.addActionListener(ev -> {
            for (Path file : List.copyOf(files)) {
                onCloseFile.accept(file);
            }
        });
        menu.add(close);
        menu.show(openEditorsTree, e.getX(), e.getY());
    }

    /** Updates the open-editors tree from currently open disk files (tab order). */
    public void setOpenEditors(List<Path> files) {
        if (files == null || files.isEmpty()) {
            openEditorFiles = List.of();
        } else {
            List<Path> normalized = new ArrayList<>();
            for (Path file : files) {
                if (file != null) {
                    normalized.add(file.toAbsolutePath().normalize());
                }
            }
            openEditorFiles = List.copyOf(normalized);
        }
        rebuildOpenEditorsTree();
        updateSaveFileSetEnabled();
        updateFileSetActionsEnabled();
    }

    public void refreshFileSets() {
        FileSetEntry previous = selectedFileSetEntry();
        String filter = comboText(fileSetFilterField).toLowerCase(Locale.ROOT);
        List<FileSetEntry> entries = new ArrayList<>();
        for (FileSetStore.FileSet set : FileSetStore.all()) {
            if (!filter.isEmpty() && !set.name().toLowerCase(Locale.ROOT).contains(filter)) {
                continue;
            }
            entries.add(new FileSetEntry(set.name(), set.files().size(), set.existingCount()));
        }
        fileSetTableModel.setEntries(entries);
        if (previous != null) {
            selectFileSetName(previous.name());
        }
        updateFileSetActionsEnabled();
        refreshFileSetFiles();
    }

    private void refreshFileSetFiles() {
        FileSetEntry entry = selectedFileSetEntry();
        String name = entry == null ? null : entry.name();
        List<Path> keepSelection = name != null && name.equals(fileSetFilesShownName)
                ? selectedFileSetFiles()
                : List.of();
        DefaultMutableTreeNode hiddenRoot = new DefaultMutableTreeNode("fileset-files");
        if (entry == null) {
            hiddenRoot.add(new DefaultMutableTreeNode("Select a File Set"));
            fileSetFilesTree.setModel(new DefaultTreeModel(hiddenRoot));
            fileSetFilesShownName = null;
            return;
        }
        FileSetStore.FileSet set = FileSetStore.get(entry.name());
        if (set == null || set.files().isEmpty()) {
            hiddenRoot.add(new DefaultMutableTreeNode("No files"));
            fileSetFilesTree.setModel(new DefaultTreeModel(hiddenRoot));
            fileSetFilesShownName = entry.name();
            return;
        }

        List<Path> projectRoots = new ArrayList<>();
        for (ProjectCatalog.Project project : ProjectCatalog.all()) {
            projectRoots.add(project.path());
        }
        if (root != null && Files.isDirectory(root) && !projectRoots.contains(root)) {
            projectRoots.add(root);
        }

        Map<Path, List<Path>> grouped = new LinkedHashMap<>();
        List<Path> other = new ArrayList<>();
        for (Path file : set.files()) {
            if (file == null) {
                continue;
            }
            Path abs = file.toAbsolutePath().normalize();
            Path project = bestProjectRoot(abs, projectRoots);
            if (project == null) {
                other.add(abs);
            } else {
                grouped.computeIfAbsent(project, key -> new ArrayList<>()).add(abs);
            }
        }

        for (Map.Entry<Path, List<Path>> group : grouped.entrySet()) {
            Path project = group.getKey();
            DefaultMutableTreeNode projectNode = new DefaultMutableTreeNode(
                    new OpenProjectNode(project, ProjectCatalog.nameOf(project)));
            for (Path file : group.getValue()) {
                projectNode.add(new DefaultMutableTreeNode(
                        new OpenFileNode(file, fileSetFileLabel(project, file))));
            }
            hiddenRoot.add(projectNode);
        }
        if (!other.isEmpty()) {
            DefaultMutableTreeNode otherNode = new DefaultMutableTreeNode(
                    new OpenProjectNode(null, "Other"));
            for (Path file : other) {
                otherNode.add(new DefaultMutableTreeNode(
                        new OpenFileNode(file, fileSetFileLabel(null, file))));
            }
            hiddenRoot.add(otherNode);
        }

        if (hiddenRoot.getChildCount() == 0) {
            hiddenRoot.add(new DefaultMutableTreeNode("No files"));
        }

        fileSetFilesTree.setModel(new DefaultTreeModel(hiddenRoot));
        for (int i = 0; i < hiddenRoot.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) hiddenRoot.getChildAt(i);
            fileSetFilesTree.expandPath(new TreePath(child.getPath()));
        }
        fileSetFilesShownName = entry.name();
        restoreFileSetFileSelection(keepSelection);
    }

    private void restoreFileSetFileSelection(List<Path> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        Object modelRoot = fileSetFilesTree.getModel().getRoot();
        if (!(modelRoot instanceof DefaultMutableTreeNode rootNode)) {
            return;
        }
        LinkedHashSet<Path> wanted = new LinkedHashSet<>();
        for (Path file : files) {
            if (file != null) {
                wanted.add(file.toAbsolutePath().normalize());
            }
        }
        List<TreePath> paths = new ArrayList<>();
        for (int i = 0; i < rootNode.getChildCount(); i++) {
            DefaultMutableTreeNode project = (DefaultMutableTreeNode) rootNode.getChildAt(i);
            for (int j = 0; j < project.getChildCount(); j++) {
                DefaultMutableTreeNode child = (DefaultMutableTreeNode) project.getChildAt(j);
                if (child.getUserObject() instanceof OpenFileNode fileNode
                        && wanted.contains(fileNode.path().toAbsolutePath().normalize())) {
                    paths.add(new TreePath(child.getPath()));
                }
            }
        }
        if (!paths.isEmpty()) {
            fileSetFilesTree.setSelectionPaths(paths.toArray(TreePath[]::new));
        }
    }

    private static String fileSetFileLabel(Path project, Path file) {
        String label = openFileLabel(project, file);
        if (Files.isRegularFile(file)) {
            return label;
        }
        return label + " (missing)";
    }

    private static boolean isFileSetFilesSelectable(Object value) {
        if (!(value instanceof DefaultMutableTreeNode node)) {
            return false;
        }
        Object user = node.getUserObject();
        return user instanceof OpenProjectNode || user instanceof OpenFileNode;
    }

    private void rebuildOpenEditorsTree() {
        DefaultMutableTreeNode hiddenRoot = new DefaultMutableTreeNode("open-editors");
        if (openEditorFiles.isEmpty()) {
            hiddenRoot.add(new DefaultMutableTreeNode("No open files"));
            openEditorsTree.setModel(new DefaultTreeModel(hiddenRoot));
            return;
        }

        String filter = comboText(openFilterField).toLowerCase(Locale.ROOT);

        List<Path> projectRoots = new ArrayList<>();
        for (ProjectCatalog.Project project : ProjectCatalog.all()) {
            projectRoots.add(project.path());
        }
        if (root != null && Files.isDirectory(root) && !projectRoots.contains(root)) {
            projectRoots.add(root);
        }

        Map<Path, List<Path>> grouped = new LinkedHashMap<>();
        List<Path> other = new ArrayList<>();
        for (Path file : openEditorFiles) {
            Path project = bestProjectRoot(file, projectRoots);
            if (!matchesOpenEditor(file, filter)) {
                continue;
            }
            if (project == null) {
                other.add(file);
            } else {
                grouped.computeIfAbsent(project, key -> new ArrayList<>()).add(file);
            }
        }

        for (Map.Entry<Path, List<Path>> entry : grouped.entrySet()) {
            Path project = entry.getKey();
            DefaultMutableTreeNode projectNode = new DefaultMutableTreeNode(
                    new OpenProjectNode(project, ProjectCatalog.nameOf(project)));
            for (Path file : entry.getValue()) {
                projectNode.add(new DefaultMutableTreeNode(new OpenFileNode(file, openFileLabel(project, file))));
            }
            hiddenRoot.add(projectNode);
        }
        if (!other.isEmpty()) {
            DefaultMutableTreeNode otherNode = new DefaultMutableTreeNode(
                    new OpenProjectNode(null, "Other"));
            for (Path file : other) {
                otherNode.add(new DefaultMutableTreeNode(new OpenFileNode(file, openFileLabel(null, file))));
            }
            hiddenRoot.add(otherNode);
        }

        if (hiddenRoot.getChildCount() == 0) {
            hiddenRoot.add(new DefaultMutableTreeNode("No matching files"));
        }

        openEditorsTree.setModel(new DefaultTreeModel(hiddenRoot));
        for (int i = 0; i < hiddenRoot.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) hiddenRoot.getChildAt(i);
            openEditorsTree.expandPath(new TreePath(child.getPath()));
        }
        restoreOpenEditorHighlight();
    }

    /** Keeps the open-editors row highlight on the active / last selected file. */
    public void highlightOpenEditor(Path file) {
        if (file == null) {
            highlightedOpenEditor = null;
            openEditorsTree.clearSelection();
            openEditorsTree.repaint();
            updateFileSetActionsEnabled();
            return;
        }
        highlightedOpenEditor = file.toAbsolutePath().normalize();
        restoreOpenEditorHighlight();
        updateFileSetActionsEnabled();
    }

    private void restoreOpenEditorHighlight() {
        if (highlightedOpenEditor == null) {
            return;
        }
        TreePath path = findOpenEditorPath(highlightedOpenEditor);
        if (path != null) {
            openEditorsTree.setSelectionPath(path);
            scrollOpenEditorVertically(path);
        }
        openEditorsTree.repaint();
    }

    /** Vertical-only scroll so selection does not shift the viewport sideways. */
    private void scrollOpenEditorVertically(TreePath path) {
        Rectangle bounds = openEditorsTree.getPathBounds(path);
        if (bounds == null) {
            return;
        }
        Rectangle view = openEditorsScroll.getViewport().getViewRect();
        bounds.x = view.x;
        bounds.width = view.width;
        openEditorsTree.scrollRectToVisible(bounds);
    }

    private boolean isHighlightedOpenEditor(Object value) {
        if (highlightedOpenEditor == null || !(value instanceof DefaultMutableTreeNode node)) {
            return false;
        }
        return node.getUserObject() instanceof OpenFileNode fileNode
                && highlightedOpenEditor.equals(fileNode.path().toAbsolutePath().normalize());
    }

    private TreePath findOpenEditorPath(Path file) {
        Object modelRoot = openEditorsTree.getModel().getRoot();
        if (!(modelRoot instanceof DefaultMutableTreeNode rootNode) || file == null) {
            return null;
        }
        Path target = file.toAbsolutePath().normalize();
        DefaultMutableTreeNode found = findOpenEditorNode(rootNode, target);
        return found == null ? null : new TreePath(found.getPath());
    }

    private static DefaultMutableTreeNode findOpenEditorNode(DefaultMutableTreeNode node, Path target) {
        if (node.getUserObject() instanceof OpenFileNode fileNode
                && target.equals(fileNode.path().toAbsolutePath().normalize())) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
            DefaultMutableTreeNode hit = findOpenEditorNode(child, target);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /** OpenFiles filter matches the file name only (not project or folder path). */
    private static boolean matchesOpenEditor(Path file, String filterLower) {
        if (filterLower == null || filterLower.isEmpty()) {
            return true;
        }
        Path name = file.getFileName();
        return name != null && name.toString().toLowerCase(Locale.ROOT).contains(filterLower);
    }

    private static Path bestProjectRoot(Path file, List<Path> projectRoots) {
        Path best = null;
        for (Path project : projectRoots) {
            if (project == null) {
                continue;
            }
            Path abs = project.toAbsolutePath().normalize();
            if (file.startsWith(abs) && (best == null || abs.getNameCount() > best.getNameCount())) {
                best = abs;
            }
        }
        return best;
    }

    private static String openFileLabel(Path project, Path file) {
        Path name = file.getFileName();
        String fileName = name == null ? file.toString() : name.toString();
        String folder = openFolderRelative(project, file);
        if (folder.isEmpty()) {
            return fileName;
        }
        return fileName + " - " + folder;
    }

    /** Relative folder path only (excludes the file name). */
    private static String openFolderRelative(Path project, Path file) {
        Path relative;
        if (project != null) {
            try {
                relative = project.relativize(file);
            } catch (IllegalArgumentException ex) {
                relative = file;
            }
        } else {
            relative = file;
        }
        Path parent = relative.getParent();
        if (parent == null) {
            return "";
        }
        return parent.toString().replace('\\', '/');
    }

    private Path selectedOpenEditorFile() {
        List<Path> files = selectedOpenEditorFiles();
        return files.size() == 1 ? files.get(0) : null;
    }

    private List<Path> selectedOpenEditorFiles() {
        TreePath[] paths = openEditorsTree.getSelectionPaths();
        if (paths == null || paths.length == 0) {
            return List.of();
        }
        LinkedHashSet<Path> files = new LinkedHashSet<>();
        for (TreePath path : paths) {
            Object last = path.getLastPathComponent();
            if (!(last instanceof DefaultMutableTreeNode node)) {
                continue;
            }
            Object user = node.getUserObject();
            if (user instanceof OpenFileNode fileNode) {
                files.add(fileNode.path());
            } else if (user instanceof OpenProjectNode) {
                for (int i = 0; i < node.getChildCount(); i++) {
                    DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
                    if (child.getUserObject() instanceof OpenFileNode fileNode) {
                        files.add(fileNode.path());
                    }
                }
            }
        }
        return List.copyOf(files);
    }

    private OpenProjectNode selectedOpenProjectNode() {
        TreePath[] paths = openEditorsTree.getSelectionPaths();
        if (paths == null || paths.length != 1) {
            return null;
        }
        Object last = paths[0].getLastPathComponent();
        if (last instanceof DefaultMutableTreeNode node
                && node.getUserObject() instanceof OpenProjectNode projectNode) {
            return projectNode;
        }
        return null;
    }

    private boolean selectionIsOnlyOpenProjects() {
        TreePath[] paths = openEditorsTree.getSelectionPaths();
        if (paths == null || paths.length == 0) {
            return false;
        }
        for (TreePath path : paths) {
            Object last = path.getLastPathComponent();
            if (!(last instanceof DefaultMutableTreeNode node)
                    || !(node.getUserObject() instanceof OpenProjectNode)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isOpenEditorsSelectable(Object value) {
        if (!(value instanceof DefaultMutableTreeNode node)) {
            return false;
        }
        Object user = node.getUserObject();
        return user instanceof OpenProjectNode || user instanceof OpenFileNode;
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

    private void saveCurrentFileSet() {
        if (openEditorFiles.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "No files to save.",
                    "Save File Set",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Object input = JOptionPane.showInputDialog(
                this,
                "File set name:",
                "Save File Set",
                JOptionPane.PLAIN_MESSAGE,
                null,
                null,
                "");
        if (input == null) {
            return;
        }
        String name = input.toString().trim();
        if (name.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "Please enter a name.",
                    "Save File Set",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (FileSetStore.exists(name)) {
            int answer = JOptionPane.showConfirmDialog(
                    this,
                    "A file set with this name already exists. Overwrite?\n" + name,
                    "Save File Set",
                    JOptionPane.YES_NO_OPTION,
                    JOptionPane.QUESTION_MESSAGE);
            if (answer != JOptionPane.YES_OPTION) {
                return;
            }
        }
        if (!FileSetStore.save(name, openEditorFiles)) {
            JOptionPane.showMessageDialog(
                    this,
                    "Failed to save.",
                    "Save File Set",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        refreshFileSets();
        selectFileSetName(name);
        tabs.setSelectedIndex(TAB_FILESET);
        onFileSetsChanged.run();
    }

    private void addCurrentFileToSelectedFileSet() {
        FileSetEntry entry = selectedFileSetEntry();
        if (entry == null) {
            JOptionPane.showMessageDialog(
                    this,
                    "Select a file set first.",
                    "Add",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Path current = currentEditorFile();
        if (current == null) {
            JOptionPane.showMessageDialog(
                    this,
                    "No current file to add.",
                    "Add",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        FileSetStore.FileSet set = FileSetStore.get(entry.name());
        if (set == null) {
            refreshFileSets();
            return;
        }
        List<Path> files = new ArrayList<>(set.files());
        for (Path file : files) {
            if (file != null && current.equals(file.toAbsolutePath().normalize())) {
                JOptionPane.showMessageDialog(
                        this,
                        "This file is already in the file set.",
                        "Add",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }
        }
        if (files.size() >= FileSetStore.maxFiles()) {
            JOptionPane.showMessageDialog(
                    this,
                    "This file set already has " + FileSetStore.maxFiles() + " files.",
                    "Add",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        files.add(current);
        if (!FileSetStore.replaceFiles(entry.name(), files)) {
            JOptionPane.showMessageDialog(
                    this,
                    "Failed to add the file.",
                    "Add",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        refreshFileSets();
        selectFileSetName(entry.name());
        onFileSetsChanged.run();
    }

    private void removeSelectedFileSetFiles() {
        FileSetEntry entry = selectedFileSetEntry();
        List<Path> selected = selectedFileSetFiles();
        if (entry == null || selected.isEmpty()) {
            return;
        }
        FileSetStore.FileSet set = FileSetStore.get(entry.name());
        if (set == null) {
            refreshFileSets();
            return;
        }
        LinkedHashSet<Path> drop = new LinkedHashSet<>();
        for (Path file : selected) {
            if (file != null) {
                drop.add(file.toAbsolutePath().normalize());
            }
        }
        List<Path> remaining = new ArrayList<>();
        for (Path file : set.files()) {
            if (file == null) {
                continue;
            }
            Path abs = file.toAbsolutePath().normalize();
            if (!drop.contains(abs)) {
                remaining.add(abs);
            }
        }
        if (remaining.size() == set.files().size()) {
            return;
        }
        if (!FileSetStore.replaceFiles(entry.name(), remaining)) {
            return;
        }
        refreshFileSets();
        selectFileSetName(entry.name());
        onFileSetsChanged.run();
    }

    private Path currentEditorFile() {
        if (highlightedOpenEditor != null && Files.isRegularFile(highlightedOpenEditor)) {
            return highlightedOpenEditor;
        }
        return null;
    }

    private void openSelectedFileSet() {
        FileSetEntry entry = selectedFileSetEntry();
        if (entry == null) {
            return;
        }
        FileSetStore.FileSet set = FileSetStore.get(entry.name());
        if (set == null) {
            refreshFileSets();
            return;
        }
        List<Path> existing = new ArrayList<>();
        for (Path file : set.files()) {
            if (Files.isRegularFile(file)) {
                existing.add(file);
            }
        }
        if (existing.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "No existing files found.\n" + entry.name(),
                    "FileSet",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        onOpenFileSet.accept(existing);
    }

    private void renameSelectedFileSet() {
        FileSetEntry entry = selectedFileSetEntry();
        if (entry == null) {
            return;
        }
        Object input = JOptionPane.showInputDialog(
                this,
                "File set name:",
                "Rename",
                JOptionPane.PLAIN_MESSAGE,
                null,
                null,
                entry.name());
        if (input == null) {
            return;
        }
        String next = input.toString().trim();
        if (next.isEmpty()) {
            return;
        }
        if (!FileSetStore.rename(entry.name(), next)) {
            JOptionPane.showMessageDialog(
                    this,
                    "A file set with this name already exists.",
                    "Rename",
                    JOptionPane.WARNING_MESSAGE);
            refreshFileSets();
            selectFileSetName(entry.name());
            return;
        }
        refreshFileSets();
        selectFileSetName(next);
        onFileSetsChanged.run();
    }

    private void deleteSelectedFileSet() {
        FileSetEntry entry = selectedFileSetEntry();
        if (entry == null) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(
                this,
                "Delete this file set?\n" + entry.name(),
                "Delete FileSet",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        FileSetStore.delete(entry.name());
        refreshFileSets();
        onFileSetsChanged.run();
    }

    private void maybeShowFileSetPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int viewRow = fileSetTable.rowAtPoint(e.getPoint());
        if (viewRow >= 0) {
            fileSetTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
        }
        FileSetEntry selected = selectedFileSetEntry();
        if (selected == null) {
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem open = new JMenuItem("Open");
        open.addActionListener(ev -> openSelectedFileSet());
        menu.add(open);
        JMenuItem rename = new JMenuItem("Rename");
        rename.addActionListener(ev -> renameSelectedFileSet());
        menu.add(rename);
        JMenuItem remove = new JMenuItem("Delete");
        remove.addActionListener(ev -> deleteSelectedFileSet());
        menu.add(remove);
        menu.show(fileSetTable, e.getX(), e.getY());
    }

    private void updateFileSetActionsEnabled() {
        boolean selected = selectedFileSetEntry() != null;
        addFileSetBtn.setEnabled(selected && currentEditorFile() != null);
        removeFileSetFileBtn.setEnabled(selected && !selectedFileSetFiles().isEmpty());
        openFileSetBtn.setEnabled(selected);
        renameFileSetBtn.setEnabled(selected);
        deleteFileSetBtn.setEnabled(selected);
        updateSaveFileSetEnabled();
    }

    private void updateSaveFileSetEnabled() {
        boolean enabled = !openEditorFiles.isEmpty();
        saveFileSetBtn.setEnabled(enabled);
        saveFileSetOnTabBtn.setEnabled(enabled);
    }

    private void styleSaveFileSetButton(JButton button) {
        button.setMargin(new Insets(2, 8, 2, 8));
        button.setFocusable(false);
        button.setToolTipText("Save current OpenFiles as a named file set");
        button.addActionListener(e -> saveCurrentFileSet());
    }

    private FileSetEntry selectedFileSetEntry() {
        int viewRow = fileSetTable.getSelectedRow();
        if (viewRow < 0) {
            return null;
        }
        int modelRow = fileSetTable.convertRowIndexToModel(viewRow);
        return fileSetTableModel.entryAt(modelRow);
    }

    private void selectFileSetName(String name) {
        if (name == null) {
            fileSetTable.clearSelection();
            refreshFileSetFiles();
            return;
        }
        for (int i = 0; i < fileSetTableModel.getRowCount(); i++) {
            FileSetEntry entry = fileSetTableModel.entryAt(i);
            if (entry != null && name.equals(entry.name())) {
                int viewRow = fileSetTable.convertRowIndexToView(i);
                if (viewRow >= 0) {
                    fileSetTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
                    fileSetTable.scrollRectToVisible(fileSetTable.getCellRect(viewRow, 0, true));
                }
                refreshFileSetFiles();
                return;
            }
        }
        refreshFileSetFiles();
    }

    private Path selectedFileSetFile() {
        List<Path> files = selectedFileSetFiles();
        return files.size() == 1 ? files.get(0) : null;
    }

    private List<Path> selectedFileSetFiles() {
        TreePath[] paths = fileSetFilesTree.getSelectionPaths();
        if (paths == null || paths.length == 0) {
            return List.of();
        }
        LinkedHashSet<Path> files = new LinkedHashSet<>();
        for (TreePath path : paths) {
            Object last = path.getLastPathComponent();
            if (!(last instanceof DefaultMutableTreeNode node)) {
                continue;
            }
            Object user = node.getUserObject();
            if (user instanceof OpenFileNode fileNode) {
                files.add(fileNode.path());
            } else if (user instanceof OpenProjectNode) {
                for (int i = 0; i < node.getChildCount(); i++) {
                    DefaultMutableTreeNode child = (DefaultMutableTreeNode) node.getChildAt(i);
                    if (child.getUserObject() instanceof OpenFileNode fileNode) {
                        files.add(fileNode.path());
                    }
                }
            }
        }
        return List.copyOf(files);
    }

    private void openSelectedFileSetFile() {
        Path file = selectedFileSetFile();
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        onPreviewFile.accept(file);
        onOpenFile.accept(file);
    }

    private void maybeShowFileSetFilesPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        TreePath path = fileSetFilesTree.getPathForLocation(e.getX(), e.getY());
        if (path != null && !fileSetFilesTree.isPathSelected(path)) {
            fileSetFilesTree.setSelectionPath(path);
        }
        List<Path> selectedFiles = selectedFileSetFiles();
        if (selectedFiles.isEmpty()) {
            return;
        }
        Path selected = selectedFiles.size() == 1 ? selectedFiles.getFirst() : null;
        JPopupMenu menu = new JPopupMenu();
        if (selected != null) {
            JMenuItem open = new JMenuItem("Open");
            open.setEnabled(Files.isRegularFile(selected));
            open.addActionListener(ev -> openSelectedFileSetFile());
            menu.add(open);
        }
        JMenuItem remove = new JMenuItem("Remove from File Set");
        remove.addActionListener(ev -> removeSelectedFileSetFiles());
        menu.add(remove);
        if (selected != null) {
            menu.addSeparator();
            JMenuItem copyName = new JMenuItem("Copy File Name");
            copyName.addActionListener(ev -> ClipboardPaths.copyFileName(selected));
            menu.add(copyName);
            JMenuItem copyPath = new JMenuItem("Copy Path");
            copyPath.addActionListener(ev -> ClipboardPaths.copyAbsolutePath(selected));
            menu.add(copyPath);
        }
        menu.show(fileSetFilesTree, e.getX(), e.getY());
    }

    private void showContextMenu(int x, int y, Path selected) {
        JPopupMenu menu = new JPopupMenu();
        boolean isFile = Files.isRegularFile(selected);
        boolean isDir = Files.isDirectory(selected);
        TreePath selection = tree.getSelectionPath();

        JMenuItem external = new JMenuItem(isFile ? "Open in External Editor" : "Reveal in Explorer");
        external.addActionListener(e -> openExternally(selected));
        menu.add(external);

        if (isFile) {
            JMenuItem history = new JMenuItem("File History…");
            history.addActionListener(e -> onShowFileHistory.accept(selected));
            menu.add(history);
        }

        if (isDir) {
            JMenuItem searchHere = new JMenuItem("Search this folder");
            searchHere.addActionListener(e -> onSearchDirectory.accept(selected));
            menu.add(searchHere);
        }

        if (isDir && selection != null) {
            menu.addSeparator();
            JMenuItem expandAll = new JMenuItem("Expand All");
            expandAll.addActionListener(e -> expandAllUnder(selection));
            menu.add(expandAll);
            JMenuItem collapseChildren = new JMenuItem("Collapse Child Folders");
            collapseChildren.addActionListener(e -> collapseImmediateChildFolders(selection));
            menu.add(collapseChildren);
        }

        menu.addSeparator();
        JMenuItem copyName = new JMenuItem("Copy File Name");
        copyName.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK));
        copyName.addActionListener(e -> ClipboardPaths.copyFileName(selected));
        menu.add(copyName);
        JMenuItem copyPath = new JMenuItem("Copy Path");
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
                    "Could not open with external app:\n" + ex.getMessage(),
                    "Open in External Editor", JOptionPane.ERROR_MESSAGE);
        }
    }

    public void setOnOpenFile(Consumer<Path> onOpenFile) {
        this.onOpenFile = onOpenFile != null ? onOpenFile : p -> {
        };
    }

    public void setOnCloseFile(Consumer<Path> onCloseFile) {
        this.onCloseFile = onCloseFile != null ? onCloseFile : p -> {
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

    public void setOnOpenFileSet(Consumer<List<Path>> onOpenFileSet) {
        this.onOpenFileSet = onOpenFileSet != null ? onOpenFileSet : files -> {
        };
    }

    public void setOnFileSetsChanged(Runnable onFileSetsChanged) {
        this.onFileSetsChanged = onFileSetsChanged != null ? onFileSetsChanged : () -> {
        };
    }

    public void setRoot(Path root) {
        this.root = root == null ? null : root.toAbsolutePath().normalize();
        if (this.root != null) {
            ProjectCatalog.ensureRegistered(this.root);
        }
        refreshProjects(this.root);
        refresh();
    }

    /**
     * Rebuilds project-grouped trees after catalog changes.
     */
    public void refreshProjects(Path current) {
        rebuildOpenEditorsTree();
        refreshFileSetFiles();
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
     * Select and scroll to {@code file} in the Files tree.
     * Syncs only while the Files tab is already visible (does not switch tabs).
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
        if (tabs.getSelectedIndex() != TAB_FILES) {
            return;
        }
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
        DefaultMutableTreeNode empty = new DefaultMutableTreeNode("Please open a folder…");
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

    private record OpenProjectNode(Path path, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private record OpenFileNode(Path path, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private record FileSetEntry(String name, int fileCount, int existingCount) {
        @Override
        public String toString() {
            return name;
        }
    }

    private final class FileSetTableModel extends AbstractTableModel {
        private final List<FileSetEntry> entries = new ArrayList<>();
        private final String[] columns = {"Name", "Files"};

        void setEntries(List<FileSetEntry> next) {
            entries.clear();
            entries.addAll(next);
            fireTableDataChanged();
        }

        FileSetEntry entryAt(int row) {
            if (row < 0 || row >= entries.size()) {
                return null;
            }
            return entries.get(row);
        }

        @Override
        public int getRowCount() {
            return entries.size();
        }

        @Override
        public int getColumnCount() {
            return columns.length;
        }

        @Override
        public String getColumnName(int column) {
            return columns[column];
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return false;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            FileSetEntry entry = entryAt(rowIndex);
            if (entry == null) {
                return "";
            }
            if (columnIndex == 0) {
                return entry.name();
            }
            if (entry.existingCount() == entry.fileCount()) {
                return Integer.toString(entry.fileCount());
            }
            return entry.existingCount() + "/" + entry.fileCount();
        }
    }

}
