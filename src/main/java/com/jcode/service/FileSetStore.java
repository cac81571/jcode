package com.jcode.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * Named collections of open files (FileSet), persisted in preferences.
 */
public final class FileSetStore {

    private static final Preferences PREFS = Preferences.userNodeForPackage(FileSetStore.class);
    private static final String KEY_INDEX = "fileset.index";
    private static final String KEY_PREFIX = "fileset.data.";
    private static final char UNIT = '\u001f';
    private static final int MAX_SETS = 50;
    private static final int MAX_FILES = 200;

    private FileSetStore() {
    }

    public record FileSet(String name, List<Path> files) {
        public int existingCount() {
            int count = 0;
            for (Path file : files) {
                if (Files.isRegularFile(file)) {
                    count++;
                }
            }
            return count;
        }
    }

    public static List<FileSet> all() {
        List<FileSet> sets = new ArrayList<>();
        for (String name : loadIndex()) {
            sets.add(new FileSet(name, loadFiles(name)));
        }
        return List.copyOf(sets);
    }

    public static FileSet get(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String key = name.trim();
        if (!loadIndex().contains(key)) {
            return null;
        }
        return new FileSet(key, loadFiles(key));
    }

    public static boolean exists(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String key = name.trim();
        for (String item : loadIndex()) {
            if (item.equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Saves or overwrites a named set.
     *
     * @return false if the name is blank or no existing files remain
     */
    public static boolean save(String name, List<Path> files) {
        String key = name == null ? "" : name.trim();
        if (key.isEmpty()) {
            return false;
        }
        List<String> paths = normalizeFiles(files);
        if (paths.isEmpty()) {
            return false;
        }
        List<String> index = new ArrayList<>(loadIndex());
        for (String item : List.copyOf(index)) {
            if (item.equalsIgnoreCase(key)) {
                index.remove(item);
                PREFS.remove(KEY_PREFIX + item);
            }
        }
        index.add(0, key);
        while (index.size() > MAX_SETS) {
            String dropped = index.remove(index.size() - 1);
            PREFS.remove(KEY_PREFIX + dropped);
        }
        PREFS.put(KEY_PREFIX + key, String.join(String.valueOf(UNIT), paths));
        saveIndex(index);
        return true;
    }

    /**
     * Replaces the files of an existing set. Missing files already in the set are kept.
     *
     * @return false if the set does not exist
     */
    public static boolean replaceFiles(String name, List<Path> files) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String key = name.trim();
        if (!loadIndex().contains(key)) {
            return false;
        }
        List<String> paths = normalizeStoredFiles(files);
        PREFS.put(KEY_PREFIX + key, String.join(String.valueOf(UNIT), paths));
        return true;
    }

    public static boolean rename(String oldName, String newName) {
        if (oldName == null || newName == null) {
            return false;
        }
        String from = oldName.trim();
        String to = newName.trim();
        if (from.isEmpty() || to.isEmpty()) {
            return false;
        }
        if (from.equals(to)) {
            return true;
        }
        List<String> index = new ArrayList<>(loadIndex());
        if (!index.contains(from)) {
            return false;
        }
        for (String item : index) {
            if (!item.equals(from) && item.equalsIgnoreCase(to)) {
                return false;
            }
        }
        String data = PREFS.get(KEY_PREFIX + from, "");
        PREFS.remove(KEY_PREFIX + from);
        PREFS.put(KEY_PREFIX + to, data);
        for (int i = 0; i < index.size(); i++) {
            if (index.get(i).equals(from)) {
                index.set(i, to);
                break;
            }
        }
        saveIndex(index);
        return true;
    }

    public static void delete(String name) {
        if (name == null || name.isBlank()) {
            return;
        }
        String key = name.trim();
        List<String> index = new ArrayList<>(loadIndex());
        if (!index.remove(key)) {
            return;
        }
        PREFS.remove(KEY_PREFIX + key);
        saveIndex(index);
    }

    public static void clear() {
        for (String name : loadIndex()) {
            PREFS.remove(KEY_PREFIX + name);
        }
        PREFS.remove(KEY_INDEX);
    }

    private static List<String> normalizeFiles(List<Path> files) {
        return normalizeFiles(files, true);
    }

    private static List<String> normalizeStoredFiles(List<Path> files) {
        return normalizeFiles(files, false);
    }

    private static List<String> normalizeFiles(List<Path> files, boolean existingOnly) {
        List<String> paths = new ArrayList<>();
        if (files == null) {
            return paths;
        }
        for (Path file : files) {
            if (file == null) {
                continue;
            }
            Path abs = file.toAbsolutePath().normalize();
            if (existingOnly && !Files.isRegularFile(abs)) {
                continue;
            }
            String value = abs.toString();
            if (!paths.contains(value)) {
                paths.add(value);
            }
            if (paths.size() >= MAX_FILES) {
                break;
            }
        }
        return paths;
    }

    public static int maxFiles() {
        return MAX_FILES;
    }

    private static List<Path> loadFiles(String name) {
        String raw = PREFS.get(KEY_PREFIX + name, "");
        if (raw.isBlank()) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        for (String part : raw.split(String.valueOf(UNIT), -1)) {
            if (part.isBlank()) {
                continue;
            }
            files.add(Path.of(part).toAbsolutePath().normalize());
        }
        return List.copyOf(files);
    }

    private static List<String> loadIndex() {
        String raw = PREFS.get(KEY_INDEX, "");
        if (raw.isBlank()) {
            return new ArrayList<>();
        }
        List<String> names = new ArrayList<>();
        for (String part : raw.split("\\|", -1)) {
            if (!part.isBlank() && !names.contains(part)) {
                names.add(part);
            }
        }
        return names;
    }

    private static void saveIndex(List<String> names) {
        if (names.isEmpty()) {
            PREFS.remove(KEY_INDEX);
            return;
        }
        PREFS.put(KEY_INDEX, String.join("|", names));
    }
}
