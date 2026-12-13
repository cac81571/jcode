package com.jcode.ui.editor;

import com.jcode.service.jakartaee.JakartaModel;
import com.jcode.service.jakartaee.JakartaModel.Layer;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaTrace;
import com.jcode.service.jakartaee.JakartaTrace.View;
import com.jcode.ui.RowSelection;
import com.jcode.ui.TableColumns;
import com.jcode.ui.UiFonts;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowSorter;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Right-side Jakarta EE call graph: XHTML / Bean / Service / DAO / Table. */
public final class JakartaEePanel extends JPanel {

    public record JumpTarget(Path file, int line) {
    }

    public record SqlView(String title, String sql) {
    }

    private final JLabel title = new JLabel("JakartaEE");
    private final JLabel status = new JLabel(" ");
    private final JButton analyzeButton = new JButton("Analyze");
    private final JButton clearFilter = new JButton("Clear filter");
    private final LayerTable xhtml = new LayerTable("File", "Action", "Button");
    private final LayerTable bean = new LayerTable("Class", "Method", null);
    private final LayerTable service = new LayerTable("Class", "Method", null);
    private final LayerTable dao = new LayerTable("Class", "Method", "SQL");
    private final LayerTable table = new LayerTable("Table", "CRUD", null);
    private final JLabel xhtmlTitle = layerTitle("XHTML");
    private final JLabel beanTitle = layerTitle("Bean");
    private final JLabel serviceTitle = layerTitle("Service");
    private final JLabel daoTitle = layerTitle("DAO");
    private final JLabel tableTitle = layerTitle("Table");

    private JakartaModel model;
    private View baseView = JakartaTrace.forFile(null, null);
    private View shown = baseView;
    private Node focus;
    /** Last selected row per layer so highlights survive cross-layer filtering. */
    private final Map<Layer, Node> layerSelections = new EnumMap<>(Layer.class);
    private boolean suppress;
    private Consumer<JumpTarget> onJump = t -> {
    };
    private Consumer<SqlView> onShowSql = v -> {
    };
    private Runnable onAnalyze = () -> {
    };

