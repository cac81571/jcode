package com.jcode.ui.search;

import com.jcode.model.SearchMatch;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
