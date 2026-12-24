package com.jcode.ui.search;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.model.ReplaceResult;
import com.jcode.model.SearchFileGroup;
import com.jcode.model.SearchMatch;
import com.jcode.service.FilePathFilter;
import com.jcode.service.FileSetStore;
import com.jcode.service.RipgrepLocator;
import com.jcode.service.SearchHistory;
import com.jcode.service.SearchReportBuilder;
import com.jcode.service.SearchService;
import com.jcode.service.WorkspaceSearch;
import com.jcode.ui.ClipboardPaths;
import com.jcode.ui.PathEllipsis;
import com.jcode.ui.ThemeManager;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JTable;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.ItemEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Workspace-wide search sidebar (VSCode Search view).
 * Results can be shown as a text tree or a flat table.
 */
public final class SearchSidebar extends JPanel {

    private static final int PATH_MAX = 36;
    /** Table cells paint the whole string to clip it; minified lines can be 1MB+. */
    static final int TABLE_CELL_DISPLAY_MAX = 512;
    private static final String FILE_SET_NONE = "(All files)";

    private final DefaultComboBoxModel<String> historyModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> includeFileHistoryModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> includeDirHistoryModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> includeExtHistoryModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> excludeFileHistoryModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> excludeDirHistoryModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> excludeExtHistoryModel = new DefaultComboBoxModel<>();
    private final DefaultComboBoxModel<String> fileSetModel = new DefaultComboBoxModel<>();
    private final JComboBox<String> queryField = new JComboBox<>(historyModel);
    private final JTextField replaceField = new JTextField();
    private final JComboBox<String> includeFileField = new JComboBox<>(includeFileHistoryModel);
    private final JComboBox<String> includeDirField = new JComboBox<>(includeDirHistoryModel);
    private final JComboBox<String> includeExtField = new JComboBox<>(includeExtHistoryModel);
    private final JComboBox<String> excludeFileField = new JComboBox<>(excludeFileHistoryModel);
    private final JComboBox<String> excludeDirField = new JComboBox<>(excludeDirHistoryModel);
    private final JComboBox<String> excludeExtField = new JComboBox<>(excludeExtHistoryModel);
    private final JComboBox<String> fileSetField = new JComboBox<>(fileSetModel);
    private final JCheckBox matchCase = new JCheckBox("Match Case");
    private final JCheckBox wholeWord = new JCheckBox("Whole Word");
    private final JCheckBox regex = new JCheckBox("Regex");
    private final JCheckBox currentFileOnly = new JCheckBox("Current file");
    private final JCheckBox openFilesOnly = new JCheckBox("Open files only");
    private final JSpinner contextSpinner = new JSpinner(new SpinnerNumberModel(1, 0, 20, 1));
    private final JLabel summary = new JLabel(" ");
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("results");
    private final DefaultTreeModel treeModel = new DefaultTreeModel(rootNode);
    private final JTree resultsTree = new JTree(treeModel);
    private final ResultTableModel resultRows = new ResultTableModel();
    private final JTable resultsTable = new JTable(resultRows);
    private final JTextField resultFileFilterField = new JTextField();
    private final CardLayout resultCards = new CardLayout();
    private final JPanel resultBody = new JPanel(resultCards);
    private final JToggleButton treeModeBtn = new JToggleButton("Tree", true);
    private final JToggleButton tableModeBtn = new JToggleButton("Table", false);
    private final JButton copyTsvBtn = new JButton("Copy TSV");
    private final JButton searchBtn = new JButton("Search");
    private final JButton cancelBtn = new JButton("Cancel");
    private final JButton collapseAllBtn = new JButton("Collapse All");
    private final JButton expandAllBtn = new JButton("Expand All");
    private final JPanel foldBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    private final JButton tableViewBtn = new JButton("Table");
    private final JButton editorViewBtn = new JButton("Editor");
    private final JButton replaceAllBtn = new JButton("Replace All");
    private final JButton saveFileSetBtn = new JButton("Save File Set");
    private Supplier<ActiveFile> activeFile = () -> null;
    private Supplier<List<ActiveFile>> openFiles = List::of;
    private BiConsumer<Path, SearchMatch> onOpenMatch = (p, m) -> {
    };
    private Consumer<SearchEditorRequest> onOpenInEditor = r -> {
    };
    private Consumer<SearchTableRequest> onOpenTable = r -> {
    };
    private Consumer<ReplaceResult> onReplaced = r -> {
    };
    private Runnable onFileSetsChanged = () -> {
    };
    private boolean syncingFileScope;
    /** Project applied from the Project tab (shared with Explorer / Quick Open). */
    private Path searchRoot;

    /** Currently focused editor file (disk path + buffer text, including unsaved edits). */
    public record ActiveFile(Path path, String text) {
    }

    private List<SearchFileGroup> lastGroups = List.of();
    private List<SearchMatch> flatMatches = List.of();
    /** Every hit from the last search, including files hidden by the result file-name filter. */
    private final List<SearchMatch> storedMatches = new ArrayList<>();
    private String lastQuery = "";
    private String lastSummarySuffix = "";
    /** Stable id so this search's editor/table tabs are not shared with other searches. */
    private String sessionKey = "1";
    private Consumer<String> onSearched = query -> {
    };
    /** Incremented on each search; stale SwingWorkers ignore their done(). */
    private int searchGeneration;
    private boolean searching;
    private WorkspaceSearch.Handle activeSearch;
    private final Map<Path, DefaultMutableTreeNode> fileNodes = new LinkedHashMap<>();
    /** Shown while a workspace search is running, e.g. {@code ripgrep}. */
    private String runningNote = "";