    public JakartaEePanel() {
        super(new BorderLayout(0, 4));
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        setPreferredSize(new Dimension(280, 200));
        setMinimumSize(new Dimension(180, 120));
        title.setFont(UiFonts.ui(13f));
        analyzeButton.setFont(UiFonts.ui(11f));
        analyzeButton.setToolTipText("Analyze the currently open file");
        analyzeButton.addActionListener(e -> onAnalyze.run());
        clearFilter.setFont(UiFonts.ui(11f));
        clearFilter.setEnabled(false);
        clearFilter.addActionListener(e -> clearFocus());

        for (LayerTable layerTable : List.of(xhtml, bean, service, table)) {
            layerTable.onSelect(this::onRowSelected);
            layerTable.onActivate((node, col) -> jumpTo(node));
        }
        dao.onSelect(this::onRowSelected);
        dao.onActivate(this::jumpDao);
        xhtml.installCopySupport(this::onTsvCopied, null);
        bean.installCopySupport(this::onTsvCopied, null);
        service.installCopySupport(this::onTsvCopied, null);
        dao.installCopySupport(this::onTsvCopied, this::addDaoSqlMenuItems);
        table.installCopySupport(this::onTsvCopied, null);

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.add(title, BorderLayout.WEST);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        actions.setOpaque(false);
        actions.add(analyzeButton);
        actions.add(clearFilter);
        header.add(actions, BorderLayout.EAST);
        status.setText("Click Analyze to inspect the open file");

        JSplitPane top = split(section(xhtmlTitle, xhtml), section(beanTitle, bean), 0.5);
        JSplitPane mid = split(section(serviceTitle, service), section(daoTitle, dao), 0.5);
        JSplitPane upper = split(top, mid, 0.5);
        JSplitPane body = split(upper, section(tableTitle, table), 0.72);

        add(header, BorderLayout.NORTH);
        add(body, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
    }

    public void setOnJump(Consumer<JumpTarget> onJump) {
        this.onJump = onJump != null ? onJump : t -> {
        };
    }

    public void setOnShowSql(Consumer<SqlView> onShowSql) {
        this.onShowSql = onShowSql != null ? onShowSql : v -> {
        };
    }

    public void setOnAnalyze(Runnable onAnalyze) {
        this.onAnalyze = onAnalyze != null ? onAnalyze : () -> {
        };
    }

    public void setAnalyzeEnabled(boolean enabled) {
        analyzeButton.setEnabled(enabled);
    }

    public void showView(JakartaModel model, Path focusFile, String fileLabel) {
        this.model = model;
        this.focus = null;
        layerSelections.clear();
        clearFilter.setEnabled(false);
        title.setText((fileLabel == null ? "" : fileLabel));
        baseView = JakartaTrace.forFile(model, focusFile);
        shown = baseView;
        updateAnchorMarks();
        applyShown();
    }

    public void showMessage(String message) {
        model = null;
        focus = null;
        layerSelections.clear();
        clearFilter.setEnabled(false);
        title.setText("JakartaEE");
        baseView = JakartaTrace.forFile(null, null);
        shown = baseView;
        updateAnchorMarks();
        suppress = true;
        try {
            for (LayerTable layerTable : List.of(xhtml, bean, service, dao, table)) {
                layerTable.setRows(List.of());
            }
        } finally {
            suppress = false;
        }
        status.setText(message == null ? " " : message);
    }

    private void onRowSelected(Node node) {
        if (suppress || node == null || model == null) {
            return;
        }
        // Filter only within the already-shown file view — no jump / re-analysis.
        if (focus != null && focus.id().equals(node.id())) {
            return;
        }
        focus = node;
        layerSelections.put(node.layer(), node);
        clearFilter.setEnabled(true);
        // Keep unfiltered layers from the current display; recompute up/down
        // from the original analysis so peer re-selection (DAO→DAO) still has Tables.
        shown = JakartaTrace.filterWithin(model, baseView, shown, node);
        applyShownKeepingSelections();
    }

    private void clearFocus() {
        focus = null;
        layerSelections.clear();
        clearFilter.setEnabled(false);
        shown = baseView;
        updateAnchorMarks();
        applyShown();
    }

    private void updateAnchorMarks() {
        Layer anchor = shown == null ? null : shown.anchorLayer();
        xhtmlTitle.setText(layerLabel("XHTML", Layer.XHTML, anchor));
        beanTitle.setText(layerLabel("Bean", Layer.BEAN, anchor));
        serviceTitle.setText(layerLabel("Service", Layer.SERVICE, anchor));
        daoTitle.setText(layerLabel("DAO", Layer.DAO, anchor));
        tableTitle.setText(layerLabel("Table", Layer.TABLE, anchor));
    }

    private static String layerLabel(String name, Layer layer, Layer anchor) {
        if (anchor == layer) {
            return "★ " + name + " (analyzed)";
        }
        return name;
    }

    private static JLabel layerTitle(String name) {
        JLabel label = new JLabel(name);
        label.setFont(UiFonts.ui(12f));
        label.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        return label;
    }

    private void applyShown() {
        suppress = true;
        try {
            xhtml.setRows(rows(Layer.XHTML));
            bean.setRows(rows(Layer.BEAN));
            service.setRows(rows(Layer.SERVICE));
            dao.setRows(rows(Layer.DAO));
            table.setRows(rows(Layer.TABLE));
            clearTableSelections();
        } finally {
            suppress = false;
        }
        status.setText(shown.status().isEmpty() ? " " : shown.status());
    }

    private void applyShownKeepingSelections() {
        suppress = true;
        try {
            xhtml.setRows(rows(Layer.XHTML));
            bean.setRows(rows(Layer.BEAN));
            service.setRows(rows(Layer.SERVICE));
            dao.setRows(rows(Layer.DAO));
            table.setRows(rows(Layer.TABLE));
            clearTableSelections();
            restoreLayerSelections();
        } finally {
            suppress = false;
        }
        status.setText(shown.status().isEmpty() ? " " : shown.status());
    }

    private void restoreLayerSelections() {
        for (Layer layer : Layer.values()) {
            Node selected = layerSelections.get(layer);
            if (selected == null) {
                continue;
            }
            if (!layerTable(layer).select(selected)) {
                layerSelections.remove(layer);
            }
        }
    }

    private void clearTableSelections() {
        xhtml.clearSelection();
        bean.clearSelection();
        service.clearSelection();
        dao.clearSelection();
        table.clearSelection();
    }

    private LayerTable layerTable(Layer layer) {
        return switch (layer) {
            case XHTML -> xhtml;
            case BEAN -> bean;
            case SERVICE -> service;
            case DAO -> dao;
            case TABLE -> table;
        };
    }

    private List<Node> rows(Layer layer) {
        Map<Layer, List<Node>> layers = shown.layers();
        if (layers == null) {
            return List.of();
        }
        return layers.getOrDefault(layer, List.of());
    }

    private void jumpTo(Node node) {
        jumpToLocation(node == null ? null : node.location());
    }

    /** DAO: Class/Method → Java interface; SQL column → mapper XML / annotation SQL. */
    private void jumpDao(Node node, int modelColumn) {
        if (node == null) {
            return;
        }
        if (modelColumn == 2) {
            jumpToLocation(node.location());
            return;
        }
        JakartaModel.Location java = node.javaLocation();
        if (java != null && java.file() != null) {
            jumpToLocation(java);
            return;
        }
        jumpToLocation(node.location());
    }

    private void jumpToLocation(JakartaModel.Location location) {
        if (location == null || location.file() == null) {
            return;
        }
        JumpTarget target = new JumpTarget(location.file(), location.line());
        SwingUtilities.invokeLater(() -> onJump.accept(target));
    }

    private void onTsvCopied(int rows) {
        status.setText("Copied TSV (" + rows + " rows)");
    }

    private void addDaoSqlMenuItems(JPopupMenu menu, Node node) {
        menu.addSeparator();
        JMenuItem showSql = new JMenuItem("Show SQL");
        JMenuItem copySql = new JMenuItem("Copy SQL");
        JMenuItem jumpSqlXml = new JMenuItem("Jump to SQL XML");
        JMenuItem jumpJava = new JMenuItem("Jump to Java Interface");
        boolean hasSqlText = node != null && node.hasSql();
        boolean hasSqlLoc = node != null
                && node.location() != null
                && node.location().file() != null;
        boolean hasJava = node != null
                && node.javaLocation() != null
                && node.javaLocation().file() != null;
        showSql.setEnabled(hasSqlText);
        copySql.setEnabled(hasSqlText);
        jumpSqlXml.setEnabled(hasSqlLoc);
        jumpJava.setEnabled(hasJava);
        showSql.addActionListener(e -> {
            Node selected = dao.selected();
            if (selected == null || !selected.hasSql()) {
                return;
            }
            String titleText = selected.col1() + "." + methodName(selected);
            onShowSql.accept(new SqlView(titleText, selected.assembledSql()));
        });
        copySql.addActionListener(e -> {
            Node selected = dao.selected();
            if (selected == null || !selected.hasSql()) {
                return;
            }
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(selected.assembledSql()), null);
            status.setText("SQL copied");
        });
        jumpSqlXml.addActionListener(e -> {
            Node selected = dao.selected();
            jumpToLocation(selected == null ? null : selected.location());
        });
        jumpJava.addActionListener(e -> {
            Node selected = dao.selected();
            jumpToLocation(selected == null ? null : selected.javaLocation());
        });
        menu.add(showSql);
        menu.add(copySql);
        menu.addSeparator();
        menu.add(jumpSqlXml);
        menu.add(jumpJava);
    }

