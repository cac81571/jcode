package com.jcode.ui.explorer;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.service.ExternalOpener;
import com.jcode.service.ProjectCatalog;
import com.jcode.service.SearchHistory;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableColumn;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Project list as a top-level activity tab.
 * The selected row is the active project for Explorer, Search, and Quick Open.
 */
public final class ProjectPanel extends JPanel {

    private final DefaultComboBoxModel<String> projectFilterHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> projectFilterField = new JComboBox<>(projectFilterHistory);
    private final ProjectTableModel projectTableModel = new ProjectTableModel();
    private final JTable projectTable = new JTable(projectTableModel);
    private final JButton browseProjectBtn = new JButton("Add Project…");
    private final JButton removeProjectBtn = new JButton("Remove");

    private Path appliedProject;
    private List<ProjectEntry> allProjects = List.of();
    private boolean syncingSelection;
    private Runnable onProjectNamesChanged = () -> {
    };
    private Consumer<Path> onSelectProject = p -> {
    };
    private Consumer<Path> onOpenProjectInSearch = p -> {
    };
    private Consumer<Path> onOpenProjectQuickOpen = p -> {
    };
    private Runnable onBrowseFolder = () -> {
    };
    private Consumer<Path> onForgetProject = p -> {
    };
    private Runnable onOpenProjectInExplorer = () -> {
    };

