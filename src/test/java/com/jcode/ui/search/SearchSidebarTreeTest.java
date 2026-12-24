package com.jcode.ui.search;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.model.SearchMatch;
import org.junit.jupiter.api.Test;

import javax.swing.JButton;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A search used to reload an empty tree (which collapses the hidden root) and then
 * expand file nodes while they were still leaves. {@code expandPath} ignores leaves
 * and does not open the root, so the model held every hit while {@code getRowCount()}
 * stayed 0. The table view reads the model, so it still showed the same results.
 */
class SearchSidebarTreeTest {

    @Test
    void streamedMatchesStayVisibleAfterEmptyReload() throws Exception {
        AtomicReference<SearchSidebar> sidebarRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> sidebarRef.set(new SearchSidebar(() -> Path.of("."))));
        SearchSidebar sidebar = sidebarRef.get();

        Path windowsFile = Path.of("C:\\work\\src\\Foo.java");
        Path otherFile = Path.of("src", "Bar.java").toAbsolutePath().normalize();
        List<SearchMatch> matches = List.of(
                new SearchMatch(windowsFile, 3, 1, 5, "File open"),
                new SearchMatch(windowsFile, 8, 2, 6, "    File name"),
                new SearchMatch(otherFile, 1, 1, 5, "File")
        );

        SwingUtilities.invokeAndWait(() -> {
            sidebar.resetResultTree();
            assertEquals(0, sidebar.visibleResultRows());
            assertEquals(0, sidebar.modelFileCount());

            sidebar.appendMatches(matches);

            assertEquals(2, sidebar.modelFileCount());
            assertTrue(sidebar.visibleResultRows() > 0,
                    "hidden root stayed collapsed; model has files but the tree shows no rows");
            sidebar.expandAllResults();
        });

