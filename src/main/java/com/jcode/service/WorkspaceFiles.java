package com.jcode.service;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lists workspace files for Quick Open (Ctrl+P), skipping common heavy directories.
 * Indexed relative paths are cached per project root so a later open can reuse them.
 */
public final class WorkspaceFiles {

    private static final Set<String> SKIP_DIRS = Set.of(
            ".git", "node_modules", "target", "build", ".idea", ".vscode", "out", "dist", ".cursor"
    );

    static final int MAX_FILES = 20_000;

    private static final ConcurrentHashMap<Path, List<IndexedFile>> CACHE = new ConcurrentHashMap<>();

    private WorkspaceFiles() {
    }

    public static List<Path> listFiles(Path root) throws IOException {
        List<IndexedFile> indexed = index(root);
        List<Path> files = new ArrayList<>(indexed.size());
        for (IndexedFile file : indexed) {
            files.add(file.file());
        }
        return files;
    }

    /** Last indexed files for {@code root}, or {@code null} when this project has not been scanned yet. */
    public static List<IndexedFile> cachedIndex(Path root) {
        Path absolute = absoluteRoot(root);
        return absolute == null ? null : CACHE.get(absolute);
    }

    /** Walks {@code root}, stores the result, and returns the indexed files. */
    public static List<IndexedFile> index(Path root) throws IOException {
        Path absolute = absoluteRoot(root);
        if (absolute == null) {
            return List.of();
        }
        List<IndexedFile> indexed = new ArrayList<>();
        Files.walkFileTree(absolute, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(absolute) && SKIP_DIRS.contains(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                indexed.add(IndexedFile.of(absolute, file));
                return indexed.size() >= MAX_FILES ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
            }
        });
        List<IndexedFile> frozen = List.copyOf(indexed);
        CACHE.put(absolute, frozen);
        return frozen;
    }

    /**
     * Partial path match: every whitespace-separated token must appear in the relative path
     * (case-insensitive). Results are scored so filename hits rank higher.
     */
    public static List<Hit> filter(Path root, List<Path> files, String query, int limit) {
        return filter(root, files, query, "", "", limit);
    }

    /**
     * {@code folders} and {@code extensions} are comma-, semicolon-, or whitespace-separated.
     * A file matches when its directory contains any folder token and its extension is any of the
     * given extensions. Empty fields do not narrow the list.
     */
    public static List<Hit> filter(
            Path root,
            List<Path> files,
            String query,
            String folders,
            String extensions,
            int limit
    ) {
        List<IndexedFile> indexed = new ArrayList<>();
        if (files != null) {
            Path absolute = absoluteRoot(root);
            for (Path file : files) {
                indexed.add(IndexedFile.of(absolute, file));
            }
        }
        return filterIndexed(indexed, query, folders, extensions, limit);
    }

    public static List<Hit> filterIndexed(
            List<IndexedFile> files,
            String query,
            String folders,
            String extensions,
            int limit
    ) {
        String q = query == null ? "" : query.trim();
        List<String> folderTokens = folderTokens(folders);
        List<String> extensionTokens = extensionTokens(extensions);
        List<Hit> hits = new ArrayList<>();
        if (files == null) {
            return hits;
        }
        for (IndexedFile file : files) {
            if (!matchesFolder(file, folderTokens) || !matchesExtension(file, extensionTokens)) {
                continue;
            }
            int score = score(file, q);
            if (score >= 0) {
                hits.add(new Hit(file.file(), file.relative(), score));
            }
        }
        hits.sort(Comparator
                .comparingInt(Hit::score)
                .thenComparing(h -> h.relative().toLowerCase(Locale.ROOT)));
        if (limit > 0 && hits.size() > limit) {
            return List.copyOf(hits.subList(0, limit));
        }
        return hits;
    }

    private static int score(IndexedFile file, String query) {
        String path = file.relativeLower();
        String name = file.fileNameLower();
        if (query.isEmpty()) {
            return 1_000 + Math.min(path.length(), 999);
        }
        String q = query.toLowerCase(Locale.ROOT).replace('\\', '/');
        String[] tokens = q.split("\\s+");
        for (String token : tokens) {
            if (!path.contains(token)) {
                return -1;
            }
        }
        String last = tokens[tokens.length - 1];
        int score;
        if (name.startsWith(last)) {
            score = 0;
        } else if (name.contains(last)) {
            score = 100;
        } else if (path.contains("/" + last)) {
            score = 200;
        } else {
            score = 300;
        }
        score += Math.min(path.length(), 99);
        return score;
    }

    private static List<String> folderTokens(String raw) {
        List<String> tokens = new ArrayList<>();
        for (String part : splitTokens(raw)) {
            String token = part.replace('\\', '/').toLowerCase(Locale.ROOT);
            while (token.startsWith("/")) {
                token = token.substring(1);
            }
            while (token.endsWith("/")) {
                token = token.substring(0, token.length() - 1);
            }
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static List<String> extensionTokens(String raw) {
        List<String> tokens = new ArrayList<>();
        for (String part : splitTokens(raw)) {
            String ext = part.startsWith(".") ? part.substring(1) : part;
            if (!ext.isEmpty()) {
                tokens.add(ext.toLowerCase(Locale.ROOT));
            }
        }
        return tokens;
    }

    private static List<String> splitTokens(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        for (String part : raw.split("[,;\\s]+")) {
            if (!part.isBlank()) {
                tokens.add(part.trim());
            }
        }
        return tokens;
    }

    /** Any folder token may match. The token must sit on directory boundaries, not in the file name. */
    private static boolean matchesFolder(IndexedFile file, List<String> folders) {
        if (folders.isEmpty()) {
            return true;
        }
        String padded = "/" + file.directoryLower() + "/";
        for (String folder : folders) {
            if (padded.contains("/" + folder + "/")) {
                return true;
            }
        }
        return false;
    }

    /** Any extension may match. {@code java} and {@code .java} are the same. */
    private static boolean matchesExtension(IndexedFile file, List<String> extensions) {
        if (extensions.isEmpty()) {
            return true;
        }
        return !file.extension().isEmpty() && extensions.contains(file.extension());
    }

    public static String relativize(Path root, Path file) {
        if (root == null) {
            return file.toString().replace('\\', '/');
        }
        try {
            return root.toAbsolutePath().normalize()
                    .relativize(file.toAbsolutePath().normalize())
                    .toString()
                    .replace('\\', '/');
        } catch (IllegalArgumentException ex) {
            return file.toString().replace('\\', '/');
        }
    }

    private static Path absoluteRoot(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return null;
        }
        return root.toAbsolutePath().normalize();
    }

    public record IndexedFile(
            Path file,
            String relative,
            String relativeLower,
            String fileName,
            String fileNameLower,
            String directory,
            String directoryLower,
            String extension
    ) {
        static IndexedFile of(Path root, Path file) {
            String relative = relativize(root, file);
            String relativeLower = relative.toLowerCase(Locale.ROOT);
            int slash = relative.lastIndexOf('/');
            String fileName = slash < 0 ? relative : relative.substring(slash + 1);
            String directory = slash < 0 ? "" : relative.substring(0, slash);
            String fileNameLower = fileName.toLowerCase(Locale.ROOT);
            int dot = fileNameLower.lastIndexOf('.');
            String extension = dot < 0 || dot == fileNameLower.length() - 1
                    ? ""
                    : fileNameLower.substring(dot + 1);
            return new IndexedFile(
                    file,
                    relative,
                    relativeLower,
                    fileName,
                    fileNameLower,
                    directory,
                    directory.toLowerCase(Locale.ROOT),
                    extension
            );
        }
    }

    public record Hit(Path file, String relative, int score) {
        public String fileName() {
            int slash = relative.lastIndexOf('/');
            return slash < 0 ? relative : relative.substring(slash + 1);
        }

        public String directory() {
            int slash = relative.lastIndexOf('/');
            return slash < 0 ? "" : relative.substring(0, slash);
        }
    }
}
