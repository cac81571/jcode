package com.jcode.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * Project folders with optional custom display names.
 * Folder order follows {@link RecentItems}; names persist in prefs.
 */
public final class ProjectCatalog {

    private static final Preferences PREFS = Preferences.userNodeForPackage(ProjectCatalog.class);
    private static final String KEY_NAMES = "project.names";
    private static final char UNIT = '\u001f';

    private ProjectCatalog() {
    }

    public record Project(Path path, String name) {
    }

    /** All known projects (existing folders), sorted by name then path. */
    public static List<Project> all() {
        Map<String, String> names = loadNames();
        List<Project> projects = new ArrayList<>();
        for (Path folder : RecentItems.folders()) {
            projects.add(new Project(folder, resolveName(folder, names)));
        }
        projects.sort(Comparator
                .comparing(Project::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(p -> p.path().toString(), String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(projects);
    }

    public static String nameOf(Path folder) {
        if (folder == null) {
            return "";
        }
        Path abs = folder.toAbsolutePath().normalize();
        return resolveName(abs, loadNames());
    }

    /**
     * Resolves a combo / typed value to a project directory.
     * Prefers exact project-name match, then path / legacy {@code name - path}.
     */
    public static Path resolveDirectory(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Path byName = findByName(trimmed);
        if (byName != null) {
            return byName;
        }
        return parsePathLabel(trimmed);
    }

    public static Path findByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String target = name.trim();
        for (Project project : all()) {
            if (project.name().equalsIgnoreCase(target)) {
                return project.path();
            }
        }
        return null;
    }

    /** Display names in catalog order (for combo models). */
    public static List<String> names() {
        List<String> result = new ArrayList<>();
        for (Project project : all()) {
            result.add(project.name());
        }
        return result;
    }

    /**
     * Sets a custom name. Blank restores the folder name.
     * Rejects names already used by another project (case-insensitive).
     *
     * @return false if the name collides with another project
     */
    public static boolean rename(Path folder, String newName) {
        if (folder == null) {
            return false;
        }
        Path abs = folder.toAbsolutePath().normalize();
        if (!Files.isDirectory(abs)) {
            return false;
        }
        String trimmed = newName == null ? "" : newName.trim();
        String effective = trimmed.isEmpty() ? defaultName(abs) : trimmed;
        for (Project project : all()) {
            if (!project.path().equals(abs) && project.name().equalsIgnoreCase(effective)) {
                return false;
            }
        }
        Map<String, String> names = loadNames();
        if (trimmed.isEmpty() || trimmed.equals(defaultName(abs))) {
            names.remove(abs.toString());
        } else {
            names.put(abs.toString(), trimmed);
        }
        saveNames(names);
        RecentItems.rememberFolder(abs);
        return true;
    }

    public static void ensureRegistered(Path folder) {
        if (folder == null) {
            return;
        }
        Path abs = folder.toAbsolutePath().normalize();
        if (!Files.isDirectory(abs)) {
            return;
        }
        RecentItems.rememberFolder(abs);
    }

    public static void forget(Path folder) {
        if (folder == null) {
            return;
        }
        Path abs = folder.toAbsolutePath().normalize();
        Map<String, String> names = loadNames();
        names.remove(abs.toString());
        saveNames(names);
        RecentItems.forgetFolder(abs);
    }

    public static void clearNames() {
        PREFS.remove(KEY_NAMES);
    }

    private static String resolveName(Path folder, Map<String, String> names) {
        String custom = names.get(folder.toAbsolutePath().normalize().toString());
        if (custom != null && !custom.isBlank()) {
            return custom;
        }
        return defaultName(folder);
    }

    private static String defaultName(Path folder) {
        Path name = folder.getFileName();
        return name == null ? folder.toString() : name.toString();
    }

    private static Path parsePathLabel(String trimmed) {
        Path direct = asDirectory(trimmed);
        if (direct != null) {
            return direct;
        }
        String sep = " - ";
        int index = trimmed.lastIndexOf(sep);
        if (index >= 0) {
            return asDirectory(trimmed.substring(index + sep.length()).trim());
        }
        return null;
    }

    private static Path asDirectory(String value) {
        try {
            Path path = Path.of(value).toAbsolutePath().normalize();
            return Files.isDirectory(path) ? path : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static Map<String, String> loadNames() {
        String raw = PREFS.get(KEY_NAMES, "");
        Map<String, String> map = new LinkedHashMap<>();
        if (raw.isBlank()) {
            return map;
        }
        for (String part : raw.split("\\|", -1)) {
            if (part.isBlank()) {
                continue;
            }
            int sep = part.indexOf(UNIT);
            if (sep <= 0) {
                continue;
            }
            String path = part.substring(0, sep);
            String name = part.substring(sep + 1);
            if (!path.isBlank() && !name.isBlank()) {
                map.put(path, name);
            }
        }
        return map;
    }

    private static void saveNames(Map<String, String> names) {
        if (names.isEmpty()) {
            PREFS.remove(KEY_NAMES);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : names.entrySet()) {
            if (sb.length() > 0) {
                sb.append('|');
            }
            sb.append(entry.getKey()).append(UNIT).append(entry.getValue());
        }
        PREFS.put(KEY_NAMES, sb.toString());
    }
}
