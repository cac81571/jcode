package com.jcode.ui.editor;

import org.junit.jupiter.api.Test;

import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FileFilterPanelTest {

    @Test
    void columnWidthsStayPutWhenFilterResultsChange() throws Exception {
        AtomicReference<FileFilterPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> panelRef.set(new FileFilterPanel()));
        FileFilterPanel panel = panelRef.get();

        AtomicInteger lineWidth = new AtomicInteger();
        AtomicInteger textWidth = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            panel.showSource("Demo.java", "hit short\n" + "hit " + "x".repeat(180) + "\nskip\n");
            panel.setFilterText("hit");
            JTable table = panel.table();
            lineWidth.set(table.getColumnModel().getColumn(0).getPreferredWidth());
            textWidth.set(table.getColumnModel().getColumn(1).getPreferredWidth());

            panel.setFilterText("short");
            assertEquals(lineWidth.get(), table.getColumnModel().getColumn(0).getPreferredWidth());
            assertEquals(textWidth.get(), table.getColumnModel().getColumn(1).getPreferredWidth());
        });
    }
}
