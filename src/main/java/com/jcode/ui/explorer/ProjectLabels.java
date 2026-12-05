package com.jcode.ui.explorer;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Display / parse helpers for project chooser history values:
 * {@code フォルダ名 - フルパス}.
 */
final class ProjectLabels {

    private static final String SEP = " - ";

    private ProjectLabels() {
    }

    static String display(Path folder) {
        if (folder == null) {
            return "";
        }
        Path abs = folder.toAbsolutePath().normalize();
        Path name = abs.getFileName();
        if (name == null) {
            return abs.toString();
        }
        return name + SEP + abs;
    }

    /** Accepts a bare path or a {@code name - path} label. */
    static Path parseDirectory(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Path direct = asDirectory(trimmed);
        if (direct != null) {
            return direct;
        }
        int sep = trimmed.lastIndexOf(SEP);
        if (sep >= 0) {
            return asDirectory(trimmed.substring(sep + SEP.length()).trim());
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
}
