package com.jcode.ui;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.prefs.Preferences;

/**
 * RSyntaxTextArea syntax color themes (bundled XML), independent of FlatLaf chrome.
 * {@link #AUTO} follows {@link ThemeManager} dark/light.
 */
public final class EditorSyntaxThemes {

    public enum Id {
        AUTO("Auto (match UI)", null),
        DEFAULT("Default", "/org/fife/ui/rsyntaxtextarea/themes/default.xml"),
        DEFAULT_ALT("Default Alt", "/org/fife/ui/rsyntaxtextarea/themes/default-alt.xml"),
        DARK("Dark", "/org/fife/ui/rsyntaxtextarea/themes/dark.xml"),
        DRUID("Druid", "/org/fife/ui/rsyntaxtextarea/themes/druid.xml"),
        ECLIPSE("Eclipse", "/org/fife/ui/rsyntaxtextarea/themes/eclipse.xml"),
        IDEA("IntelliJ", "/org/fife/ui/rsyntaxtextarea/themes/idea.xml"),
        MONOKAI("Monokai", "/org/fife/ui/rsyntaxtextarea/themes/monokai.xml"),
        VS("Visual Studio", "/org/fife/ui/rsyntaxtextarea/themes/vs.xml");

        private final String label;
        private final String resource;

        Id(String label, String resource) {
            this.label = label;
            this.resource = resource;
        }

        public String label() {
            return label;
        }

        /** Theme XML classpath resource, or {@code null} for {@link #AUTO}. */
        public String resource() {
            return resource;
        }
    }

    private static final Preferences PREFS = Preferences.userNodeForPackage(EditorSyntaxThemes.class);
    private static final String KEY = "editor.syntaxTheme";
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private static Id current = load();

    private EditorSyntaxThemes() {
    }

    public static Id current() {
        return current;
    }

    public static boolean isAuto() {
        return current == Id.AUTO;
    }

    /** Resolves the XML resource for the active theme (AUTO → dark/default). */
    public static String resolvedResource() {
        if (current == Id.AUTO) {
            return ThemeManager.isDark()
                    ? Id.DARK.resource()
                    : Id.DEFAULT.resource();
        }
        return current.resource();
    }

    public static void set(Id id) {
        if (id == null || id == current) {
            return;
        }
        current = id;
        PREFS.put(KEY, id.name());
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    }

    public static void addListener(Runnable listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    private static Id load() {
        String value = PREFS.get(KEY, Id.AUTO.name());
        try {
            return Id.valueOf(value);
        } catch (IllegalArgumentException ex) {
            return Id.AUTO;
        }
    }
}
