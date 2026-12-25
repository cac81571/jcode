package com.jcode.ui.editor;

import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import javax.swing.JRadioButton;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void andOrRadiosSitImmediatelyRightOfTheFilterField() throws Exception {
        AtomicReference<FileFilterPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            FileFilterPanel panel = new FileFilterPanel();
            panel.setSize(520, 240);
            layoutTree(panel);
            panelRef.set(panel);
        });
        FileFilterPanel panel = panelRef.get();

        JComboBox<?> filter = findFilter(panel);
        JRadioButton or = findRadio(panel, "OR");
        JRadioButton and = findRadio(panel, "AND");
        assertNotNull(filter);
        assertNotNull(or);
        assertNotNull(and);

        Point filterAt = SwingUtilities.convertPoint(filter, 0, 0, panel);
        Point orAt = SwingUtilities.convertPoint(or, 0, 0, panel);
        Point andAt = SwingUtilities.convertPoint(and, 0, 0, panel);
        assertEquals(filterAt.y, orAt.y, 4);
        assertTrue(orAt.x > filterAt.x);
        assertTrue(andAt.x > orAt.x);
        assertTrue(orAt.x - (filterAt.x + filter.getWidth()) < 16);
    }

    private static JComboBox<?> findFilter(Container root) {
        for (Component child : descendants(root)) {
            if (child instanceof JComboBox<?> combo && combo.isEditable()) {
                return combo;
            }
        }
        return null;
    }

    private static JRadioButton findRadio(Container root, String text) {
        for (Component child : descendants(root)) {
            if (child instanceof JRadioButton button && text.equals(button.getText())) {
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
