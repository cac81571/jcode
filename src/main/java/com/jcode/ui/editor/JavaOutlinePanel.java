package com.jcode.ui.editor;

import com.jcode.service.JavaFileCallHierarchy;
import com.jcode.service.JavaFileCallHierarchy.CallNode;
import com.jcode.service.JavaFileCallHierarchy.Method;
import com.jcode.service.JavaOutlineParser;
import com.jcode.service.JavaOutlineParser.Kind;
import com.jcode.service.JavaOutlineParser.Symbol;
import com.jcode.ui.RowSelection;
import com.jcode.ui.TableColumns;
import com.jcode.ui.UiFonts;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.RowSorter;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Right-side Java tools: Structure (outline) and Calls (same-file callees).
 * Selecting any row jumps to its source line. Click column headers to sort.
 */
public final class JavaOutlinePanel extends JPanel {

    private final JLabel title = new JLabel("Java");
    private final JLabel structureStatus = new JLabel(" ");
    private final JLabel callsStatus = new JLabel(" ");
    private final JTextField filterField = new JTextField();
    private final SymbolTable classes = new SymbolTable("Class");
    private final SymbolTable fields = new SymbolTable("Field");
    private final SymbolTable methods = new SymbolTable("Method");
    private final MethodTable callMethods = new MethodTable();
    private final CalleeTable callees = new CalleeTable();
    private final JTabbedPane tabs = new JTabbedPane(JTabbedPane.TOP);
    private List<Symbol> types = List.of();
    private JavaFileCallHierarchy.Index callIndex = JavaFileCallHierarchy.Index.EMPTY;
    private boolean suppress;
    private boolean suppressCalls;
    private IntConsumer onJump = line -> {
    };
    private IntSupplier caretLine = () -> -1;