        assertEquals(2, sidebar.modelFileCount());
        // 2 file rows + 3 match rows once every file node is expanded
        assertEquals(5, sidebar.visibleResultRows());
    }

    @Test
    void tableDisplayClipsLongLinesButCopyKeepsFullText() throws Exception {
        AtomicReference<SearchSidebar> sidebarRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> sidebarRef.set(new SearchSidebar(() -> Path.of("."))));
        SearchSidebar sidebar = sidebarRef.get();

        String longLine = "running-" + "x".repeat(SearchSidebar.TABLE_CELL_DISPLAY_MAX + 80);
        Path file = Path.of("src", "Minified.js").toAbsolutePath().normalize();
        SwingUtilities.invokeAndWait(() -> {
            sidebar.resetResultTree();
            sidebar.appendMatches(List.of(new SearchMatch(file, 1, 1, 8, longLine)));
        });

        String displayed = sidebar.resultTableText(0);
        assertTrue(displayed.length() <= SearchSidebar.TABLE_CELL_DISPLAY_MAX + 1);
        assertTrue(displayed.endsWith("…"));
        assertEquals(longLine, sidebar.resultTableCopyText(0));
        assertEquals("short", SearchSidebar.displayCell("short"));
    }

    @Test
    void resultFileNameFilterHidesOtherFilesAndClearRestoresThem() throws Exception {
        AtomicReference<SearchSidebar> sidebarRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> sidebarRef.set(new SearchSidebar(() -> Path.of("."))));
        SearchSidebar sidebar = sidebarRef.get();

        Path foo = Path.of("src", "Foo.java").toAbsolutePath().normalize();
        Path bar = Path.of("src", "Bar.java").toAbsolutePath().normalize();
        SwingUtilities.invokeAndWait(() -> {
            sidebar.resetResultTree();
            sidebar.appendMatches(List.of(
                    new SearchMatch(foo, 3, 1, 5, "File open"),
                    new SearchMatch(foo, 8, 2, 6, "    File name"),
                    new SearchMatch(bar, 1, 1, 5, "File")
            ));
            sidebar.setResultFileFilter("foo");
        });

        assertEquals(1, sidebar.modelFileCount());
        assertEquals(2, sidebar.resultTableRowCount());
        assertTrue(SearchSidebar.fileNameMatches(foo, "FOO"));
        assertTrue(SearchSidebar.fileNameMatches(bar, "foo, bar"));

        SwingUtilities.invokeAndWait(() -> sidebar.setResultFileFilter(""));
        assertEquals(2, sidebar.modelFileCount());
        assertEquals(3, sidebar.resultTableRowCount());
        sidebar.expandAllResults();
        assertEquals(5, sidebar.visibleResultRows());
    }

    @Test
    void treeTableSitOnTheResultFilterRowAndFoldButtonsSitOnTheSaveFileSetRow() throws Exception {
        AtomicReference<SearchSidebar> sidebarRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            SearchSidebar sidebar = new SearchSidebar(() -> Path.of("."));
            sidebar.setSize(420, 720);
            layoutTree(sidebar);
            sidebarRef.set(sidebar);
        });
        SearchSidebar sidebar = sidebarRef.get();

        JTextField filter = findFileNameFilter(sidebar);
        JToggleButton tree = findToggle(sidebar, "Tree");
        JToggleButton table = findToggle(sidebar, "Table");
        JButton saveFileSet = findButton(sidebar, "Save File Set");
        JButton expand = findButton(sidebar, "Expand All");
        JButton collapse = findButton(sidebar, "Collapse All");
        JButton copyTsv = findButton(sidebar, "Copy TSV");
        assertNotNull(filter);
        assertNotNull(tree);
        assertNotNull(table);
        assertNotNull(saveFileSet);
        assertNotNull(expand);
        assertNotNull(collapse);
        assertNotNull(copyTsv);

        Container filterRow = filter.getParent();
        assertSame(filterRow, tree.getParent().getParent());
        assertSame(filterRow, table.getParent().getParent());
        Point filterAt = SwingUtilities.convertPoint(filter, 0, 0, filterRow);
        Point treeAt = SwingUtilities.convertPoint(tree, 0, 0, filterRow);
        Point tableAt = SwingUtilities.convertPoint(table, 0, 0, filterRow);
        assertEquals(filterAt.y, treeAt.y, 2);
        assertTrue(treeAt.x > filterAt.x);
        assertTrue(tableAt.x > treeAt.x);

        Container footer = saveFileSet.getParent();
        assertSame(footer, expand.getParent().getParent().getParent());
        assertSame(footer, collapse.getParent().getParent().getParent());
        assertSame(footer, copyTsv.getParent().getParent());
        Point saveAt = SwingUtilities.convertPoint(saveFileSet, 0, 0, footer);
        Point expandAt = SwingUtilities.convertPoint(expand, 0, 0, footer);
        Point collapseAt = SwingUtilities.convertPoint(collapse, 0, 0, footer);
        assertEquals(saveAt.y, expandAt.y, 4);
        assertTrue(expandAt.x > saveAt.x);
        assertTrue(collapseAt.x > expandAt.x);
    }

    private static JTextField findFileNameFilter(Container root) {
        for (Component child : descendants(root)) {
            if (child instanceof JTextField field
                    && "Filter file name…".equals(field.getClientProperty(FlatClientProperties.PLACEHOLDER_TEXT))) {
                return field;
            }
        }
        return null;
    }

    private static JButton findButton(Container root, String text) {
        for (Component child : descendants(root)) {
            if (child instanceof JButton button && text.equals(button.getText())) {
                return button;
            }
        }
        return null;
    }

    private static JToggleButton findToggle(Container root, String text) {
        for (Component child : descendants(root)) {
            if (child instanceof JToggleButton button && text.equals(button.getText())) {
                return button;
            }
        }
        return null;
    }

    private static java.util.List<Component> descendants(Container root) {
        java.util.ArrayList<Component> found = new java.util.ArrayList<>();
        for (Component child : root.getComponents()) {
            found.add(child);
            if (child instanceof Container container) {
                found.addAll(descendants(container));
            }
        }
        return found;
    }

    private static void layoutTree(Container root) {
        root.doLayout();
        for (Component child : root.getComponents()) {
            if (child instanceof Container container) {
                layoutTree(container);
            }
        }
    }
}
