package com.jcode.ui;

import java.awt.Font;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.prefs.Preferences;

/**
 * Editor monospace font size (persisted). Independent of UI chrome fonts.
 */
public final class EditorFonts {

    public static final float DEFAULT_SIZE = 14f;
    public static final float MIN_SIZE = 8f;
    public static final float MAX_SIZE = 40f;

    private static final Preferences PREFS = Preferences.userNodeForPackage(EditorFonts.class);
    private static final String KEY_SIZE = "editor.fontSize";
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private EditorFonts() {
    }

    public static float size() {
        return clamp(PREFS.getFloat(KEY_SIZE, DEFAULT_SIZE));
    }

    public static Font mono() {
        return UiFonts.mono(size());
    }

    public static void setSize(float size) {
        float next = clamp(size);
        if (Float.compare(next, size()) == 0) {
            return;
        }
        PREFS.putFloat(KEY_SIZE, next);
        for (Runnable listener : LISTENERS) {
            listener.run();
        }
    }

    public static void increase() {
        setSize(size() + 1f);
    }

    public static void decrease() {
        setSize(size() - 1f);
    }

    public static void reset() {
        setSize(DEFAULT_SIZE);
    }

    public static void addListener(Runnable listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    private static float clamp(float size) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, Math.round(size)));
    }
}
