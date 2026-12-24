package com.jcode.ui.search;

import com.jcode.model.SearchMatch;
import com.jcode.service.SearchReportBuilder;
import com.jcode.service.SearchReportBuilder.TableRow;
import com.jcode.ui.ClipboardPaths;
import com.jcode.ui.ThemeManager;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumnModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.List;

/**
 * Search hits as a table: No / File / Folder / Line / Hit / Match / Text.
 * Includes ±N context lines around each hit.
 */
public final class SearchResultsTablePanel extends JPanel {

    /** Opens the file for a double-clicked row. */
    @FunctionalInterface
    public interface RowOpener {
        void open(TableRow row, String query, boolean matchCase, boolean wholeWord, boolean regex);
    }

    private final ResultsModel model = new ResultsModel();
    private final JTable table = new JTable(model);
    private final JScrollPane scroll = new JScrollPane(table);
    private final JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
    private RowOpener onOpenRow = (row, query, matchCase, wholeWord, regex) -> {
    };
    private String query = "";
    private boolean matchCase;
    private boolean wholeWord;
    private boolean regex;

    public SearchResultsTablePanel() {
        super(new BorderLayout());
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setRowSelectionAllowed(true);
        table.setRowHeight(22);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.setFillsViewportHeight(true);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.getTableHeader().setReorderingAllowed(false);

        TableColumnModel columns = table.getColumnModel();
        columns.getColumn(0).setPreferredWidth(56);
        columns.getColumn(0).setMaxWidth(72);
        columns.getColumn(1).setPreferredWidth(160);
        columns.getColumn(2).setPreferredWidth(220);
        columns.getColumn(3).setPreferredWidth(64);
        columns.getColumn(3).setMaxWidth(80);
        columns.getColumn(4).setPreferredWidth(56);
        columns.getColumn(4).setMaxWidth(72);
        columns.getColumn(5).setPreferredWidth(160);
        columns.getColumn(6).setPreferredWidth(480);

        LineRenderer cellRenderer = new LineRenderer(model, false);
        table.setDefaultRenderer(Object.class, cellRenderer);
        table.setDefaultRenderer(Integer.class, cellRenderer);
        table.getColumnModel().getColumn(6).setCellRenderer(new LineRenderer(model, true));
        ClipboardPaths.install(table, () -> {
            int row = table.getSelectedRow();
            if (row < 0) {
                return null;
            }
            TableRow line = model.rowAt(table.convertRowIndexToModel(row));
            return line == null ? null : line.file();
        });
        installCopyKeys();
        applyTheme();
        ThemeManager.addListener(() -> {
            installCopyKeys();
            applyTheme();
            table.repaint();
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                showCopyMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                showCopyMenu(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    openRowAt(e);
                }
            }
        });

        JButton copy = new JButton("Copy as TSV");
        copy.setToolTipText("Copy the whole table as tab-separated values");
        table.setToolTipText("Double-click to open file. Ctrl+A select all, Ctrl+C copy selected rows as TSV");
        copy.setFocusable(false);
        copy.addActionListener(e -> copyForExcel());
        toolbar.setOpaque(true);
        toolbar.add(copy);

        add(toolbar, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
    }

