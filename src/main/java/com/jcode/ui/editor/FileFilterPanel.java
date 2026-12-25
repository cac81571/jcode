package com.jcode.ui.editor;

import com.formdev.flatlaf.FlatClientProperties;
import com.jcode.service.LineFilters;
import com.jcode.service.LineFilters.Row;
import com.jcode.service.SearchHistory;
import com.jcode.ui.RowSelection;
import com.jcode.ui.ThemeManager;
import com.jcode.ui.UiFonts;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.text.JTextComponent;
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
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * Right-side filter for the open file: match lines (±N context) without altering the editor.
 */
public final class FileFilterPanel extends JPanel {

    private static final SearchHistory.Kind FILTER_HISTORY = SearchHistory.Kind.FILE_FILTER;

    private final JLabel title = new JLabel("FileFilter");
    private final JLabel status = new JLabel(" ");
    private final DefaultComboBoxModel<String> filterHistory = new DefaultComboBoxModel<>();
    private final JComboBox<String> filterField = new JComboBox<>(filterHistory);
    private final JSpinner contextSpinner = new JSpinner(new SpinnerNumberModel(0, 0, 20, 1));
    private final JCheckBox showMethod = new JCheckBox("Method", false);
    private final JRadioButton orMatch = new JRadioButton("OR", true);
    private final JRadioButton andMatch = new JRadioButton("AND", false);
    private final JCheckBox matchCase = new JCheckBox("Match Case");
    private final JCheckBox wholeWord = new JCheckBox("Whole Word");
    private final JCheckBox regex = new JCheckBox("Regex");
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

        configureFilterHistory();

        contextSpinner.setToolTipText("Context lines around each match (±N)");
        ((JSpinner.DefaultEditor) contextSpinner.getEditor()).getTextField().setColumns(2);
        contextSpinner.addChangeListener(e -> applyFilter());

        showMethod.setToolTipText("Show or hide the Method column");
        showMethod.setOpaque(false);
        showMethod.setFont(UiFonts.ui(11f));
        showMethod.addActionListener(e -> {
            model.setShowMethod(showMethod.isSelected());
            configureColumns();
        });

        ButtonGroup matchMode = new ButtonGroup();
        matchMode.add(orMatch);
        matchMode.add(andMatch);
        orMatch.setOpaque(false);
        andMatch.setOpaque(false);
        orMatch.setFont(UiFonts.ui(11f));
        andMatch.setFont(UiFonts.ui(11f));
        orMatch.setToolTipText("Show a line when any comma-separated term matches");
        andMatch.setToolTipText("Show a line only when every comma-separated term matches");
        orMatch.addActionListener(e -> applyFilter());
        andMatch.addActionListener(e -> applyFilter());

        JPanel contextRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        contextRow.setOpaque(false);
        JLabel contextLabel = new JLabel("±N");
        contextLabel.setFont(UiFonts.ui(11f));
        contextRow.add(contextLabel);
        contextRow.add(contextSpinner);
        contextRow.add(showMethod);

        JPanel filterRow = new JPanel(new BorderLayout(6, 0));
        filterRow.add(filterField, BorderLayout.CENTER);
        filterRow.add(contextRow, BorderLayout.EAST);

        matchCase.setOpaque(false);
        wholeWord.setOpaque(false);
        regex.setOpaque(false);
        matchCase.setFont(UiFonts.ui(11f));
        wholeWord.setFont(UiFonts.ui(11f));
        regex.setFont(UiFonts.ui(11f));
        matchCase.setToolTipText("Match upper and lower case exactly");
        wholeWord.setToolTipText("Match whole words only");
        regex.setToolTipText("Treat the condition as a regular expression");
        matchCase.addActionListener(e -> applyFilter());
        wholeWord.addActionListener(e -> applyFilter());
        regex.addActionListener(e -> {
            syncMatchModeEnabled();
            applyFilter();
        });
        syncMatchModeEnabled();

        JPanel optionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        optionRow.setOpaque(false);
        optionRow.add(orMatch);
        optionRow.add(andMatch);
        optionRow.add(matchCase);
        optionRow.add(wholeWord);
        optionRow.add(regex);

        JPanel header = new JPanel(new BorderLayout(0, 4));
        header.add(title, BorderLayout.NORTH);
        JPanel headerSouth = new JPanel(new BorderLayout(0, 2));
        headerSouth.setOpaque(false);
        headerSouth.add(filterRow, BorderLayout.NORTH);
        headerSouth.add(optionRow, BorderLayout.SOUTH);
        header.add(headerSouth, BorderLayout.SOUTH);

        configureTable();
        ThemeManager.addListener(table::repaint);

        add(header, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        status.setText("Open a file");
    }