    public SearchSidebar(Supplier<Path> workspaceRoot) {
        super(new BorderLayout(0, 8));
        Path initial = workspaceRoot == null ? null : workspaceRoot.get();
        this.searchRoot = initial == null ? null : initial.toAbsolutePath().normalize();
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        matchCase.setToolTipText("Match Case");
        wholeWord.setToolTipText("Match Whole Word");
        regex.setToolTipText("Use Regular Expression");
        currentFileOnly.setToolTipText("Search only the selected editor tab (includes unsaved changes). Include / Exclude still apply");
        openFilesOnly.setToolTipText("Search all open editor tabs (includes unsaved changes). Include / Exclude still apply");
        contextSpinner.setToolTipText("Context lines (±N) when opening results on the right. Applies to text and table views");
        ((JSpinner.DefaultEditor) contextSpinner.getEditor()).getTextField().setColumns(2);

        queryField.setEditable(true);
        queryField.setToolTipText(
                "Search (comma-separated terms = OR when Regex is off; pick from history / right-click to clear)");
        setComboPlaceholder(queryField, "Search…");
        configureFilter(
                includeFileField,
                "Files to include (comma-separated globs; empty = all). e.g. *.java, **/Foo.java",
                "Include",
                SearchHistory.Kind.INCLUDE_FILE,
                "Clear File Include history");
        configureFilter(
                excludeFileField,
                "Files to exclude (comma-separated globs). e.g. *.min.js, **/generated/**",
                "Exclude",
                SearchHistory.Kind.EXCLUDE_FILE,
                "Clear File Exclude history");
        configureFilter(
                includeDirField,
                "Folders to include (comma-separated; search under these; empty = all). e.g. src, src/main",
                "Include",
                SearchHistory.Kind.INCLUDE_DIR,
                "Clear Dir Include history");
        configureFilter(
                excludeDirField,
                "Folders to exclude (comma-separated; skip their contents). e.g. target, test",
                "Exclude",
                SearchHistory.Kind.EXCLUDE_DIR,
                "Clear Dir Exclude history");
        configureFilter(
                includeExtField,
                "Extensions to include (comma-separated; empty = default text types). e.g. java, xml, *.xhtml",
                "Include",
                SearchHistory.Kind.INCLUDE_EXT,
                "Clear Ext Include history");
        configureFilter(
                excludeExtField,
                "Extensions to exclude (comma-separated). e.g. js, json",
                "Exclude",
                SearchHistory.Kind.EXCLUDE_EXT,
                "Clear Ext Exclude history");
        reloadHistoryModel();
        reloadFilterHistoryModels();
        installHistoryPopup(queryField, SearchHistory.Kind.QUERY, "Clear search history");

        JPanel opts = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        opts.add(matchCase);
        opts.add(wholeWord);
        opts.add(regex);

        replaceField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Replace");
        replaceField.setToolTipText("Replacement string");

        searchBtn.setToolTipText("Search (Enter)");
        searchBtn.addActionListener(e -> runSearch());
        searchOnEnter(queryField);
        searchOnEnter(replaceField);
        searchOnEnter(includeFileField);
        searchOnEnter(excludeFileField);
        searchOnEnter(includeDirField);
        searchOnEnter(excludeDirField);
        searchOnEnter(includeExtField);
        searchOnEnter(excludeExtField);
        searchOnEnter(((JSpinner.DefaultEditor) contextSpinner.getEditor()).getTextField());
        cancelBtn.setVisible(false);
        cancelBtn.setToolTipText("Cancel search (Esc)");
        cancelBtn.addActionListener(e -> cancelSearch());
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancelSearch");
        getActionMap().put("cancelSearch", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                cancelSearch();
            }
        });

        replaceAllBtn.setEnabled(false);
        replaceAllBtn.setToolTipText("Replace in all result files (confirmation required)");
        replaceAllBtn.addActionListener(e -> runReplaceAll());
        equalizeSearchButtonWidth();

        collapseAllBtn.setToolTipText("Collapse all results");
        expandAllBtn.setToolTipText("Expand all results");
        collapseAllBtn.addActionListener(e -> collapseAll());
        expandAllBtn.addActionListener(e -> expandAll());

        JPanel queryRow = new JPanel(new BorderLayout(4, 0));
        queryRow.add(queryField, BorderLayout.CENTER);
        queryRow.add(searchBtn, BorderLayout.EAST);

        JPanel replaceRow = new JPanel(new BorderLayout(4, 0));
        replaceRow.add(replaceField, BorderLayout.CENTER);
        replaceRow.add(replaceAllBtn, BorderLayout.EAST);

        JLabel fileTypeLabel = new JLabel("File");
        JLabel dirTypeLabel = new JLabel("Dir");
        JLabel extTypeLabel = new JLabel("Ext");
        equalizeLabelWidth(fileTypeLabel, dirTypeLabel, extTypeLabel);

        JPanel fileFilterRow = dualFilterRow(fileTypeLabel, includeFileField, excludeFileField);
        JPanel dirFilterRow = dualFilterRow(dirTypeLabel, includeDirField, excludeDirField);
        JPanel extFilterRow = dualFilterRow(extTypeLabel, includeExtField, excludeExtField);

        tableViewBtn.setEnabled(false);
        editorViewBtn.setEnabled(false);
        tableViewBtn.setToolTipText("Open results as a table on the right (±N context lines; ● marks hit lines)");
        editorViewBtn.setToolTipText("Open results as text on the right (±N context lines)");
        tableViewBtn.addActionListener(e -> openResults(true));
        editorViewBtn.addActionListener(e -> openResults(false));

        ButtonGroup resultModes = new ButtonGroup();
        resultModes.add(treeModeBtn);
        resultModes.add(tableModeBtn);
        treeModeBtn.setToolTipText("Show results as a tree");
        tableModeBtn.setToolTipText("Show results as a table");
        treeModeBtn.addActionListener(e -> showResultMode(false));
        tableModeBtn.addActionListener(e -> showResultMode(true));

        JPanel editorActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        editorActions.add(new JLabel("±"));
        editorActions.add(contextSpinner);
        editorActions.add(new JLabel("lines"));
        editorActions.add(tableViewBtn);
        editorActions.add(editorViewBtn);

        foldBtns.add(expandAllBtn);
        foldBtns.add(collapseAllBtn);
        copyTsvBtn.setToolTipText("Copy table as tab-separated values");
        copyTsvBtn.setVisible(false);
        copyTsvBtn.addActionListener(e -> copyResultsTsv(null));

        JPanel resultViewModes = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        resultViewModes.add(treeModeBtn);
        resultViewModes.add(tableModeBtn);

        fileSetField.setEditable(false);
        fileSetField.setToolTipText("Limit search to a saved File Set");
        fileSetField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "File Set");
        reloadFileSets();
        wireExclusiveFileScope();

        JLabel fileSetLabel = new JLabel("File Set");
        JPanel fileSetChooser = new JPanel(new BorderLayout(6, 0));
        fileSetChooser.add(fileSetLabel, BorderLayout.WEST);
        fileSetChooser.add(fileSetField, BorderLayout.CENTER);

        JPanel scopeChecks = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        scopeChecks.setOpaque(false);
        scopeChecks.add(currentFileOnly);
        scopeChecks.add(openFilesOnly);

        JPanel scopeBlock = new JPanel(new BorderLayout(4, 0));
        scopeBlock.add(fileSetChooser, BorderLayout.CENTER);
        scopeBlock.add(scopeChecks, BorderLayout.EAST);

        saveFileSetBtn.setMargin(new Insets(2, 8, 2, 8));
        saveFileSetBtn.setFocusable(false);
        saveFileSetBtn.setEnabled(false);
        saveFileSetBtn.setToolTipText("Save search hit files as a named File Set");
        saveFileSetBtn.addActionListener(e -> saveHitFilesAsFileSet());

        JPanel resultTools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        resultTools.add(copyTsvBtn);
        resultTools.add(foldBtns);

        JPanel saveFileSetRow = new JPanel(new BorderLayout(4, 0));
        saveFileSetRow.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        saveFileSetRow.add(saveFileSetBtn, BorderLayout.WEST);
        saveFileSetRow.add(resultTools, BorderLayout.EAST);

        JPanel filterBlock = new JPanel();
        filterBlock.setLayout(new BoxLayout(filterBlock, BoxLayout.Y_AXIS));
        fileFilterRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        dirFilterRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        extFilterRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        scopeBlock.setAlignmentX(Component.LEFT_ALIGNMENT);
        editorActions.setAlignmentX(Component.LEFT_ALIGNMENT);
        filterBlock.add(fileFilterRow);
        filterBlock.add(Box.createVerticalStrut(4));
        filterBlock.add(dirFilterRow);
        filterBlock.add(Box.createVerticalStrut(4));
        filterBlock.add(extFilterRow);
        filterBlock.add(Box.createVerticalStrut(4));
        filterBlock.add(scopeBlock);
        filterBlock.add(Box.createVerticalStrut(4));
        filterBlock.add(editorActions);

        JPanel mid = new JPanel(new BorderLayout(4, 4));
        mid.add(replaceRow, BorderLayout.NORTH);
        mid.add(filterBlock, BorderLayout.CENTER);

        JPanel fields = new JPanel(new BorderLayout(4, 4));
        fields.add(queryRow, BorderLayout.NORTH);
        fields.add(mid, BorderLayout.CENTER);

        JPanel north = new JPanel(new BorderLayout(4, 4));
        north.add(opts, BorderLayout.NORTH);
        north.add(fields, BorderLayout.CENTER);

        setupResultsTree();
        setupResultsTable();

        JPanel summaryStatus = new JPanel(new BorderLayout(8, 0));
        summaryStatus.add(summary, BorderLayout.CENTER);
        summaryStatus.add(cancelBtn, BorderLayout.EAST);

        JPanel summaryRow = new JPanel(new BorderLayout(4, 0));
        summaryRow.add(summaryStatus, BorderLayout.CENTER);

        resultFileFilterField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Filter file name…");
        resultFileFilterField.setToolTipText("Show only result files whose name contains this text. Comma-separated terms match any");
        resultFileFilterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyResultFileFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyResultFileFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyResultFileFilter();
            }
        });

        JPanel resultFilterRow = new JPanel(new BorderLayout(4, 0));
        resultFilterRow.add(resultFileFilterField, BorderLayout.CENTER);
        resultFilterRow.add(resultViewModes, BorderLayout.EAST);

        JPanel resultHeader = new JPanel(new BorderLayout(0, 4));
        resultHeader.add(summaryRow, BorderLayout.NORTH);
        resultHeader.add(resultFilterRow, BorderLayout.SOUTH);

        resultBody.add(new JScrollPane(resultsTree), "tree");
        resultBody.add(new JScrollPane(resultsTable), "table");

        JPanel resultsArea = new JPanel(new BorderLayout(0, 4));
        resultsArea.add(resultHeader, BorderLayout.NORTH);
        resultsArea.add(resultBody, BorderLayout.CENTER);
        resultsArea.add(saveFileSetRow, BorderLayout.SOUTH);

        add(north, BorderLayout.NORTH);
        add(resultsArea, BorderLayout.CENTER);
    }

    private void setupResultsTree() {
        resultsTree.setRootVisible(false);
        resultsTree.setShowsRootHandles(true);
        resultsTree.setRowHeight(0);
        resultsTree.setCellRenderer(new ResultTreeRenderer());
        resultsTree.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                resultsTree.repaint();
            }
        });
        resultsTree.addTreeSelectionListener(e -> {
            if (searching) {
                return;
            }
            Object last = resultsTree.getLastSelectedPathComponent();
            if (!(last instanceof DefaultMutableTreeNode node)) {
                return;
            }
            Object user = node.getUserObject();
            if (user instanceof SearchMatch match) {
                onOpenMatch.accept(match.file(), match);
            } else if (user instanceof SearchFileGroup group && !group.matches().isEmpty()) {
                SearchMatch first = group.matches().getFirst();
                onOpenMatch.accept(first.file(), first);
            }
        });
        ClipboardPaths.install(resultsTree, this::selectedResultPath);
    }

    private void setupResultsTable() {
        resultsTable.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        resultsTable.setRowSelectionAllowed(true);
        resultsTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        resultsTable.setFillsViewportHeight(true);
        resultsTable.setShowGrid(false);
        resultsTable.setRowHeight(22);
        resultsTable.getTableHeader().setReorderingAllowed(false);
        resultsTable.getColumnModel().getColumn(0).setPreferredWidth(48);
        resultsTable.getColumnModel().getColumn(0).setMaxWidth(64);
        resultsTable.getColumnModel().getColumn(1).setPreferredWidth(120);
        resultsTable.getColumnModel().getColumn(2).setPreferredWidth(56);
        resultsTable.getColumnModel().getColumn(2).setMaxWidth(72);
        resultsTable.getColumnModel().getColumn(3).setPreferredWidth(140);
        resultsTable.setToolTipText("Click to open file. Ctrl+C copies selected rows as TSV");
        resultsTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || searching) {
                return;
            }
            int row = resultsTable.getSelectedRow();
            if (row < 0) {
                return;
            }
            SearchMatch match = resultRows.matchAt(resultsTable.convertRowIndexToModel(row));
            if (match != null) {
                onOpenMatch.accept(match.file(), match);
            }
        });
        resultsTable.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK), "selectAll");
        resultsTable.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copyResultsTsv");
        resultsTable.getActionMap().put("copyResultsTsv", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                int[] selected = resultsTable.getSelectedRows();
                copyResultsTsv(selected.length == 0 ? null : selected);
            }
        });
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copy = new JMenuItem("Copy as TSV");
        copy.addActionListener(e -> copyResultsTsv(null));
        menu.add(copy);
        resultsTable.setComponentPopupMenu(menu);
    }

    private void showResultMode(boolean table) {
        resultCards.show(resultBody, table ? "table" : "tree");
        copyTsvBtn.setVisible(table);
        foldBtns.setVisible(!table);
        resultBody.revalidate();
        if (saveFileSetBtn.getParent() != null) {
            saveFileSetBtn.getParent().revalidate();
        }
    }

    /** {@code viewRows} null copies every row. Rows are view indexes. */
    private void copyResultsTsv(int[] viewRows) {
        StringBuilder out = new StringBuilder();
        int cols = resultRows.getColumnCount();
        for (int col = 0; col < cols; col++) {
            if (col > 0) {
                out.append('\t');
            }
            out.append(tsvCell(resultRows.getColumnName(col)));
        }
        int count = viewRows == null ? resultRows.getRowCount() : viewRows.length;
        for (int i = 0; i < count; i++) {
            int row = viewRows == null ? i : resultsTable.convertRowIndexToModel(viewRows[i]);
            out.append("\r\n");
            for (int col = 0; col < cols; col++) {
                if (col > 0) {
                    out.append('\t');
                }
                out.append(tsvCell(resultRows.copyValueAt(row, col)));
            }
        }
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(out.toString()), null);
        summary.setText("Copied TSV (" + count + " rows)");
    }

    private static String tsvCell(Object value) {
        String text = value == null ? "" : value.toString();
        text = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        return text;
    }

    public void setOnOpenMatch(BiConsumer<Path, SearchMatch> onOpenMatch) {
        this.onOpenMatch = onOpenMatch;
    }

    public void setActiveFileSupplier(Supplier<ActiveFile> activeFile) {
        this.activeFile = activeFile != null ? activeFile : () -> null;
    }

    public void setOpenFilesSupplier(Supplier<List<ActiveFile>> openFiles) {
        this.openFiles = openFiles != null ? openFiles : List::of;
    }

    private void wireExclusiveFileScope() {
        currentFileOnly.addItemListener(e -> {
            if (syncingFileScope || e.getStateChange() != ItemEvent.SELECTED) {
                return;
            }
            syncingFileScope = true;
            try {
                openFilesOnly.setSelected(false);
                selectFileSetNone();
            } finally {
                syncingFileScope = false;
            }
        });
        openFilesOnly.addItemListener(e -> {
            if (syncingFileScope || e.getStateChange() != ItemEvent.SELECTED) {
                return;
            }
            syncingFileScope = true;
            try {
                currentFileOnly.setSelected(false);
                selectFileSetNone();
            } finally {
                syncingFileScope = false;
            }
        });
        fileSetField.addItemListener(e -> {
            if (syncingFileScope || e.getStateChange() != ItemEvent.SELECTED) {
                return;
            }
            if (FILE_SET_NONE.equals(selectedFileSetName())) {
                return;
            }
            syncingFileScope = true;
            try {
                currentFileOnly.setSelected(false);
                openFilesOnly.setSelected(false);
            } finally {
                syncingFileScope = false;
            }
        });
    }

    public void reloadFileSets() {
        String previous = selectedFileSetName();
        fileSetModel.removeAllElements();
        fileSetModel.addElement(FILE_SET_NONE);
        for (FileSetStore.FileSet set : FileSetStore.all()) {
            fileSetModel.addElement(set.name());
        }
        if (previous != null && !FILE_SET_NONE.equals(previous)) {
            for (int i = 0; i < fileSetModel.getSize(); i++) {
                if (previous.equals(fileSetModel.getElementAt(i))) {
                    fileSetField.setSelectedIndex(i);
                    return;
                }
            }
        }
        fileSetField.setSelectedIndex(0);
    }

    public void setOnFileSetsChanged(Runnable onFileSetsChanged) {
        this.onFileSetsChanged = onFileSetsChanged != null ? onFileSetsChanged : () -> {
        };
    }

    private String selectedFileSetName() {
        Object selected = fileSetField.getSelectedItem();
        if (selected == null) {
            return FILE_SET_NONE;
        }
        String name = selected.toString().trim();
        return name.isEmpty() ? FILE_SET_NONE : name;
    }

    private void selectFileSetNone() {
        if (fileSetModel.getSize() > 0) {
            fileSetField.setSelectedIndex(0);
        }
    }

    private List<Path> resolveSelectedFileSetFiles() {
        String name = selectedFileSetName();
        if (FILE_SET_NONE.equals(name)) {
            return null;
        }
        FileSetStore.FileSet set = FileSetStore.get(name);
        if (set == null) {
            return List.of();
        }
        List<Path> existing = new ArrayList<>();
        for (Path file : set.files()) {
            if (file != null && Files.isRegularFile(file)) {
                existing.add(file.toAbsolutePath().normalize());
            }
        }
        return existing;
    }

    public String lastQuery() {
        return lastQuery;
    }

    public boolean isMatchCase() {
        return matchCase.isSelected();
    }

    public boolean isWholeWord() {
        return wholeWord.isSelected();
    }

    public boolean isRegex() {
        return regex.isSelected();
    }

    public void setOnOpenInEditor(Consumer<SearchEditorRequest> onOpenInEditor) {
        this.onOpenInEditor = onOpenInEditor;
    }

    public void setOnOpenTable(Consumer<SearchTableRequest> onOpenTable) {
        this.onOpenTable = onOpenTable != null ? onOpenTable : r -> {
        };
    }

    public void setOnReplaced(Consumer<ReplaceResult> onReplaced) {
        this.onReplaced = onReplaced;
    }

    public void setSessionKey(String sessionKey) {
        if (sessionKey != null && !sessionKey.isBlank()) {
            this.sessionKey = sessionKey;
        }
    }

    public String sessionKey() {
        return sessionKey;
    }

    /** Fired with the query when a search starts, or with {@code ""} when the query is cleared. */
    public void setOnSearched(Consumer<String> onSearched) {
        this.onSearched = onSearched != null ? onSearched : query -> {
        };
    }

    /** Sets Include(dir) without starting a search. */
    public void searchInDirectory(String relativeDir) {
        String value = relativeDir == null ? "" : relativeDir.replace('\\', '/');
        includeDirField.getEditor().setItem(value);
        focusSearch();
    }

    public void focusSearch() {
        queryField.requestFocusInWindow();
        Component editor = queryField.getEditor().getEditorComponent();
        if (editor instanceof JTextComponent text) {
            text.selectAll();
        }
    }

    private String currentQuery() {
        return comboText(queryField);
    }

    private static String comboText(JComboBox<String> combo) {
        Object item = combo.getEditor().getItem();
        if (item == null) {
            item = combo.getSelectedItem();
        }
        return item == null ? "" : item.toString();
    }

    private void reloadHistoryModel() {
        reloadComboHistory(queryField, historyModel, SearchHistory.Kind.QUERY);
    }

    /** Sets this search tab's project from the Project-tab selection. */
    public void setSearchRoot(Path folder) {
        searchRoot = folder == null ? null : folder.toAbsolutePath().normalize();
    }

    /** Uses {@code folder} only when this tab has no project yet (startup / first open). */
    public void seedSearchRootIfEmpty(Path folder) {
        if (searchRoot != null || folder == null) {
            return;
        }
        setSearchRoot(folder);
    }

    public Path searchRoot() {
        return searchRoot;
    }

    private Path resolveSearchRoot() {
        return searchRoot;
    }

    private void configureFilter(
            JComboBox<String> field,
            String tip,
            String placeholder,
            SearchHistory.Kind kind,
            String clearLabel
    ) {
        field.setEditable(true);
        field.setToolTipText(tip);
        setComboPlaceholder(field, placeholder);
        installHistoryPopup(field, kind, clearLabel);
    }

    private void reloadFilterHistoryModels() {
        reloadComboHistory(includeFileField, includeFileHistoryModel, SearchHistory.Kind.INCLUDE_FILE);
        reloadComboHistory(includeDirField, includeDirHistoryModel, SearchHistory.Kind.INCLUDE_DIR);
        reloadComboHistory(includeExtField, includeExtHistoryModel, SearchHistory.Kind.INCLUDE_EXT);
        reloadComboHistory(excludeFileField, excludeFileHistoryModel, SearchHistory.Kind.EXCLUDE_FILE);
        reloadComboHistory(excludeDirField, excludeDirHistoryModel, SearchHistory.Kind.EXCLUDE_DIR);
        reloadComboHistory(excludeExtField, excludeExtHistoryModel, SearchHistory.Kind.EXCLUDE_EXT);
    }

    private static void reloadComboHistory(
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

    private void installHistoryPopup(JComboBox<String> combo, SearchHistory.Kind kind, String clearLabel) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem clear = new JMenuItem(clearLabel);
        clear.addActionListener(e -> {
            SearchHistory.clear(kind);
            setComboEditorText(combo, "");
            if (kind == SearchHistory.Kind.QUERY) {
                reloadHistoryModel();
            } else {
                reloadFilterHistoryModels();
            }
            summary.setText(clearLabel.replace("Clear ", "Cleared "));
        });
        menu.add(clear);
        combo.setComponentPopupMenu(menu);
        Component editor = combo.getEditor().getEditorComponent();
        if (editor instanceof JTextComponent text) {
            text.setComponentPopupMenu(menu);
        }
    }

    private void searchOnEnter(JComboBox<String> combo) {
        searchOnEnter(combo.getEditor().getEditorComponent());
    }

    /** Enter in the search form runs the search. Combo popups still use Enter to pick a history item. */
    private void searchOnEnter(Component component) {
        component.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() != KeyEvent.VK_ESCAPE || e.getModifiersEx() != 0 || !searching) {
                    return;
                }
                if (component.getParent() instanceof JComboBox<?> combo && combo.isPopupVisible()) {
                    return;
                }
                e.consume();
                cancelSearch();
            }

            @Override
            public void keyReleased(KeyEvent e) {
                if (e.getKeyCode() != KeyEvent.VK_ENTER || e.getModifiersEx() != 0) {
                    return;
                }
                if (component.getParent() instanceof JComboBox<?> combo && combo.isPopupVisible()) {
                    return;
                }
                runSearch();
            }
        });
    }

    private void runSearch() {
        String query = currentQuery().trim();
        if (query.isEmpty()) {
            stopActiveSearch();
            clearResults();
            summary.setText(" ");
            onSearched.accept("");
            return;
        }

        reloadFileSets();
        boolean onlyCurrent = currentFileOnly.isSelected();
        boolean onlyOpen = openFilesOnly.isSelected();
        List<Path> fileSetFiles = (!onlyCurrent && !onlyOpen) ? resolveSelectedFileSetFiles() : null;
        ActiveFile current = onlyCurrent ? activeFile.get() : null;
        List<ActiveFile> opened = onlyOpen ? List.copyOf(openFiles.get()) : List.of();
        Path root = resolveSearchRoot();
        if (onlyCurrent) {
            if (current == null || current.path() == null) {
                stopActiveSearch();
                clearResults();
                summary.setText("No current file");
                setResultActionsEnabled(false);
                replaceAllBtn.setEnabled(false);
                return;
            }
        } else if (onlyOpen) {
            if (opened.isEmpty()) {
                stopActiveSearch();
                clearResults();
                summary.setText("No open files");
                setResultActionsEnabled(false);
                replaceAllBtn.setEnabled(false);
                return;
            }
        } else if (fileSetFiles != null) {
            if (fileSetFiles.isEmpty()) {
                stopActiveSearch();
                clearResults();
                summary.setText("No files in File Set");
                setResultActionsEnabled(false);
                replaceAllBtn.setEnabled(false);
                return;
            }
        } else if (root == null) {
            stopActiveSearch();
            summary.setText("Open a folder");
            return;
        }

        String includeFiles = comboText(includeFileField).trim();
        String includeDirs = comboText(includeDirField).trim();
        String includeExts = comboText(includeExtField).trim();
        String excludeFiles = comboText(excludeFileField).trim();
        String excludeDirs = comboText(excludeDirField).trim();
        String excludeExts = comboText(excludeExtField).trim();

        SearchHistory.remember(query);
        SearchHistory.remember(SearchHistory.Kind.INCLUDE_FILE, includeFiles);
        SearchHistory.remember(SearchHistory.Kind.INCLUDE_DIR, includeDirs);
        SearchHistory.remember(SearchHistory.Kind.INCLUDE_EXT, includeExts);
        SearchHistory.remember(SearchHistory.Kind.EXCLUDE_FILE, excludeFiles);
        SearchHistory.remember(SearchHistory.Kind.EXCLUDE_DIR, excludeDirs);
        SearchHistory.remember(SearchHistory.Kind.EXCLUDE_EXT, excludeExts);
        reloadHistoryModel();
        reloadFilterHistoryModels();
        queryField.getEditor().setItem(query);
        includeFileField.getEditor().setItem(includeFiles);
        includeDirField.getEditor().setItem(includeDirs);
        includeExtField.getEditor().setItem(includeExts);
        excludeFileField.getEditor().setItem(excludeFiles);
        excludeDirField.getEditor().setItem(excludeDirs);
        excludeExtField.getEditor().setItem(excludeExts);

        if (activeSearch != null) {
            activeSearch.cancel();
        }
        final int generation = ++searchGeneration;
        final WorkspaceSearch.Handle handle = new WorkspaceSearch.Handle();
        activeSearch = handle;
        setSearching(true);
        boolean bufferSearch = onlyCurrent || onlyOpen;
        final Path rg = bufferSearch ? null : RipgrepLocator.resolve();
        runningNote = bufferSearch
                ? ""
                : (fileSetFiles != null ? (rg == null ? "Java · File Set" : "ripgrep · File Set")
                : (rg == null ? "Java · no ripgrep" : "ripgrep"));
        summary.setText(runningNote.isEmpty() ? "Searching…" : "Searching… (" + runningNote + ")");
        onSearched.accept(query);
        clearResultsKeepingHistory();
        lastQuery = query;
        boolean mc = matchCase.isSelected();
        boolean ww = wholeWord.isSelected();
        boolean rx = regex.isSelected();
        final ActiveFile currentTarget = current;
        final List<ActiveFile> openTargets = opened;
        final List<Path> scopedFiles = fileSetFiles;
        final Path searchRoot = root;
        final WorkspaceSearch.Request request = bufferSearch ? null : new WorkspaceSearch.Request(
                searchRoot, query, mc, ww, rx, includeFiles, includeDirs, excludeFiles, excludeDirs,
                includeExts, excludeExts, scopedFiles);

        new SwingWorker<WorkspaceSearch.Outcome, List<SearchMatch>>() {
            @Override
            protected WorkspaceSearch.Outcome doInBackground() {
                if (handle.isCancelled()) {
                    return WorkspaceSearch.Outcome.ofCancelled(
                            rg == null ? WorkspaceSearch.Engine.JAVA : WorkspaceSearch.Engine.RIPGREP);
                }
                if (onlyCurrent) {
                    searchOpenBuffers(
                            List.of(currentTarget),
                            searchRoot,
                            includeFiles,
                            includeDirs,
                            excludeFiles,
                            excludeDirs,
                            includeExts,
                            excludeExts,
                            query,
                            mc,
                            ww,
                            rx,
                            handle,
                            this::publish);
                    if (handle.isCancelled()) {
                        return WorkspaceSearch.Outcome.ofCancelled(WorkspaceSearch.Engine.JAVA);
                    }
                    return new WorkspaceSearch.Outcome(WorkspaceSearch.Engine.JAVA, false, null, null);
                }
                if (onlyOpen) {
                    searchOpenBuffers(
                            openTargets,
                            searchRoot,
                            includeFiles,
                            includeDirs,
                            excludeFiles,
                            excludeDirs,
                            includeExts,
                            excludeExts,
                            query,
                            mc,
                            ww,
                            rx,
                            handle,
                            this::publish);
                    if (handle.isCancelled()) {
                        return WorkspaceSearch.Outcome.ofCancelled(WorkspaceSearch.Engine.JAVA);
                    }
                    return new WorkspaceSearch.Outcome(WorkspaceSearch.Engine.JAVA, false, null, null);
                }
                return WorkspaceSearch.run(rg, request, handle, this::publish);
            }

            @Override
            protected void process(List<List<SearchMatch>> chunks) {
                if (generation != searchGeneration) {
                    return;
                }
                for (List<SearchMatch> chunk : chunks) {
                    ingest(chunk);
                }
                updateRunningSummary();
            }

            @Override
            protected void done() {
                if (generation != searchGeneration) {
                    return;
                }
                setSearching(false);
                try {
                    WorkspaceSearch.Outcome outcome = get();
                    finishSearch(query, outcome);
                } catch (Throwable ex) {
                    if (generation != searchGeneration) {
                        return;
                    }
                    snapshotResults();
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String message = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
                    summary.setText("Search failed: " + message);
                    setResultActionsEnabled(!lastGroups.isEmpty());
                    replaceAllBtn.setEnabled(!lastGroups.isEmpty());
                }
            }
        }.execute();
    }

    private void searchOpenBuffers(
            List<ActiveFile> targets,
            Path projectRoot,
            String includeFiles,
            String includeDirs,
            String excludeFiles,
            String excludeDirs,
            String includeExts,
            String excludeExts,
            String query,
            boolean matchCase,
            boolean wholeWord,
            boolean regex,
            WorkspaceSearch.Handle handle,
            Consumer<List<SearchMatch>> publish
    ) {
        FilePathFilter filter = FilePathFilter.parse(
                includeFiles, includeDirs, excludeFiles, excludeDirs, includeExts, excludeExts);
        for (ActiveFile target : targets) {
            if (handle.isCancelled()) {
                return;
            }
            if (target == null || target.path() == null) {
                continue;
            }
            Path filterRoot = projectRoot != null
                    ? projectRoot
                    : (target.path().getParent() != null ? target.path().getParent() : target.path());
            if (!filter.accept(filterRoot, target.path())) {
                continue;
            }
            List<SearchMatch> found = SearchService.findInText(
                    target.text(), target.path(), query, matchCase, wholeWord, regex);
            if (!found.isEmpty() && !handle.isCancelled()) {
                publish.accept(found);
            }
        }
    }

    private void finishSearch(String query, WorkspaceSearch.Outcome outcome) {
        snapshotResults();
        lastQuery = query;
        lastSummarySuffix = outcome == null || outcome.summarySuffix() == null ? "" : outcome.summarySuffix();
        int hits = lastGroups.stream().mapToInt(SearchFileGroup::hitCount).sum();
        if (outcome != null && outcome.cancelled()) {
            summary.setText(hits == 0 && storedMatches.isEmpty()
                    ? "Cancelled"
                    : "Cancelled · " + resultSummary(lastGroups.size(), hits, null));
        } else if (outcome != null && outcome.error() != null) {
            summary.setText("Search failed: " + outcome.error());
        } else {
            summary.setText(resultSummary(lastGroups.size(), hits, lastSummarySuffix));
        }
        setResultActionsEnabled(!lastGroups.isEmpty());
        replaceAllBtn.setEnabled(!lastGroups.isEmpty());
        if (!lastGroups.isEmpty()) {
            expandAll();
        }
    }

    private void updateRunningSummary() {
        int hits = 0;
        for (int i = 0; i < rootNode.getChildCount(); i++) {
            Object user = ((DefaultMutableTreeNode) rootNode.getChildAt(i)).getUserObject();
            if (user instanceof SearchFileGroup group) {
                hits += group.hitCount();
            }
        }
        String text = "Searching… " + resultSummary(rootNode.getChildCount(), hits, null);
        if (runningNote != null && !runningNote.isEmpty()) {
            text += " (" + runningNote + ")";
        }
        summary.setText(text);
    }

    private String resultSummary(int files, int hits, String suffix) {
        String text = files + " files · " + hits + " results";
        if (!resultFileFilter().isEmpty() && !storedMatches.isEmpty()) {
            text += " · filtered from " + storedFileCount() + " files · " + storedMatches.size() + " results";
        }
        if (suffix != null && !suffix.isBlank()) {
            text += " (" + suffix + ")";
        }
        return text;
    }

    private void ingest(List<SearchMatch> matches) {
        if (matches == null || matches.isEmpty()) {
            return;
        }
        int tableFrom = resultRows.getRowCount();
        for (SearchMatch match : matches) {
            if (match == null || match.file() == null) {
                continue;
            }
            if (!rememberMatch(match)) {
                continue;
            }
            if (!fileNameMatches(match.file(), resultFileFilter())) {
                continue;
            }
            showMatch(match);
        }
        resultRows.fireAdded(tableFrom);
    }

    private int fileInsertIndex(Path file) {
        String key = file.toString();
        int count = rootNode.getChildCount();
        int lo = 0;
        int hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            DefaultMutableTreeNode child = (DefaultMutableTreeNode) rootNode.getChildAt(mid);
            SearchFileGroup group = (SearchFileGroup) child.getUserObject();
            if (group.file().toString().compareTo(key) < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static int matchInsertIndex(List<SearchMatch> list, SearchMatch match) {
        int lo = 0;
        int hi = list.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            SearchMatch existing = list.get(mid);
            int cmp = Integer.compare(existing.lineNumber(), match.lineNumber());
            if (cmp == 0) {
                cmp = Integer.compare(existing.startColumn(), match.startColumn());
            }
            if (cmp == 0) {
                cmp = Integer.compare(existing.endColumn(), match.endColumn());
            }
            if (cmp < 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private void snapshotResults() {
        List<SearchFileGroup> groups = new ArrayList<>();
        for (int i = 0; i < rootNode.getChildCount(); i++) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) rootNode.getChildAt(i);
            if (node.getUserObject() instanceof SearchFileGroup group) {
                groups.add(new SearchFileGroup(group.file(), List.copyOf(group.matches())));
            }
        }
        lastGroups = List.copyOf(groups);
        flatMatches = flattenMatches(lastGroups);
    }

    private void stopActiveSearch() {
        if (activeSearch != null) {
            activeSearch.cancel();
        }
        if (searching) {
            searchGeneration++;
            setSearching(false);
        }
    }

    private void cancelSearch() {
        if (!searching) {
            return;
        }
        if (activeSearch != null) {
            activeSearch.cancel();
        }
        searchGeneration++;
        setSearching(false);
        snapshotResults();
        int hits = lastGroups.stream().mapToInt(SearchFileGroup::hitCount).sum();
        summary.setText(hits == 0 && storedMatches.isEmpty()
                ? "Cancelled"
                : "Cancelled · " + resultSummary(lastGroups.size(), hits, null));
        setResultActionsEnabled(!lastGroups.isEmpty());
        replaceAllBtn.setEnabled(!lastGroups.isEmpty());
    }

    private void setSearching(boolean searching) {
        this.searching = searching;
        searchBtn.setEnabled(!searching);
        cancelBtn.setVisible(searching);
        cancelBtn.getParent().revalidate();
    }

    private void equalizeSearchButtonWidth() {
        int width = Math.max(searchBtn.getPreferredSize().width, replaceAllBtn.getPreferredSize().width);
        for (JButton button : List.of(searchBtn, replaceAllBtn)) {
            Dimension size = button.getPreferredSize();
            Dimension equal = new Dimension(width, size.height);
            button.setPreferredSize(equal);
            button.setMinimumSize(equal);
        }
    }

    private void saveHitFilesAsFileSet() {
        if (lastGroups.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "No hit files to save.",
                    "Save File Set",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        List<Path> files = new ArrayList<>();
        for (SearchFileGroup group : lastGroups) {
            if (group.file() != null) {
                files.add(group.file());
            }
        }
        if (files.isEmpty()) {
            JOptionPane.showMessageDialog(
                    this,
                    "No hit files to save.",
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
                suggestedFileSetName());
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
        if (!FileSetStore.save(name, files)) {
            JOptionPane.showMessageDialog(
                    this,
                    "Failed to save.",
                    "Save File Set",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        reloadFileSets();
        summary.setText("Saved File Set · " + name + " · " + Math.min(files.size(), 200) + " files");
        onFileSetsChanged.run();
    }

    private String suggestedFileSetName() {
        String query = lastQuery == null ? "" : lastQuery.replaceAll("\\s+", " ").trim();
        if (query.isEmpty()) {
            return "hits";
        }
        String cleaned = query.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (cleaned.length() > 40) {
            cleaned = cleaned.substring(0, 40).trim();
        }
        return cleaned.isEmpty() ? "hits" : cleaned;
    }

    private void runReplaceAll() {
        if (lastGroups.isEmpty() || lastQuery.isEmpty()) {
            summary.setText("Search first");
            return;
        }
        Path root = resolveSearchRoot();
        if (root == null) {
            summary.setText("Open a folder");
            return;
        }

        int hits = lastGroups.stream().mapToInt(SearchFileGroup::hitCount).sum();
        String replacement = replaceField.getText();
        StringBuilder confirm = new StringBuilder();
        confirm.append("Replace ").append(hits).append(" results in ").append(lastGroups.size()).append(" files?\n")
                .append("'").append(truncateLine(lastQuery, 40)).append("' → '")
                .append(truncateLine(replacement, 40)).append("'");
        // Skip undo warning when under Git (Discard etc. can revert)
        if (!isUnderGit(root)) {
            confirm.append("\n(This cannot be undone)");
        }
        int choice = JOptionPane.showConfirmDialog(
                this,
                confirm.toString(),
                "Replace All",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE
        );
        if (choice != JOptionPane.OK_OPTION) {
            return;
        }

        List<Path> files = lastGroups.stream().map(SearchFileGroup::file).toList();
        boolean mc = matchCase.isSelected();
        boolean ww = wholeWord.isSelected();
        boolean rx = regex.isSelected();
        String query = lastQuery;

        replaceAllBtn.setEnabled(false);
        summary.setText("Replacing…");

        new SwingWorker<ReplaceResult, Void>() {
            @Override
            protected ReplaceResult doInBackground() throws Exception {
                return SearchService.replaceInFiles(files, query, replacement, mc, ww, rx);
            }

            @Override
            protected void done() {
                try {
                    ReplaceResult result = get();
                    onReplaced.accept(result);
                    summary.setText("Replaced " + result.replacements() + " results in "
                            + result.filesChanged() + " files");
                    if (result.replacements() > 0) {
                        runSearch();
                    } else {
                        replaceAllBtn.setEnabled(!lastGroups.isEmpty());
                    }
                } catch (Exception ex) {
                    summary.setText("Replace failed: " + ex.getMessage());
                    replaceAllBtn.setEnabled(!lastGroups.isEmpty());
                    JOptionPane.showMessageDialog(SearchSidebar.this,
                            ex.getMessage(), "Replace All", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void setResultActionsEnabled(boolean enabled) {
        tableViewBtn.setEnabled(enabled);
        editorViewBtn.setEnabled(enabled);
        saveFileSetBtn.setEnabled(enabled);
    }

    private void openResults(boolean table) {
        if (lastGroups.isEmpty()) {
            return;
        }
        String title = "Search: " + (lastQuery.isBlank() ? "(empty)" : truncateLine(lastQuery, 40));
        int context = (Integer) contextSpinner.getValue();
        if (table) {
            onOpenTable.accept(new SearchTableRequest(
                    title,
                    flatMatches,
                    context,
                    sessionKey,
                    lastQuery,
                    matchCase.isSelected(),
                    wholeWord.isSelected(),
                    regex.isSelected()
            ));
            return;
        }
        SearchReportBuilder.EditorReport report = SearchReportBuilder.buildEditorReport(
                lastQuery, resolveSearchRoot(), lastGroups, context);
        onOpenInEditor.accept(new SearchEditorRequest(
                title,
                report.displayText(),
                report.fullText(),
                lastQuery,
                matchCase.isSelected(),
                wholeWord.isSelected(),
                regex.isSelected(),
                sessionKey
        ));
    }

    private void clearResults() {
        clearResultsKeepingHistory();
    }

    private void clearResultsKeepingHistory() {
        lastGroups = List.of();
        flatMatches = List.of();
        storedMatches.clear();
        lastQuery = "";
        lastSummarySuffix = "";
        clearVisibleResults();
        setResultActionsEnabled(false);
        replaceAllBtn.setEnabled(false);
    }

    private void clearVisibleResults() {
        fileNodes.clear();
        rootNode.removeAllChildren();
        treeModel.reload(rootNode);
        resultRows.clear();
    }

    private void applyResultFileFilter() {
        boolean expand = rootNode.getChildCount() > 0;
        clearVisibleResults();
        if (!storedMatches.isEmpty()) {
            int tableFrom = resultRows.getRowCount();
            for (SearchMatch match : storedMatches) {
                if (fileNameMatches(match.file(), resultFileFilter())) {
                    showMatch(match);
                }
            }
            resultRows.fireAdded(tableFrom);
        }
        snapshotResults();
        setResultActionsEnabled(!lastGroups.isEmpty());
        replaceAllBtn.setEnabled(!lastGroups.isEmpty() && !searching);
        if (expand || !lastGroups.isEmpty()) {
            expandAll();
        }
        if (searching) {
            updateRunningSummary();
        } else if (!storedMatches.isEmpty()) {
            int hits = lastGroups.stream().mapToInt(SearchFileGroup::hitCount).sum();
            summary.setText(resultSummary(lastGroups.size(), hits, lastSummarySuffix));
        }
    }

    private boolean rememberMatch(SearchMatch match) {
        for (SearchMatch existing : storedMatches) {
            if (existing.file().equals(match.file())
                    && existing.lineNumber() == match.lineNumber()
                    && existing.startColumn() == match.startColumn()
                    && existing.endColumn() == match.endColumn()) {
                return false;
            }
        }
        storedMatches.add(match);
        return true;
    }

    /** Inserts one already-stored hit into the visible tree and table. */
    private void showMatch(SearchMatch match) {
        DefaultMutableTreeNode fileNode = fileNodes.get(match.file());
        if (fileNode == null) {
            SearchFileGroup group = new SearchFileGroup(match.file(), new ArrayList<>());
            fileNode = new DefaultMutableTreeNode(group);
            int index = fileInsertIndex(match.file());
            rootNode.insert(fileNode, index);
            treeModel.nodesWereInserted(rootNode, new int[]{index});
            fileNodes.put(match.file(), fileNode);
            resultsTree.makeVisible(new TreePath(fileNode.getPath()));
        }
        SearchFileGroup group = (SearchFileGroup) fileNode.getUserObject();
        List<SearchMatch> list = group.matches();
        int at = matchInsertIndex(list, match);
        if (at < list.size()) {
            SearchMatch existing = list.get(at);
            if (existing.lineNumber() == match.lineNumber()
                    && existing.startColumn() == match.startColumn()
                    && existing.endColumn() == match.endColumn()) {
                return;
            }
        }
        list.add(at, match);
        resultRows.add(match);
        fileNode.insert(new DefaultMutableTreeNode(match), at);
        treeModel.nodesWereInserted(fileNode, new int[]{at});
        treeModel.nodeChanged(fileNode);
        resultsTree.expandPath(new TreePath(fileNode.getPath()));
    }

    private String resultFileFilter() {
        String text = resultFileFilterField.getText();
        return text == null ? "" : text.trim();
    }

    private int storedFileCount() {
        return (int) storedMatches.stream().map(SearchMatch::file).distinct().count();
    }

    static boolean fileNameMatches(Path file, String filter) {
        if (filter == null || filter.isBlank()) {
            return true;
        }
        if (file == null) {
            return false;
        }
        String name = file.getFileName() == null ? file.toString() : file.getFileName().toString();
        String lower = name.toLowerCase(Locale.ROOT);
        boolean anyTerm = false;
        for (String part : filter.split("[,;]")) {
            String term = part.trim().toLowerCase(Locale.ROOT);
            if (term.isEmpty()) {
                continue;
            }
            anyTerm = true;
            if (lower.contains(term)) {
                return true;
            }
        }
        return !anyTerm;
    }

    private void expandAll() {
        // reload() on an empty root collapses it. With the root hidden, a collapsed
        // root has no visible rows, so expandRow never sees the files that were added later.
        if (rootNode.getChildCount() > 0) {
            resultsTree.expandPath(new TreePath(rootNode));
        }
        for (int i = 0; i < resultsTree.getRowCount(); i++) {
            resultsTree.expandRow(i);
        }
    }

    /** Appends hits the same way a running search does. Used by tests. */
    void appendMatches(List<SearchMatch> matches) {
        ingest(matches);
    }

    /** Clears the result tree the same way a new search does. Used by tests. */
    void resetResultTree() {
        clearResultsKeepingHistory();
    }

    void expandAllResults() {
        expandAll();
    }

    int visibleResultRows() {
        return resultsTree.getRowCount();
    }

    int modelFileCount() {
        return rootNode.getChildCount();
    }

    int resultTableRowCount() {
        return resultRows.getRowCount();
    }

    void setResultFileFilter(String filter) {
        resultFileFilterField.setText(filter == null ? "" : filter);
    }

    private void collapseAll() {
        for (int i = resultsTree.getRowCount() - 1; i >= 0; i--) {
            resultsTree.collapseRow(i);
        }
    }

    private static List<SearchMatch> flattenMatches(List<SearchFileGroup> groups) {
        List<SearchMatch> flat = new ArrayList<>();
        for (SearchFileGroup group : groups) {
            flat.addAll(group.matches());
        }
        return List.copyOf(flat);
    }

    public record SearchEditorRequest(
            String title,
            String content,
            String fullContent,
            String query,
            boolean matchCase,
            boolean wholeWord,
            boolean regex,
            String sessionKey
    ) {
    }

    public record SearchTableRequest(
            String title,
            List<SearchMatch> matches,
            int contextLines,
            String sessionKey,
            String query,
            boolean matchCase,
            boolean wholeWord,
            boolean regex
    ) {
    }

    private final class ResultTreeRenderer extends DefaultTreeCellRenderer {

        private final FileRowPanel fileRow = new FileRowPanel();
        private final MatchRowPanel matchRow = new MatchRowPanel();

        @Override
        public Component getTreeCellRendererComponent(
                JTree tree, Object value, boolean sel, boolean expanded,
                boolean leaf, int row, boolean hasFocus
        ) {
            super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
            setIcon(null);
            setOpenIcon(null);
            setClosedIcon(null);
            setLeafIcon(null);

            if (!(value instanceof DefaultMutableTreeNode node)) {
                return this;
            }
            Object user = node.getUserObject();
            if (user instanceof SearchFileGroup group) {
                Path ws = resolveSearchRoot();
                fileRow.setData(group.fileName(), PathEllipsis.middle(group.relativeDir(ws), PATH_MAX), group.hitCount());
                fileRow.setSelected(sel);
                fileRow.setRowWidth(availableRowWidth(tree, node));
                return fileRow;
            }
            if (user instanceof SearchMatch match) {
                matchRow.setData(match, sel);
                matchRow.setRowWidth(availableRowWidth(tree, node));
                return matchRow;
            }
            setText(String.valueOf(user));
            return this;
        }

        private int availableRowWidth(JTree tree, DefaultMutableTreeNode node) {
            int treeWidth = tree.getVisibleRect().width;
            if (treeWidth <= 0) {
                treeWidth = tree.getWidth();
            }
            if (tree.getParent() instanceof javax.swing.JViewport viewport) {
                treeWidth = Math.max(treeWidth, viewport.getWidth());
            }
            int indent = Math.max(0, node.getLevel() - 1) * 16 + 22;
            int insets = tree.getInsets().left + tree.getInsets().right;
            return Math.max(80, treeWidth - indent - insets - 8);
        }
    }

    private static final class MatchRowPanel extends JPanel {
        private final JLabel label = new JLabel();
        private int rowWidth = 280;

        MatchRowPanel() {
            setLayout(new BorderLayout());
            setOpaque(true);
            setBorder(BorderFactory.createEmptyBorder(1, 2, 1, 4));
            label.setFont(label.getFont().deriveFont(Font.PLAIN, 12f));
            add(label, BorderLayout.CENTER);
        }

        void setRowWidth(int width) {
            this.rowWidth = Math.max(80, width);
        }

        void setData(SearchMatch match, boolean selected) {
            label.setText(formatMatchHtml(match, selected));
            Color bg = selected
                    ? javax.swing.UIManager.getColor("Tree.selectionBackground")
                    : javax.swing.UIManager.getColor("Tree.background");
            if (bg == null) {
                bg = selected ? new Color(60, 60, 60) : new Color(43, 43, 43);
            }
            setBackground(bg);
            setToolTipText(match.lineNumber() + ": " + displayCell(lineCell(match.lineText())));
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = rowWidth;
            return d;
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }
    }

    private static String formatMatchHtml(SearchMatch match, boolean selected) {
        String line = match.lineText() == null ? "" : match.lineText();
        int start = Math.max(0, match.startColumn() - 1);
        int end = Math.max(start, match.endColumn() - 1);

        // Drop leading indent for display, keep highlight columns in sync
        int lead = 0;
        while (lead < line.length() && (line.charAt(lead) == ' ' || line.charAt(lead) == '\t')) {
            lead++;
        }
        if (lead > 0) {
            line = line.substring(lead);
            start = Math.max(0, start - lead);
            end = Math.max(0, end - lead);
        }
        start = Math.min(line.length(), start);
        end = Math.max(start, Math.min(line.length(), end));

        final int max = 72;
        int windowStart = 0;
        int windowEnd = line.length();
        if (line.length() > max || (end - start) > max) {
            int pad = Math.max(8, (max - Math.min(max, end - start)) / 2);
            windowStart = Math.max(0, start - pad);
            windowEnd = Math.min(line.length(), Math.max(end, windowStart + max));
            if (windowEnd - windowStart > max) {
                windowEnd = Math.min(line.length(), windowStart + max);
            }
            if (windowEnd - windowStart < max) {
                windowStart = Math.max(0, windowEnd - max);
            }
        }

        int hitStart = Math.max(start, windowStart);
        int hitEnd = Math.min(end, windowEnd);
        String before = line.substring(windowStart, hitStart);
        String hit = line.substring(hitStart, hitEnd);
        String after = line.substring(hitEnd, windowEnd);
        String prefix = windowStart > 0 ? "…" : "";
        String suffix = windowEnd < line.length() ? "…" : "";

        Color text = selected
                ? javax.swing.UIManager.getColor("Tree.selectionForeground")
                : javax.swing.UIManager.getColor("Tree.textForeground");
        if (text == null) {
            text = selected ? Color.WHITE : new Color(220, 220, 220);
        }
        Color muted = new Color(
                (text.getRed() * 2 + 140) / 3,
                (text.getGreen() * 2 + 140) / 3,
                (text.getBlue() * 2 + 140) / 3
        );
        Color hitBg = hitBackground(selected);
        Color hitFg = hitForeground(selected);

        return "<html><nobr>"
                + "<font color='" + toHex(muted) + "'>" + match.lineNumber() + ":&nbsp;&nbsp;</font>"
                + "<font color='" + toHex(text) + "'>" + escapeHtml(prefix + before) + "</font>"
                + "<span style='background-color:" + toHex(hitBg) + ";color:" + toHex(hitFg) + ";'>"
                + escapeHtml(hit)
                + "</span>"
                + "<font color='" + toHex(text) + "'>" + escapeHtml(after + suffix) + "</font>"
                + "</nobr></html>";
    }

    private static Color hitBackground(boolean selected) {
        if (ThemeManager.isDark()) {
            // Dark amber — readable under light tree/editor foreground.
            return selected ? new Color(150, 95, 20) : new Color(110, 72, 16);
        }
        return selected ? new Color(255, 200, 80) : new Color(255, 220, 120);
    }

    private static Color hitForeground(boolean selected) {
        if (ThemeManager.isDark()) {
            return new Color(255, 245, 220);
        }
        return new Color(40, 30, 0);
    }

    private static String toHex(Color color) {
        return String.format("#%02x%02x%02x", color.getRed(), color.getGreen(), color.getBlue());
    }

    private static String escapeHtml(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace(" ", "&nbsp;");
    }

    private static final class FileRowPanel extends JPanel {
        private final JLabel nameLabel = new JLabel();
        private final JLabel pathLabel = new JLabel();
        private final JLabel hitsLabel = new JLabel();
        private int rowWidth = 280;

        FileRowPanel() {
            setLayout(new BorderLayout(8, 0));
            setOpaque(true);
            setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 6));

            nameLabel.setFont(nameLabel.getFont().deriveFont(Font.PLAIN, 12.5f));
            pathLabel.setFont(pathLabel.getFont().deriveFont(Font.PLAIN, 11.5f));
            hitsLabel.setFont(hitsLabel.getFont().deriveFont(Font.PLAIN, 11.5f));
            hitsLabel.setHorizontalAlignment(SwingConstants.RIGHT);

            pathLabel.setForeground(new Color(150, 150, 150));
            hitsLabel.setForeground(new Color(90, 90, 90));

            JPanel left = new JPanel();
            left.setLayout(new BoxLayout(left, BoxLayout.X_AXIS));
            left.setOpaque(false);
            left.add(nameLabel);
            left.add(Box.createRigidArea(new Dimension(8, 0)));
            left.add(pathLabel);

            hitsLabel.setPreferredSize(new Dimension(36, 16));
            hitsLabel.setMinimumSize(new Dimension(36, 16));

            add(left, BorderLayout.CENTER);
            add(hitsLabel, BorderLayout.EAST);
        }

        void setRowWidth(int width) {
            this.rowWidth = Math.max(80, width);
        }

        void setData(String fileName, String path, int hits) {
            nameLabel.setText(fileName);
            pathLabel.setText(path);
            pathLabel.setToolTipText(path);
            nameLabel.setToolTipText(fileName);
            hitsLabel.setText(String.valueOf(hits));
            setToolTipText(fileName + " — " + path + " (" + hits + ")");
        }

        void setSelected(boolean selected) {
            Color bg = selected
                    ? javax.swing.UIManager.getColor("Tree.selectionBackground")
                    : javax.swing.UIManager.getColor("Tree.background");
            Color fg = selected
                    ? javax.swing.UIManager.getColor("Tree.selectionForeground")
                    : javax.swing.UIManager.getColor("Tree.textForeground");
            if (bg == null) {
                bg = selected ? new Color(60, 60, 60) : new Color(43, 43, 43);
            }
            if (fg == null) {
                fg = selected ? Color.WHITE : new Color(220, 220, 220);
            }
            setBackground(bg);
            nameLabel.setForeground(fg);
            pathLabel.setForeground(selected ? fg.darker() : new Color(150, 150, 150));
            // Keep hit count high-contrast so it stays readable in both themes
            if (selected) {
                hitsLabel.setForeground(fg);
            } else {
                Color text = javax.swing.UIManager.getColor("Label.foreground");
                hitsLabel.setForeground(text != null ? text : new Color(40, 40, 40));
            }
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = rowWidth;
            return d;
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }
    }

    private final class ResultTableModel extends AbstractTableModel {
        private final String[] columns = {"No", "File", "Line", "Match", "Text"};
        private final List<SearchMatch> rows = new ArrayList<>();

        void add(SearchMatch match) {
            rows.add(match);
        }

        void fireAdded(int from) {
            if (from < rows.size()) {
                fireTableRowsInserted(from, rows.size() - 1);
            }
        }

        void clear() {
            rows.clear();
            fireTableDataChanged();
        }

        SearchMatch matchAt(int row) {
            if (row < 0 || row >= rows.size()) {
                return null;
            }
            return rows.get(row);
        }

        /** Full cell text for TSV copy. Display values may be clipped. */
        Object copyValueAt(int rowIndex, int columnIndex) {
            SearchMatch match = matchAt(rowIndex);
            if (match == null) {
                return "";
            }
            return switch (columnIndex) {
                case 0 -> rowIndex + 1;
                case 1 -> fileName(match.file());
                case 2 -> match.lineNumber();
                case 3 -> hitString(match);
                case 4 -> lineCell(match.lineText());
                default -> "";
            };
        }

        @Override
        public int getRowCount() {
            return rows.size();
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
        public Object getValueAt(int rowIndex, int columnIndex) {
            SearchMatch match = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> rowIndex + 1;
                case 1 -> fileName(match.file());
                case 2 -> match.lineNumber();
                case 3 -> displayCell(hitString(match));
                case 4 -> displayCell(lineCell(match.lineText()));
                default -> "";
            };
        }

        private static String fileName(Path file) {
            if (file == null) {
                return "";
            }
            Path name = file.getFileName();
            return name == null ? file.toString() : name.toString();
        }
    }

    /** Clips a table/tooltip string so Swing does not measure megabyte-long lines. */
    static String displayCell(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (text.length() <= TABLE_CELL_DISPLAY_MAX) {
            return text;
        }
        int end = TABLE_CELL_DISPLAY_MAX;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + "…";
    }

    String resultTableText(int row) {
        Object value = resultRows.getValueAt(row, 4);
        return value == null ? "" : value.toString();
    }

    String resultTableCopyText(int row) {
        Object value = resultRows.copyValueAt(row, 4);
        return value == null ? "" : value.toString();
    }

    private static String lineCell(String text) {
        if (text == null) {
            return "";
        }
        if (text.endsWith("\r")) {
            text = text.substring(0, text.length() - 1);
        }
        return text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** Matched substring from 1-based exclusive end columns. */
    private static String hitString(SearchMatch match) {
        String line = match.lineText();
        if (line == null || line.isEmpty()) {
            return "";
        }
        if (line.endsWith("\r")) {
            line = line.substring(0, line.length() - 1);
        }
        int start = Math.max(0, match.startColumn() - 1);
        int end = Math.min(line.length(), Math.max(start, match.endColumn() - 1));
        if (start >= end) {
            return "";
        }
        return line.substring(start, end)
                .replace('\t', ' ')
                .replace('\n', ' ')
                .replace('\r', ' ');
    }

    private Path selectedResultPath() {
        Object last = resultsTree.getLastSelectedPathComponent();
        if (!(last instanceof DefaultMutableTreeNode node)) {
            return null;
        }
        Object user = node.getUserObject();
        if (user instanceof SearchMatch match) {
            return match.file();
        }
        if (user instanceof SearchFileGroup group) {
            return group.file();
        }
        return null;
    }

    private static void setComboPlaceholder(JComboBox<String> combo, String placeholder) {
        combo.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        Component editor = combo.getEditor().getEditorComponent();
        if (editor instanceof JTextComponent text) {
            text.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        }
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

    private static JPanel dualFilterRow(JLabel typeLabel, JComponent includeField, JComponent excludeField) {
        JPanel fields = new JPanel(new GridLayout(1, 2, 8, 0));
        fields.add(includeField);
        fields.add(excludeField);
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.add(typeLabel, BorderLayout.WEST);
        row.add(fields, BorderLayout.CENTER);
        return row;
    }

    private static void equalizeLabelWidth(JLabel... labels) {
        int max = 0;
        for (JLabel label : labels) {
            max = Math.max(max, label.getPreferredSize().width);
        }
        for (JLabel label : labels) {
            Dimension size = new Dimension(max, label.getPreferredSize().height);
            label.setPreferredSize(size);
            label.setMinimumSize(size);
        }
    }

    private static String truncateLine(String text, int max) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, max - 1) + "…";
    }

    private static boolean isUnderGit(Path start) {
        Path current = start.toAbsolutePath().normalize();
        while (current != null) {
            if (java.nio.file.Files.exists(current.resolve(".git"))) {
                return true;
            }
            current = current.getParent();
        }
        return false;
    }
}
