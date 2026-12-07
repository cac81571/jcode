package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Layer;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;
import com.jcode.service.jakartaee.JavaCallParser.Kind;
import com.jcode.service.jakartaee.JavaCallParser.TypeInfo;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Selects the subgraph related to the open file (and optional focus node). */
public final class JakartaTrace {

    public record View(
            Map<Layer, List<Node>> layers,
            Set<NodeId> scope,
            String status,
            Layer anchorLayer
    ) {
        public View {
            layers = layers == null ? Map.of() : Map.copyOf(layers);
            scope = scope == null ? Set.of() : Set.copyOf(scope);
            status = status == null ? "" : status;
        }
    }

    private JakartaTrace() {
    }

    public static View forFile(JakartaModel model, Path file) {
        if (model == null) {
            return empty("No model");
        }
        if (file == null) {
            return empty("Open a file");
        }
        List<Node> seeds = new ArrayList<>(model.nodesInFile(file));
        String name = file.getFileName() == null ? "" : file.getFileName().toString();
        String stem = stripExt(name);
        String serviceStem = stem.endsWith("Impl") ? stem.substring(0, stem.length() - 4) : stem;
        for (Node node : model.allNodes()) {
            if (seeds.contains(node)) {
                continue;
            }
            String key = node.id().key();
            if (stem.equalsIgnoreCase(node.col1())
                    || serviceStem.equalsIgnoreCase(node.col1())
                    || name.equalsIgnoreCase(node.col1())
                    || key.startsWith(stem + ".")
                    || key.startsWith(serviceStem + ".")
                    || key.startsWith(name + "|")) {
                seeds.add(node);
            }
        }
        Layer anchor = detectAnchorLayer(model, file, seeds);
        if (seeds.isEmpty()) {
            return empty("No Jakarta EE symbols for this file", anchor);
        }
        Set<NodeId> seedIds = new HashSet<>();
        for (Node seed : seeds) {
            seedIds.add(seed.id());
        }
        Set<NodeId> scope = model.related(seedIds);
        Map<Layer, List<Node>> layers = dedupeLayers(model.byLayer(scope));
        int total = countRows(layers);
        return new View(layers, scope, total + " related symbol(s)", anchor);
    }

    /**
     * Filters relative to the analysis anchor layer:
     * <ul>
     *   <li>selection below anchor → only deeper layers (callees)</li>
     *   <li>selection above anchor → only shallower layers (callers)</li>
     *   <li>selection on anchor → both directions</li>
     * </ul>
     * Unfiltered layers keep {@code current} rows. Filtered layers are recomputed
     * from {@code analysis} so re-selecting a peer (e.g. another DAO) does not
     * nest-filter Table down to empty.
     */
    public static View filterWithin(JakartaModel model, View analysis, View current, Node focus) {
        if (current == null) {
            return empty("No model");
        }
        if (focus == null || model == null) {
            return current;
        }
        View pool = analysis != null ? analysis : current;
        Layer anchor = pool.anchorLayer() != null
                ? pool.anchorLayer()
                : (current.anchorLayer() != null ? current.anchorLayer() : focus.layer());
        Set<NodeId> analysisIds = new HashSet<>(pool.scope());
        Set<NodeId> downstream = model.callees(List.of(focus.id()));
        downstream.retainAll(analysisIds);
        Set<NodeId> upstream = model.callers(List.of(focus.id()));
        upstream.retainAll(analysisIds);

        int focusDepth = focus.layer().ordinal();
        int anchorDepth = anchor.ordinal();
        boolean filterDown = focusDepth >= anchorDepth;
        boolean filterUp = focusDepth <= anchorDepth;

        Map<Layer, List<Node>> raw = new EnumMap<>(Layer.class);
        Set<NodeId> scope = new HashSet<>();
        for (Layer layer : Layer.values()) {
            int depth = layer.ordinal();
            List<Node> rows;
            if (filterDown && depth > focusDepth) {
                rows = keepMatching(pool.layers().getOrDefault(layer, List.of()), downstream);
            } else if (filterUp && depth < focusDepth) {
                rows = keepMatching(pool.layers().getOrDefault(layer, List.of()), upstream);
            } else {
                rows = new ArrayList<>(current.layers().getOrDefault(layer, List.of()));
            }
            raw.put(layer, rows);
            for (Node node : rows) {
                scope.add(node.id());
            }
        }
        Map<Layer, List<Node>> layers = dedupeLayers(raw);
        return new View(layers, scope, "Filtered by " + focus.col1() + "." + focus.col2(), anchor);
    }

