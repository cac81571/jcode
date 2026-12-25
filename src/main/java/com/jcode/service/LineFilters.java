package com.jcode.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Comma-separated line filters with optional ±context rows. Terms match by OR or AND. */
public final class LineFilters {

    private LineFilters() {
    }

    /**
     * @param spans matched ranges in {@code text}, each {@code [start, end)} exclusive end;
     *              empty for context-only rows
     */
    public record Row(int line, String text, boolean hit, String method, int[][] spans) {
        public Row {
            text = text == null ? "" : text;
            method = method == null ? "" : method;
            spans = spans == null ? new int[0][] : spans;
        }
    }

    public record Options(boolean matchAll, boolean matchCase, boolean wholeWord, boolean regex) {
        public static Options defaults() {
            return new Options(false, false, false, false);
        }
    }

    public static List<String> parseTerms(String query) {
        return parseTerms(query, false);
    }

    /**
     * Literal mode splits on commas and trims each term. Regex mode keeps the whole
     * trimmed query as one pattern, so commas stay inside the expression.
     */
    public static List<String> parseTerms(String query, boolean regex) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        if (regex) {
            return List.of(query.trim());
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
        return matches(line, terms, Options.defaults());
    }

    public static boolean matchesAll(String line, List<String> terms) {
        return matches(line, terms, new Options(true, false, false, false));
    }

    public static boolean matches(String line, List<String> terms, Options options) {
        if (terms == null || terms.isEmpty() || line == null) {
            return false;
        }
        Options opt = options == null ? Options.defaults() : options;
        List<Pattern> patterns = compileTerms(terms, opt);
        boolean matchAll = opt.matchAll() && !opt.regex();
        for (Pattern pattern : patterns) {
            boolean hit = pattern.matcher(line).find();
            if (matchAll && !hit) {
                return false;
            }
            if (!matchAll && hit) {
                return true;
            }
        }
        return matchAll;
    }

    /**
     * Match lines plus ±{@code context} neighbors. Overlapping ranges are merged.
     * {@code matchAll} requires every term on the same line.
     */
    public static List<Row> filterWithContext(String source, List<String> terms, int context) {
        return filterWithContext(source, terms, context, Options.defaults());
    }

    public static List<Row> filterWithContext(String source, List<String> terms, int context, boolean matchAll) {
        return filterWithContext(source, terms, context, new Options(matchAll, false, false, false));
    }

    public static List<Row> filterWithContext(String source, List<String> terms, int context, Options options) {
        if (source == null || terms == null || terms.isEmpty()) {
            return List.of();
        }
        Options opt = options == null ? Options.defaults() : options;
        List<Pattern> patterns = compileTerms(terms, opt);
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        Set<Integer> hits = new TreeSet<>();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (opt.regex() && line.length() > SearchService.MAX_LINE_CHARS) {
                continue;
            }
            if (matchesCompiled(line, patterns, opt.matchAll() && !opt.regex())) {
                hits.add(i + 1);
            }
        }
        if (hits.isEmpty()) {
            return List.of();
        }
        JavaOutlineParser.MethodIndex methods = JavaOutlineParser.methodIndex(source);
        int ctx = Math.max(0, context);
        List<Row> rows = new ArrayList<>();
        for (int[] range : mergeRanges(hits, ctx, lines.length)) {
            for (int lineNo = range[0]; lineNo <= range[1]; lineNo++) {
                String text = lineNo <= lines.length ? lines[lineNo - 1] : "";
                if (text.endsWith("\r")) {
                    text = text.substring(0, text.length() - 1);
                }
                text = text.replace('\t', ' ');
                boolean hit = hits.contains(lineNo);
                int[][] spans = hit ? spansForPatterns(text, patterns) : new int[0][];
                rows.add(new Row(lineNo, text, hit, methods.at(lineNo), spans));
            }
        }
        return List.copyOf(rows);
    }

    static List<Pattern> compileTerms(List<String> terms, Options options) {
        Options opt = options == null ? Options.defaults() : options;
        List<Pattern> patterns = new ArrayList<>();
        if (terms == null) {
            return patterns;
        }
        for (String term : terms) {
            if (term == null || term.isEmpty()) {
                continue;
            }
            patterns.add(compileTerm(term, opt));
        }
        return patterns;
    }

    private static Pattern compileTerm(String term, Options options) {
        String patternText = options.regex() ? term : Pattern.quote(term);
        if (options.wholeWord()) {
            patternText = "\\b(?:" + patternText + ")\\b";
        }
        int flags = 0;
        if (!options.matchCase()) {
            flags |= Pattern.CASE_INSENSITIVE;
            if (!SearchQuery.isAscii(term)) {
                flags |= Pattern.UNICODE_CASE;
            }
        }
        return Pattern.compile(patternText, flags);
    }

    private static boolean matchesCompiled(String line, List<Pattern> patterns, boolean matchAll) {
        if (patterns.isEmpty() || line == null) {
            return false;
        }
        for (Pattern pattern : patterns) {
            boolean hit = pattern.matcher(line).find();
            if (matchAll && !hit) {
                return false;
            }
            if (!matchAll && hit) {
                return true;
            }
        }
        return matchAll;
    }

    /** Spans for every term occurrence; overlapping ranges merged. */
    static int[][] spansFor(String text, List<String> terms) {
        return spansForPatterns(text, compileTerms(terms, Options.defaults()));
    }

    static int[][] spansForPatterns(String text, List<Pattern> patterns) {
        if (text == null || text.isEmpty() || patterns == null || patterns.isEmpty()) {
            return new int[0][];
        }
        List<int[]> spans = new ArrayList<>();
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                if (matcher.end() > matcher.start()) {
                    spans.add(new int[]{matcher.start(), matcher.end()});
                }
                if (matcher.end() == matcher.start()) {
                    break;
                }
            }
        }
        if (spans.isEmpty()) {
            return new int[0][];
        }
        spans.sort((a, b) -> Integer.compare(a[0], b[0]));
        List<int[]> merged = new ArrayList<>();
        int[] current = spans.getFirst();
        for (int i = 1; i < spans.size(); i++) {
            int[] next = spans.get(i);
            if (next[0] <= current[1]) {
                current[1] = Math.max(current[1], next[1]);
            } else {
                merged.add(current);
                current = next;
            }
        }
        merged.add(current);
        return merged.toArray(int[][]::new);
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
