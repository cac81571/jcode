package com.jcode.service.jakartaee;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Call-graph model for Jakarta EE layers (XHTML → Bean → Service → DAO → Table). */
public final class JakartaModel {

    public enum Layer {
        XHTML, BEAN, SERVICE, DAO, TABLE
    }

    public enum Crud {
        C, R, U, D
    }

    /** Stable identity for linking and filtering. */
    public record NodeId(Layer layer, String key) {
        public NodeId {
            Objects.requireNonNull(layer, "layer");
            key = key == null ? "" : key;
        }
    }

    public record Location(Path file, int line) {
        public Location {
            line = Math.max(1, line);
        }
    }

    /**
     * Display row for one symbol.
     *
     * <p>col1/col2/col3 map to the layer columns (file/class/table, action/method/crud, button/sql).
     */
    public record Node(
            NodeId id,
            String col1,
            String col2,
            String col3,
            Location location
    ) {
        public Node {
            Objects.requireNonNull(id, "id");
            col1 = col1 == null ? "" : col1;
            col2 = col2 == null ? "" : col2;
            col3 = col3 == null ? "" : col3;
        }

        public Layer layer() {
            return id.layer();
        }
    }

    public record Edge(NodeId from, NodeId to) {
        public Edge {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    private final Map<NodeId, Node> nodes = new LinkedHashMap<>();
    private final List<Edge> edges = new ArrayList<>();
    /** Extra aliases that resolve to an existing node (e.g. EL name → bean class method). */
    private final Map<NodeId, NodeId> aliases = new HashMap<>();

    public void put(Node node) {
        if (node == null) {
            return;
        }
        Node previous = nodes.get(node.id());
        if (previous == null) {
            nodes.put(node.id(), node);
            return;
        }
        // Keep the richer SQL/snippet; prefer Outline-style method labels over bare names.
        // When a stub is upgraded to a definition (richer label and/or SQL), take the
        // definition's location so Service/DAO rows jump to their own file / mapper XML.
        String previousCol2 = previous.col2();
        String col2 = preferMethodLabel(previousCol2, node.col2());
        String col3 = !previous.col3().isBlank() ? previous.col3() : node.col3();
        boolean labelUpgraded = !col2.equals(previousCol2) && col2.equals(nullToEmpty(node.col2()));
        boolean sqlUpgraded = previous.col3().isBlank() && !nullToEmpty(node.col3()).isBlank();
        Location loc = preferLocation(previous.location(), node.location(), labelUpgraded || sqlUpgraded);
        if ((previous.col3().isBlank() && !node.col3().isBlank())
                || (previous.location() == null || previous.location().file() == null)
                || !col2.equals(previousCol2)) {
            nodes.put(node.id(), new Node(node.id(), previous.col1(), col2, col3, loc != null ? loc : node.location()));
            return;
        }
        if (!node.col3().isBlank() && previous.col3().isBlank()) {
            nodes.put(node.id(), new Node(previous.id(), previous.col1(), col2, node.col3(), loc));
        }
    }

    /** Prefer {@code name(Type) : Return} over a bare {@code name} from a call-site stub. */
    private static String preferMethodLabel(String previous, String next) {
        if (previous == null || previous.isBlank()) {
            return next == null ? "" : next;
        }
        if (next == null || next.isBlank()) {
            return previous;
        }
        if (next.startsWith(previous + "(") || next.startsWith(previous + " :")) {
            return next;
        }
        if (previous.startsWith(next + "(") || previous.startsWith(next + " :")) {
            return previous;
        }
        return previous;
    }

    /**
     * Prefer a non-null file location. When a call-site stub is upgraded to a definition
     * ({@code labelUpgraded}), the new location wins so jumps land on the defining type.
     */
    private static Location preferLocation(Location previous, Location next, boolean labelUpgraded) {
        boolean previousHasFile = previous != null && previous.file() != null;
        boolean nextHasFile = next != null && next.file() != null;
        if (!previousHasFile) {
            return next;
        }
        if (!nextHasFile) {
            return previous;
        }
        return labelUpgraded ? next : previous;
    }

    /** Replaces an existing node (used when an Impl should own the Service method location). */
    public void putForce(Node node) {
        if (node == null) {
            return;
        }
        Node previous = nodes.get(node.id());
        if (previous == null) {
            nodes.put(node.id(), node);
            return;
        }
        String col3 = !node.col3().isBlank() ? node.col3() : previous.col3();
        nodes.put(node.id(), new Node(node.id(), node.col1(), node.col2(), col3, node.location()));
    }

    public void alias(NodeId from, NodeId to) {
        if (from == null || to == null || from.equals(to)) {
            return;
        }
        aliases.put(from, to);
    }

    public void link(NodeId from, NodeId to) {
        if (from == null || to == null || from.equals(to)) {
            return;
        }
        // Store raw ids; aliases may be registered later, so resolve when traversing.
        edges.add(new Edge(from, to));
    }

    public NodeId resolve(NodeId id) {
        if (id == null) {
            return null;
        }
        NodeId cur = id;
        Set<NodeId> seen = new HashSet<>();
        while (aliases.containsKey(cur) && seen.add(cur)) {
            cur = aliases.get(cur);
        }
        return cur;
    }

    public Node get(NodeId id) {
        NodeId resolved = resolve(id);
        return resolved == null ? null : nodes.get(resolved);
    }

    public Collection<Node> allNodes() {
        return Collections.unmodifiableCollection(nodes.values());
    }

    public List<Edge> edges() {
        return Collections.unmodifiableList(edges);
    }

    public List<Node> nodesInFile(Path file) {
        if (file == null) {
            return List.of();
        }
        Path abs = file.toAbsolutePath().normalize();
        List<Node> out = new ArrayList<>();
        for (Node node : nodes.values()) {
            if (node.location() != null
                    && node.location().file() != null
                    && abs.equals(node.location().file().toAbsolutePath().normalize())) {
                out.add(node);
            }
        }
        return out;
    }

    /**
     * Callers and callees of {@code seeds} (directed), not undirected siblings.
     * Example: Bean.register → InventoryService.reserve and Bean.register → OrderService.register
     * does not make the two Service methods related to each other.
     */
    public Set<NodeId> related(Collection<NodeId> seeds) {
        Set<NodeId> related = new LinkedHashSet<>();
        if (seeds == null || seeds.isEmpty()) {
            return related;
        }
        DirectedEdges dirs = directedEdges();
        List<NodeId> start = seedList(seeds, related);
        walk(start, dirs.outgoing, related); // callees / downstream
        walk(start, dirs.incoming, related); // callers / upstream
        return related;
    }

    /** Downstream only (callees): seed → … → deeper layers. */
    public Set<NodeId> callees(Collection<NodeId> seeds) {
        Set<NodeId> related = new LinkedHashSet<>();
        if (seeds == null || seeds.isEmpty()) {
            return related;
        }
        DirectedEdges dirs = directedEdges();
        List<NodeId> start = seedList(seeds, related);
        walk(start, dirs.outgoing, related);
        return related;
    }

    /** Upstream only (callers): shallower layers → … → seed. */
    public Set<NodeId> callers(Collection<NodeId> seeds) {
        Set<NodeId> related = new LinkedHashSet<>();
        if (seeds == null || seeds.isEmpty()) {
            return related;
        }
        DirectedEdges dirs = directedEdges();
        List<NodeId> start = seedList(seeds, related);
        walk(start, dirs.incoming, related);
        return related;
    }

    private List<NodeId> seedList(Collection<NodeId> seeds, Set<NodeId> related) {
        List<NodeId> start = new ArrayList<>();
        for (NodeId seed : seeds) {
            NodeId r = resolve(seed);
            if (r != null && related.add(r)) {
                start.add(r);
            }
        }
        return start;
    }

    private DirectedEdges directedEdges() {
        Map<NodeId, Set<NodeId>> outgoing = new HashMap<>();
        Map<NodeId, Set<NodeId>> incoming = new HashMap<>();
        for (Edge edge : edges) {
            NodeId from = resolve(edge.from());
            NodeId to = resolve(edge.to());
            if (from == null || to == null || from.equals(to)) {
                continue;
            }
            outgoing.computeIfAbsent(from, k -> new LinkedHashSet<>()).add(to);
            incoming.computeIfAbsent(to, k -> new LinkedHashSet<>()).add(from);
        }
        return new DirectedEdges(outgoing, incoming);
    }

    private record DirectedEdges(Map<NodeId, Set<NodeId>> outgoing, Map<NodeId, Set<NodeId>> incoming) {
    }

    private static void walk(List<NodeId> seeds, Map<NodeId, Set<NodeId>> adj, Set<NodeId> related) {
        List<NodeId> queue = new ArrayList<>(seeds);
        for (int i = 0; i < queue.size(); i++) {
            for (NodeId n : adj.getOrDefault(queue.get(i), Set.of())) {
                if (related.add(n)) {
                    queue.add(n);
                }
            }
        }
    }

    public Map<Layer, List<Node>> byLayer(Collection<NodeId> filter) {
        Map<Layer, List<Node>> map = new EnumMap<>(Layer.class);
        for (Layer layer : Layer.values()) {
            map.put(layer, new ArrayList<>());
        }
        Set<NodeId> allow = filter == null ? null : new HashSet<>(filter);
        for (Node node : nodes.values()) {
            if (allow != null && !allow.contains(node.id())) {
                continue;
            }
            map.get(node.layer()).add(node);
        }
        return map;
    }

    public static NodeId xhtmlId(String fileName, String bean, String method, String button) {
        return new NodeId(Layer.XHTML, fileName + "|" + bean + "." + method + "|" + nullToEmpty(button));
    }

    public static NodeId beanId(String typeOrNamed, String method) {
        return new NodeId(Layer.BEAN, typeOrNamed + "." + method);
    }

    public static NodeId serviceId(String type, String method) {
        return new NodeId(Layer.SERVICE, type + "." + method);
    }

    public static NodeId daoId(String type, String method) {
        return new NodeId(Layer.DAO, type + "." + method);
    }

    public static NodeId tableId(String table, Crud crud) {
        return new NodeId(Layer.TABLE, table + "|" + crud);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
