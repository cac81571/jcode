package com.jcode.ui;

import com.jcode.service.ExternalOpener;
import com.jcode.service.GitService;
import com.jcode.service.OpenEditorsSession;
import com.jcode.service.ProjectCatalog;
import com.jcode.service.RecentItems;
import com.jcode.service.RipgrepLocator;
import com.jcode.service.SearchService;
import com.jcode.service.WorkspaceFiles;
import com.jcode.service.jakartaee.JakartaModel;
import com.jcode.service.jakartaee.JakartaProjectIndex;
import com.jcode.ui.editor.CodeEditorPane;
import com.jcode.ui.editor.EditorTabManager;
import com.jcode.ui.editor.FileFilterPanel;
import com.jcode.ui.editor.JakartaEePanel;
import com.jcode.ui.editor.JavaOutlinePanel;
import com.jcode.ui.explorer.FileHistoryPanel;
import com.jcode.ui.explorer.FileTreePanel;
import com.jcode.ui.explorer.ProjectPanel;
import com.jcode.ui.explorer.QuickOpenDialog;
import com.jcode.ui.git.GitPanel;
import com.jcode.ui.search.FindReplaceBar;
import com.jcode.ui.search.SearchExtensionsDialog;
import com.jcode.service.SearchReportBuilder.TableRow;
import com.jcode.ui.search.SearchSidebar;
import com.jcode.ui.search.SearchTabs;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JTextField;
import javax.swing.JMenu;
import javax.swing.JRootPane;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.prefs.Preferences;

public final class MainFrame extends JFrame {

    private static final Preferences PREFS = Preferences.userNodeForPackage(MainFrame.class);
    private static final String KEY_RIGHT_SIDE_TABS = "ui.rightSideTabsVisible";

    private final ProjectPanel projectPanel = new ProjectPanel();
    private final FileTreePanel fileTree = new FileTreePanel();
    private final EditorTabManager editors = new EditorTabManager();
    private final SearchTabs searchTabs = new SearchTabs(fileTree::getRoot);
    private final GitPanel gitPanel = new GitPanel();
    private final FileHistoryPanel fileHistoryPanel = new FileHistoryPanel();
    private final FileFilterPanel fileFilterPanel = new FileFilterPanel();
    private final JavaOutlinePanel javaOutlinePanel = new JavaOutlinePanel();
    private final JakartaEePanel jakartaEePanel = new JakartaEePanel();
    private final JTabbedPane rightSideTabs = new JTabbedPane(JTabbedPane.TOP);
    private final FindReplaceBar findReplaceBar = new FindReplaceBar(editors::getActiveEditor);
    private final StatusBar statusBar = new StatusBar();
    private final JTabbedPane activityBar = new JTabbedPane(JTabbedPane.TOP);
    private final Timer outlineTimer = new Timer(300, e -> {
        if (rightSideTabsOpen()) {
            refreshOutlineAndFileFilter();
        }
    });
    private final Timer structureRevealTimer = new Timer(80, e -> {
        if (rightSideTabsOpen()) {
            javaOutlinePanel.revealCaretInStructure();
        }
    });
    /** Drops a disk preview that finishes after a newer file was selected. */
    private int outlineGeneration;
    private int jakartaGeneration;
    private JSplitPane editorSplit;
    private JSplitPane sideSplit;
    private boolean fileHistoryVisible;
    /** User preference: FileFilter / Java / JakartaEE panels. */
    private boolean rightSideTabsVisible = PREFS.getBoolean(KEY_RIGHT_SIDE_TABS, true);
    private JCheckBoxMenuItem rightSideTabsMenuItem;

    /** Default activity-bar width; Git uses 3/5 of the window (1:1:1:2 with editor). */
    private static final int SIDEBAR_WIDTH = 450;
    /** Drag floor for Explorer / Git. */
    private static final int SIDEBAR_MIN_WIDTH = 280;
    /** Search-only drag floor; also widens the pane when opening Search under this. */
    private static final int SEARCH_SIDEBAR_MIN_WIDTH = 450;
    private static final double DEFAULT_SIDEBAR_RESIZE_WEIGHT = 0.28;
    /** Git columns + editor = 1+1+1+2 → left pane is 3/5 of the frame. */
    private static final double GIT_SIDEBAR_RATIO = 0.6;
    /** Explorer : editor : outline = 1 : 2 : 1 → left pane is 1/4 of the frame. */
    private static final double EXPLORER_SIDEBAR_RATIO = 0.25;

    private Path workspaceRoot;
    private GitService gitService;
    private boolean restoringOpenEditors;
    private JMenu recentMenu;
    private JSplitPane mainSplit;
    private int sidebarWidthBeforeGit = SIDEBAR_WIDTH;
    private boolean gitSidebarActive;

    public MainFrame() {
        super("jcode");
        setIconImages(Icons.appIcons());
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(1100, 700));
        setPreferredSize(new Dimension(1400, 900));
        setLocationByPlatform(true);