    private static String methodName(Node node) {
        String label = node.col2();
        int paren = label.indexOf('(');
        if (paren > 0) {
            return label.substring(0, paren);
        }
        int colon = label.indexOf(" :");
        if (colon > 0) {
            return label.substring(0, colon);
        }
        return label;
    }

    private static JPanel section(JLabel title, LayerTable table) {
        JPanel panel = new JPanel(new BorderLayout(0, 2));
        panel.add(title, BorderLayout.NORTH);
        panel.add(new JScrollPane(table.table), BorderLayout.CENTER);
        return panel;
    }

    private static JSplitPane split(java.awt.Component top, java.awt.Component bottom, double weight) {
        JSplitPane pane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, bottom);
        pane.setResizeWeight(weight);
        pane.setContinuousLayout(true);
        pane.setDividerSize(6);
        return pane;
    }

    @FunctionalInterface
    private interface ContextMenuExtras {
        void add(JPopupMenu menu, Node selected);
    }

    private static final class LayerTable {
        private final Model model;
        private final JTable table;
        private final TableRowSorter<Model> sorter;
        private Consumer<Node> onSelect = n -> {
        };
        private BiConsumer<Node, Integer> onActivate = (n, col) -> {
        };
        private java.util.function.IntConsumer onTsvCopied = n -> {
        };
        private ContextMenuExtras extras = (menu, node) -> {
        };
        private boolean copySupportInstalled;

        LayerTable(String c1, String c2, String c3) {
            this.model = new Model(c1, c2, c3);
            this.table = new JTable(model);
            this.sorter = new TableRowSorter<>(model);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            RowSelection.install(table);
            table.setRowHeight(20);
            table.setFillsViewportHeight(true);
            table.setShowGrid(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
            sorter.setSortsOnUpdates(true);
            sorter.setSortKeys(List.of());
            table.setRowSorter(sorter);
            table.getTableHeader().setToolTipText("Click to sort");
            table.setToolTipText("SQL".equals(c3)
                    ? "Double-click Class/Method → Java; SQL → XML. Right-click for more"
                    : "Double-click to jump. Right-click or Ctrl+C to copy as TSV");
            table.getSelectionModel().addListSelectionListener(e -> {
                if (e.getValueIsAdjusting()) {
                    return;
                }
                onSelect.accept(selected());
            });
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() < 2 || !SwingUtilities.isLeftMouseButton(e)) {
                        return;
                    }
                    int viewCol = table.columnAtPoint(e.getPoint());
                    int modelCol = viewCol >= 0 ? table.convertColumnIndexToModel(viewCol) : -1;
                    onActivate.accept(selected(), modelCol);
                }
            });
        }

        void onSelect(Consumer<Node> onSelect) {
            this.onSelect = onSelect != null ? onSelect : n -> {
            };
        }

        void onActivate(BiConsumer<Node, Integer> onActivate) {
            this.onActivate = onActivate != null ? onActivate : (n, col) -> {
            };
        }

        void installCopySupport(java.util.function.IntConsumer onTsvCopied, ContextMenuExtras extras) {
            this.onTsvCopied = onTsvCopied != null ? onTsvCopied : n -> {
            };
            this.extras = extras != null ? extras : (menu, node) -> {
            };
            if (copySupportInstalled) {
                return;
            }
            copySupportInstalled = true;
            table.getInputMap(JComponent.WHEN_FOCUSED).put(
                    KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK), "copyAsTsv");
            table.getActionMap().put("copyAsTsv", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    copyAsTsv();
                }
            });
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    maybePopup(e);
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    maybePopup(e);
                }

                private void maybePopup(MouseEvent e) {
                    if (!e.isPopupTrigger()) {
                        return;
                    }
                    int viewRow = table.rowAtPoint(e.getPoint());
                    if (viewRow >= 0) {
                        table.getSelectionModel().setSelectionInterval(viewRow, viewRow);
                    }
                    JPopupMenu menu = new JPopupMenu();
                    JMenuItem copyTsv = new JMenuItem("Copy as TSV");
                    copyTsv.setEnabled(table.getRowCount() > 0);
                    copyTsv.addActionListener(ev -> copyAsTsv());
                    menu.add(copyTsv);
                    LayerTable.this.extras.add(menu, selected());
                    menu.show(table, e.getX(), e.getY());
                }
            });
        }

        /** Copies the visible table (header + rows in current sort order) as TSV. */
        int copyAsTsv() {
            StringBuilder out = new StringBuilder();
            int cols = model.getColumnCount();
            for (int col = 0; col < cols; col++) {
                if (col > 0) {
                    out.append('\t');
                }
                out.append(tsvCell(model.getColumnName(col)));
            }
            int rows = table.getRowCount();
            for (int viewRow = 0; viewRow < rows; viewRow++) {
                int modelRow = table.convertRowIndexToModel(viewRow);
                out.append("\r\n");
                for (int col = 0; col < cols; col++) {
                    if (col > 0) {
                        out.append('\t');
                    }
                    out.append(tsvCell(model.getValueAt(modelRow, col)));
                }
            }
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(out.toString()), null);
            onTsvCopied.accept(rows);
            return rows;
        }

        private static String tsvCell(Object value) {
            String text = value == null ? "" : value.toString();
            text = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
            if (text.indexOf('\t') >= 0 || text.indexOf('"') >= 0) {
                return "\"" + text.replace("\"", "\"\"") + "\"";
            }
            return text;
        }

        void setRows(List<Node> rows) {
            List<? extends RowSorter.SortKey> keys = sorter.getSortKeys();
            model.rows = rows == null ? List.of() : List.copyOf(rows);
            model.fireTableDataChanged();
            if (keys != null && !keys.isEmpty()) {
                sorter.setSortKeys(keys);
            }
            TableColumns.pack(table);
        }

        void clearSelection() {
            table.clearSelection();
        }

        /** @return true if the row was found and selected */
        boolean select(Node node) {
            if (node == null) {
                table.clearSelection();
                return false;
            }
            for (int i = 0; i < model.rows.size(); i++) {
                if (model.rows.get(i).id().equals(node.id())) {
                    int view = table.convertRowIndexToView(i);
                    if (view < 0) {
                        return false;
                    }
                    table.getSelectionModel().setSelectionInterval(view, view);
                    table.scrollRectToVisible(table.getCellRect(view, 0, true));
                    table.repaint();
                    return true;
                }
            }
            return false;
        }

        Node selected() {
            return nodeAt(table.getSelectedRow());
        }

        private Node nodeAt(int viewRow) {
            if (viewRow < 0) {
                return null;
            }
            int modelRow = table.convertRowIndexToModel(viewRow);
            if (modelRow < 0 || modelRow >= model.rows.size()) {
                return null;
            }
            return model.rows.get(modelRow);
        }
    }

    private static final class Model extends AbstractTableModel {
        private final String[] headers;
        private List<Node> rows = List.of();

        Model(String c1, String c2, String c3) {
            if (c3 == null || c3.isBlank()) {
                headers = new String[]{c1, c2};
            } else {
                headers = new String[]{c1, c2, c3};
            }
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return headers.length;
        }

        @Override
        public String getColumnName(int column) {
            return headers[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Node node = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> node.col1();
                case 1 -> node.col2();
                default -> node.col3();
            };
        }
    }
}
