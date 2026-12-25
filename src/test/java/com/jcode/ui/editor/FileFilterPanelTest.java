package com.jcode.ui.editor;

import org.junit.jupiter.api.Test;

import javax.swing.JCheckBox;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void andOrRadiosLeadTheOptionRowUnderTheFilterField() throws Exception {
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
        JCheckBox matchCase = findCheck(panel, "Match Case");
        assertNotNull(filter);
        assertNotNull(or);
        assertNotNull(and);
        assertNotNull(matchCase);

        Point filterAt = SwingUtilities.convertPoint(filter, 0, 0, panel);
        Point orAt = SwingUtilities.convertPoint(or, 0, 0, panel);
        Point andAt = SwingUtilities.convertPoint(and, 0, 0, panel);
        Point caseAt = SwingUtilities.convertPoint(matchCase, 0, 0, panel);
        assertTrue(orAt.y > filterAt.y);
        assertEquals(orAt.y, andAt.y, 4);
        assertEquals(orAt.y, caseAt.y, 4);
        assertTrue(andAt.x > orAt.x);
        assertTrue(caseAt.x > andAt.x);
        assertTrue(orAt.x - filterAt.x < 8);
    }

    @Test
    void matchOptionsSitUnderTheFilterAndChangeResults() throws Exception {
        AtomicReference<FileFilterPanel> panelRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            FileFilterPanel panel = new FileFilterPanel();
            panel.setSize(360, 240);
            layoutTree(panel);
            panelRef.set(panel);
        });
        FileFilterPanel panel = panelRef.get();

        JComboBox<?> filter = findFilter(panel);
        JRadioButton or = findRadio(panel, "OR");
        JCheckBox matchCase = findCheck(panel, "Match Case");
        JCheckBox wholeWord = findCheck(panel, "Whole Word");
        JCheckBox regex = findCheck(panel, "Regex");
        assertNotNull(filter);
        assertNotNull(or);
        assertNotNull(matchCase);
        assertNotNull(wholeWord);
        assertNotNull(regex);

        Point filterAt = SwingUtilities.convertPoint(filter, 0, 0, panel);
        Point orAt = SwingUtilities.convertPoint(or, 0, 0, panel);
        Point caseAt = SwingUtilities.convertPoint(matchCase, 0, 0, panel);
        Point wordAt = SwingUtilities.convertPoint(wholeWord, 0, 0, panel);
        Point regexAt = SwingUtilities.convertPoint(regex, 0, 0, panel);
        assertTrue(orAt.y > filterAt.y);
        assertEquals(orAt.y, caseAt.y, 4);
        assertEquals(caseAt.y, wordAt.y, 4);
        assertEquals(caseAt.y, regexAt.y, 4);
        assertTrue(caseAt.x > orAt.x);
        assertTrue(wordAt.x > caseAt.x);
        assertTrue(regexAt.x > wordAt.x);
        assertTrue(regexAt.x + regex.getWidth() <= panel.getWidth());

        SwingUtilities.invokeAndWait(() -> {
            panel.showSource("Demo.java", "Hit\nhit\nhitList\n");
            panel.setFilterText("Hit");
            assertEquals(3, panel.table().getRowCount());
            matchCase.doClick();
            assertEquals(1, panel.table().getRowCount());
            matchCase.doClick();
            panel.setFilterText("hit");
            wholeWord.doClick();
            assertEquals(2, panel.table().getRowCount());
            wholeWord.doClick();
            JRadioButton and = findRadio(panel, "AND");
            assertTrue(or.isEnabled());
            assertTrue(and.isEnabled());
            regex.doClick();
            assertFalse(or.isEnabled());
            assertFalse(and.isEnabled());
            panel.setFilterText("hit.?");
            assertEquals(3, panel.table().getRowCount());
            panel.setFilterText("(");
            assertEquals(0, panel.table().getRowCount());
            regex.doClick();
            assertTrue(or.isEnabled());
            assertTrue(and.isEnabled());
        });
    }

    private static JComboBox<?> findFilter(Container root) {
        for (Component child : descendants(root)) {
            if (child instanceof JComboBox<?> combo && combo.isEditable()) {
                return combo;
            }
        }
        return null;
    }

    private static JCheckBox findCheck(Container root, String text) {
        for (Component child : descendants(root)) {
            if (child instanceof JCheckBox box && text.equals(box.getText())) {
                return box;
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