        buildMenu();
        buildLayout();
        bindActions();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                exit();
            }
        });

        Timer dirtyTimer = new Timer(500, e -> editors.refreshDirtyIndicators());
        dirtyTimer.start();

        pack();
    }

    /** Restore last folder when launched with no path argument. */
    public void restoreSessionIfNeeded() {
        if (workspaceRoot != null) {
            return;
        }
        Path last = RecentItems.lastFolder();
        if (last != null) {
            openWorkspace(last);
        } else {
            activityBar.setSelectedComponent(projectPanel);
        }
    }

    /** Reopens disk files that were open in the previous session. */
    public void restoreOpenEditors() {
        List<Path> files = OpenEditorsSession.files();
        if (files.isEmpty()) {
            return;
        }
        Path active = OpenEditorsSession.active();
        restoringOpenEditors = true;
        try {
            for (Path file : files) {
                try {
                    editors.open(file);
                } catch (IOException ignored) {
                    // skip missing / unreadable files
                }
            }
            if (active != null) {
                editors.activate(active);
            }
        } finally {
            restoringOpenEditors = false;
        }
        fileTree.setOpenEditors(editors.openDiskFiles());
        persistOpenEditors();
    }

    public void openWorkspace(Path path) {
        if (path == null) {
            return;
        }
        Path root = path.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            if (Files.isRegularFile(root)) {
                openWorkspace(root.getParent());
                openFile(root);
            }
            return;
        }
        this.workspaceRoot = root;
        RecentItems.rememberFolder(root);
        projectPanel.refreshProjects(root);
        fileTree.setRoot(root);
        searchTabs.applyProject(root);
        setTitle("jcode — " + root.getFileName());
        statusBar.setLeft(root.toString());
        refreshRecentMenu();
        reconnectGit();
    }

    private void forgetProject(Path folder) {
        if (folder == null) {
            return;
        }
        Path removed = folder.toAbsolutePath().normalize();
        ProjectCatalog.forget(removed);
        if (workspaceRoot != null && workspaceRoot.equals(removed)) {
            List<Path> remaining = RecentItems.folders();
            if (!remaining.isEmpty()) {
                openWorkspace(remaining.get(0));
            } else {
                clearWorkspace();
            }
            return;
        }
        projectPanel.refreshProjects(workspaceRoot);
        fileTree.refreshProjects(workspaceRoot);
        refreshRecentMenu();
    }

    private void clearWorkspace() {
        workspaceRoot = null;
        projectPanel.refreshProjects(null);
        fileTree.setRoot(null);
        searchTabs.applyProject(null);
        setTitle("jcode");
        statusBar.setLeft("Please open a folder");
        refreshRecentMenu();
        reconnectGit();
    }

    private Path getWorkspaceRoot() {
        return workspaceRoot;
    }

    private void buildLayout() {
        activityBar.addTab("Project", projectPanel);
        activityBar.addTab("Explorer", fileTree);
        activityBar.addTab("Search", searchTabs);
        activityBar.addTab("Git", gitPanel);
        activityBar.setSelectedComponent(fileTree);
        activityBar.setPreferredSize(new Dimension(SIDEBAR_WIDTH, 600));
        activityBar.setMinimumSize(new Dimension(SIDEBAR_MIN_WIDTH, 200));

        JPanel editorArea = new JPanel(new BorderLayout());
        editorArea.add(findReplaceBar, BorderLayout.NORTH);
        editorArea.add(editors.getComponent(), BorderLayout.CENTER);

        fileHistoryPanel.setOnShowDiff(texts -> editors.showGitDiff(texts, false));
        fileHistoryPanel.setOnClose(this::hideFileHistoryPanel);
        IntConsumer jumpInActiveEditor = line -> {
            CodeEditorPane editor = editors.getActiveEditor();
            if (editor != null && !editor.isVirtual()) {
                editor.goTo(line, 1);
            }
        };
        fileFilterPanel.setOnJump(jumpInActiveEditor);
        javaOutlinePanel.setOnJump(jumpInActiveEditor);
        javaOutlinePanel.setCaretLineSupplier(() -> {
            CodeEditorPane editor = editors.getActiveEditor();
            if (editor == null || editor.isVirtual()) {
                return -1;
            }
            return editor.getCaretLine();
        });
        jakartaEePanel.setOnJump(target -> {
            if (target == null || target.file() == null) {
                return;
            }
            openFile(target.file());
            SwingUtilities.invokeLater(() -> {
                CodeEditorPane editor = editors.getActiveEditor();
                if (editor != null && !editor.isVirtual()) {
                    editor.goTo(target.line(), 1);
                }
            });
        });
        jakartaEePanel.setOnShowSql(view -> {
            if (view == null || view.sql() == null || view.sql().isBlank()) {
                return;
            }
            String tabTitle = view.title() == null || view.title().isBlank() ? "SQL" : view.title();
            editors.openVirtual(
                    tabTitle,
                    view.sql(),
                    "jakarta-sql-" + tabTitle,
                    SyntaxConstants.SYNTAX_STYLE_SQL);
        });
        jakartaEePanel.setOnAnalyze(this::analyzeJakartaEe);
        rightSideTabs.addTab("FileFilter", fileFilterPanel);
        rightSideTabs.addTab("Java", javaOutlinePanel);
        rightSideTabs.addTab("JakartaEE", jakartaEePanel);
        rightSideTabs.addChangeListener(e -> {
            if (rightSideTabs.getSelectedComponent() == javaOutlinePanel) {
                javaOutlinePanel.revealCaretInStructure();
            }
        });
        outlineTimer.setRepeats(false);

        sideSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, rightSideTabs, null);
        sideSplit.setResizeWeight(1.0);
        sideSplit.setDividerSize(0);
        sideSplit.setContinuousLayout(true);

        editorSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, editorArea, null);
        editorSplit.setResizeWeight(1.0);
        editorSplit.setDividerSize(0);
        editorSplit.setContinuousLayout(true);
        javax.swing.SwingUtilities.invokeLater(this::applyRightPane);

        mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, activityBar, editorSplit);
        mainSplit.setResizeWeight(DEFAULT_SIDEBAR_RESIZE_WEIGHT);
        mainSplit.setDividerLocation(SIDEBAR_WIDTH);

        activityBar.addChangeListener(e -> {
            syncSidebarWidthForActivityTab();
            applyRightPane();
            if (rightSideTabsOpen()) {
                refreshOutlineAndFileFilter();
            } else {
                outlineTimer.stop();
                structureRevealTimer.stop();
            }
        });

        JPanel root = new JPanel(new BorderLayout());
        root.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        root.add(mainSplit, BorderLayout.CENTER);
        root.add(statusBar, BorderLayout.SOUTH);
        setContentPane(root);
    }

    /** Widen the left pane only while Git is open; restore prior width otherwise. */
    private void syncSidebarWidthForActivityTab() {
        if (mainSplit == null) {
            return;
        }
        applyActivityBarMinimumWidth();
        boolean gitOpen = activityBar.getSelectedComponent() == gitPanel;
        if (gitOpen && !gitSidebarActive) {
            sidebarWidthBeforeGit = mainSplit.getDividerLocation();
            gitSidebarActive = true;
            applyGitColumnRatios();
        } else if (gitOpen) {
            applyGitColumnRatios();
        } else if (gitSidebarActive) {
            gitSidebarActive = false;
            if (explorerOpen() || projectOpen()) {
                applyExplorerColumnRatios();
            } else {
                mainSplit.setDividerLocation(sidebarWidthBeforeGit);
                if (searchOpen()) {
                    ensureSearchSidebarWidth();
                }
            }
        } else if (explorerOpen() || projectOpen()) {
            applyExplorerColumnRatios();
        } else if (searchOpen()) {
            ensureSearchSidebarWidth();
        }
    }

    /** Search alone uses 450px min; other tabs keep 280. */
    private void applyActivityBarMinimumWidth() {
        int minWidth = searchOpen() ? SEARCH_SIDEBAR_MIN_WIDTH : SIDEBAR_MIN_WIDTH;
        activityBar.setMinimumSize(new Dimension(minWidth, 200));
        mainSplit.revalidate();
    }

    /** Explorer can leave the pane under 450. Opening Search brings it back up. */
    private void ensureSearchSidebarWidth() {
        mainSplit.setResizeWeight(DEFAULT_SIDEBAR_RESIZE_WEIGHT);
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (mainSplit == null || !searchOpen()) {
                return;
            }
            mainSplit.setResizeWeight(DEFAULT_SIDEBAR_RESIZE_WEIGHT);
            if (mainSplit.getDividerLocation() < SEARCH_SIDEBAR_MIN_WIDTH) {
                mainSplit.setDividerLocation(SEARCH_SIDEBAR_MIN_WIDTH);
            }
        });
    }

    private boolean searchOpen() {
        return activityBar.getSelectedComponent() == searchTabs;
    }

    /** Explorer : editor : outline = 1 : 2 : 1. */
    private void applyExplorerColumnRatios() {
        if (mainSplit == null || !(explorerOpen() || projectOpen())) {
            return;
        }
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (!(explorerOpen() || projectOpen())) {
                return;
            }
            int total = mainSplit.getWidth();
            if (total <= 0) {
                javax.swing.SwingUtilities.invokeLater(this::applyExplorerColumnRatios);
                return;
            }
            mainSplit.setResizeWeight(EXPLORER_SIDEBAR_RATIO);
            mainSplit.setDividerLocation((int) Math.round(total * EXPLORER_SIDEBAR_RATIO));
            javax.swing.SwingUtilities.invokeLater(this::balanceOutlineSplit);
        });
    }

    /** CHANGES : HISTORY : FILES : editor = 1 : 1 : 1 : 3 */
    private void applyGitColumnRatios() {
        javax.swing.SwingUtilities.invokeLater(() -> {
            int total = mainSplit.getWidth();
            if (total <= 0) {
                javax.swing.SwingUtilities.invokeLater(this::applyGitColumnRatios);
                return;
            }
            mainSplit.setDividerLocation((int) Math.round(total * GIT_SIDEBAR_RATIO));
            gitPanel.balanceColumns();
        });
    }

    private void buildMenu() {
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        file.add(item("Open Folder…", KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), e -> openFolder()));
        file.add(item("Open File…", KeyStroke.getKeyStroke(KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK), e -> openFileDialog()));
        file.add(item("Go to File…", KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.CTRL_DOWN_MASK), e -> showQuickOpen()));
        recentMenu = new JMenu("Recent");
        file.add(recentMenu);
        refreshRecentMenu();
        file.addSeparator();
        file.add(item("Open in External Editor", KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.ALT_DOWN_MASK), e -> openInExternalEditor()));
        file.add(item("Configure ripgrep Path…", null, e -> configureRipgrepPath()));
        file.addSeparator();
        file.add(item("Save", KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), e -> save()));
        file.add(item("Save All", KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), e -> saveAll()));
        file.add(item("Close Editor", KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.CTRL_DOWN_MASK), e -> editors.closeActive()));
        file.addSeparator();
        file.add(item("Exit", KeyStroke.getKeyStroke(KeyEvent.VK_Q, InputEvent.CTRL_DOWN_MASK), e -> exit()));

        JMenu edit = new JMenu("Edit");
        edit.add(item("Find", KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK), e -> findReplaceBar.showFind()));
        edit.add(item("Replace", KeyStroke.getKeyStroke(KeyEvent.VK_H, InputEvent.CTRL_DOWN_MASK), e -> findReplaceBar.showReplace()));
        edit.add(item("Search in Files", KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), e -> {
            activityBar.setSelectedComponent(searchTabs);
            searchTabs.focusSearch();
        }));
        edit.add(item("Search File Extensions…", null, e -> {
            if (SearchExtensionsDialog.show(this)) {
                statusBar.setLeft("Search extensions saved");
            }
        }));

        JMenu view = new JMenu("View");
        view.add(item("Project", null, e -> activityBar.setSelectedComponent(projectPanel)));
        view.add(item("Explorer", KeyStroke.getKeyStroke(KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), e -> activityBar.setSelectedComponent(fileTree)));
        view.add(item("Search", null, e -> {
            activityBar.setSelectedComponent(searchTabs);
            searchTabs.focusSearch();
        }));
        view.add(item("New Search", null, e -> {
            activityBar.setSelectedComponent(searchTabs);
            searchTabs.addSearch();
        }));
        view.add(item("Source Control", KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), e -> {
            activityBar.setSelectedComponent(gitPanel);
            gitPanel.refresh();
        }));
        view.add(item("Refresh Explorer", KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), e -> fileTree.refresh()));
        view.addSeparator();
        rightSideTabsMenuItem = new JCheckBoxMenuItem("Right Side Tabs", rightSideTabsVisible);
        rightSideTabsMenuItem.setToolTipText("Show FileFilter / Java / JakartaEE (hidden = no outline or filter work)");
        rightSideTabsMenuItem.setAccelerator(
                KeyStroke.getKeyStroke(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK));
        rightSideTabsMenuItem.addActionListener(e -> setRightSideTabsVisible(rightSideTabsMenuItem.isSelected()));
        view.add(rightSideTabsMenuItem);
        view.addSeparator();
        view.add(item("Zoom In", KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, InputEvent.CTRL_DOWN_MASK), e -> zoomEditor(+1)));
        view.add(item("Zoom Out", KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, InputEvent.CTRL_DOWN_MASK), e -> zoomEditor(-1)));
        view.add(item("Reset Zoom", KeyStroke.getKeyStroke(KeyEvent.VK_0, InputEvent.CTRL_DOWN_MASK), e -> zoomEditor(0)));
        bindEditorZoomKeys();
        view.addSeparator();

        JMenu theme = new JMenu("UI Theme");
        JRadioButtonMenuItem darkItem = new JRadioButtonMenuItem("Dark", ThemeManager.isDark());
        JRadioButtonMenuItem lightItem = new JRadioButtonMenuItem("Light", !ThemeManager.isDark());
        ButtonGroup themeGroup = new ButtonGroup();
        themeGroup.add(darkItem);
        themeGroup.add(lightItem);
        darkItem.addActionListener(e -> ThemeManager.setMode(ThemeManager.Mode.DARK));
        lightItem.addActionListener(e -> ThemeManager.setMode(ThemeManager.Mode.LIGHT));
        theme.add(darkItem);
        theme.add(lightItem);
        theme.addSeparator();
        theme.add(item("Toggle Dark / Light", KeyStroke.getKeyStroke(KeyEvent.VK_F10, 0), e -> {
            ThemeManager.toggle();
            darkItem.setSelected(ThemeManager.isDark());
            lightItem.setSelected(!ThemeManager.isDark());
        }));
        view.add(theme);

        JMenu syntaxTheme = new JMenu("Syntax Theme");
        ButtonGroup syntaxGroup = new ButtonGroup();
        for (EditorSyntaxThemes.Id id : EditorSyntaxThemes.Id.values()) {
            JRadioButtonMenuItem syntaxItem = new JRadioButtonMenuItem(
                    id.label(), id == EditorSyntaxThemes.current());
            syntaxGroup.add(syntaxItem);
            syntaxItem.addActionListener(e -> EditorSyntaxThemes.set(id));
            syntaxTheme.add(syntaxItem);
            if (id == EditorSyntaxThemes.Id.AUTO) {
                syntaxTheme.addSeparator();
            }
        }
        view.add(syntaxTheme);

        ThemeManager.addListener(() -> {
            darkItem.setSelected(ThemeManager.isDark());
            lightItem.setSelected(!ThemeManager.isDark());
            editors.applyThemeToAll();
            statusBar.setLeft(ThemeManager.isDark() ? "UI Theme: Dark" : "UI Theme: Light");
        });
        EditorSyntaxThemes.addListener(() -> {
            editors.applyThemeToAll();
            statusBar.setLeft("Syntax Theme: " + EditorSyntaxThemes.current().label());
        });
        EditorFonts.addListener(() -> {
            editors.applyFontToAll();
            statusBar.setLeft("Editor font: " + Math.round(EditorFonts.size()) + "pt");
        });

        JMenu git = new JMenu("Git");
        git.add(item("Refresh", null, e -> gitPanel.refresh()));
        git.add(item("Initialize Repository", null, e -> initGit()));
        git.addSeparator();
        git.add(item("Create Worktree Patch…", null, e -> gitPanel.createBinaryPatchWorktree()));
        git.add(item("Create Staged Patch…", null, e -> gitPanel.createBinaryPatchStaged()));
        git.add(item("Create Commit-Range Patch…", null, e -> gitPanel.createBinaryPatchRange()));

        bar.add(file);
        bar.add(edit);
        bar.add(view);
        bar.add(git);
        setJMenuBar(bar);
    }

    private void bindActions() {
        // Ensure Ctrl+P works even when the editor text area has focus
        JPanel root = (JPanel) getContentPane();
        root.getInputMap(JPanel.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.CTRL_DOWN_MASK), "quickOpen");
        root.getActionMap().put("quickOpen", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                showQuickOpen();
            }
        });

        fileTree.setOnOpenFile(this::openFile);
        fileTree.setOnCloseFile(editors::close);
        fileTree.setOnOpenFileSet(this::openFileSet);
        fileTree.setOnFileSetsChanged(searchTabs::reloadFileSets);
        fileTree.setOnPreviewFile(this::previewOutline);
        fileTree.setOnShowFileHistory(this::showFileHistory);
        fileTree.setOnSearchDirectory(this::searchInDirectory);
        projectPanel.setOnSelectProject(this::openWorkspace);
        projectPanel.setOnOpenProjectInExplorer(() -> activityBar.setSelectedComponent(fileTree));
        projectPanel.setOnOpenProjectInSearch(this::openProjectInSearch);
        projectPanel.setOnOpenProjectQuickOpen(this::openProjectQuickOpen);
        projectPanel.setOnBrowseFolder(this::openFolderByPath);
        projectPanel.setOnForgetProject(this::forgetProject);
        projectPanel.setOnProjectNamesChanged(() -> fileTree.refreshProjects(workspaceRoot));
        searchTabs.setOnFileSetsChanged(fileTree::refreshFileSets);
        searchTabs.setActiveFileSupplier(() -> {
            CodeEditorPane editor = editors.getActiveEditor();
            if (editor == null || editor.isVirtual()) {
                return null;
            }
            return new SearchSidebar.ActiveFile(editor.getFile(), editor.getText());
        });
        searchTabs.setOpenFilesSupplier(() -> {
            java.util.ArrayList<SearchSidebar.ActiveFile> files = new java.util.ArrayList<>();
            for (Path path : editors.openDiskFiles()) {
                CodeEditorPane editor = editors.findOpen(path);
                if (editor == null || editor.isVirtual()) {
                    continue;
                }
                files.add(new SearchSidebar.ActiveFile(editor.getFile(), editor.getText()));
            }
            return files;
        });
        searchTabs.setOnOpenMatch((source, path, match) -> {
            openFile(path);
            // Defer so tree/table mouse handling does not steal focus back before highlight/scroll.
            SwingUtilities.invokeLater(() -> {
                CodeEditorPane editor = editors.getActiveEditor();
                if (editor == null || editor.isVirtual()) {
                    return;
                }
                Path opened = editor.getFile();
                if (opened == null || path == null
                        || !opened.toAbsolutePath().normalize().equals(path.toAbsolutePath().normalize())) {
                    return;
                }
                editor.highlightRange(match.lineNumber(), match.startColumn(), match.endColumn());
            });
        });
        searchTabs.setOnOpenInEditor(request -> {
            try {
                CodeEditorPane pane = editors.openVirtual(
                        request.title(), request.content(), "search-" + request.sessionKey());
                pane.keepSearchReportCopy(request.fullContent(), request.content());
                pane.highlightSearchReport(
                        request.query(),
                        request.matchCase(),
                        request.wholeWord(),
                        request.regex()
                );
                statusBar.setLeft("Showing search results as text (matches highlighted)");
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this,
                        "Failed to show search results:\n" + ex.getMessage(),
                        "Open in Editor", JOptionPane.ERROR_MESSAGE);
            }
        });
        searchTabs.setOnOpenTable(request -> {
            editors.showSearchResultsTable(
                    "search-" + request.sessionKey(),
                    request.title(),
                    request.matches(),
                    workspaceRoot,
                    request.contextLines(),
                    request.query(),
                    request.matchCase(),
                    request.wholeWord(),
                    request.regex(),
                    this::openSearchTableRow);
            statusBar.setLeft("Showing search results as table");
        });
        searchTabs.setOnReplaced(result -> {
            editors.reloadFromDisk(result.changedFiles());
            fileTree.refresh();
            gitPanel.refresh();
            statusBar.setLeft("Replaced " + result.replacements() + " occurrences in "
                    + result.filesChanged() + " files");
        });
        gitPanel.setOnOpenFile(this::openFile);
        gitPanel.setOnShowDiff((texts, staged) -> {
            // Path is already shown on GitPanel's own status line — avoid duplicating on statusBar
            editors.showGitDiff(texts, staged);
        });
        gitPanel.setOnWorkingTreeChanged(path -> {
            editors.reloadFromDisk(java.util.List.of(path));
            fileTree.refresh();
        });
        gitPanel.setOnRepositoryReset(() -> {
            editors.reloadAllFromDisk();
            fileTree.refresh();
        });
        gitPanel.getInitButton().addActionListener(e -> initGit());

        editors.setOnOpenEditorsChanged(() -> {
            fileTree.setOpenEditors(editors.openDiskFiles());
            persistOpenEditors();
        });
        fileTree.setOpenEditors(editors.openDiskFiles());
        editors.setOnActiveChanged(editor -> {
            if (editor == null) {
                return;
            }
            Path file = editor.getFile();
            String rel = workspaceRoot != null && file.startsWith(workspaceRoot)
                    ? workspaceRoot.relativize(file).toString()
                    : file.toString();
            statusBar.setRight(rel.replace('\\', '/'));
            if (!editor.isVirtual()) {
                syncFileHistoryWithEditor(file);
                fileTree.highlightOpenEditor(file);
                fileTree.reveal(file);
            }
            persistOpenEditors();
            if (rightSideTabsOpen()) {
                refreshOutlineAndFileFilter();
            }
        });
        editors.setOnTextChanged(editor -> {
            if (rightSideTabsOpen()) {
                outlineTimer.restart();
            }
        });
        structureRevealTimer.setRepeats(false);
        editors.setOnCaretLineChanged(editor -> {
            if (rightSideTabsOpen() && editor != null && !editor.isVirtual()) {
                structureRevealTimer.restart();
            }
        });
    }

    private void persistOpenEditors() {
        if (restoringOpenEditors) {
            return;
        }
        Path active = null;
        CodeEditorPane editor = editors.getActiveEditor();
        if (editor != null && !editor.isVirtual()) {
            active = editor.getFile();
        }
        OpenEditorsSession.save(editors.openDiskFiles(), active);
    }

    private void openFolder() {
        JFileChooser chooser = new JFileChooser(workspaceRoot == null ? null : workspaceRoot.toFile());
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Open Folder");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openWorkspace(chooser.getSelectedFile().toPath());
        }
    }

    /** Project tab: type a folder path instead of opening the slow folder chooser. */
    private void openFolderByPath() {
        String typed = "";
        while (true) {
            String input = promptFolderPath(typed);
            if (input == null) {
                return;
            }
            Path folder = parseExistingDirectory(input);
            if (folder != null) {
                openWorkspace(folder);
                return;
            }
            JOptionPane.showMessageDialog(this,
                    "Folder not found:\n" + input.trim(),
                    "Add Project",
                    JOptionPane.WARNING_MESSAGE);
            typed = input;
        }
    }

    private String promptFolderPath(String initial) {
        JTextField field = new JTextField(initial == null ? "" : initial, 48);
        field.setToolTipText("Folder path");
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(field, BorderLayout.CENTER);

        JOptionPane pane = new JOptionPane(
                panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
        JDialog dialog = pane.createDialog(this, "Add Project");
        field.addActionListener(e -> {
            pane.setValue(JOptionPane.OK_OPTION);
            dialog.setVisible(false);
        });
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                field.requestFocusInWindow();
                field.selectAll();
            }
        });
        dialog.setVisible(true);
        dialog.dispose();

        Object value = pane.getValue();
        if (!(value instanceof Integer choice) || choice != JOptionPane.OK_OPTION) {
            return null;
        }
        return field.getText();
    }

    private static Path parseExistingDirectory(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() >= 2
                && ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            Path path = Path.of(trimmed).toAbsolutePath().normalize();
            return Files.isDirectory(path) ? path : null;
        } catch (InvalidPathException ex) {
            return null;
        }
    }

    private void openFileDialog() {
        JFileChooser chooser = new JFileChooser(workspaceRoot == null ? null : workspaceRoot.toFile());
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openFile(chooser.getSelectedFile().toPath());
        }
    }

    private void openProjectInSearch(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return;
        }
        if (workspaceRoot == null || !workspaceRoot.equals(folder.toAbsolutePath().normalize())) {
            openWorkspace(folder);
        }
        activityBar.setSelectedComponent(searchTabs);
        searchTabs.applyProject(folder);
        searchTabs.focusSearch();
    }

    private void openProjectQuickOpen(Path folder) {
        if (folder == null || !Files.isDirectory(folder)) {
            return;
        }
        showQuickOpen(folder);
    }

    private void showQuickOpen() {
        Path initial = projectPanel.preferredProjectPath();
        if (initial == null) {
            List<Path> recent = RecentItems.folders();
            if (!recent.isEmpty()) {
                initial = recent.get(0);
            }
        }
        showQuickOpen(initial);
    }

    private void showQuickOpen(Path project) {
        if (project == null || !Files.isDirectory(project)) {
            JOptionPane.showMessageDialog(this, "Please open a folder first.",
                    "Quick Open File", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        activityBar.setSelectedComponent(fileTree);
        QuickOpenDialog dialog = new QuickOpenDialog(this, project, this::openFile);
        dialog.setVisible(true);
    }

    @SuppressWarnings("unused") // query flags retained for SearchResultsTablePanel.RowOpener
    private void openSearchTableRow(
            TableRow row, String query, boolean matchCase, boolean wholeWord, boolean regex
    ) {
        if (row == null || row.file() == null) {
            return;
        }
        openFile(row.file());
        SwingUtilities.invokeLater(() -> {
            CodeEditorPane active = editors.getActiveEditor();
            if (active == null || active.isVirtual() || active.getFile() == null
                    || !active.getFile().toAbsolutePath().normalize()
                    .equals(row.file().toAbsolutePath().normalize())) {
                return;
            }
            if (row.match() != null) {
                active.highlightRange(
                        row.match().lineNumber(), row.match().startColumn(), row.match().endColumn());
            } else {
                active.goTo(row.lineNumber(), 1);
            }
        });
    }

    private void openFile(Path path) {
        try {
            CodeEditorPane opened = editors.open(path);
            if (opened == null) {
                return;
            }
            RecentItems.rememberFile(path);
            refreshRecentMenu();
            statusBar.setLeft("Opened " + path.getFileName());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Cannot open file:\n" + ex.getMessage(),
                    "Open", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openFileSet(List<Path> files) {
        if (files == null || files.isEmpty()) {
            return;
        }
        Path lastOpened = null;
        int opened = 0;
        for (Path file : files) {
            if (file == null || !Files.isRegularFile(file)) {
                continue;
            }
            try {
                editors.open(file);
                RecentItems.rememberFile(file);
                lastOpened = file;
                opened++;
            } catch (IOException ignored) {
                // skip unreadable files
            }
        }
        refreshRecentMenu();
        fileTree.setOpenEditors(editors.openDiskFiles());
        if (lastOpened != null) {
            editors.activate(lastOpened);
            fileTree.highlightOpenEditor(lastOpened);
        }
        statusBar.setLeft("FileSet: opened " + opened + " files");
    }

    private void searchInDirectory(Path dir) {
        if (dir == null || workspaceRoot == null || !Files.isDirectory(dir)) {
            return;
        }
        String relative = WorkspaceFiles.relativize(workspaceRoot, dir);
        if (".".equals(relative)) {
            relative = "";
        }
        activityBar.setSelectedComponent(searchTabs);
        searchTabs.searchInDirectory(relative);
    }

    private void showFileHistory(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return;
        }
        if (gitService == null || !gitService.isRepository()) {
            JOptionPane.showMessageDialog(this,
                    "No Git repository.",
                    "File History",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (gitService.toRepoRelativePath(path) == null) {
            JOptionPane.showMessageDialog(this,
                    "This file is outside the repository.",
                    "File History",
                    JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        showFileHistoryPanel(path);
    }

    private void showFileHistoryPanel(Path path) {
        fileHistoryPanel.showFile(gitService, path, true);
        fileHistoryVisible = true;
        applyRightPane();
    }

    /** While the history panel is open, follow the active editor file (list only, no auto-diff). */
    private void syncFileHistoryWithEditor(Path path) {
        if (!fileHistoryVisible || path == null || !Files.isRegularFile(path)) {
            return;
        }
        if (gitService == null || !gitService.isRepository()) {
            fileHistoryPanel.showUnavailable(path, "No Git repository");
            return;
        }
        if (gitService.toRepoRelativePath(path) == null) {
            fileHistoryPanel.showUnavailable(path, "File is outside the repository");
            return;
        }
        fileHistoryPanel.showFile(gitService, path, false);
    }

    private boolean explorerOpen() {
        return activityBar.getSelectedComponent() == fileTree;
    }

    private boolean projectOpen() {
        return activityBar.getSelectedComponent() == projectPanel;
    }

    /** FileFilter / Java / JakartaEE: shown for Explorer and Search when the user left them on. */
    private boolean rightSideTabsOpen() {
        return rightSideTabsVisible && (explorerOpen() || searchOpen());
    }

    private void setRightSideTabsVisible(boolean visible) {
        if (rightSideTabsVisible == visible) {
            return;
        }
        rightSideTabsVisible = visible;
        PREFS.putBoolean(KEY_RIGHT_SIDE_TABS, visible);
        if (rightSideTabsMenuItem != null) {
            rightSideTabsMenuItem.setSelected(visible);
        }
        if (!visible) {
            outlineTimer.stop();
            structureRevealTimer.stop();
            // Cancel in-flight outline / Jakarta work and drop panel state.
            outlineGeneration++;
            jakartaGeneration++;
            fileFilterPanel.showMessage("Hidden");
            javaOutlinePanel.showMessage("Hidden");
            jakartaEePanel.showMessage("Hidden");
            jakartaEePanel.setAnalyzeEnabled(true);
        }
        applyRightPane();
        if (rightSideTabsOpen()) {
            refreshOutlineAndFileFilter();
            statusBar.setLeft("Right side tabs shown");
        } else if (!visible) {
            statusBar.setLeft("Right side tabs hidden");
        }
    }

    /** Right tabs while Explorer or Search is selected. History stays if it was opened. */
    private void applyRightPane() {
        if (editorSplit == null) {
            return;
        }
        boolean showRightTabs = rightSideTabsOpen();
        if (!showRightTabs && !fileHistoryVisible) {
            editorSplit.setRightComponent(null);
            editorSplit.setDividerSize(0);
            editorSplit.setDividerLocation(1.0);
            return;
        }
        editorSplit.setDividerSize(6);
        if (showRightTabs && fileHistoryVisible) {
            sideSplit.setTopComponent(rightSideTabs);
            sideSplit.setBottomComponent(fileHistoryPanel);
            sideSplit.setDividerSize(6);
            editorSplit.setResizeWeight(2.0 / 3.0);
            editorSplit.setRightComponent(sideSplit);
            javax.swing.SwingUtilities.invokeLater(() -> {
                if (explorerOpen() || projectOpen()) {
                    applyExplorerColumnRatios();
                } else {
                    balanceOutlineSplit();
                }
                balanceFileHistorySplit();
            });
            return;
        }
        if (showRightTabs) {
            editorSplit.setResizeWeight(2.0 / 3.0);
            editorSplit.setRightComponent(rightSideTabs);
            javax.swing.SwingUtilities.invokeLater(() -> {
                if (explorerOpen() || projectOpen()) {
                    applyExplorerColumnRatios();
                } else {
                    balanceOutlineSplit();
                }
            });
            return;
        }
        editorSplit.setResizeWeight(1.0);
        editorSplit.setRightComponent(fileHistoryPanel);
        javax.swing.SwingUtilities.invokeLater(this::balanceOutlineSplit);
    }

    private void balanceOutlineSplit() {
        if (editorSplit == null || editorSplit.getRightComponent() == null) {
            return;
        }
        int total = editorSplit.getWidth();
        if (total <= 0) {
            javax.swing.SwingUtilities.invokeLater(this::balanceOutlineSplit);
            return;
        }
        if (rightSideTabsOpen()) {
            // Right pane is editor+tabs = 3 parts; tabs are 1 of those.
            editorSplit.setDividerLocation(2.0 / 3.0);
            return;
        }
        int sideWidth = Math.min(360, Math.max(260, total / 4));
        editorSplit.setDividerLocation(total - sideWidth);
    }

    private void balanceFileHistorySplit() {
        if (!fileHistoryVisible || sideSplit == null) {
            return;
        }
        int total = sideSplit.getHeight();
        if (total <= 0) {
            javax.swing.SwingUtilities.invokeLater(this::balanceFileHistorySplit);
            return;
        }
        sideSplit.setDividerLocation(Math.max(120, total / 2));
    }

    private void hideFileHistoryPanel() {
        fileHistoryVisible = false;
        fileHistoryPanel.clear();
        if (sideSplit != null) {
            sideSplit.setBottomComponent(null);
            sideSplit.setDividerSize(0);
        }
        applyRightPane();
    }

    private void refreshOutlineAndFileFilter() {
        if (!rightSideTabsOpen()) {
            return;
        }
        refreshOutline();
        refreshFileFilter();
    }

    private void refreshOutline() {
        if (!rightSideTabsOpen()) {
            return;
        }
        outlineGeneration++;
        CodeEditorPane editor = editors.getActiveEditor();
        if (editor == null || editor.isVirtual()) {
            javaOutlinePanel.showMessage("Open a file");
            return;
        }
        showOutlineFor(editor.getFile(), editor.getText());
    }

    private void refreshFileFilter() {
        if (!rightSideTabsOpen()) {
            return;
        }
        CodeEditorPane editor = editors.getActiveEditor();
        if (editor == null || editor.isVirtual()) {
            fileFilterPanel.showMessage("Open a file");
            return;
        }
        showFileFilterFor(editor.getFile(), editor.getText());
    }

    /** Shows the outline / FileFilter as soon as a file is clicked, before the editor tab opens. */
    private void previewOutline(Path path) {
        if (!rightSideTabsOpen() || path == null) {
            return;
        }
        String name = path.getFileName() == null ? "" : path.getFileName().toString();
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        CodeEditorPane open = editors.findOpen(path);
        if (!lower.endsWith(".java")) {
            outlineGeneration++;
            javaOutlinePanel.showMessage(lower.endsWith(".xhtml") || lower.endsWith(".xml")
                    ? "Outline is for Java files"
                    : "Not a Java file");
            if (open != null) {
                showFileFilterFor(path, open.getText());
            } else {
                previewFileFilterFromDisk(path);
            }
            return;
        }
        if (open != null) {
            outlineGeneration++;
            showOutlineFor(path, open.getText());
            showFileFilterFor(path, open.getText());
            return;
        }
        final int generation = ++outlineGeneration;
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                try {
                    String text = SearchService.readText(path);
                    return text == null ? "" : text;
                } catch (IOException ex) {
                    return "";
                }
            }

            @Override
            protected void done() {
                if (generation != outlineGeneration) {
                    return;
                }
                try {
                    String text = get();
                    showOutlineFor(path, text);
                    showFileFilterFor(path, text);
                } catch (Exception ignored) {
                    javaOutlinePanel.showMessage("Unable to show outline");
                    fileFilterPanel.showMessage("Unable to show filter");
                }
            }
        }.execute();
    }

    private void previewFileFilterFromDisk(Path path) {
        final int generation = ++outlineGeneration;
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                try {
                    String text = SearchService.readText(path);
                    return text == null ? "" : text;
                } catch (IOException ex) {
                    return "";
                }
            }

            @Override
            protected void done() {
                if (generation != outlineGeneration) {
                    return;
                }
                try {
                    showFileFilterFor(path, get());
                } catch (Exception ignored) {
                    fileFilterPanel.showMessage("Unable to show filter");
                }
            }
        }.execute();
    }

    private void showOutlineFor(Path path, String source) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString();
        javaOutlinePanel.showSource(name, source == null ? "" : source);
    }

    private void showFileFilterFor(Path path, String source) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString();
        fileFilterPanel.showSource(name, source == null ? "" : source);
    }

    private void analyzeJakartaEe() {
        if (!rightSideTabsOpen()) {
            return;
        }
        CodeEditorPane editor = editors.getActiveEditor();
        if (editor == null || editor.isVirtual()) {
            jakartaGeneration++;
            jakartaEePanel.showMessage("Open a file");
            return;
        }
        Path path = editor.getFile();
        final int generation = ++jakartaGeneration;
        final String label = path.getFileName() == null ? path.toString() : path.getFileName().toString();
        jakartaEePanel.setAnalyzeEnabled(false);
        jakartaEePanel.showMessage("Analyzing…");
        new SwingWorker<JakartaModel, Void>() {
            @Override
            protected JakartaModel doInBackground() throws Exception {
                Path root = JakartaProjectIndex.resolveProjectRoot(path);
                return JakartaProjectIndex.build(root);
            }

            @Override
            protected void done() {
                jakartaEePanel.setAnalyzeEnabled(true);
                if (generation != jakartaGeneration) {
                    return;
                }
                try {
                    jakartaEePanel.showView(get(), path, label);
                } catch (Exception ex) {
                    jakartaEePanel.showMessage("Unable to analyze JakartaEE");
                }
            }
        }.execute();
    }

    private void openInExternalEditor() {
        Path path = activeDiskFile();
        if (path == null) {
            JOptionPane.showMessageDialog(this, "No file is open.",
                    "Open in External Editor", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        try {
            ExternalOpener.open(path);
            statusBar.setLeft("Opened in external app: " + path.getFileName());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                    "Could not open in external app:\n" + ex.getMessage(),
                    "Open in External Editor", JOptionPane.ERROR_MESSAGE);
        }
    }

    private Path activeDiskFile() {
        CodeEditorPane editor = editors.getActiveEditor();
        if (editor == null || editor.isVirtual()) {
            return null;
        }
        Path path = editor.getFile();
        return Files.isRegularFile(path) ? path : null;
    }

    private void configureRipgrepPath() {
        Path found = RipgrepLocator.resolve();
        String configured = RipgrepLocator.configuredPath();
        StringBuilder message = new StringBuilder();
        message.append("Choose ripgrep for Search in Files (not bundled).\n");
        message.append("If unset, looks next to the jar / working folder, then on PATH.\n");
        message.append("If not found, falls back to the built-in Java search.\n\n");
        message.append("Current: ").append(found == null ? "not found" : found.toString());
        if (!configured.isBlank()) {
            message.append("\nConfigured: ").append(configured);
        }
        Object[] options = configured.isBlank()
                ? new Object[]{"Select File…", "Cancel"}
                : new Object[]{"Select File…", "Clear Setting", "Cancel"};
        int choice = JOptionPane.showOptionDialog(
                this,
                message.toString(),
                "ripgrep Path",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE,
                null,
                options,
                options[0]
        );
        if (choice == 0) {
            chooseRipgrepExecutable();
        } else if (choice == 1 && !configured.isBlank()) {
            RipgrepLocator.setConfiguredPath(null);
            statusBar.setLeft("Cleared configured ripgrep path");
        }
    }

    private void chooseRipgrepExecutable() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(RipgrepLocator.isWindowsOs() ? "Select rg.exe" : "Select rg");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        Path current = RipgrepLocator.resolve();
        if (current != null) {
            chooser.setSelectedFile(current.toFile());
            if (current.getParent() != null) {
                chooser.setCurrentDirectory(current.getParent().toFile());
            }
        }
        if (RipgrepLocator.isWindowsOs()) {
            chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("rg.exe", "exe"));
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path selected = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        if (!Files.isRegularFile(selected)) {
            JOptionPane.showMessageDialog(this, "Please select a valid file.",
                    "ripgrep Path", JOptionPane.WARNING_MESSAGE);
            return;
        }
        RipgrepLocator.setConfiguredPath(selected.toString());
        statusBar.setLeft("ripgrep: " + selected);
    }

    private void refreshRecentMenu() {
        projectPanel.refreshProjects(workspaceRoot);
        fileTree.refreshProjects(workspaceRoot);
        if (recentMenu == null) {
            return;
        }
        recentMenu.removeAll();

        List<Path> folders = RecentItems.folders();
        List<Path> files = RecentItems.files();

        if (folders.isEmpty() && files.isEmpty()) {
            JMenuItem empty = new JMenuItem("(No recent items)");
            empty.setEnabled(false);
            recentMenu.add(empty);
            return;
        }

        if (!folders.isEmpty()) {
            JMenuItem header = new JMenuItem("Folders");
            header.setEnabled(false);
            recentMenu.add(header);
            for (Path folder : folders) {
                JMenuItem item = new JMenuItem(recentLabel(folder, true));
                item.setToolTipText(folder.toString());
                item.addActionListener(e -> openRecentFolder(folder));
                recentMenu.add(item);
            }
        }

        if (!files.isEmpty()) {
            if (!folders.isEmpty()) {
                recentMenu.addSeparator();
            }
            JMenuItem header = new JMenuItem("Files");
            header.setEnabled(false);
            recentMenu.add(header);
            for (Path file : files) {
                JMenuItem item = new JMenuItem(recentLabel(file, false));
                item.setToolTipText(file.toString());
                item.addActionListener(e -> openRecentFile(file));
                recentMenu.add(item);
            }
        }

        recentMenu.addSeparator();
        recentMenu.add(item("Clear Recent", null, e -> {
            RecentItems.clear();
            refreshRecentMenu();
            statusBar.setLeft("Recent items cleared");
        }));
    }

    private void openRecentFolder(Path folder) {
        if (!Files.isDirectory(folder)) {
            JOptionPane.showMessageDialog(this, "Folder not found:\n" + folder,
                    "Recent", JOptionPane.WARNING_MESSAGE);
            refreshRecentMenu();
            return;
        }
        openWorkspace(folder);
    }

    private void openRecentFile(Path file) {
        if (!Files.isRegularFile(file)) {
            JOptionPane.showMessageDialog(this, "File not found:\n" + file,
                    "Recent", JOptionPane.WARNING_MESSAGE);
            refreshRecentMenu();
            return;
        }
        Path parent = file.getParent();
        if (workspaceRoot == null && parent != null) {
            openWorkspace(parent);
        }
        openFile(file);
    }

    private static String recentLabel(Path path, boolean folder) {
        String name = path.getFileName() != null ? path.getFileName().toString() : path.toString();
        Path parent = path.getParent();
        String parentText = parent == null ? "" : parent.toString();
        if (parentText.length() > 48) {
            parentText = "…" + parentText.substring(parentText.length() - 47);
        }
        return folder ? name + "  —  " + parentText : name + "  —  " + parentText;
    }

    private void zoomEditor(int delta) {
        if (delta > 0) {
            EditorFonts.increase();
        } else if (delta < 0) {
            EditorFonts.decrease();
        } else {
            EditorFonts.reset();
        }
    }

    private void bindEditorZoomKeys() {
        JRootPane root = getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_ADD, InputEvent.CTRL_DOWN_MASK), "editorZoomIn");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
                "editorZoomIn");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_SUBTRACT, InputEvent.CTRL_DOWN_MASK), "editorZoomOut");
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_NUMPAD0, InputEvent.CTRL_DOWN_MASK), "editorZoomReset");
        root.getActionMap().put("editorZoomIn", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                zoomEditor(+1);
            }
        });
        root.getActionMap().put("editorZoomOut", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                zoomEditor(-1);
            }
        });
        root.getActionMap().put("editorZoomReset", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                zoomEditor(0);
            }
        });
    }

    private void save() {
        try {
            if (editors.saveActive()) {
                statusBar.setLeft("Saved");
                gitPanel.refresh();
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Save", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveAll() {
        try {
            editors.saveAll();
            statusBar.setLeft("Saved all");
            gitPanel.refresh();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Save All", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void reconnectGit() {
        hideFileHistoryPanel();
        gitPanel.clear();
        if (workspaceRoot == null) {
            return;
        }
        try {
            gitService = GitService.open(workspaceRoot);
            if (gitService != null) {
                gitPanel.bind(gitService);
                statusBar.setLeft("Git: " + gitService.currentBranch());
            } else {
                statusBar.setLeft("Folder opened (not a git repo)");
            }
        } catch (Exception ex) {
            statusBar.setLeft("Git open failed: " + ex.getMessage());
        }
    }

    private void initGit() {
        if (workspaceRoot == null) {
            JOptionPane.showMessageDialog(this, "Open a folder first.");
            return;
        }
        if (gitService != null && gitService.isRepository()) {
            JOptionPane.showMessageDialog(this, "Already a Git repository.",
                    "Git Init", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        try {
            gitService = GitService.init(workspaceRoot);
            gitPanel.bind(gitService);
            statusBar.setLeft("Initialized git repository");
            activityBar.setSelectedComponent(gitPanel);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Git Init", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void exit() {
        try {
            editors.saveAll();
        } catch (IOException ignored) {
            // still exit
        }
        persistOpenEditors();
        gitPanel.clear();
        gitService = null;
        dispose();
        System.exit(0);
    }

    private static JMenuItem item(String text, KeyStroke stroke, java.util.function.Consumer<ActionEvent> handler) {
        JMenuItem item = new JMenuItem(new AbstractAction(text) {
            @Override
            public void actionPerformed(ActionEvent e) {
                handler.accept(e);
            }
        });
        if (stroke != null) {
            item.setAccelerator(stroke);
        }
        return item;
    }
}
