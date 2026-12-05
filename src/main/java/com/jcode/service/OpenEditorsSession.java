package com.jcode.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * Persists the set of open editor files (and the active one) across launches.
 */
public final class OpenEditorsSession {

    private static final int MAX = 80;
    private static final Preferences PREFS = Preferences.userNodeForPackage(OpenEditorsSession.class);
    private static final String KEY_FILES = "session.openEditors";
    private static final String KEY_ACTIVE = "session.activeEditor";

    private OpenEditorsSession() {
    }

    public static void save(List<Path> files, Path active) {
        List<String> stored = new ArrayList<>();
        if (files != null) {
            for (Path file : files) {
                if (file == null) {
                    continue;
                }
                Path abs = file.toAbsolutePath().normalize();
                if (!Files.isRegularFile(abs)) {
                    continue;
                }
                String value = abs.toString();
                if (!stored.contains(value)) {
                    stored.add(value);
                }
                if (stored.size() >= MAX) {
                    break;
                }
            }
        }
        PREFS.put(KEY_FILES, String.join("|", stored));

        if (active != null) {
            Path abs = active.toAbsolutePath().normalize();
            if (Files.isRegularFile(abs) && stored.contains(abs.toString())) {
                PREFS.put(KEY_ACTIVE, abs.toString());
                return;
            }
        }
        PREFS.remove(KEY_ACTIVE);
    }

    public static List<Path> files() {
        String raw = PREFS.get(KEY_FILES, "");
        if (raw.isBlank()) {
            return List.of();
        }
        List<Path> result = new ArrayList<>();
        for (String part : raw.split("\\|")) {
            if (part.isBlank()) {
                continue;
            }
            Path path = Path.of(part).toAbsolutePath().normalize();
            if (Files.isRegularFile(path)) {
                result.add(path);
            }
        }
        return List.copyOf(result);
    }

    public static Path active() {
        String value = PREFS.get(KEY_ACTIVE, "");
        if (value.isBlank()) {
            return null;
        }
        Path path = Path.of(value).toAbsolutePath().normalize();
        return Files.isRegularFile(path) ? path : null;
    }

    public static void clear() {
        PREFS.remove(KEY_FILES);
        PREFS.remove(KEY_ACTIVE);
    }
}
