package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Crud;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls physical table names and per-table CRUD from SQL.
 * Subquery {@code FROM} tables are {@link Crud#R}, while
 * {@code DELETE FROM} / {@code INSERT INTO} / {@code UPDATE} targets keep C/U/D.
 */
public final class SqlTableExtractor {

    private static final String TABLE = "([a-zA-Z_][\\w$]*(?:\\.[a-zA-Z_][\\w$]*)?)";
    private static final Pattern FROM_JOIN = Pattern.compile(
            "(?i)\\b(?:from|join)\\s+" + TABLE);
    private static final Pattern DELETE_FROM = Pattern.compile(
            "(?i)\\bdelete\\s+from\\s+" + TABLE);
    private static final Pattern INSERT_INTO = Pattern.compile(
            "(?i)\\binsert\\s+into\\s+" + TABLE);
    private static final Pattern UPDATE = Pattern.compile(
            "(?i)\\bupdate\\s+" + TABLE);

    private SqlTableExtractor() {
    }

    public static Set<String> tables(String sql) {
        return new LinkedHashSet<>(tableCruds(sql).keySet());
    }

    /** Table → CRUD; mutation targets override subquery reads. */
    public static Map<String, Crud> tableCruds(String sql) {
        Map<String, Crud> out = new LinkedHashMap<>();
        if (sql == null || sql.isBlank()) {
            return out;
        }
        String cleaned = stripNoise(sql);
        // Reads first (FROM/JOIN, including subqueries and DELETE FROM's FROM).
        Matcher from = FROM_JOIN.matcher(cleaned);
        while (from.find()) {
            out.putIfAbsent(from.group(1), Crud.R);
        }
        // Mutation targets overwrite.
        Matcher del = DELETE_FROM.matcher(cleaned);
        while (del.find()) {
            out.put(del.group(1), Crud.D);
        }
        Matcher ins = INSERT_INTO.matcher(cleaned);
        while (ins.find()) {
            out.put(ins.group(1), Crud.C);
        }
        Matcher upd = UPDATE.matcher(cleaned);
        while (upd.find()) {
            out.put(upd.group(1), Crud.U);
        }
        return out;
    }

    public static Crud crudFromKeyword(String sql, Crud fallback) {
        if (sql == null) {
            return fallback;
        }
        String upper = sql.toUpperCase(Locale.ROOT);
        if (upper.contains("INSERT")) {
            return Crud.C;
        }
        if (upper.contains("DELETE")) {
            return Crud.D;
        }
        if (upper.contains("UPDATE")) {
            return Crud.U;
        }
        if (upper.contains("SELECT")) {
            return Crud.R;
        }
        return fallback;
    }

    public static Crud crudFromTag(String tag) {
        if (tag == null) {
            return Crud.R;
        }
        return switch (tag.toLowerCase(Locale.ROOT)) {
            case "insert" -> Crud.C;
            case "select" -> Crud.R;
            case "update" -> Crud.U;
            case "delete" -> Crud.D;
            default -> Crud.R;
        };
    }

    private static String stripNoise(String sql) {
        String s = sql.replaceAll("(?s)/\\*.*?\\*/", " ");
        s = s.replaceAll("--[^\\n]*", " ");
        s = s.replaceAll("#\\{[^}]*}", " ? ");
        s = s.replaceAll("\\$\\{[^}]*}", " ? ");
        s = s.replaceAll("(?is)<[^>]+>", " ");
        return s;
    }
}
