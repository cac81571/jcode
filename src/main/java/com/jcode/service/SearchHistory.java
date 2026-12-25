package com.jcode.service;

import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/**
 * Persists recent search / filter strings (java.util.prefs).
 * Newest entry first; re-use moves to front; oldest entries drop past {@link #MAX}.
 */
public final class SearchHistory {

    public enum Kind {
        QUERY("search.keywords"),
        INCLUDE_FILE("search.include.file"),
        INCLUDE_DIR("search.include.dir"),
        INCLUDE_EXT("search.include.ext"),
        EXCLUDE_FILE("search.exclude.file"),
        EXCLUDE_DIR("search.exclude.dir"),
        EXCLUDE_EXT("search.exclude.ext"),
        QUICK_OPEN_FILENAME("quickopen.filename"),
        QUICK_OPEN_FOLDER("quickopen.folder"),
        QUICK_OPEN_EXTENSION("quickopen.extension"),
        EXPLORER_PROJECT_FILTER("explorer.project.filter"),
        EXPLORER_FILE_FILTER("explorer.file.filter"),
        EXPLORER_OPEN_FILTER("explorer.open.filter"),
        EXPLORER_FILESET_FILTER("explorer.fileset.filter"),
        EXPLORER_FILE_PROJECT("explorer.file.project"),
        QUICK_OPEN_PROJECT("quickopen.project"),
        SEARCH_PROJECT("search.project"),
        FILE_FILTER("filefilter.query");

        private final String key;

        Kind(String key) {
            this.key = key;
        }
    }

    private static final int MAX = 20;
    private static final String SEP = "\u001e";
    private static final String UNSET = "\u0000";
    private static final Preferences PREFS = Preferences.userNodeForPackage(SearchHistory.class);

    private SearchHistory() {
    }

    public static void remember(String query) {
        remember(Kind.QUERY, query);
    }

    public static List<String> all() {
        return all(Kind.QUERY);
    }

    public static void clear() {
        clear(Kind.QUERY);
    }

    public static void remember(Kind kind, String value) {
        remember(kind, value, true);
    }

    public static void remember(Kind kind, String value, boolean trim) {
        if (kind == null || value == null) {
            return;
        }
        String stored = trim ? value.trim() : value;
        if (stored.isEmpty()) {
            return;
        }
        save(kind, MruHistory.promote(load(kind, trim), stored, MAX));
    }

    public static List<String> all(Kind kind) {
        return List.copyOf(load(kind, kind != Kind.FILE_FILTER));
    }

    /** Remembers {@code value} as the value to restore next time, including blank. */
    public static void rememberLast(Kind kind, String value) {
        rememberLast(kind, value, true);
    }

    /**
     * Remembers the restore value. {@code trim} false keeps leading and trailing spaces,
     * which FileFilter uses so a term can include spaces.
     */
    public static void rememberLast(Kind kind, String value, boolean trim) {
        if (kind == null) {
            return;
        }
        String stored = value == null ? "" : (trim ? value.trim() : value);
        PREFS.put(lastKey(kind), stored);
        remember(kind, stored, trim);
    }

    /** Last restored value. Falls back to the newest history entry when none was stored yet. */
    public static String last(Kind kind) {
        if (kind == null) {
            return "";
        }
        String stored = PREFS.get(lastKey(kind), UNSET);
        if (!UNSET.equals(stored)) {
            return stored;
        }
        List<String> items = load(kind, kind != Kind.FILE_FILTER);
        return items.isEmpty() ? "" : items.get(0);
    }

    public static void clear(Kind kind) {
        if (kind != null) {
            PREFS.remove(kind.key);
            PREFS.remove(lastKey(kind));
        }
    }

    private static String lastKey(Kind kind) {
        return kind.key + ".last";
    }

    private static List<String> load(Kind kind, boolean trim) {
        String raw = PREFS.get(kind.key, "");
        if (raw.isEmpty() || (trim && raw.isBlank())) {
            return new ArrayList<>();
        }
        List<String> list = new ArrayList<>();
        for (String part : raw.split(SEP, -1)) {
            if (trim ? !part.isBlank() : !part.isEmpty()) {
                list.add(part);
            }
        }
        return list;
    }

    private static void save(Kind kind, List<String> values) {
        PREFS.put(kind.key, String.join(SEP, values));
    }
}
