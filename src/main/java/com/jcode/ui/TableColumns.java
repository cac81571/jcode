package com.jcode.ui;

import javax.swing.JTable;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.Component;

/** Preferred-width helpers for {@link JTable} columns. */
public final class TableColumns {

    private static final int PAD = 12;
    private static final int MIN = 36;
    private static final int DEFAULT_MAX = 320;
    private static final int SAMPLE_ROWS = 200;

    private TableColumns() {
    }

    /**
     * Sizes each column to its header and cell content.
     * With {@link JTable#AUTO_RESIZE_LAST_COLUMN}, earlier columns keep these widths
     * and the last column still absorbs leftover viewport space.
     */
    public static void pack(JTable table) {
        pack(table, DEFAULT_MAX);
    }

    public static void pack(JTable table, int maxWidth) {
        if (table == null || table.getColumnCount() == 0) {
            return;
        }
        int rows = Math.min(table.getRowCount(), SAMPLE_ROWS);
        for (int col = 0; col < table.getColumnCount(); col++) {
            int width = preferredHeaderWidth(table, col);
            for (int row = 0; row < rows; row++) {
                width = Math.max(width, preferredCellWidth(table, row, col));
            }
            width = Math.clamp(width + PAD, MIN, Math.max(MIN, maxWidth));
            TableColumn column = table.getColumnModel().getColumn(col);
            column.setPreferredWidth(width);
        }
    }

    private static int preferredHeaderWidth(JTable table, int col) {
        TableColumn column = table.getColumnModel().getColumn(col);
        TableCellRenderer renderer = column.getHeaderRenderer();
        if (renderer == null && table.getTableHeader() != null) {
            renderer = table.getTableHeader().getDefaultRenderer();
        }
        if (renderer == null) {
            return MIN;
        }
        Component c = renderer.getTableCellRendererComponent(
                table, column.getHeaderValue(), false, false, -1, col);
        return c.getPreferredSize().width;
    }

    private static int preferredCellWidth(JTable table, int row, int col) {
        TableCellRenderer renderer = table.getCellRenderer(row, col);
        Component c = table.prepareRenderer(renderer, row, col);
        return c.getPreferredSize().width;
    }
}
