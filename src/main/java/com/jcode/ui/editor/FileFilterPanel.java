package com.jcode.ui.editor;

import com.jcode.service.LineFilters;
import com.jcode.service.LineFilters.Row;
import com.jcode.ui.RowSelection;
import com.jcode.ui.TableColumns;
import com.jcode.ui.ThemeManager;
import com.jcode.ui.UiFonts;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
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
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Right-side filter for the open file: match lines (±N context) without altering the editor.
 */
public final class FileFilterPanel extends JPanel {

    private final JLabel title = new JLabel("FileFilter");
    private final JLabel status = new JLabel(" ");
    private final JTextField filterField = new JTextField();
    private final JSpinner contextSpinner = new JSpinner(new SpinnerNumberModel(0, 0, 20, 1));
    private final Model model = new Model();
    private final JTable table = new JTable(model);

    private String source = "";
    private boolean suppress;
    private IntConsumer onJump = line -> {
    };

    public FileFilterPanel() {
        super(new BorderLayout(0, 4));
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        setPreferredSize(new Dimension(280, 200));
        setMinimumSize(new Dimension(180, 120));
        title.setFont(UiFonts.ui(13f));

        filterField.putClientProperty("JTextField.placeholderText", "Filter (comma = OR)");
        filterField.setToolTipText("Show matching lines from the open file (comma-separated OR)");
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });

        contextSpinner.setToolTipText("Context lines around each match (±N)");
        ((JSpinner.DefaultEditor) contextSpinner.getEditor()).getTextField().setColumns(2);
        contextSpinner.addChangeListener(e -> applyFilter());

        JPanel contextRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        contextRow.setOpaque(false);
        JLabel contextLabel = new JLabel("±N");
        contextLabel.setFont(UiFonts.ui(11f));
        contextRow.add(contextLabel);
        contextRow.add(contextSpinner);

        JPanel filterRow = new JPanel(new BorderLayout(6, 0));
        filterRow.add(filterField, BorderLayout.CENTER);
        filterRow.add(contextRow, BorderLayout.EAST);

        JPanel header = new JPanel(new BorderLayout(0, 4));
        header.add(title, BorderLayout.NORTH);
        header.add(filterRow, BorderLayout.SOUTH);

        configureTable();
        ThemeManager.addListener(table::repaint);

        add(header, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        status.setText("Open a file");
    }

    public void setOnJump(IntConsumer onJump) {
        this.onJump = onJump != null ? onJump : line -> {
        };
    }

    public void showSource(String fileName, String source) {
        title.setText(fileName == null || fileName.isBlank() ? "FileFilter" : fileName);
        this.source = source == null ? "" : source;
        applyFilter();
    }

    public void showMessage(String message) {
        title.setText("FileFilter");
        source = "";
        suppress = true;
        try {
            model.rows = List.of();
            model.fireTableDataChanged();
        } finally {
            suppress = false;
        }
        status.setText(message == null ? " " : message);
    }

    private void configureTable() {
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        RowSelection.install(table);
        table.setRowHeight(20);
        table.setFillsViewportHeight(true);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.getColumnModel().getColumn(0).setPreferredWidth(48);
        table.getColumnModel().getColumn(0).setMaxWidth(64);
        table.getColumnModel().getColumn(1).setPreferredWidth(24);
        table.getColumnModel().getColumn(1).setMaxWidth(28);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(0).setCellRenderer(right);
        DefaultTableCellRenderer center = new DefaultTableCellRenderer();
        center.setHorizontalAlignment(SwingConstants.CENTER);
        table.getColumnModel().getColumn(1).setCellRenderer(center);
        table.getColumnModel().getColumn(3).setCellRenderer(new TextHitRenderer(model));
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || suppress) {
                return;
            }
            jumpSelected();
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) {
                    return;
                }
                int viewRow = table.rowAtPoint(e.getPoint());
                if (viewRow >= 0 && viewRow == table.getSelectedRow()) {
                    jumpSelected();
                }
            }
        });
    }

    private void jumpSelected() {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            return;
        }
        int modelRow = table.convertRowIndexToModel(viewRow);
        if (modelRow < 0 || modelRow >= model.rows.size()) {
            return;
        }
        int line = model.rows.get(modelRow).line();
        SwingUtilities.invokeLater(() -> onJump.accept(line));
    }

    private void applyFilter() {
        List<String> terms = LineFilters.parseTerms(filterField.getText());
        if (source.isEmpty()) {
            setRows(List.of(), "Open a file");
            return;
        }
        if (terms.isEmpty()) {
            setRows(List.of(), "Enter filter terms");
            return;
        }
        int context = (Integer) contextSpinner.getValue();
        List<Row> rows = LineFilters.filterWithContext(source, terms, context);
        int hits = 0;
        for (Row row : rows) {
            if (row.hit()) {
                hits++;
            }
        }
        String message = hits == 0
                ? "No matches"
                : hits + " match(es)" + (context > 0 ? ", ±" + context + " context" : "");
        setRows(rows, message);
    }

    private void setRows(List<Row> rows, String message) {
        suppress = true;
        try {
            model.rows = rows == null ? List.of() : List.copyOf(rows);
            model.fireTableDataChanged();
            TableColumns.pack(table);
        } finally {
            suppress = false;
        }
        status.setText(message == null ? " " : message);
    }

    private static Color markBackground() {
        return ThemeManager.isDark() ? new Color(120, 78, 24) : new Color(255, 210, 120);
    }

    private static Color markForeground() {
        return ThemeManager.isDark() ? new Color(255, 245, 220) : new Color(40, 28, 8);
    }

    /** Paints matched substrings in the Text column (same look as Search Results). */
    private static final class TextHitRenderer extends DefaultTableCellRenderer {
        private final Model model;
        private String plain = "";
        private int[][] spans = new int[0][];

        TextHitRenderer(Model model) {
            this.model = model;
        }

        @Override
        public Component getTableCellRendererComponent(
                JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column
        ) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            Row line = model.rowAt(table.convertRowIndexToModel(row));
            plain = line == null ? "" : line.text();
            spans = line == null ? new int[0][] : line.spans();
            setText(spans.length > 0 ? null : plain);
            setHorizontalAlignment(SwingConstants.LEFT);
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (spans.length == 0 || plain.isEmpty()) {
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

    private static final class Model extends AbstractTableModel {
        private List<Row> rows = List.of();

        Row rowAt(int row) {
            if (row < 0 || row >= rows.size()) {
                return null;
            }
            return rows.get(row);
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 4;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case 0 -> "Line";
                case 1 -> "";
                case 2 -> "Method";
                default -> "Text";
            };
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Row row = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> row.line();
                case 1 -> row.hit() ? "●" : "";
                case 2 -> row.method();
                default -> row.text();
            };
        }
    }
}