    /** @see #filterWithin(JakartaModel, View, View, Node) */
    public static View filterWithin(JakartaModel model, View base, Node focus) {
        return filterWithin(model, base, base, focus);
    }

    private static List<Node> keepMatching(List<Node> baseRows, Set<NodeId> allow) {
        List<Node> rows = new ArrayList<>();
        for (Node node : baseRows) {
            if (allow.contains(node.id())) {
                rows.add(node);
            }
        }
        return rows;
    }

    static Layer detectAnchorLayer(JakartaModel model, Path file, List<Node> seeds) {
        if (file != null) {
            String name = file.getFileName() == null ? "" : file.getFileName().toString();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".xhtml")) {
                return Layer.XHTML;
            }
            if (lower.endsWith("mapper.xml") || lower.endsWith("dao.xml")) {
                return Layer.DAO;
            }
            if (lower.endsWith(".java")) {
                try {
                    String text = com.jcode.service.SearchService.readText(file);
                    Path projectRoot = JakartaProjectIndex.resolveProjectRoot(file);
                    JakartaLayerConfig layers = JakartaLayerConfig.forProject(projectRoot);
                    TypeInfo info = JavaCallParser.parse(file, text, layers);
                    if (info != null) {
                        Layer fromKind = layerOf(info.kind());
                        if (fromKind != null) {
                            return fromKind;
                        }
                    }
                } catch (Exception ignored) {
                    // fall through to seed heuristic
                }
            }
        }
        return majorityLayer(seeds);
    }

    private static Layer layerOf(Kind kind) {
        return switch (kind) {
            case BEAN -> Layer.BEAN;
            case SERVICE, SERVICE_IMPL -> Layer.SERVICE;
            case DAO -> Layer.DAO;
            case OTHER -> null;
        };
    }

    private static Layer majorityLayer(List<Node> seeds) {
        if (seeds == null || seeds.isEmpty()) {
            return Layer.SERVICE;
        }
        Map<Layer, Integer> counts = new EnumMap<>(Layer.class);
        for (Node seed : seeds) {
            counts.merge(seed.layer(), 1, Integer::sum);
        }
        Layer best = Layer.SERVICE;
        int bestCount = -1;
        for (Map.Entry<Layer, Integer> e : counts.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    /** Collapse duplicate display rows (especially Table name + CRUD). */
    static Map<Layer, List<Node>> dedupeLayers(Map<Layer, List<Node>> layers) {
        Map<Layer, List<Node>> out = new EnumMap<>(Layer.class);
        for (Layer layer : Layer.values()) {
            out.put(layer, dedupe(layer, layers.getOrDefault(layer, List.of())));
        }
        return out;
    }

    private static List<Node> dedupe(Layer layer, List<Node> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        Map<String, Node> best = new LinkedHashMap<>();
        for (Node node : rows) {
            String key = displayKey(layer, node);
            Node previous = best.get(key);
            if (previous == null) {
                best.put(key, node);
                continue;
            }
            if (previous.col3().isBlank() && !node.col3().isBlank()) {
                best.put(key, node);
            }
        }
        return new ArrayList<>(best.values());
    }

    private static String displayKey(Layer layer, Node node) {
        return switch (layer) {
            case TABLE -> norm(node.col1()) + "|" + norm(node.col2());
            case DAO, BEAN, SERVICE -> norm(node.col1()) + "|" + norm(node.col2());
            case XHTML -> norm(node.col1()) + "|" + norm(node.col2()) + "|" + norm(node.col3());
        };
    }

    private static String norm(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static int countRows(Map<Layer, List<Node>> layers) {
        int total = 0;
        for (List<Node> rows : layers.values()) {
            total += rows.size();
        }
        return total;
    }

    private static View empty(String status) {
        return empty(status, null);
    }

    private static View empty(String status, Layer anchor) {
        Map<Layer, List<Node>> layers = new EnumMap<>(Layer.class);
        for (Layer layer : Layer.values()) {
            layers.put(layer, List.of());
        }
        return new View(layers, Set.of(), status, anchor);
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }
}