    private void applyTheme() {
        // Use FlatLaf Table.* colors so this matches the Search-tab results table.
        Color background = uiColor("Table.background",
                ThemeManager.isDark() ? new Color(60, 63, 65) : Color.WHITE);
        Color foreground = uiColor("Table.foreground",
                ThemeManager.isDark() ? new Color(187, 187, 187) : new Color(30, 30, 30));
        Color selectionBackground = uiColor("Table.selectionBackground",
                ThemeManager.isDark() ? new Color(46, 70, 110) : new Color(0xB3, 0xE5, 0xFC));
        Color selectionForeground = uiColor("Table.selectionForeground",
                ThemeManager.isDark() ? Color.WHITE : new Color(0x10, 0x2A, 0x3A));
        Color headerBackground = uiColor("TableHeader.background", background);
        Color headerForeground = uiColor("TableHeader.foreground", foreground);
        Color grid = uiColor("Table.gridColor",
                ThemeManager.isDark() ? new Color(80, 80, 80) : new Color(220, 220, 220));
        table.setBackground(background);
        table.setForeground(foreground);
        table.setSelectionBackground(selectionBackground);
        table.setSelectionForeground(selectionForeground);
        table.setGridColor(grid);
        table.getTableHeader().setBackground(headerBackground);
        table.getTableHeader().setForeground(headerForeground);
        scroll.setBackground(background);
        scroll.getViewport().setBackground(background);
        setBackground(background);
        toolbar.setBackground(background);
    }

    private static Color tableBackground() {
        return uiColor("Table.background",
                ThemeManager.isDark() ? new Color(60, 63, 65) : Color.WHITE);
    }

    private static Color tableForeground() {
        return uiColor("Table.foreground",
                ThemeManager.isDark() ? new Color(187, 187, 187) : new Color(30, 30, 30));
    }

    private static Color markBackground() {
        return ThemeManager.isDark() ? new Color(120, 78, 24) : new Color(255, 210, 120);
    }

    private static Color markForeground() {
        return ThemeManager.isDark() ? new Color(255, 245, 220) : new Color(40, 28, 8);
    }

    private static Color uiColor(String key, Color fallback) {
        Color color = UIManager.getColor(key);
        return color != null ? color : fallback;
    }

