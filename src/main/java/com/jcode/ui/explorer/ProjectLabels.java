package com.jcode.ui.explorer;

import com.jcode.service.ProjectCatalog;

import java.nio.file.Path;

/**
 * Display / parse helpers for project choosers.
 * Display text is the Project-tab name; parsing resolves name or path.
 */
public final class ProjectLabels {

    private ProjectLabels() {
    }

    /** Project-tab display name for {@code folder}. */
    public static String display(Path folder) {
        return ProjectCatalog.nameOf(folder);
    }

    /** Resolves a project name, bare path, or legacy {@code name - path} label. */
    public static Path parseDirectory(String text) {
        return ProjectCatalog.resolveDirectory(text);
    }
}
