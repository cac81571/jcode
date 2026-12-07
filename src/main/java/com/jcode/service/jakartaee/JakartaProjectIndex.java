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
                    model.put(st.daoNode());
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
        return model;
    }

    private static boolean isMapperXml(String name, Path file) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith("mapper.xml") || lower.endsWith("dao.xml")) {
            return true;
        }
        String path = file.toString().toLowerCase(Locale.ROOT);
        return path.contains("dao") || path.contains("mapper") || path.contains("mybatis");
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
