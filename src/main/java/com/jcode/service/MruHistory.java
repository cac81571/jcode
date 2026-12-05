package com.jcode.service;

import java.util.ArrayList;
import java.util.List;

/**
 * Newest-first history: promote the latest value to the front, drop duplicates,
 * and truncate oldest entries past {@code max}.
 */
public final class MruHistory {

    private MruHistory() {
    }

    /** Case-sensitive promote (search / filter strings). */
    public static List<String> promote(List<String> current, String next, int max) {
        return promote(current, next, max, false);
    }

    /** Case-insensitive promote (file system paths on Windows). */
    public static List<String> promoteIgnoreCase(List<String> current, String next, int max) {
        return promote(current, next, max, true);
    }

    private static List<String> promote(List<String> current, String next, int max, boolean ignoreCase) {
        if (next == null || next.isEmpty() || max <= 0) {
            return copy(current);
        }
        List<String> out = new ArrayList<>(max + 4);
        out.add(next);
        if (current != null) {
            for (String item : current) {
                if (item == null || item.isEmpty()) {
                    continue;
                }
                boolean same = ignoreCase ? item.equalsIgnoreCase(next) : item.equals(next);
                if (!same) {
                    out.add(item);
                }
            }
        }
        if (out.size() > max) {
            return new ArrayList<>(out.subList(0, max));
        }
        return out;
    }

    private static List<String> copy(List<String> current) {
        if (current == null || current.isEmpty()) {
            return List.of();
        }
        return List.copyOf(current);
    }
}
