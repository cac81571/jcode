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
 * <p>Loaded from {@code .jcode/jakartaee.properties} with priority
 * <strong>project &gt; user home &gt; defaults</strong>:
 * <ul>
 *   <li>Project: {@code <project-root>/.jcode/jakartaee.properties}</li>
 *   <li>User: {@code ~/.jcode/jakartaee.properties}</li>
 * </ul>
 * <pre>
 * bean.suffixes=Bean
 * service.suffixes=Service
 * serviceImpl.suffixes=ServiceImpl
 * dao.suffixes=Mapper,Dao,DAO,DaoImpl,Repository,Client
 * </pre>
 *
 * <p>Each file may omit keys (fall through to the next layer) or set a blank value (clear the list).
 * Classification priority: DAO → SERVICE_IMPL → SERVICE → BEAN.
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
            List.of("Mapper", "Dao", "DAO", "DaoImpl", "Repository", "Client")
    );

    private static final ConcurrentHashMap<CacheKey, CacheEntry> CACHE = new ConcurrentHashMap<>();

    private record CacheKey(Path projectRoot, Path userFile) {
    }

    private record FileStamp(boolean present, long mtime) {
        static final FileStamp MISSING = new FileStamp(false, -1L);

        boolean sameAs(FileStamp other) {
            return present == other.present && mtime == other.mtime;
        }
    }

    private record CacheEntry(FileStamp project, FileStamp user, JakartaLayerConfig config) {
        boolean matches(FileStamp projectStamp, FileStamp userStamp) {
            return project.sameAs(projectStamp) && user.sameAs(userStamp);
        }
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

    /** {@code ~/.jcode/jakartaee.properties}, or {@code null} if {@code user.home} is unavailable. */
    public static Path userConfigFile() {
        String home = System.getProperty("user.home", "");
        if (home.isBlank()) {
            return null;
        }
        return Path.of(home).resolve(RELATIVE_PATH).toAbsolutePath().normalize();
    }

    /**
     * Resolve config for a project: project file overrides user-home file, which overrides
     * {@link #DEFAULT}. Results are mtime-cached per project/user path pair.
     */
    public static JakartaLayerConfig forProject(Path projectRoot) {
        return resolve(projectRoot, userConfigFile());
    }

    /** Same as {@link #forProject(Path)} with an explicit user config path (tests / tooling). */
    static JakartaLayerConfig resolve(Path projectRoot, Path userConfigFile) {
        Path root = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
        Path userFile = userConfigFile == null ? null : userConfigFile.toAbsolutePath().normalize();

        Path projectFile = root == null ? null : root.resolve(RELATIVE_PATH);
        FileStamp projectStamp = stamp(projectFile);
        FileStamp userStamp = stamp(userFile);

        CacheKey key = new CacheKey(root, userFile);
        CacheEntry cached = CACHE.get(key);
        if (cached != null && cached.matches(projectStamp, userStamp)) {
            return cached.config;
        }

        JakartaLayerConfig config = DEFAULT;
        if (userStamp.present) {
            Properties userProps = loadProperties(userFile);
            if (userProps != null) {
                config = fromProperties(userProps, config);
            }
        }
        if (projectStamp.present) {
            Properties projectProps = loadProperties(projectFile);
            if (projectProps != null) {
                config = fromProperties(projectProps, config);
            }
        }

        CACHE.put(key, new CacheEntry(projectStamp, userStamp, config));
        return config;
    }

    /** Parse properties text (for tests). Missing keys keep defaults; blank values clear the list. */
    public static JakartaLayerConfig fromProperties(Properties props) {
        return fromProperties(props, DEFAULT);
    }

    /**
     * Apply {@code props} on top of {@code base}. Missing keys keep {@code base}; blank values clear
     * the list for that key.
     */
    public static JakartaLayerConfig fromProperties(Properties props, JakartaLayerConfig base) {
        JakartaLayerConfig fallback = base == null ? DEFAULT : base;
        if (props == null || props.isEmpty()) {
            return fallback;
        }
        return new JakartaLayerConfig(
                readSuffixes(props, KEY_BEAN, fallback.beanSuffixes),
                readSuffixes(props, KEY_SERVICE, fallback.serviceSuffixes),
                readSuffixes(props, KEY_SERVICE_IMPL, fallback.serviceImplSuffixes),
                readSuffixes(props, KEY_DAO, fallback.daoSuffixes)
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

    private static FileStamp stamp(Path file) {
        if (file == null) {
            return FileStamp.MISSING;
        }
        try {
            if (!Files.isRegularFile(file)) {
                return FileStamp.MISSING;
            }
            return new FileStamp(true, Files.getLastModifiedTime(file).toMillis());
        } catch (IOException e) {
            return FileStamp.MISSING;
        }
    }

    private static Properties loadProperties(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            Properties props = new Properties();
            props.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
            return props;
        } catch (IOException e) {
            return null;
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
