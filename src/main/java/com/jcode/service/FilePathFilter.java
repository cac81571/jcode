package com.jcode.service;

import java.nio.file.FileSystems;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Include / exclude globs split by files, directories, and extensions.
 * File and extension includes are ANDed; excludes of either kind reject a path.
 * File globs also match the path with the final extension stripped, so {@code *Bean}
 * matches {@code LegacyReportBean.java} (use Ext Include/Exclude to constrain type).
 * Patterns are comma- or semicolon-separated. A bare {@code *.java} or {@code src}
 * matches in any directory, including the search root (Java's {@code **}/{@code x}
 * alone does not match a root-level {@code x}, so both forms are registered).
 */
public final class FilePathFilter {

    private final List<PathMatcher> includeFiles;
    private final List<PathMatcher> includeDirs;
    private final List<String> includeDirNames;
    private final Set<String> includeExts;
    private final List<PathMatcher> excludeFiles;
    private final List<PathMatcher> excludeDirs;
    private final List<String> excludeDirNames;
    private final Set<String> excludeExts;

    private FilePathFilter(
            List<PathMatcher> includeFiles,
            List<PathMatcher> includeDirs,
            List<String> includeDirNames,
            Set<String> includeExts,
            List<PathMatcher> excludeFiles,
            List<PathMatcher> excludeDirs,
            List<String> excludeDirNames,
            Set<String> excludeExts
    ) {
        this.includeFiles = includeFiles;
        this.includeDirs = includeDirs;
        this.includeDirNames = includeDirNames;
        this.includeExts = includeExts;
        this.excludeFiles = excludeFiles;
        this.excludeDirs = excludeDirs;
        this.excludeDirNames = excludeDirNames;
        this.excludeExts = excludeExts;
    }

    public static FilePathFilter parse(
            String includeFiles,
            String includeDirs,
            String excludeFiles,
            String excludeDirs
    ) {
        return parse(includeFiles, includeDirs, excludeFiles, excludeDirs, null, null);
    }

    public static FilePathFilter parse(
            String includeFiles,
            String includeDirs,
            String excludeFiles,
            String excludeDirs,
            String includeExts,
            String excludeExts
    ) {
        List<String> includeNames = new ArrayList<>();
        List<String> excludeNames = new ArrayList<>();
        return new FilePathFilter(
                parseGlobs(includeFiles, null),
                parseGlobs(includeDirs, includeNames),
                includeNames,
                parseExtensions(includeExts),
                parseGlobs(excludeFiles, null),
                parseGlobs(excludeDirs, excludeNames),
                excludeNames,
                parseExtensions(excludeExts)
        );
    }

    public boolean hasFileIncludes() {
        return !includeFiles.isEmpty() || !includeExts.isEmpty();
    }

    public boolean hasExtIncludes() {
        return !includeExts.isEmpty();
    }

    public Set<String> includeExtensions() {
        return includeExts;
    }

    public boolean accept(Path root, Path file) {
        String relative = relativize(root, file);
        String stem = stripFileExtension(relative);
        String ext = extensionOf(relative);
        if (matchesFileGlob(excludeFiles, relative, stem)
                || underMatchingDir(relative, excludeDirs, excludeDirNames)) {
            return false;
        }
        if (!excludeExts.isEmpty() && excludeExts.contains(ext)) {
            return false;
        }
        if (!includeFiles.isEmpty() && !matchesFileGlob(includeFiles, relative, stem)) {
            return false;
        }
        if (!includeExts.isEmpty() && !includeExts.contains(ext)) {
            return false;
        }
        return includeDirs.isEmpty() || underMatchingDir(relative, includeDirs, includeDirNames);
    }

    /** Full path, or same path with the final file extension removed. */
    private static boolean matchesFileGlob(List<PathMatcher> matchers, String relative, String stem) {
        return matchesAny(matchers, relative) || matchesAny(matchers, stem);
    }

    /**
     * Skip a directory subtree when that directory matches an exclude-dir rule.
     * Include-dir rules do not skip here, because a child folder may still match.
     */
    public boolean skipDirectory(Path root, Path dir) {
        if (root == null || dir == null) {
            return false;
        }
        Path absoluteRoot = root.toAbsolutePath().normalize();
        Path absoluteDir = dir.toAbsolutePath().normalize();
        if (absoluteDir.equals(absoluteRoot)) {
            return false;
        }
        String name = dir.getFileName() != null
                ? dir.getFileName().toString().toLowerCase(Locale.ROOT)
                : "";
        if (excludeDirNames.contains(name)) {
            return true;
        }
        return matchesAny(excludeDirs, relativize(root, dir));
    }

    private static boolean underMatchingDir(String relativeFile, List<PathMatcher> matchers, List<String> names) {
        if ((matchers.isEmpty() && names.isEmpty()) || relativeFile == null) {
            return false;
        }
        int slash = relativeFile.lastIndexOf('/');
        if (slash < 0) {
            return false;
        }
        String dir = relativeFile.substring(0, slash);
        while (!dir.isEmpty()) {
            if (matchesAny(matchers, dir)) {
                return true;
            }
            int split = dir.lastIndexOf('/');
            String name = (split < 0 ? dir : dir.substring(split + 1)).toLowerCase(Locale.ROOT);
            if (names.contains(name)) {
                return true;
            }
            if (split < 0) {
                break;
            }
            dir = dir.substring(0, split);
        }
        return false;
    }