    private void installCopyKeys() {
        table.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK), "selectAll");
        table.getInputMap(JComponent.WHEN_FOCUSED).put(
                KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copyTableForExcel");
        table.getActionMap().put("copyTableForExcel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                copySelection();
            }
        });
    }

    private void showCopyMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int row = table.rowAtPoint(e.getPoint());
        if (row >= 0) {
            table.setRowSelectionInterval(row, row);
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem copyTable = new JMenuItem("Copy as TSV");
        copyTable.addActionListener(ev -> copyForExcel());
        menu.add(copyTable);
        TableRow line = row < 0 ? null : model.rowAt(table.convertRowIndexToModel(row));
        if (line != null && line.file() != null) {
            JMenuItem copyPath = new JMenuItem("Copy Path");
            copyPath.addActionListener(ev -> ClipboardPaths.copyAbsolutePath(line.file()));
            menu.add(copyPath);
        }
        menu.show(table, e.getX(), e.getY());
    }

    /** Tab-separated, with a header row, so a spreadsheet pastes one cell per column. */
    private void copyForExcel() {
        copyRows(null);
    }

    /** Copies the selected rows. With no selection, copies the whole table. */
    private void copySelection() {
        int[] selected = table.getSelectedRows();
        copyRows(selected.length == 0 ? null : selected);
    }

    private void copyRows(int[] viewRows) {
        StringBuilder out = new StringBuilder();
        int cols = model.getColumnCount();
        for (int col = 0; col < cols; col++) {
            if (col > 0) {
                out.append('\t');
            }
            out.append(excelCell(model.getColumnName(col)));
        }
        int count = viewRows == null ? model.getRowCount() : viewRows.length;
        for (int i = 0; i < count; i++) {
            int row = viewRows == null ? i : table.convertRowIndexToModel(viewRows[i]);
            out.append("\r\n");
            for (int col = 0; col < cols; col++) {
                if (col > 0) {
                    out.append('\t');
                }
                out.append(excelCell(model.copyValueAt(row, col)));
            }
        }
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(out.toString()), null);
    }

    private static String excelCell(Object value) {
        String text = value == null ? "" : value.toString();
        text = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
        if (text.indexOf('\t') >= 0 || text.indexOf('"') >= 0) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }

    public void setOnOpenRow(RowOpener onOpenRow) {
        this.onOpenRow = onOpenRow != null ? onOpenRow : (row, query, matchCase, wholeWord, regex) -> {
        };
    }

    public void setSearchContext(String query, boolean matchCase, boolean wholeWord, boolean regex) {
        this.query = query == null ? "" : query;
        this.matchCase = matchCase;
        this.wholeWord = wholeWord;
        this.regex = regex;
    }

    public void setMatches(List<SearchMatch> matches, Path workspaceRoot, int contextLines) {
        model.setRows(SearchReportBuilder.tableRows(matches, contextLines), workspaceRoot);
        table.clearSelection();
    }

    private void openRowAt(MouseEvent e) {
        int row = table.rowAtPoint(e.getPoint());
        if (row < 0) {
            return;
        }
        TableRow line = model.rowAt(table.convertRowIndexToModel(row));
        if (line == null || line.file() == null) {
            return;
        }
        onOpenRow.open(line, query, matchCase, wholeWord, regex);
    }

    private static String compact(String line) {
        if (line == null) {
            return "";
        }
        return line.replace('\t', ' ').strip();
    }

    /** Original characters kept for painting after {@link SearchSidebar#displayCell}. */
    private static int visibleTextLength(String full, String displayed) {
        if (full == null || full.isEmpty() || displayed == null || displayed.isEmpty()) {
            return 0;
        }
        if (full.length() <= SearchSidebar.TABLE_CELL_DISPLAY_MAX) {
            return Math.min(full.length(), displayed.length());
        }
        return displayed.endsWith("…") ? displayed.length() - 1 : displayed.length();
    }

    private static int[][] clipSpans(int[][] spans, int max) {
        if (spans == null || spans.length == 0 || max <= 0) {
            return new int[0][];
        }
        java.util.ArrayList<int[]> clipped = new java.util.ArrayList<>();
        for (int[] span : spans) {
            if (span == null || span.length < 2) {
                continue;
            }
            int start = Math.max(0, span[0]);
            int end = Math.min(max, span[1]);
            if (start < end) {
                clipped.add(new int[]{start, end});
            }
        }
        return clipped.toArray(int[][]::new);
    }

    /** Joined matched substrings for a row; empty for context-only lines. */
    private static String hitText(TableRow line) {
        if (line == null || line.text() == null || line.spans().length == 0) {
            return "";
        }
        String text = line.text();
        StringBuilder out = new StringBuilder();
        for (int[] span : line.spans()) {
            int start = Math.max(0, Math.min(span[0], text.length()));
            int end = Math.max(start, Math.min(span[1], text.length()));
            if (start >= end) {
                continue;
            }
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(text, start, end);
        }
        return out.toString();
    }

    /**
     * Paints the matched substring in the text column. Other columns stay plain.
     */
    private static final class LineRenderer extends DefaultTableCellRenderer {
        private final ResultsModel model;
        private final boolean paintHits;
        private String plain = "";
        private int[][] spans = new int[0][];

        LineRenderer(ResultsModel model, boolean paintHits) {
            this.model = model;
            this.paintHits = paintHits;
        }

        @Override
        public Component getTableCellRendererComponent(
                JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column
        ) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            TableRow line = model.rowAt(table.convertRowIndexToModel(row));
            if (line != null) {
                setToolTipText((line.hit() ? "Hit  " : "Context  ")
                        + line.file().getFileName() + ":" + line.lineNumber()
                        + "  " + SearchSidebar.displayCell(compact(line.text())));
            } else {
                setToolTipText(null);
            }
            setHorizontalAlignment(column == 0 || column == 3 || column == 4
                    ? SwingConstants.CENTER
                    : SwingConstants.LEFT);
            if (!isSelected) {
                setBackground(tableBackground());
                setForeground(tableForeground());
            }
            if (paintHits) {
                String full = line == null || line.text() == null ? "" : line.text();
                plain = SearchSidebar.displayCell(full);
                spans = clipSpans(line == null ? new int[0][] : line.spans(), visibleTextLength(full, plain));
                setText(spans.length > 0 ? null : plain);
            }
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (!paintHits || spans.length == 0 || plain.isEmpty()) {
                super.paintComponent(g);
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                applyTextHints(g2);
                g2.setColor(getBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setFont(getFont());
                FontMetrics metrics = g2.getFontMetrics();
                Insets insets = getInsets();
                int y = insets.top + ((getHeight() - insets.top - insets.bottom) - metrics.getHeight()) / 2
                        + metrics.getAscent();
                int x = insets.left;
                int cursor = 0;
                Color textColor = getForeground();
                for (int[] span : spans) {
                    int start = Math.max(cursor, Math.min(span[0], plain.length()));
                    int end = Math.max(start, Math.min(span[1], plain.length()));
                    x = drawSegment(g2, metrics, plain.substring(cursor, start), x, y, textColor, false);
                    x = drawSegment(g2, metrics, plain.substring(start, end), x, y, markForeground(), true);
                    cursor = end;
                }
                drawSegment(g2, metrics, plain.substring(cursor), x, y, textColor, false);
            } finally {
                g2.dispose();
            }
        }

        /** Swing labels use the desktop text hints. Direct drawString does not. */
        private static void applyTextHints(Graphics2D g2) {
            Object hints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
            if (hints instanceof java.util.Map<?, ?> map) {
                g2.addRenderingHints(map);
            } else {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            }
        }

        private static int drawSegment(
                Graphics g, FontMetrics metrics, String text, int x, int y, Color color, boolean mark
        ) {
            if (text.isEmpty()) {
                return x;
            }
            int width = metrics.stringWidth(text);
            if (mark) {
                g.setColor(markBackground());
                g.fillRect(x, y - metrics.getAscent(), width, metrics.getHeight());
            }
            g.setColor(color);
            g.drawString(text, x, y);
            return x + width;
        }
    }

    private static final class ResultsModel extends AbstractTableModel {
        private final String[] columns = {"No", "File", "Folder", "Line", "Hit", "Match", "Text"};
        private List<TableRow> rows = List.of();
        private Path root;

        void setRows(List<TableRow> rows, Path root) {
            this.rows = rows == null ? List.of() : List.copyOf(rows);
            this.root = root;
            fireTableDataChanged();
        }

        TableRow rowAt(int row) {
            if (row < 0 || row >= rows.size()) {
                return null;
            }
            return rows.get(row);
        }

        Object copyValueAt(int rowIndex, int columnIndex) {
            TableRow line = rowAt(rowIndex);
            if (line == null) {
                return "";
            }
            return switch (columnIndex) {
                case 0 -> rowIndex + 1;
                case 1 -> fileName(line.file());
                case 2 -> folderPath(line.file());
                case 3 -> line.lineNumber();
                case 4 -> line.hit() ? "●" : "";
                case 5 -> hitText(line);
                case 6 -> line.text() == null ? "" : line.text();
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
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 || columnIndex == 3 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            TableRow line = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> rowIndex + 1;
                case 1 -> fileName(line.file());
                case 2 -> folderPath(line.file());
                case 3 -> line.lineNumber();
                case 4 -> line.hit() ? "●" : "";
                case 5 -> SearchSidebar.displayCell(hitText(line));
                case 6 -> SearchSidebar.displayCell(line.text() == null ? "" : line.text());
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

        private String folderPath(Path file) {
            if (file == null) {
                return "";
            }
            Path parent = file.getParent();
            if (parent == null) {
                return "";
            }
            try {
                if (root != null && parent.startsWith(root)) {
                    Path relative = root.relativize(parent);
                    return relative.toString().isEmpty() ? "." : relative.toString().replace('\\', '/');
                }
            } catch (IllegalArgumentException ignored) {
                // different roots
            }
            return parent.toString().replace('\\', '/');
        }
    }
}
