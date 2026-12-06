package com.jcode.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Normalizes sidebar search text. When Regex is off, comma-separated terms are OR'd
 * ({@code foo, bar} matches either literal). Regex mode leaves the pattern unchanged.
 */
public final class SearchQuery {

    private SearchQuery() {
    }

    public static boolean isAscii(String text) {
        if (text == null) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    /**
     * Literal OR terms from {@code query}. Regex mode returns the whole string as one term
     * (commas stay part of the pattern). Blank pieces are dropped.
     */
    public static List<String> orTerms(String query, boolean regex) {
        if (query == null || query.isEmpty()) {
            return List.of();
        }
        if (regex) {
            return List.of(query);
        }
        List<String> terms = new ArrayList<>();
        for (String part : query.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                terms.add(trimmed);
            }
        }
        return terms;
    }

    /** Java {@link Pattern} source for the query (without case flags). */
    public static String toJavaPattern(String query, boolean wholeWord, boolean regex) {
        if (regex) {
            String patternText = query == null ? "" : query;
            if (wholeWord && !patternText.isEmpty()) {
                return "\\b(?:" + patternText + ")\\b";
            }
            return patternText;
        }
        List<String> terms = orTerms(query, false);
        if (terms.isEmpty()) {
            return Pattern.quote(query == null ? "" : query);
        }
        String joined = terms.stream().map(Pattern::quote).collect(Collectors.joining("|"));
        if (!wholeWord) {
            return joined;
        }
        if (terms.size() == 1) {
            return "\\b" + joined + "\\b";
        }
        return "\\b(?:" + joined + ")\\b";
    }

    /**
     * Body for {@code rg -f}. Non-regex multi-term queries use one literal per line
     * (ripgrep ORs patterns from the file).
     */
    public static String toRipgrepPatternFile(String query, boolean regex) {
        if (regex) {
            return query == null ? "" : query;
        }
        List<String> terms = orTerms(query, false);
        if (terms.isEmpty()) {
            return query == null ? "" : query;
        }
        if (terms.size() == 1) {
            return terms.get(0);
        }
        return String.join("\n", terms);
    }
}
