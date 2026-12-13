package com.jcode.service.jakartaee;

import com.jcode.service.ProjectCatalog;
import com.jcode.service.SearchService;
import com.jcode.service.WorkspaceFiles;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.MyBatisXmlParser.Statement;
import com.jcode.service.jakartaee.XhtmlCallParser.Binding;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Builds a {@link JakartaModel} for a project root (mtime-cached per file). */
public final class JakartaProjectIndex {

    private static final Map<Path, CacheEntry> CACHE = new ConcurrentHashMap<>();

    private record CacheEntry(long mtime, String text) {
    }

    private JakartaProjectIndex() {
    }

    public static Path resolveProjectRoot(Path file) {
        if (file == null) {
            return null;
        }
        Path abs = file.toAbsolutePath().normalize();
        Path best = null;
        for (ProjectCatalog.Project project : ProjectCatalog.all()) {
            Path root = project.path().toAbsolutePath().normalize();
            if (abs.startsWith(root) && (best == null || root.getNameCount() > best.getNameCount())) {
                best = root;
            }
        }
        if (best != null) {
            return best;
        }
        Path p = Files.isDirectory(abs) ? abs : abs.getParent();
        while (p != null) {
            if (Files.isDirectory(p.resolve("src").resolve("main"))) {
                return p;
            }
            p = p.getParent();
        }
        return Files.isDirectory(abs) ? abs : abs.getParent();
    }

    public static JakartaModel build(Path projectRoot) throws IOException {
        JakartaModel model = new JakartaModel();
        if (projectRoot == null || !Files.isDirectory(projectRoot)) {
            return model;
        }
        JakartaLayerConfig layers = JakartaLayerConfig.forProject(projectRoot);
        List<Path> files = WorkspaceFiles.listFiles(projectRoot);
        List<JavaCallParser.TypeInfo> javaTypes = new ArrayList<>();
        for (Path file : files) {
            String name = file.getFileName() == null ? "" : file.getFileName().toString();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".xhtml")) {
                String text = readCached(file);
                for (Binding binding : XhtmlCallParser.parse(file, text)) {
                    model.put(binding.node());
                    model.link(binding.node().id(), JakartaModel.beanId(binding.bean(), binding.method()));
                }
            } else if (lower.endsWith(".xml") && isMapperXml(name, file)) {
                String text = readCached(file);
                for (Statement st : MyBatisXmlParser.parse(file, text)) {
                    // Force so a later Service/Bean call stub cannot steal the jump location.
                    model.putForce(st.daoNode());
                    // Also alias FQCN-style ids used by SqlSession strings.
                    String simple = st.daoNode().col1();
                    model.alias(JakartaModel.daoId(simpleName(st.namespace()), st.id()), st.daoNode().id());
                    for (Node table : st.tableNodes()) {
                        model.put(table);
                        model.link(st.daoNode().id(), table.id());
                    }
                }
            } else if (lower.endsWith(".java")) {
                String text = readCached(file);
                JavaCallParser.TypeInfo info = JavaCallParser.parse(file, text, layers);
                if (info != null) {
                    javaTypes.add(info);
                }
            }
        }
        for (JavaCallParser.TypeInfo info : javaTypes) {
            JavaCallParser.contribute(model, info);
        }
        // OrderDao.foo → OrderClient.foo when both exist (MyBatis Client + SqlClient.xml pattern).
        aliasDaoToMatchingClient(model);
        return model;
    }

    /**
     * When a {@code *Dao} method and a same-stem {@code *Client} method both exist, alias the Dao
     * id to the Client id so SQL / tables from {@code *SqlClient.xml} attach to the call chain.
     */
    private static void aliasDaoToMatchingClient(JakartaModel model) {
        List<Node> daoNodes = new ArrayList<>();
        for (Node node : model.allNodes()) {
            if (node.layer() == JakartaModel.Layer.DAO) {
                daoNodes.add(node);
            }
        }
        for (Node dao : daoNodes) {
            String type = dao.col1();
            if (!type.endsWith("Dao") && !type.endsWith("DAO")) {
                continue;
            }
            String stem = type.endsWith("DAO")
                    ? type.substring(0, type.length() - 3)
                    : type.substring(0, type.length() - 3);
            if (stem.isEmpty()) {
                continue;
            }
            String method = methodKey(dao.id().key(), type);
            if (method.isEmpty()) {
                continue;
            }
            JakartaModel.NodeId clientId = JakartaModel.daoId(stem + "Client", method);
            Node client = model.get(clientId);
            if (client == null || client.id().equals(dao.id())) {
                continue;
            }
            model.alias(dao.id(), client.id());
            if (dao.javaLocation() != null) {
                model.setJavaLocation(client.id(), dao.javaLocation());
            }
        }
    }

    private static String methodKey(String nodeKey, String type) {
        if (nodeKey == null || type == null) {
            return "";
        }
        String prefix = type + ".";
        if (nodeKey.startsWith(prefix)) {
            return nodeKey.substring(prefix.length());
        }
        int dot = nodeKey.lastIndexOf('.');
        return dot < 0 ? nodeKey : nodeKey.substring(dot + 1);
    }

    private static boolean isMapperXml(String name, Path file) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith("mapper.xml")
                || lower.endsWith("dao.xml")
                || lower.endsWith("sqlclient.xml")
                || lower.endsWith("client.xml")) {
            return true;
        }
        // e.g. OrderSqlMap.xml under a sql/ resources folder
        if (lower.contains("sql") && lower.endsWith(".xml")) {
            return true;
        }
        String path = file.toString().toLowerCase(Locale.ROOT);
        return path.contains("dao")
                || path.contains("mapper")
                || path.contains("mybatis")
                || path.contains("sql");
    }

    private static String simpleName(String fqcn) {
        int dot = fqcn.lastIndexOf('.');
        return dot < 0 ? fqcn : fqcn.substring(dot + 1);
    }

    private static String readCached(Path file) throws IOException {
        long mtime = Files.getLastModifiedTime(file).toMillis();
        Path key = file.toAbsolutePath().normalize();
        CacheEntry cached = CACHE.get(key);
        if (cached != null && cached.mtime == mtime) {
            return cached.text;
        }
        String text = SearchService.readText(file);
        if (text == null) {
            text = "";
        }
        CACHE.put(key, new CacheEntry(mtime, text));
        return text;
    }
}