    public JavaOutlinePanel() {
        super(new BorderLayout(0, 4));
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        setPreferredSize(new Dimension(280, 200));
        setMinimumSize(new Dimension(180, 120));
        title.setFont(UiFonts.ui(13f));

        filterField.putClientProperty("JTextField.placeholderText", "Filter");
        filterField.setToolTipText("Filter by class, field, method, or annotation");
        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyStructureView();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyStructureView();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyStructureView();
            }
        });

        classes.onSelect(symbol -> {
            if (suppress || symbol == null) {
                return;
            }
            showMembers(symbol);
            jumpLater(symbol.line());
        });
        fields.onSelect(symbol -> {
            if (!suppress && symbol != null) {
                jumpLater(symbol.line());
            }
        });
        methods.onSelect(symbol -> {
            if (!suppress && symbol != null) {
                jumpLater(symbol.line());
            }
        });
        callMethods.onSelect(method -> {
            if (suppressCalls || method == null) {
                return;
            }
            showCallees(method);
            jumpLater(method.line());
        });
        callees.onJump(line -> {
            if (!suppressCalls && line > 0) {
                jumpLater(line);
            }
        });

        tabs.setFont(UiFonts.ui(11f));
        tabs.addTab("Structure", buildStructurePanel());
        tabs.addTab("Calls", buildCallsPanel());
        tabs.addChangeListener(e -> {
            if (isStructureTabSelected()) {
                revealCaretInStructure();
            }
        });

        add(title, BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);
    }

    private JPanel buildStructurePanel() {
        JSplitPane members = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT,
                section("Field", fields.table),
                section("Method", methods.table));
        members.setResizeWeight(0.5);
        members.setContinuousLayout(true);
        JSplitPane body = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT,
                section("Class", classes.table),
                members);
        body.setResizeWeight(0.34);
        body.setContinuousLayout(true);

        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        panel.add(filterField, BorderLayout.NORTH);
        panel.add(body, BorderLayout.CENTER);
        panel.add(structureStatus, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildCallsPanel() {
        JSplitPane body = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT,
                section("Method", callMethods.table),
                section("Callees", callees.table));
        body.setResizeWeight(0.45);
        body.setContinuousLayout(true);

        JPanel panel = new JPanel(new BorderLayout(0, 4));
        panel.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        panel.add(body, BorderLayout.CENTER);
        panel.add(callsStatus, BorderLayout.SOUTH);
        return panel;
    }

    public void setOnJump(IntConsumer onJump) {
        this.onJump = onJump != null ? onJump : line -> {
        };
    }

    /** 1-based editor caret line; used to highlight the enclosing method in Structure. */
    public void setCaretLineSupplier(IntSupplier caretLine) {
        this.caretLine = caretLine != null ? caretLine : () -> -1;
    }

    /** After the click finishes, so moving focus to the editor does not drop the caret move. */
    private void jumpLater(int line) {
        SwingUtilities.invokeLater(() -> onJump.accept(line));
    }

    public void showSource(String fileName, String source) {
        title.setText((fileName == null ? "" : fileName));
        String text = source == null ? "" : source;
        types = flattenTypes(JavaOutlineParser.parse(text));
        callIndex = JavaFileCallHierarchy.parse(text);
        applyStructureView();
        applyCallsView();
        if (isStructureTabSelected()) {
            revealCaretInStructure();
        }
    }

    /**
     * Selects the class / method that encloses the editor caret (no jump).
     * Intended for caret-line changes while the Structure tab is visible.
     */
    public void revealCaretInStructure() {
        if (!isShowing() || !isStructureTabSelected() || types.isEmpty()) {
            return;
        }
        int line = caretLine.getAsInt();
        if (line < 1) {
            return;
        }
        selectAtLine(line);
    }

    private boolean isStructureTabSelected() {
        return tabs.getSelectedIndex() == 0;
    }

    /** Highlights the enclosing type and method for {@code line} without moving the editor caret. */
    private void selectAtLine(int line) {
        Enclosing hit = findEnclosing(line);
        if (hit.type() == null) {
            return;
        }
        if (sameSymbol(classes.selected(), hit.type()) && sameSymbol(methods.selected(), hit.method())) {
            return;
        }
        String query = query();
        List<Symbol> shown = filterTypes(types, query);
        int typeIndex = indexOf(shown, hit.type());
        if (typeIndex < 0) {
            return;
        }
        suppress = true;
        try {
            if (!sameSymbol(classes.selected(), hit.type())) {
                classes.setRows(shown);
                classes.selectModelIndex(typeIndex);
                showMembers(classes.selected());
            }
            if (hit.method() != null) {
                int methodIndex = indexOf(methodsRows(), hit.method());
                if (methodIndex >= 0) {
                    methods.selectModelIndex(methodIndex);
                } else {
                    methods.clearSelection();
                }
            } else {
                methods.clearSelection();
            }
        } finally {
            suppress = false;
        }
    }

    private static boolean sameSymbol(Symbol a, Symbol b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.line() == b.line() && a.label().equals(b.label()) && a.kind() == b.kind();
    }

    private List<Symbol> methodsRows() {
        return methods.rows();
    }

    private record Enclosing(Symbol type, Symbol method) {
    }

    private Enclosing findEnclosing(int line) {
        Symbol bestType = null;
        Symbol bestMethod = null;
        int bestMethodStart = -1;
        for (Symbol type : types) {
            List<Symbol> children = type.children();
            for (int i = 0; i < children.size(); i++) {
                Symbol child = children.get(i);
                if (child.kind() != Kind.METHOD && child.kind() != Kind.CONSTRUCTOR) {
                    continue;
                }
                int nextStart = Integer.MAX_VALUE;
                for (int j = i + 1; j < children.size(); j++) {
                    nextStart = children.get(j).line();
                    break;
                }
                int end = Math.max(child.line(), nextStart - 1);
                if (child.line() <= line && line <= end && child.line() >= bestMethodStart) {
                    bestType = type;
                    bestMethod = child;
                    bestMethodStart = child.line();
                }
            }
        }
        if (bestType != null) {
            return new Enclosing(bestType, bestMethod);
        }
        for (Symbol type : types) {
            if (type.line() <= line && (bestType == null || type.line() >= bestType.line())) {
                bestType = type;
            }
        }
        return new Enclosing(bestType, null);
    }

    public void showMessage(String message) {
        title.setText("Java");
        types = List.of();
        callIndex = JavaFileCallHierarchy.Index.EMPTY;
        suppress = true;
        suppressCalls = true;
        try {
            classes.setRows(List.of());
            fields.setRows(List.of());
            methods.setRows(List.of());
            callMethods.setRows(List.of());
            callees.setRows(List.of());
        } finally {
            suppress = false;
            suppressCalls = false;
        }
        String text = message == null ? " " : message;
        structureStatus.setText(text);
        callsStatus.setText(text);
    }

    private void applyStructureView() {
        Symbol previous = classes.selected();
        String query = query();
        List<Symbol> shown = filterTypes(types, query);
        int index = indexOf(shown, previous);
        if (index < 0 && !shown.isEmpty()) {
            index = 0;
        }
        suppress = true;
        try {
            classes.setRows(shown);
            classes.selectModelIndex(index);
            showMembers(classes.selected());
        } finally {
            suppress = false;
        }
        if (types.isEmpty()) {
            structureStatus.setText("No classes");
        } else if (query.isEmpty()) {
            structureStatus.setText(types.size() + " class(es)");
        } else {
            structureStatus.setText(shown.size() + " / " + types.size() + " class(es)");
        }
    }

    private void applyCallsView() {
        Method previous = callMethods.selected();
        List<Method> rows = callIndex.methods();
        int index = indexOfMethod(rows, previous);
        if (index < 0 && !rows.isEmpty()) {
            index = 0;
        }
        suppressCalls = true;
        try {
            callMethods.setRows(rows);
            callMethods.selectModelIndex(index);
            showCallees(callMethods.selected());
        } finally {
            suppressCalls = false;
        }
        if (rows.isEmpty()) {
            callsStatus.setText("No methods");
        } else {
            callsStatus.setText(rows.size() + " method(s)");
        }
    }

    private void showCallees(Method method) {
        List<CallNode> rows = method == null
                ? List.of()
                : callIndex.calleeHierarchy(method.name());
        suppressCalls = true;
        try {
            callees.setRows(rows);
        } finally {
            suppressCalls = false;
        }
        if (method == null) {
            callsStatus.setText(callIndex.methods().isEmpty() ? "No methods" : "Select a method");
        } else if (rows.isEmpty()) {
            callsStatus.setText(method.label() + " — no local callees");
        } else {
            callsStatus.setText(method.label() + " — " + rows.size() + " callee(s)");
        }
    }

    private void showMembers(Symbol type) {
        String query = query();
        boolean classNameHit = type != null && (query.isEmpty()
                || contains(type.label(), query)
                || contains(type.annotations(), query));
        List<Symbol> fieldRows = new ArrayList<>();
        List<Symbol> methodRows = new ArrayList<>();
        if (type != null) {
            for (Symbol child : type.children()) {
                boolean visible = query.isEmpty() || classNameHit
                        || contains(child.label(), query)
                        || contains(child.annotations(), query);
                if (!visible) {
                    continue;
                }
                if (child.kind() == Kind.FIELD) {
                    fieldRows.add(child);
                } else if (child.kind() == Kind.METHOD || child.kind() == Kind.CONSTRUCTOR) {
                    methodRows.add(child);
                }
            }
        }
        suppress = true;
        try {
            fields.setRows(fieldRows);
            methods.setRows(methodRows);
        } finally {
            suppress = false;
        }
    }

    private String query() {
        return filterField.getText() == null ? "" : filterField.getText().trim();
    }

    private static List<Symbol> filterTypes(List<Symbol> types, String query) {
        if (query.isEmpty()) {
            return types;
        }
        List<Symbol> shown = new ArrayList<>();
        for (Symbol type : types) {
            if (contains(type.label(), query)
                    || contains(type.annotations(), query)
                    || hasMatchingMember(type, query)) {
                shown.add(type);
            }
        }
        return shown;
    }

    private static boolean hasMatchingMember(Symbol type, String query) {
        for (Symbol child : type.children()) {
            if (child.kind() != Kind.TYPE
                    && (contains(child.label(), query) || contains(child.annotations(), query))) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(String label, String query) {
        return label != null && label.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private static List<Symbol> flattenTypes(List<Symbol> symbols) {
        List<Symbol> types = new ArrayList<>();
        collectTypes(symbols, types);
        return types;
    }

    private static void collectTypes(List<Symbol> symbols, List<Symbol> out) {
        for (Symbol symbol : symbols) {
            if (symbol.kind() != Kind.TYPE) {
                continue;
            }
            out.add(symbol);
            collectTypes(symbol.children(), out);
        }
    }

    private static int indexOf(List<Symbol> types, Symbol previous) {
        if (previous == null) {
            return -1;
        }
        for (int i = 0; i < types.size(); i++) {
            Symbol type = types.get(i);
            if (type.line() == previous.line() && type.label().equals(previous.label())) {
                return i;
            }
        }
        for (int i = 0; i < types.size(); i++) {
            if (types.get(i).label().equals(previous.label())) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfMethod(List<Method> methods, Method previous) {
        if (previous == null) {
            return -1;
        }
        for (int i = 0; i < methods.size(); i++) {
            Method method = methods.get(i);
            if (method.line() == previous.line() && method.name().equals(previous.name())) {
                return i;
            }
        }
        for (int i = 0; i < methods.size(); i++) {
            if (methods.get(i).name().equals(previous.name())) {
                return i;
            }
        }
        return -1;
    }

    private static JPanel section(String title, JTable table) {
        JPanel panel = new JPanel(new BorderLayout(0, 2));
        JLabel label = new JLabel(title);
        label.setFont(UiFonts.ui(12f));
        label.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        panel.add(label, BorderLayout.NORTH);
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private static final class SymbolTable {
        private final SymbolModel model = new SymbolModel();
        private final JTable table = new JTable(model);
        private final TableRowSorter<SymbolModel> sorter = new TableRowSorter<>(model);
        private java.util.function.Consumer<Symbol> onSelect = s -> {
        };

        SymbolTable(String nameHeader) {
            model.nameHeader = nameHeader;
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            RowSelection.install(table);
            table.setRowHeight(20);
            table.setFillsViewportHeight(true);
            table.setShowGrid(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
            table.getColumnModel().getColumn(0).setMaxWidth(72);
            table.getColumnModel().getColumn(1).setMaxWidth(88);
            DefaultTableCellRenderer center = new DefaultTableCellRenderer();
            center.setHorizontalAlignment(SwingConstants.RIGHT);
            table.getColumnModel().getColumn(0).setCellRenderer(center);
            sorter.setSortsOnUpdates(true);
            sorter.setSortKeys(List.of());
            table.setRowSorter(sorter);
            table.getTableHeader().setToolTipText("Click to sort");
            table.getSelectionModel().addListSelectionListener(e -> {
                if (e.getValueIsAdjusting()) {
                    return;
                }
                onSelect.accept(selected());
            });
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) {
                        return;
                    }
                    int viewRow = table.rowAtPoint(e.getPoint());
                    if (viewRow >= 0 && viewRow == table.getSelectedRow()) {
                        onSelect.accept(symbolAt(viewRow));
                    }
                }
            });
        }

        private Symbol symbolAt(int viewRow) {
            if (viewRow < 0) {
                return null;
            }
            int modelRow = table.convertRowIndexToModel(viewRow);
            if (modelRow < 0 || modelRow >= model.rows.size()) {
                return null;
            }
            return model.rows.get(modelRow);
        }

        void onSelect(java.util.function.Consumer<Symbol> onSelect) {
            this.onSelect = onSelect != null ? onSelect : s -> {
            };
        }

        void setRows(List<Symbol> rows) {
            List<? extends RowSorter.SortKey> keys = sorter.getSortKeys();
            model.rows = rows == null ? List.of() : List.copyOf(rows);
            model.fireTableDataChanged();
            if (keys != null && !keys.isEmpty()) {
                sorter.setSortKeys(keys);
            }
            TableColumns.pack(table);
            table.clearSelection();
        }

        void selectModelIndex(int modelIndex) {
            if (modelIndex < 0 || modelIndex >= model.rows.size()) {
                table.clearSelection();
                return;
            }
            int viewIndex = table.convertRowIndexToView(modelIndex);
            if (viewIndex < 0) {
                table.clearSelection();
                return;
            }
            table.setRowSelectionInterval(viewIndex, viewIndex);
            table.scrollRectToVisible(table.getCellRect(viewIndex, 0, true));
        }

        void clearSelection() {
            table.clearSelection();
        }

        Symbol selected() {
            int row = table.getSelectedRow();
            if (row < 0) {
                return null;
            }
            int modelRow = table.convertRowIndexToModel(row);
            if (modelRow < 0 || modelRow >= model.rows.size()) {
                return null;
            }
            return model.rows.get(modelRow);
        }

        List<Symbol> rows() {
            return model.rows;
        }
    }

    private static final class SymbolModel extends AbstractTableModel {
        private String nameHeader = "Name";
        private List<Symbol> rows = List.of();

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
                case 1 -> "Access";
                case 2 -> nameHeader;
                default -> "Annotation";
            };
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Symbol symbol = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> symbol.line();
                case 1 -> symbol.access();
                case 2 -> symbol.label();
                default -> symbol.annotations();
            };
        }
    }

    private static final class MethodTable {
        private final MethodModel model = new MethodModel();
        private final JTable table = new JTable(model);
        private final TableRowSorter<MethodModel> sorter = new TableRowSorter<>(model);
        private java.util.function.Consumer<Method> onSelect = m -> {
        };

        MethodTable() {
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            RowSelection.install(table);
            table.setRowHeight(20);
            table.setFillsViewportHeight(true);
            table.setShowGrid(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
            table.getColumnModel().getColumn(0).setMaxWidth(72);
            table.getColumnModel().getColumn(1).setMaxWidth(88);
            DefaultTableCellRenderer right = new DefaultTableCellRenderer();
            right.setHorizontalAlignment(SwingConstants.RIGHT);
            table.getColumnModel().getColumn(0).setCellRenderer(right);
            sorter.setSortsOnUpdates(true);
            sorter.setSortKeys(List.of());
            table.setRowSorter(sorter);
            table.getTableHeader().setToolTipText("Click to sort");
            table.getSelectionModel().addListSelectionListener(e -> {
                if (e.getValueIsAdjusting()) {
                    return;
                }
                onSelect.accept(selected());
            });
            table.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger()) {
                        return;
                    }
                    int viewRow = table.rowAtPoint(e.getPoint());
                    if (viewRow >= 0 && viewRow == table.getSelectedRow()) {
                        onSelect.accept(methodAt(viewRow));
                    }
                }
            });
        }

        private Method methodAt(int viewRow) {
            if (viewRow < 0) {
                return null;
            }
            int modelRow = table.convertRowIndexToModel(viewRow);
            if (modelRow < 0 || modelRow >= model.rows.size()) {
                return null;
            }
            return model.rows.get(modelRow);
        }

        void onSelect(java.util.function.Consumer<Method> onSelect) {
            this.onSelect = onSelect != null ? onSelect : m -> {
            };
        }

        void setRows(List<Method> rows) {
            List<? extends RowSorter.SortKey> keys = sorter.getSortKeys();
            model.rows = rows == null ? List.of() : List.copyOf(rows);
            model.fireTableDataChanged();
            if (keys != null && !keys.isEmpty()) {
                sorter.setSortKeys(keys);
            }
            TableColumns.pack(table);
            table.clearSelection();
        }

        void selectModelIndex(int modelIndex) {
            if (modelIndex < 0 || modelIndex >= model.rows.size()) {
                table.clearSelection();
                return;
            }
            int viewIndex = table.convertRowIndexToView(modelIndex);
            if (viewIndex < 0) {
                table.clearSelection();
                return;
            }
            table.setRowSelectionInterval(viewIndex, viewIndex);
            table.scrollRectToVisible(table.getCellRect(viewIndex, 0, true));
        }

        Method selected() {
            int row = table.getSelectedRow();
            if (row < 0) {
                return null;
            }
            int modelRow = table.convertRowIndexToModel(row);
            if (modelRow < 0 || modelRow >= model.rows.size()) {
                return null;
            }
            return model.rows.get(modelRow);
        }
    }

    private static final class MethodModel extends AbstractTableModel {
        private List<Method> rows = List.of();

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
                case 1 -> "Access";
                default -> "Method";
            };
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            Method method = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> method.line();
                case 1 -> method.access();
                default -> method.label();
            };
        }
    }

    private static final class CalleeTable {
        /** Model column: call-site line (caller). */
        private static final int COL_CALL = 1;
        /** Model column: callee declaration line. */
        private static final int COL_LINE = 2;

        private final CalleeModel model = new CalleeModel();
        private final JTable table = new JTable(model);
        private final TableRowSorter<CalleeModel> sorter = new TableRowSorter<>(model);
        private IntConsumer onJump = line -> {
        };
        /** Last clicked model column; Call jumps to call-site, others to declaration. */
        private int jumpColumn = COL_LINE;

        CalleeTable() {
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            RowSelection.install(table);
            table.setRowHeight(20);
            table.setFillsViewportHeight(true);
            table.setShowGrid(false);
            table.setIntercellSpacing(new Dimension(0, 0));
            table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
            table.getColumnModel().getColumn(0).setMaxWidth(56);
            table.getColumnModel().getColumn(COL_CALL).setMaxWidth(72);
            table.getColumnModel().getColumn(COL_LINE).setMaxWidth(72);
            DefaultTableCellRenderer right = new DefaultTableCellRenderer();
            right.setHorizontalAlignment(SwingConstants.RIGHT);
            table.getColumnModel().getColumn(0).setCellRenderer(right);
            table.getColumnModel().getColumn(COL_CALL).setCellRenderer(right);
            table.getColumnModel().getColumn(COL_LINE).setCellRenderer(right);
            sorter.setSortsOnUpdates(true);
            sorter.setSortKeys(List.of());
            table.setRowSorter(sorter);
            table.getTableHeader().setToolTipText("Click to sort");
            table.getSelectionModel().addListSelectionListener(e -> {
                if (e.getValueIsAdjusting()) {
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
                    int viewCol = table.columnAtPoint(e.getPoint());
                    if (viewRow < 0) {
                        return;
                    }
                    if (viewCol >= 0) {
                        jumpColumn = table.convertColumnIndexToModel(viewCol);
                    }
                    // Re-clicking the selected row still jumps (selection event may not fire).
                    if (viewRow == table.getSelectedRow()) {
                        jumpSelected();
                    }
                }
            });
        }

        void onJump(IntConsumer onJump) {
            this.onJump = onJump != null ? onJump : line -> {
            };
        }

        private void jumpSelected() {
            CallNode node = selected();
            if (node == null) {
                return;
            }
            onJump.accept(jumpColumn == COL_CALL ? node.callLine() : node.line());
        }

        void setRows(List<CallNode> rows) {
            List<? extends RowSorter.SortKey> keys = sorter.getSortKeys();
            model.rows = rows == null ? List.of() : List.copyOf(rows);
            model.fireTableDataChanged();
            if (keys != null && !keys.isEmpty()) {
                sorter.setSortKeys(keys);
            }
            TableColumns.pack(table);
            table.clearSelection();
            jumpColumn = COL_LINE;
        }

        CallNode selected() {
            int row = table.getSelectedRow();
            if (row < 0) {
                return null;
            }
            int modelRow = table.convertRowIndexToModel(row);
            if (modelRow < 0 || modelRow >= model.rows.size()) {
                return null;
            }
            return model.rows.get(modelRow);
        }
    }

    private static final class CalleeModel extends AbstractTableModel {
        private List<CallNode> rows = List.of();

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
                case 0 -> "Depth";
                case 1 -> "Call";
                case 2 -> "Line";
                default -> "Method";
            };
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex <= 2 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            CallNode node = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> node.depth();
                case 1 -> node.callLine();
                case 2 -> node.line();
                default -> indent(node.depth()) + node.label();
            };
        }

        private static String indent(int depth) {
            if (depth <= 1) {
                return "";
            }
            return "  ".repeat(depth - 1);
        }
    }
}
