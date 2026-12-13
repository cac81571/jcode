package com.jcode.service.jakartaee;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MyBatis dynamic SQL → readable SQL.
 *
 * <ul>
 *   <li>Expand {@code <include refid>} (with {@code <property>} substitution)
 *   <li>Fill {@code <where>}/{@code <set>}/{@code <trim>}/{@code <foreach>} prefix/open/close
 *   <li>Keep all {@code <if>}/{@code <choose>} branches
 *   <li>Drop {@code <selectKey>}, unwrap CDATA, decode entities
 * </ul>
 */
public final class SqlRender {

    private static final Pattern INCLUDE = Pattern.compile(
            "(?is)<include\\b([^>]*?)(?:/>|>(.*?)</include\\s*>)");
    private static final Pattern PROPERTY = Pattern.compile(
            "(?is)<property\\b([^>]*)/?>");
    private static final Pattern ATTR = Pattern.compile(
            "(?is)\\b(\\w+)\\s*=\\s*([\"'])(.*?)\\2");
    private static final Pattern SELECT_KEY = Pattern.compile(
            "(?is)<selectKey\\b[\\s\\S]*?</selectKey\\s*>");
    private static final Pattern CDATA = Pattern.compile(
            "(?is)<!\\[CDATA\\[(.*?)]]>");
    private static final Pattern TAG = Pattern.compile(
            "<(/?)([\\w:]+)([^>]*?)(/?)>");
    private static final Pattern PROP_REF = Pattern.compile("\\$\\{(\\w+)}");

    private SqlRender() {
    }

    /** Fragment resolver: (refid, currentNamespace) → fragment body. */
    @FunctionalInterface
    public interface FragmentResolver extends BiFunction<String, String, String> {
    }

    public static String render(String body, String namespace, FragmentResolver resolve) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String ns = namespace == null ? "" : namespace;
        String expanded = expandIncludes(body, ns, resolve, 0, Map.of());
        String sql = SELECT_KEY.matcher(expanded).replaceAll("");
        Matcher cdata = CDATA.matcher(sql);
        StringBuffer sb = new StringBuffer();
        while (cdata.find()) {
            cdata.appendReplacement(sb, Matcher.quoteReplacement(
                    cdata.group(1).replace("<", "\u0001")));
        }
        cdata.appendTail(sb);
        sql = processTags(sb.toString()).replace('\u0001', '<');
        sql = decodeXmlEntities(sql);
        return normalize(sql);
    }

    public static String oneLine(String sql, int max) {
        String s = sql == null ? "" : sql.replaceAll("\\s+", " ").trim();
        if (max <= 0 || s.length() <= max) {
            return s;
        }
        return s.substring(0, max - 1) + "…";
    }

    public static FragmentResolver localResolver(Map<String, String> fragments, String namespace) {
        String ns = namespace == null ? "" : namespace;
        return (refid, currentNs) -> {
            if (refid == null) {
                return null;
            }
            if (fragments.containsKey(refid)) {
                return fragments.get(refid);
            }
            String local = refid.contains(".")
                    ? refid.substring(refid.lastIndexOf('.') + 1)
                    : refid;
            if (fragments.containsKey(local)) {
                return fragments.get(local);
            }
            return fragments.get(ns + "." + local);
        };
    }

    private static String expandIncludes(
            String body,
            String ns,
            FragmentResolver resolve,
            int depth,
            Map<String, String> props
    ) {
        if (depth > 10 || body == null) {
            return body == null ? "" : body;
        }
        Matcher m = INCLUDE.matcher(body);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String attrs = m.group(1);
            String inner = m.group(2);
            String refid = attr(attrs, "refid");
            if (refid == null || refid.isBlank()) {
                m.appendReplacement(sb, " ");
                continue;
            }
            Map<String, String> localProps = new java.util.LinkedHashMap<>(props);
            if (inner != null) {
                Matcher pm = PROPERTY.matcher(inner);
                while (pm.find()) {
                    String n = attr(pm.group(1), "name");
                    String v = attr(pm.group(1), "value");
                    if (n != null && v != null) {
                        localProps.put(n, v);
                    }
                }
            }
            String resolvedId = substituteProps(refid, localProps);
            String frag = resolve == null ? null : resolve.apply(resolvedId, ns);
            if (frag == null) {
                m.appendReplacement(sb, Matcher.quoteReplacement(" /* include " + resolvedId + " unresolved */ "));
                continue;
            }
            String fragNs = resolvedId.contains(".")
                    ? resolvedId.substring(0, resolvedId.lastIndexOf('.'))
                    : ns;
            String fb = substituteProps(frag, localProps);
            fb = expandIncludes(fb, fragNs, resolve, depth + 1, localProps);
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + fb + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String processTags(String sql) {
        Deque<String> stack = new ArrayDeque<>();
        Matcher m = TAG.matcher(sql);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            boolean closing = !m.group(1).isEmpty();
            String tag = m.group(2).toLowerCase();
            String attrs = m.group(3);
            boolean self = !m.group(4).isEmpty();
            if (self) {
                m.appendReplacement(sb, " ");
                continue;
            }
            if (closing) {
                String close = stack.isEmpty() ? "" : stack.pop();
                m.appendReplacement(sb, Matcher.quoteReplacement(" " + close + " "));
                continue;
            }
            String open = "";
            String close = "";
            switch (tag) {
                case "where" -> open = "WHERE";
                case "set" -> open = "SET";
                case "trim" -> {
                    open = nullToEmpty(attr(attrs, "prefix"));
                    close = nullToEmpty(attr(attrs, "suffix"));
                }
                case "foreach" -> {
                    open = nullToEmpty(attr(attrs, "open"));
                    close = nullToEmpty(attr(attrs, "close"));
                }
                default -> {
                }
            }
            stack.push(close);
            m.appendReplacement(sb, Matcher.quoteReplacement(" " + open + " "));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String attr(String attrs, String name) {
        if (attrs == null || name == null) {
            return null;
        }
        Matcher m = ATTR.matcher(attrs);
        while (m.find()) {
            if (name.equalsIgnoreCase(m.group(1))) {
                return m.group(3);
            }
        }
        return null;
    }

    private static String substituteProps(String text, Map<String, String> props) {
        if (text == null || props == null || props.isEmpty()) {
            return text == null ? "" : text;
        }
        Matcher m = PROP_REF.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String key = m.group(1);
            String repl = props.getOrDefault(key, m.group());
            m.appendReplacement(sb, Matcher.quoteReplacement(repl));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String decodeXmlEntities(String s) {
        return s
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    private static String normalize(String sql) {
        String[] lines = sql.split("\\R");
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim().replaceAll("\\s{2,}", " ");
            if (trimmed.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(trimmed);
        }
        return out.toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
