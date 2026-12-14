package com.jcode.ui.editor;

import com.jcode.model.DiffTexts;
import com.jcode.service.ExternalOpener;
import com.jcode.model.SearchMatch;
import com.jcode.ui.git.DiffViewerPanel;
import com.jcode.ui.search.SearchResultsTablePanel;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTabbedPane;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public final class EditorTabManager {

    private final JTabbedPane tabs = new JTabbedPane();
    private final Map<Path, CodeEditorPane> openEditors = new HashMap<>();
    private DiffViewerPanel diffViewer;
    private final Map<String, SearchResultsTablePanel> searchTables = new java.util.LinkedHashMap<>();
    private Consumer<CodeEditorPane> onActiveChanged = e -> {
    };
    private Consumer<CodeEditorPane> onTextChanged = e -> {
    };
    private Consumer<CodeEditorPane> onCaretLineChanged = e -> {
    };
    private Runnable onOpenEditorsChanged = () -> {
    };

    public EditorTabManager() {
        tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        tabs.addChangeListener(e -> {
            CodeEditorPane active = getActiveEditor();
            if (active != null) {
                onActiveChanged.accept(active);
            }
        });
        installTabContextMenu();
    }

    public JTabbedPane getComponent() {
        return tabs;
    }

    public void setOnActiveChanged(Consumer<CodeEditorPane> onActiveChanged) {
        this.onActiveChanged = onActiveChanged;
    }

    public void setOnTextChanged(Consumer<CodeEditorPane> onTextChanged) {
        this.onTextChanged = onTextChanged != null ? onTextChanged : e -> {
        };
    }

    public void setOnCaretLineChanged(Consumer<CodeEditorPane> onCaretLineChanged) {
        this.onCaretLineChanged = onCaretLineChanged != null ? onCaretLineChanged : e -> {
        };
    }

    public void setOnOpenEditorsChanged(Runnable onOpenEditorsChanged) {
        this.onOpenEditorsChanged = onOpenEditorsChanged != null ? onOpenEditorsChanged : () -> {
        };
    }

    /** Non-virtual open files in editor-tab order. */
    public List<Path> openDiskFiles() {
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            CodeEditorPane editor = editorAt(i);
            if (editor != null && !editor.isVirtual()) {
                files.add(editor.getFile());
            }
        }
        return List.copyOf(files);
    }

    public CodeEditorPane findOpen(Path file) {
        if (file == null) {
            return null;
        }
        return openEditors.get(file.toAbsolutePath().normalize());
    }

    public CodeEditorPane open(Path file) throws IOException {
        return openNew(file, -1);
    }

    private CodeEditorPane openNew(Path file, int index) throws IOException {
        Path key = file.toAbsolutePath().normalize();
        CodeEditorPane existing = openEditors.get(key);
        if (existing != null) {
            tabs.setSelectedComponent(existing.getComponent());
            return existing;
        }
        CodeEditorPane editor = new CodeEditorPane(key);
        editor.setOnTextChanged(() -> {
            if (getActiveEditor() == editor) {
                onTextChanged.accept(editor);
            }
        });
        editor.setOnCaretLineChanged(line -> {
            if (getActiveEditor() == editor) {
                onCaretLineChanged.accept(editor);
            }
        });
        openEditors.put(key, editor);
        String title = tabTitle(editor);
        if (index < 0 || index > tabs.getTabCount()) {
            tabs.addTab(title, editor.getComponent());
        } else {
            tabs.insertTab(title, null, editor.getComponent(), null, index);
        }
        int at = tabs.indexOfComponent(editor.getComponent());
        tabs.setTabComponentAt(at, createTabHeader(title, () -> closeEditor(editor)));
        tabs.setSelectedComponent(editor.getComponent());
        onOpenEditorsChanged.run();
        return editor;
    }

    /**
     * Shows a Git diff in the wide editor area (reuses one Diff tab).
     */
    public void showGitDiff(DiffTexts texts, boolean staged) {
        if (texts == null) {
            return;
        }
        String title = diffTabTitle(texts, staged);
        if (diffViewer == null) {
            diffViewer = new DiffViewerPanel();
            tabs.addTab(title, diffViewer);
            int index = tabs.indexOfComponent(diffViewer);
            tabs.setTabComponentAt(index, createTabHeader(title, this::closeDiffTab));
        } else {
            int index = tabs.indexOfComponent(diffViewer);
            if (index < 0) {
                tabs.addTab(title, diffViewer);
                index = tabs.indexOfComponent(diffViewer);
                tabs.setTabComponentAt(index, createTabHeader(title, this::closeDiffTab));
            } else {
                updateTabHeaderTitle(index, title);
            }
        }
        diffViewer.showDiff(texts);
        tabs.setSelectedComponent(diffViewer);
    }

    /**
     * Shows search hits in a table tab in the editor area.
     * {@code key} keeps one table per search; a new key opens another tab.
     */
    public void showSearchResultsTable(
            String key,
            String title,
            java.util.List<SearchMatch> matches,
            java.nio.file.Path workspaceRoot,
            int contextLines,
            String query,
            boolean matchCase,
            boolean wholeWord,
            boolean regex,
            SearchResultsTablePanel.RowOpener onOpenRow
    ) {
        String id = key == null || key.isBlank() ? "search" : key;
        SearchResultsTablePanel panel = searchTables.get(id);
        if (panel == null || tabs.indexOfComponent(panel) < 0) {
            panel = new SearchResultsTablePanel();
            searchTables.put(id, panel);
            tabs.addTab(title, panel);
            int index = tabs.indexOfComponent(panel);
            SearchResultsTablePanel closing = panel;
            tabs.setTabComponentAt(index, createTabHeader(title, () -> closeSearchTable(closing)));
        } else {
            updateTabHeaderTitle(tabs.indexOfComponent(panel), title);
        }
        panel.setOnOpenRow(onOpenRow);
        panel.setSearchContext(query, matchCase, wholeWord, regex);
        panel.setMatches(matches, workspaceRoot, contextLines);
        tabs.setSelectedComponent(panel);
    }

    /**
     * Opens (or refreshes) a virtual text tab (copyable), e.g. Search Results.
     * {@code keyName} is a stable id so each search keeps its own tab.
     */
    public CodeEditorPane openVirtual(String title, String content, String keyName) {
        return openVirtual(title, content, keyName, SyntaxConstants.SYNTAX_STYLE_NONE);
    }

    public CodeEditorPane openVirtual(String title, String content, String keyName, String syntaxStyle) {
        String safe = keyName == null || keyName.isBlank() ? "search-results" : keyName;
        safe = safe.replaceAll("[^A-Za-z0-9._-]", "_");
        String style = syntaxStyle == null ? SyntaxConstants.SYNTAX_STYLE_NONE : syntaxStyle;
        String ext = SyntaxConstants.SYNTAX_STYLE_SQL.equals(style) ? ".sql" : ".txt";
        Path key = Path.of(System.getProperty("java.io.tmpdir"), "jcode-virtual", safe + ext);
        CodeEditorPane existing = openEditors.get(key);
        if (existing != null) {
            existing.replaceContent(content);
            int index = tabs.indexOfComponent(existing.getComponent());
            if (index >= 0) {
                updateTabHeaderTitle(index, title);
            }
            tabs.setSelectedComponent(existing.getComponent());
            existing.getTextArea().requestFocusInWindow();
            return existing;
        }
        CodeEditorPane editor = CodeEditorPane.virtual(title, key, content, style);
        openEditors.put(key, editor);
        tabs.addTab(title, editor.getComponent());
        int index = tabs.indexOfComponent(editor.getComponent());
        tabs.setTabComponentAt(index, createTabHeader(title, () -> closeEditor(editor)));
        tabs.setSelectedComponent(editor.getComponent());
        editor.getTextArea().requestFocusInWindow();
        return editor;
    }

    public CodeEditorPane getActiveEditor() {
        var selected = tabs.getSelectedComponent();
        if (selected == null) {
            return null;
        }
        return findByComponent(selected);
    }

    public boolean saveActive() throws IOException {
        CodeEditorPane editor = getActiveEditor();
        if (editor == null) {
            return false;
        }
        editor.save();
        refreshTabTitle(editor);
        return true;
    }

    public void saveAll() throws IOException {
        for (CodeEditorPane editor : openEditors.values()) {
            if (editor.isDirty()) {
                editor.save();
                refreshTabTitle(editor);
            }
        }
    }

    public boolean closeActive() {
        if (tabs.getSelectedComponent() == diffViewer) {
            closeDiffTab();
            return true;
        }
        if (tabs.getSelectedComponent() instanceof SearchResultsTablePanel table) {
            closeSearchTable(table);
            return true;
        }
        CodeEditorPane editor = getActiveEditor();
        return editor == null || closeEditor(editor);
    }

    /** Closes the editor tab for {@code file} if open. */
    public boolean close(Path file) {
        CodeEditorPane editor = findOpen(file);
        return editor == null || closeEditor(editor);
    }

    /** Selects an already-open editor tab. */
    public boolean activate(Path file) {
        CodeEditorPane editor = findOpen(file);
        if (editor == null) {
            return false;
        }
        tabs.setSelectedComponent(editor.getComponent());
        return true;
    }

    public void refreshDirtyIndicators() {
        openEditors.values().forEach(this::refreshTabTitle);
    }

    public void applyThemeToAll() {
        openEditors.values().forEach(CodeEditorPane::applyEditorTheme);
        if (diffViewer != null) {
            diffViewer.applyTheme();
        }
    }

    public void applyFontToAll() {
        openEditors.values().forEach(CodeEditorPane::applyEditorFont);
    }

    /** Reload open editors whose files were changed on disk (e.g. after replace-all). */
    public void reloadFromDisk(Iterable<Path> files) {
        for (Path file : files) {
            Path key = file.toAbsolutePath().normalize();
            CodeEditorPane editor = openEditors.get(key);
            if (editor == null || editor.isVirtual()) {
                continue;
            }
            try {
                editor.reloadFromDisk();
                refreshTabTitle(editor);
            } catch (IOException ignored) {
                // leave buffer as-is
            }
        }
    }

    /** Reload every non-virtual open editor from disk (e.g. after git reset --hard). */
    public void reloadAllFromDisk() {
        for (CodeEditorPane editor : List.copyOf(openEditors.values())) {
            if (editor.isVirtual()) {
                continue;
            }
            try {
                editor.reloadFromDisk();
                refreshTabTitle(editor);
            } catch (IOException ignored) {
                // leave buffer as-is
            }
        }
    }

    private void installTabContextMenu() {
        tabs.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowPopup(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowPopup(e);
            }

            private void maybeShowPopup(MouseEvent e) {
                if (!e.isPopupTrigger()) {
                    return;
                }
                int index = tabs.indexAtLocation(e.getX(), e.getY());
                if (index < 0) {
                    return;
                }
                tabs.setSelectedIndex(index);
                showTabMenu(e.getComponent(), e.getX(), e.getY(), index);
            }
        });
    }

    private void showTabMenu(Component invoker, int x, int y, int index) {
        Component component = tabs.getComponentAt(index);
        if (component == diffViewer || component instanceof SearchResultsTablePanel) {
            JPopupMenu menu = new JPopupMenu();
            JMenuItem close = new JMenuItem("Close");
            close.addActionListener(e -> {
                if (component == diffViewer) {
                    closeDiffTab();
                } else {
                    closeSearchTable((SearchResultsTablePanel) component);
                }
            });
            menu.add(close);
            menu.show(invoker, x, y);
            return;
        }

        CodeEditorPane editor = editorAt(index);
        if (editor == null) {
            return;
        }

        JPopupMenu menu = new JPopupMenu();
        JMenuItem close = new JMenuItem("Close");
        JMenuItem closeOthers = new JMenuItem("Close Others");
        JMenuItem closeAll = new JMenuItem("Close All");
        JMenuItem closeRight = new JMenuItem("Close to the Right");
        JMenuItem openExternal = new JMenuItem("Open in External Editor");

        close.addActionListener(e -> closeEditor(editor));
        closeOthers.addActionListener(e -> closeOthers(editor));
        closeAll.addActionListener(e -> closeAll());
        closeRight.addActionListener(e -> closeToTheRight(index));
        openExternal.addActionListener(e -> openExternally(editor));
        boolean diskFile = !editor.isVirtual() && Files.isRegularFile(editor.getFile());
        openExternal.setEnabled(diskFile);

        closeOthers.setEnabled(tabs.getTabCount() > 1);
        closeAll.setEnabled(tabs.getTabCount() > 0);
        closeRight.setEnabled(index < tabs.getTabCount() - 1);

        menu.add(close);
        menu.addSeparator();
        menu.add(closeOthers);
        menu.add(closeRight);
        menu.add(closeAll);
        menu.addSeparator();
        menu.add(openExternal);
        menu.show(invoker, x, y);
    }

    private void openExternally(CodeEditorPane editor) {
        if (editor == null || editor.isVirtual()) {
            return;
        }
        try {
            ExternalOpener.open(editor.getFile());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(tabs,
                    "Could not open with external app:\n" + ex.getMessage(),
                    "Open in External Editor", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void closeDiffTab() {
        if (diffViewer == null) {
            return;
        }
        tabs.remove(diffViewer);
        diffViewer.clear();
    }

    private void closeSearchTable(SearchResultsTablePanel panel) {
        if (panel == null) {
            return;
        }
        int index = tabs.indexOfComponent(panel);
        if (index >= 0) {
            tabs.remove(index);
        }
        searchTables.values().remove(panel);
        panel.setMatches(java.util.List.of(), null, 0);
    }

    private boolean closeEditor(CodeEditorPane editor) {
        if (!editor.isVirtual() && editor.isDirty()) {
            int choice = JOptionPane.showConfirmDialog(
                    tabs,
                    editor.displayName() + " — save changes?",
                    "Unsaved Changes",
                    JOptionPane.YES_NO_CANCEL_OPTION
            );
            if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) {
                return false;
            }
            if (choice == JOptionPane.YES_OPTION) {
                try {
                    editor.save();
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(tabs, "Save failed: " + ex.getMessage());
                    return false;
                }
            }
        }
        tabs.remove(editor.getComponent());
        openEditors.remove(editor.getFile());
        onOpenEditorsChanged.run();
        return true;
    }

    private void closeOthers(CodeEditorPane keep) {
        List<CodeEditorPane> toClose = new ArrayList<>();
        for (CodeEditorPane editor : openEditors.values()) {
            if (editor != keep) {
                toClose.add(editor);
            }
        }
        for (CodeEditorPane editor : toClose) {
            if (!closeEditor(editor)) {
                break;
            }
        }
    }

    private void closeAll() {
        List<CodeEditorPane> snapshot = new ArrayList<>(openEditors.values());
        for (CodeEditorPane editor : snapshot) {
            if (!closeEditor(editor)) {
                break;
            }
        }
        closeDiffTab();
        for (SearchResultsTablePanel panel : List.copyOf(searchTables.values())) {
            closeSearchTable(panel);
        }
    }

    private void closeToTheRight(int fromIndex) {
        List<CodeEditorPane> toClose = new ArrayList<>();
        for (int i = fromIndex + 1; i < tabs.getTabCount(); i++) {
            CodeEditorPane editor = editorAt(i);
            if (editor != null) {
                toClose.add(editor);
            }
        }
        for (CodeEditorPane editor : toClose) {
            if (!closeEditor(editor)) {
                break;
            }
        }
    }

    private CodeEditorPane editorAt(int index) {
        if (index < 0 || index >= tabs.getTabCount()) {
            return null;
        }
        return findByComponent(tabs.getComponentAt(index));
    }

    private CodeEditorPane findByComponent(Component component) {
        return openEditors.values().stream()
                .filter(e -> e.getComponent() == component)
                .findFirst()
                .orElse(null);
    }

    private void refreshTabTitle(CodeEditorPane editor) {
        int index = tabs.indexOfComponent(editor.getComponent());
        if (index >= 0) {
            updateTabHeaderTitle(index, tabTitle(editor));
        }
    }

    private void updateTabHeaderTitle(int index, String title) {
        tabs.setTitleAt(index, title);
        Component header = tabs.getTabComponentAt(index);
        if (header instanceof TabHeader tabHeader) {
            tabHeader.setTitle(title);
        } else if (header == null) {
            Component content = tabs.getComponentAt(index);
            Runnable closer;
            if (content == diffViewer) {
                closer = this::closeDiffTab;
            } else if (content instanceof SearchResultsTablePanel table) {
                closer = () -> closeSearchTable(table);
            } else {
                CodeEditorPane editor = findByComponent(content);
                closer = editor == null ? () -> {
                } : () -> closeEditor(editor);
            }
            tabs.setTabComponentAt(index, createTabHeader(title, closer));
        }
    }

    private TabHeader createTabHeader(String title, Runnable onClose) {
        return new TabHeader(title, onClose);
    }

    private static String tabTitle(CodeEditorPane editor) {
        String name = editor.displayName();
        return editor.isDirty() ? name + " ●" : name;
    }

    private static String diffTabTitle(DiffTexts texts, boolean staged) {
        String name = Path.of(texts.path()).getFileName().toString();
        return (staged ? "Diff (staged): " : "Diff: ") + name;
    }

    private static final class TabHeader extends JPanel {
        private final JLabel titleLabel = new JLabel();

        TabHeader(String title, Runnable onClose) {
            super(new FlowLayout(FlowLayout.LEFT, 4, 0));
            setOpaque(false);
            titleLabel.setText(title);
            titleLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 2));
            add(titleLabel);

            JButton close = new CloseTabButton();
            close.setToolTipText("Close");
            close.addActionListener(e -> onClose.run());
            add(close);
        }

        void setTitle(String title) {
            titleLabel.setText(title);
        }
    }

    private static final class CloseTabButton extends JButton {
        CloseTabButton() {
            setPreferredSize(new Dimension(16, 16));
            setMinimumSize(new Dimension(16, 16));
            setMaximumSize(new Dimension(16, 16));
            setFocusable(false);
            setBorder(BorderFactory.createEmptyBorder());
            setContentAreaFilled(false);
            setOpaque(false);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    setOpaque(true);
                    setBackground(new Color(180, 180, 180, 120));
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    setOpaque(false);
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setStroke(new BasicStroke(1.4f));
            g2.setColor(getModel().isRollover() ? Color.DARK_GRAY : new Color(100, 100, 100));
            int pad = 4;
            int w = getWidth();
            int h = getHeight();
            g2.drawLine(pad, pad, w - pad - 1, h - pad - 1);
            g2.drawLine(w - pad - 1, pad, pad, h - pad - 1);
            g2.dispose();
        }
    }
}