    public ProjectPanel() {
        super(new BorderLayout());
        configureProjectTable();
        configureHistoryCombo(
                projectFilterField,
                projectFilterHistory,
                SearchHistory.Kind.EXPLORER_PROJECT_FILTER,
                "Filter projects…",
                "Filter by project name or path. Select from history",
                "Clear project filter history",
                this::rebuildProjectList);
        showLastValue(projectFilterField, SearchHistory.Kind.EXPLORER_PROJECT_FILTER);

        JPanel projectActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        projectActions.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        browseProjectBtn.setMargin(new Insets(2, 8, 2, 8));
        removeProjectBtn.setMargin(new Insets(2, 8, 2, 8));
        browseProjectBtn.setToolTipText("Enter a folder path to add as a project");
        removeProjectBtn.setToolTipText("Remove selected folder from the list");
        browseProjectBtn.setFocusable(false);
        removeProjectBtn.setFocusable(false);
        browseProjectBtn.addActionListener(e -> onBrowseFolder.run());
        removeProjectBtn.addActionListener(e -> forgetSelectedProject());
        projectActions.add(browseProjectBtn);
        projectActions.add(removeProjectBtn);

        JPanel projectFilterRow = new JPanel(new BorderLayout());
        projectFilterRow.setBorder(BorderFactory.createEmptyBorder(6, 6, 4, 6));
        projectFilterRow.add(projectFilterField, BorderLayout.CENTER);

        add(projectFilterRow, BorderLayout.NORTH);
        add(new JScrollPane(projectTable), BorderLayout.CENTER);
        add(projectActions, BorderLayout.SOUTH);

        refreshProjects(null);
        updateRemoveProjectEnabled();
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

    private void configureProjectTable() {
        projectTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        projectTable.setRowHeight(22);
        projectTable.setFillsViewportHeight(true);
        projectTable.setAutoCreateRowSorter(true);
        projectTable.getTableHeader().setReorderingAllowed(false);
        projectTable.setShowGrid(false);
        projectTable.setIntercellSpacing(new java.awt.Dimension(0, 0));
        TableColumn nameColumn = projectTable.getColumnModel().getColumn(0);
        TableColumn pathColumn = projectTable.getColumnModel().getColumn(1);
        nameColumn.setPreferredWidth(140);
        pathColumn.setPreferredWidth(320);
        projectTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateRemoveProjectEnabled();
                applySelectedProject();
            }
        });
        projectTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 2) {
                    int viewRow = projectTable.rowAtPoint(e.getPoint());
                    if (viewRow >= 0) {
                        projectTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
                        openSelectedProject();
                    }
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
        projectTable.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    openSelectedProject();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DELETE) {
                    forgetSelectedProject();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_F2) {
                    renameSelectedProject();
                    e.consume();
                }
            }
        });
        projectTable.getInputMap(JComponent.WHEN_FOCUSED)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openProject");
        projectTable.getActionMap().put("openProject", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                openSelectedProject();
            }
        });
    }

    private void maybeShowProjectPopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int viewRow = projectTable.rowAtPoint(e.getPoint());
        if (viewRow >= 0) {
            projectTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
        }
        ProjectEntry selected = selectedProjectEntry();
        if (selected == null || selected.path() == null) {
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem openFiles = new JMenuItem("Open in Explorer");
        openFiles.addActionListener(ev -> openSelectedProject());
        menu.add(openFiles);
        JMenuItem openSearch = new JMenuItem("Open in Search tab");
        openSearch.addActionListener(ev -> openSelectedProjectInSearch());
        menu.add(openSearch);
        JMenuItem openQuick = new JMenuItem("Open Quick Open");
        openQuick.addActionListener(ev -> openSelectedProjectQuickOpen());
        menu.add(openQuick);
        menu.addSeparator();
        JMenuItem rename = new JMenuItem("Rename");
        rename.addActionListener(ev -> renameSelectedProject());
        menu.add(rename);
        JMenuItem explorer = new JMenuItem("Reveal in Explorer");
        Path folder = selected.path();
        explorer.addActionListener(ev -> openExternally(folder));
        menu.add(explorer);
        JMenuItem remove = new JMenuItem("Remove from List");
        remove.addActionListener(ev -> forgetSelectedProject());
        menu.add(remove);
        menu.show(projectTable, e.getX(), e.getY());
    }

    private void applySelectedProject() {
        if (syncingSelection) {
            return;
        }
        Path path = selectedProjectPath();
        if (path == null) {
            return;
        }
        if (appliedProject != null && appliedProject.equals(path)) {
            return;
        }
        onSelectProject.accept(path);
    }

    private void openSelectedProject() {
        Path path = selectedProjectPath();
        if (path == null) {
            return;
        }
        applySelectedProject();
        onOpenProjectInExplorer.run();
    }

    private void openSelectedProjectInSearch() {
        Path path = selectedProjectPath();
        if (path == null) {
            return;
        }
        applySelectedProject();
        onOpenProjectInSearch.accept(path);
    }

    private void openSelectedProjectQuickOpen() {
        Path path = selectedProjectPath();
        if (path == null) {
            return;
        }
        applySelectedProject();
        onOpenProjectQuickOpen.accept(path);
    }

    private Path selectedProjectPath() {
        ProjectEntry entry = selectedProjectEntry();
        return entry == null ? null : entry.path();
    }

    private void forgetSelectedProject() {
        ProjectEntry entry = selectedProjectEntry();
        if (entry == null || entry.path() == null) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(
                this,
                "Remove from the list?\n" + entry.label() + "\n" + entry.path(),
                "Remove Project",
                JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE
        );
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        onForgetProject.accept(entry.path());
    }

    private void updateRemoveProjectEnabled() {
        ProjectEntry selected = selectedProjectEntry();
        removeProjectBtn.setEnabled(selected != null && selected.path() != null);
    }

    private ProjectEntry selectedProjectEntry() {
        int viewRow = projectTable.getSelectedRow();
        if (viewRow < 0) {
            return null;
        }
        int modelRow = projectTable.convertRowIndexToModel(viewRow);
        return projectTableModel.entryAt(modelRow);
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

    public void setOnSelectProject(Consumer<Path> onSelectProject) {
        this.onSelectProject = onSelectProject != null ? onSelectProject : p -> {
        };
    }

    public void setOnOpenProjectInExplorer(Runnable onOpenProjectInExplorer) {
        this.onOpenProjectInExplorer = onOpenProjectInExplorer != null ? onOpenProjectInExplorer : () -> {
        };
    }

    public void setOnOpenProjectInSearch(Consumer<Path> onOpenProjectInSearch) {
        this.onOpenProjectInSearch = onOpenProjectInSearch != null ? onOpenProjectInSearch : p -> {
        };
    }

    public void setOnOpenProjectQuickOpen(Consumer<Path> onOpenProjectQuickOpen) {
        this.onOpenProjectQuickOpen = onOpenProjectQuickOpen != null ? onOpenProjectQuickOpen : p -> {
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

    public void setOnProjectNamesChanged(Runnable onProjectNamesChanged) {
        this.onProjectNamesChanged = onProjectNamesChanged != null ? onProjectNamesChanged : () -> {
        };
    }

    /**
     * Rebuilds the project table from {@link ProjectCatalog} and selects {@code current}.
     */
    public void refreshProjects(Path current) {
        Path selected = current == null ? null : current.toAbsolutePath().normalize();
        LinkedHashSet<Path> folders = new LinkedHashSet<>();
        if (selected != null && Files.isDirectory(selected)) {
            folders.add(selected);
            ProjectCatalog.ensureRegistered(selected);
        }
        for (ProjectCatalog.Project project : ProjectCatalog.all()) {
            folders.add(project.path());
        }

        List<ProjectEntry> entries = new ArrayList<>();
        for (Path folder : folders) {
            entries.add(new ProjectEntry(folder, ProjectCatalog.nameOf(folder)));
        }
        entries.sort(Comparator
                .comparing(ProjectEntry::label, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(e -> e.path().toString(), String.CASE_INSENSITIVE_ORDER));
        allProjects = List.copyOf(entries);
        appliedProject = selected;
        rebuildProjectList();

        syncingSelection = true;
        try {
            if (selected != null) {
                selectProjectPath(selected);
            } else {
                projectTable.clearSelection();
            }
        } finally {
            syncingSelection = false;
        }
        updateRemoveProjectEnabled();
    }

    /**
     * Project-tab selection if any, otherwise the applied workspace root.
     * Used as the initial project in Quick Open.
     */
    public Path preferredProjectPath() {
        ProjectEntry selected = selectedProjectEntry();
        if (selected != null && selected.path() != null) {
            return selected.path();
        }
        return appliedProject;
    }

    private void rebuildProjectList() {
        String filter = comboText(projectFilterField).toLowerCase(Locale.ROOT);
        ProjectEntry previous = selectedProjectEntry();
        List<ProjectEntry> visible = new ArrayList<>();
        for (ProjectEntry entry : allProjects) {
            if (filter.isEmpty() || matchesProject(entry, filter)) {
                visible.add(entry);
            }
        }
        boolean previousSync = syncingSelection;
        syncingSelection = true;
        try {
            projectTableModel.setEntries(visible);
            if (previous != null) {
                selectProjectPath(previous.path());
            } else if (appliedProject != null) {
                selectProjectPath(appliedProject);
            }
        } finally {
            syncingSelection = previousSync;
        }
        updateRemoveProjectEnabled();
    }

    private void selectProjectPath(Path path) {
        if (path == null) {
            projectTable.clearSelection();
            return;
        }
        Path abs = path.toAbsolutePath().normalize();
        for (int i = 0; i < projectTableModel.getRowCount(); i++) {
            ProjectEntry entry = projectTableModel.entryAt(i);
            if (entry != null && abs.equals(entry.path())) {
                int viewRow = projectTable.convertRowIndexToView(i);
                if (viewRow >= 0) {
                    projectTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
                    projectTable.scrollRectToVisible(projectTable.getCellRect(viewRow, 0, true));
                }
                return;
            }
        }
    }

    private static boolean matchesProject(ProjectEntry entry, String filterLower) {
        if (entry.path() != null && entry.path().toString().toLowerCase(Locale.ROOT).contains(filterLower)) {
            return true;
        }
        return entry.label().toLowerCase(Locale.ROOT).contains(filterLower);
    }

    private void renameSelectedProject() {
        ProjectEntry entry = selectedProjectEntry();
        if (entry == null || entry.path() == null) {
            return;
        }
        Object input = JOptionPane.showInputDialog(
                this,
                "Project name:",
                "Rename",
                JOptionPane.PLAIN_MESSAGE,
                null,
                null,
                entry.label());
        if (input == null) {
            return;
        }
        renameProjectPath(entry.path(), input.toString());
    }

    private void renameProjectPath(Path path, String newName) {
        if (path == null) {
            return;
        }
        if (!ProjectCatalog.rename(path, newName)) {
            JOptionPane.showMessageDialog(
                    this,
                    "A project with this name already exists.",
                    "Rename",
                    JOptionPane.WARNING_MESSAGE);
            refreshProjects(appliedProject);
            selectProjectPath(path);
            return;
        }
        refreshProjects(appliedProject != null ? appliedProject : path);
        selectProjectPath(path);
        onProjectNamesChanged.run();
    }

    private record ProjectEntry(Path path, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final class ProjectTableModel extends AbstractTableModel {
        private final List<ProjectEntry> entries = new ArrayList<>();
        private final String[] columns = {"Project Name", "Folder Path"};

        void setEntries(List<ProjectEntry> next) {
            entries.clear();
            entries.addAll(next);
            fireTableDataChanged();
        }

        ProjectEntry entryAt(int row) {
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
            ProjectEntry entry = entryAt(rowIndex);
            if (entry == null) {
                return "";
            }
            return columnIndex == 0 ? entry.label() : entry.path().toString();
        }
    }
}
