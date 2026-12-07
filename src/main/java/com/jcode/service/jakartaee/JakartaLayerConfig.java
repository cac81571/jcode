package com.jcode.service.jakartaee;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Class-name suffix rules for Jakarta EE layer detection.
 *
 * <p>Loaded from {@code .jcode/jakartaee.properties} under the project root when present:
 * <pre>
 * bean.suffixes=Bean
 * service.suffixes=Service
 * serviceImpl.suffixes=ServiceImpl
 * dao.suffixes=Mapper,Dao,DAO,Repository
 * </pre>
 *
 * <p>Classification priority: DAO → SERVICE_IMPL → SERVICE → BEAN.
 * Matching uses {@link String#endsWith(String)} (case-sensitive).
 */
public final class JakartaLayerConfig {

    public static final String RELATIVE_PATH = ".jcode/jakartaee.properties";

    public static final String KEY_BEAN = "bean.suffixes";
    public static final String KEY_SERVICE = "service.suffixes";
    public static final String KEY_SERVICE_IMPL = "serviceImpl.suffixes";
    public static final String KEY_DAO = "dao.suffixes";

    public static final JakartaLayerConfig DEFAULT = new JakartaLayerConfig(
            List.of("Bean"),
            List.of("Service"),
            List.of("ServiceImpl"),
            List.of("Mapper", "Dao", "DAO", "Repository")
    );

    private static final ConcurrentHashMap<Path, CacheEntry> CACHE = new ConcurrentHashMap<>();

    private record CacheEntry(long mtime, boolean present, JakartaLayerConfig config) {
    }

    private final List<String> beanSuffixes;
    private final List<String> serviceSuffixes;
    private final List<String> serviceImplSuffixes;
    private final List<String> daoSuffixes;

    public JakartaLayerConfig(
            List<String> beanSuffixes,
            List<String> serviceSuffixes,
            List<String> serviceImplSuffixes,
            List<String> daoSuffixes
    ) {
        this.beanSuffixes = copySuffixes(beanSuffixes);
        this.serviceSuffixes = copySuffixes(serviceSuffixes);
        this.serviceImplSuffixes = copySuffixes(serviceImplSuffixes);
        this.daoSuffixes = copySuffixes(daoSuffixes);
    }

    public List<String> beanSuffixes() {
        return beanSuffixes;
    }

    public List<String> serviceSuffixes() {
        return serviceSuffixes;
    }

    public List<String> serviceImplSuffixes() {
        return serviceImplSuffixes;
    }

    public List<String> daoSuffixes() {
        return daoSuffixes;
    }

    /** Project root → config file (mtime-cached). Missing/unreadable file yields {@link #DEFAULT}. */
    public static JakartaLayerConfig forProject(Path projectRoot) {
        if (projectRoot == null) {
            return DEFAULT;
        }
        Path root = projectRoot.toAbsolutePath().normalize();
        Path file = root.resolve(RELATIVE_PATH);
        long mtime;
        boolean present;
        try {
            present = Files.isRegularFile(file);
            mtime = present ? Files.getLastModifiedTime(file).toMillis() : -1L;
        } catch (IOException e) {
            return DEFAULT;
        }
        CacheEntry cached = CACHE.get(root);
        if (cached != null && cached.mtime == mtime && cached.present == present) {
            return cached.config;
        }
        JakartaLayerConfig config = present ? loadFile(file) : DEFAULT;
        CACHE.put(root, new CacheEntry(mtime, present, config));
        return config;
    }

    /** Parse properties text (for tests). Missing keys keep defaults; blank values clear the list. */
    public static JakartaLayerConfig fromProperties(Properties props) {
        if (props == null || props.isEmpty()) {
            return DEFAULT;
        }
        return new JakartaLayerConfig(
                readSuffixes(props, KEY_BEAN, DEFAULT.beanSuffixes),
                readSuffixes(props, KEY_SERVICE, DEFAULT.serviceSuffixes),
                readSuffixes(props, KEY_SERVICE_IMPL, DEFAULT.serviceImplSuffixes),
                readSuffixes(props, KEY_DAO, DEFAULT.daoSuffixes)
        );
    }

    public static JakartaLayerConfig fromReader(Reader reader) throws IOException {
        Properties props = new Properties();
        props.load(reader);
        return fromProperties(props);
    }

    public JavaCallParser.Kind classify(String simpleName) {
        if (simpleName == null || simpleName.isBlank()) {
            return JavaCallParser.Kind.OTHER;
        }
        if (isDaoType(simpleName)) {
            return JavaCallParser.Kind.DAO;
        }
        if (matches(simpleName, serviceImplSuffixes)) {
            return JavaCallParser.Kind.SERVICE_IMPL;
        }
        if (matches(simpleName, serviceSuffixes)) {
            return JavaCallParser.Kind.SERVICE;
        }
        if (matches(simpleName, beanSuffixes)) {
            return JavaCallParser.Kind.BEAN;
        }
        return JavaCallParser.Kind.OTHER;
    }

    public boolean isDaoType(String type) {
        return matches(type, daoSuffixes);
    }

    public boolean isServiceType(String type) {
        return matches(type, serviceSuffixes) || matches(type, serviceImplSuffixes);
    }

    /**
     * Display/key name for a service type: {@code FooServiceImpl} → {@code FooService}
     * when the matched impl suffix ends with {@code Impl}.
     */
    public String serviceKey(String type) {
        if (type == null) {
            return null;
        }
        String matched = matchingSuffix(type, serviceImplSuffixes);
        if (matched != null && matched.endsWith("Impl") && type.length() > 4) {
            return type.substring(0, type.length() - 4);
        }
        return type;
    }

    private static JakartaLayerConfig loadFile(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            Properties props = new Properties();
            props.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
            return fromProperties(props);
        } catch (IOException e) {
            return DEFAULT;
        }
    }

    private static List<String> readSuffixes(Properties props, String key, List<String> fallback) {
        if (!props.containsKey(key)) {
            return fallback;
        }
        return parseCsv(props.getProperty(key));
    }

    private static List<String> parseCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return List.copyOf(out);
    }

    private static List<String> copySuffixes(List<String> suffixes) {
        if (suffixes == null || suffixes.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String s : suffixes) {
            if (s != null && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return List.copyOf(out);
    }

    private static boolean matches(String type, List<String> suffixes) {
        return matchingSuffix(type, suffixes) != null;
    }

    private static String matchingSuffix(String type, List<String> suffixes) {
        if (type == null || type.isBlank() || suffixes == null || suffixes.isEmpty()) {
            return null;
        }
        String best = null;
        for (String suffix : suffixes) {
            if (suffix != null && !suffix.isEmpty() && type.endsWith(suffix)) {
                if (best == null || suffix.length() > best.length()) {
                    best = suffix;
                }
            }
        }
        return best;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof JakartaLayerConfig that)) {
            return false;
        }
        return beanSuffixes.equals(that.beanSuffixes)
                && serviceSuffixes.equals(that.serviceSuffixes)
                && serviceImplSuffixes.equals(that.serviceImplSuffixes)
                && daoSuffixes.equals(that.daoSuffixes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(beanSuffixes, serviceSuffixes, serviceImplSuffixes, daoSuffixes);
    }
}
