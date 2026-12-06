package com.jcode.ui.editor;

import com.jcode.service.LineFilters;
import com.jcode.service.LineFilters.Row;
import com.jcode.ui.RowSelection;
import com.jcode.ui.TableColumns;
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
import java.awt.Dimension;
import java.awt.FlowLayout;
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
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(0).setCellRenderer(right);
        DefaultTableCellRenderer center = new DefaultTableCellRenderer();
        center.setHorizontalAlignment(SwingConstants.CENTER);
        table.getColumnModel().getColumn(1).setCellRenderer(center);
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

    private static final class Model extends AbstractTableModel {
        private List<Row> rows = List.of();

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 3;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case 0 -> "Line";
                case 1 -> "";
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
                default -> row.text();
            };
        }
    }
}