    private void configureFilterHistory() {
        filterField.setEditable(true);
        filterField.setToolTipText("Show matching lines from the open file. Comma-separated terms use OR or AND. Select from history");
        setComboPlaceholder(filterField, "Filter terms, comma-separated");
        reloadHistory();
        setComboEditorText(filterField, SearchHistory.last(FILTER_HISTORY));

        JTextComponent editor = editorOf(filterField);
        editor.getDocument().addDocumentListener(new DocumentListener() {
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
        editor.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                rememberFilter();
            }
        });
        editor.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && !filterField.isPopupVisible()) {
                    rememberFilter();
                    e.consume();
                }
            }
        });
        filterField.addActionListener(e -> {
            if ("comboBoxChanged".equals(e.getActionCommand()) && !filterField.isPopupVisible()) {
                applyFilter();
            }
        });

        JPopupMenu menu = new JPopupMenu();
        JMenuItem clear = new JMenuItem("Clear filter history");
        clear.addActionListener(e -> {
            SearchHistory.clear(FILTER_HISTORY);
            setComboEditorText(filterField, "");
            reloadHistory();
            applyFilter();
        });
        menu.add(clear);
        filterField.setComponentPopupMenu(menu);
        editor.setComponentPopupMenu(menu);
    }

    private void rememberFilter() {
        SearchHistory.rememberLast(FILTER_HISTORY, comboText(filterField));
        reloadHistory();
    }

    private void reloadHistory() {
        String current = comboText(filterField);
        filterHistory.removeAllElements();
        for (String item : SearchHistory.all(FILTER_HISTORY)) {
            filterHistory.addElement(item);
        }
        setComboEditorText(filterField, current);
    }

    private static void setComboPlaceholder(JComboBox<String> combo, String placeholder) {
        combo.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
        editorOf(combo).putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, placeholder);
    }

    private static void setComboEditorText(JComboBox<String> combo, String text) {
        String value = text == null ? "" : text;
        combo.getEditor().setItem(value);
        if (value.isBlank()) {
            combo.setSelectedIndex(-1);
            combo.getEditor().setItem("");
        }
    }

    private static JTextComponent editorOf(JComboBox<String> combo) {
        return (JTextComponent) combo.getEditor().getEditorComponent();
    }

    private static String comboText(JComboBox<String> combo) {
        Object item = combo.getEditor().getItem();
        if (item == null) {
            item = combo.getSelectedItem();
        }
        return item == null ? "" : item.toString().trim();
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

    JTable table() {
        return table;
    }

    void setFilterText(String text) {
        setComboEditorText(filterField, text);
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
        configureColumns();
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

    private void configureColumns() {
        if (table.getColumnCount() == 0) {
            return;
        }
        table.getColumnModel().getColumn(0).setPreferredWidth(48);
        table.getColumnModel().getColumn(0).setMinWidth(48);
        table.getColumnModel().getColumn(0).setMaxWidth(64);
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(0).setCellRenderer(right);
        int textColumn = model.showMethod ? 2 : 1;
        if (model.showMethod) {
            table.getColumnModel().getColumn(1).setPreferredWidth(100);
            table.getColumnModel().getColumn(1).setMinWidth(64);
        }
        table.getColumnModel().getColumn(textColumn).setPreferredWidth(220);
        table.getColumnModel().getColumn(textColumn).setCellRenderer(new TextHitRenderer(model));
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

    private void syncMatchModeEnabled() {
        boolean enabled = !regex.isSelected();
        orMatch.setEnabled(enabled);
        andMatch.setEnabled(enabled);
    }

    private void applyFilter() {
        List<String> terms = LineFilters.parseTerms(comboText(filterField), regex.isSelected());
        if (source.isEmpty()) {
            setRows(List.of(), "Open a file");
            return;
        }
        if (terms.isEmpty()) {
            setRows(List.of(), "Enter filter terms");
            return;
        }
        int context = (Integer) contextSpinner.getValue();
        LineFilters.Options options = new LineFilters.Options(
                andMatch.isSelected(), matchCase.isSelected(), wholeWord.isSelected(), regex.isSelected());
        List<Row> rows;
        try {
            rows = LineFilters.filterWithContext(source, terms, context, options);
        } catch (java.util.regex.PatternSyntaxException ex) {
            setRows(List.of(), "Invalid regex");
            return;
        }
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
        private boolean showMethod = false;

        void setShowMethod(boolean showMethod) {
            if (this.showMethod == showMethod) {
                return;
            }
            this.showMethod = showMethod;
            fireTableStructureChanged();
        }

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
            return showMethod ? 3 : 2;
        }

        @Override
        public String getColumnName(int column) {
            if (showMethod) {
                return switch (column) {
                    case 0 -> "Line";
                    case 1 -> "Method";
                    default -> "Text";
                };
            }
            return column == 0 ? "Line" : "Text";
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Row row = rows.get(rowIndex);
            if (showMethod) {
                return switch (columnIndex) {
                    case 0 -> row.line();
                    case 1 -> row.method();
                    default -> row.text();
                };
            }
            return columnIndex == 0 ? row.line() : row.text();
        }
    }
}