    private static boolean matchesAny(List<PathMatcher> matchers, String relative) {
        if (matchers.isEmpty() || relative == null || relative.isEmpty()) {
            return false;
        }
        Path path;
        try {
            String[] parts = relative.replace('\\', '/').split("/");
            path = Path.of("", parts);
        } catch (InvalidPathException ex) {
            return false;
        }
        for (PathMatcher matcher : matchers) {
            if (matcher.matches(path)) {
                return true;
            }
        }
        return false;
    }

    static Set<String> parseExtensions(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String part : text.split("[,;]")) {
            String token = part.trim().toLowerCase(Locale.ROOT);
            if (token.isEmpty()) {
                continue;
            }
            if (token.startsWith("*.")) {
                token = token.substring(2);
            } else if (token.startsWith(".")) {
                token = token.substring(1);
            }
            if (token.isEmpty() || token.contains("/") || token.contains("*") || token.contains("?")) {
                continue;
            }
            out.add(token);
        }
        return out;
    }

    private static String extensionOf(String relative) {
        if (relative == null || relative.isEmpty()) {
            return "";
        }
        String name = fileName(relative);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** {@code src/Foo.Bar.java} → {@code src/Foo.Bar}; extensionless names unchanged. */
    static String stripFileExtension(String relative) {
        if (relative == null || relative.isEmpty()) {
            return relative == null ? "" : relative;
        }
        int slash = relative.lastIndexOf('/');
        String dir = slash >= 0 ? relative.substring(0, slash + 1) : "";
        String name = slash >= 0 ? relative.substring(slash + 1) : relative;
        int dot = name.lastIndexOf('.');
        if (dot <= 0) {
            return relative;
        }
        return dir + name.substring(0, dot);
    }

    private static String fileName(String relative) {
        int slash = relative.lastIndexOf('/');
        return slash >= 0 ? relative.substring(slash + 1) : relative;
    }

    /**
     * True when the pattern's final path segment has no {@code .}, so it can match
     * any extension ({@code *Bean} → also {@code *Bean.*} for ripgrep).
     */
    public static boolean isExtensionAgnosticFilePattern(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String g = raw.trim().replace('\\', '/');
        while (g.endsWith("/")) {
            g = g.substring(0, g.length() - 1);
        }
        if (g.isEmpty()) {
            return false;
        }
        String name = fileName(g);
        return !name.isEmpty() && name.indexOf('.') < 0;
    }

    private static List<PathMatcher> parseGlobs(String text, List<String> dirNamesOut) {
        List<PathMatcher> matchers = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return matchers;
        }
        for (String part : text.split("[,;]")) {
            String raw = part.trim();
            if (raw.isEmpty()) {
                continue;
            }
            if (dirNamesOut != null) {
                collectDirName(raw, dirNamesOut);
            }
            addGlob(matchers, normalizeGlob(raw));
        }
        return matchers;
    }

    private static void addGlob(List<PathMatcher> matchers, String glob) {
        if (glob == null || glob.isEmpty()) {
            return;
        }
        register(matchers, glob);
        // Java PathMatcher: "**/x" does not match a root-level "x" (unlike ripgrep / gitignore).
        if (glob.startsWith("**/")) {
            String withoutStars = glob.substring(3);
            if (!withoutStars.isEmpty()) {
                register(matchers, withoutStars);
            }
        }
        if (glob.endsWith("/**")) {
            String base = glob.substring(0, glob.length() - 3);
            if (!base.isEmpty()) {
                register(matchers, base);
            }
        }
    }

    private static void register(List<PathMatcher> matchers, String glob) {
        try {
            matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + glob));
        } catch (IllegalArgumentException ignored) {
            // skip invalid patterns; other registered forms may still apply
        }
    }

    /** Extract simple directory names from patterns like {@code test} or {@code star-star/test/star-star}. */
    private static void collectDirName(String raw, List<String> dirNamesOut) {
        String g = raw.replace('\\', '/');
        while (g.startsWith("**/")) {
            g = g.substring(3);
        }
        while (g.endsWith("/**")) {
            g = g.substring(0, g.length() - 3);
        }
        if (g.endsWith("/")) {
            g = g.substring(0, g.length() - 1);
        }
        if (!g.isEmpty() && !g.contains("/") && !g.contains("*") && !g.contains("?")) {
            dirNamesOut.add(g.toLowerCase(Locale.ROOT));
        }
    }

    private static String normalizeGlob(String raw) {
        String g = raw.replace('\\', '/');
        if (g.startsWith("./")) {
            g = g.substring(2);
        }
        while (g.endsWith("/")) {
            g = g.substring(0, g.length() - 1);
        }
        if (g.isEmpty()) {
            return "";
        }
        if (!g.contains("/")) {
            return "**/" + g;
        }
        return g;
    }

    private static String relativize(Path root, Path file) {
        try {
            return root.toAbsolutePath().normalize()
                    .relativize(file.toAbsolutePath().normalize())
                    .toString()
                    .replace('\\', '/');
        } catch (IllegalArgumentException ex) {
            return file.getFileName() != null ? file.getFileName().toString() : file.toString();
        }
    }
}
