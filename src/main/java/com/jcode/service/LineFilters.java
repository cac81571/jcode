package com.jcode.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Comma-separated OR line filters with optional ±context rows. */
public final class LineFilters {

    private LineFilters() {
    }

    public record Row(int line, String text, boolean hit) {
    }

    public static List<String> parseTerms(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<String> terms = new ArrayList<>();
        for (String part : query.split(",")) {
            String term = part.trim();
            if (!term.isEmpty() && !terms.contains(term)) {
                terms.add(term);
            }
        }
        return List.copyOf(terms);
    }

    public static boolean matchesAny(String line, List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return false;
        }
        if (line == null) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        for (String term : terms) {
            if (lower.contains(term.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Match lines plus ±{@code context} neighbors. Overlapping ranges are merged.
     */
    public static List<Row> filterWithContext(String source, List<String> terms, int context) {
        if (source == null || terms == null || terms.isEmpty()) {
            return List.of();
        }
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        Set<Integer> hits = new TreeSet<>();
        for (int i = 0; i < lines.length; i++) {
            if (matchesAny(lines[i], terms)) {
                hits.add(i + 1);
            }
        }
        if (hits.isEmpty()) {
            return List.of();
        }
        int ctx = Math.max(0, context);
        List<Row> rows = new ArrayList<>();
        for (int[] range : mergeRanges(hits, ctx, lines.length)) {
            for (int lineNo = range[0]; lineNo <= range[1]; lineNo++) {
                String text = lineNo <= lines.length ? lines[lineNo - 1] : "";
                if (text.endsWith("\r")) {
                    text = text.substring(0, text.length() - 1);
                }
                text = text.replace('\t', ' ');
                rows.add(new Row(lineNo, text, hits.contains(lineNo)));
            }
        }
        return List.copyOf(rows);
    }

    /** Inclusive 1-based ranges covering each hit ± context. */
    static List<int[]> mergeRanges(Set<Integer> hitLines, int context, int lineCount) {
        List<int[]> ranges = new ArrayList<>();
        if (hitLines == null || hitLines.isEmpty() || lineCount <= 0) {
            return ranges;
        }
        int ctx = Math.max(0, context);
        Integer[] hits = hitLines.toArray(Integer[]::new);
        int start = Math.max(1, hits[0] - ctx);
        int end = Math.min(lineCount, hits[0] + ctx);
        for (int i = 1; i < hits.length; i++) {
            int nextStart = Math.max(1, hits[i] - ctx);
            int nextEnd = Math.min(lineCount, hits[i] + ctx);
            if (nextStart <= end + 1) {
                end = Math.max(end, nextEnd);
            } else {
                ranges.add(new int[]{start, end});
                start = nextStart;
                end = nextEnd;
            }
        }
        ranges.add(new int[]{start, end});
        return ranges;
    }
}
