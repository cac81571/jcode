package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Crud;
import com.jcode.service.jakartaee.JakartaModel.Location;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses MyBatis mapper XML into DAO methods, SQL snippets, and table nodes. */
public final class MyBatisXmlParser {

    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern MAPPER_NS = Pattern.compile(
            "(?is)<mapper\\b[^>]*\\bnamespace\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern SQL_FRAG = Pattern.compile(
            "(?is)<sql\\b[^>]*\\bid\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</sql>");
    private static final Pattern STATEMENT = Pattern.compile(
            "(?is)<(select|insert|update|delete)\\b([^>]*)>(.*?)</\\1>");
    private static final Pattern ATTR_ID = Pattern.compile(
            "(?is)\\bid\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern INCLUDE = Pattern.compile(
            "(?is)<include\\b[^>]*\\brefid\\s*=\\s*[\"']([^\"']+)[\"'][^>]*/?>");
    private static final Pattern CDATA = Pattern.compile("(?is)<!\\[CDATA\\[(.*?)]]>");

    public record Statement(
            String namespace,
            String id,
            Crud crud,
            String sql,
            Set<String> tables,
            int line,
            Node daoNode,
            List<Node> tableNodes
    ) {
    }

    private MyBatisXmlParser() {
    }

    public static List<Statement> parse(Path file, String source) {
        List<Statement> out = new ArrayList<>();
        if (source == null || source.isBlank()) {
            return out;
        }
        String cleaned = COMMENT.matcher(source).replaceAll(m -> " ".repeat(m.group().length()));
        Matcher nsMatch = MAPPER_NS.matcher(cleaned);
        if (!nsMatch.find()) {
            return out;
        }
        String namespace = nsMatch.group(1).trim();
        String simple = simpleName(namespace);

        Map<String, String> fragments = new LinkedHashMap<>();
        Matcher frag = SQL_FRAG.matcher(cleaned);
        while (frag.find()) {
            fragments.put(frag.group(1), unwrapCdata(frag.group(2)));
        }

        Matcher st = STATEMENT.matcher(cleaned);
        while (st.find()) {
            String tag = st.group(1).toLowerCase(Locale.ROOT);
            String attrs = st.group(2);
            Matcher idMatch = ATTR_ID.matcher(attrs);
            if (!idMatch.find()) {
                continue;
            }
            String id = idMatch.group(1).trim();
            String body = unwrapCdata(st.group(3));
            String sql = expandIncludes(body, fragments);
            Crud crud = SqlTableExtractor.crudFromTag(tag);
            Map<String, Crud> tableCruds = SqlTableExtractor.tableCruds(sql);
            Set<String> tables = tableCruds.keySet();
            int line = lineAt(cleaned, st.start());
            String sqlPreview = compact(sql, 120);
            NodeId daoId = JakartaModel.daoId(simple, id);
            Node daoNode = new Node(daoId, simple, id, sqlPreview, new Location(file, line));
            List<Node> tableNodes = new ArrayList<>();
            for (Map.Entry<String, Crud> entry : tableCruds.entrySet()) {
                Crud tableCrud = entry.getValue();
                NodeId tableId = JakartaModel.tableId(entry.getKey(), tableCrud);
                tableNodes.add(new Node(
                        tableId,
                        entry.getKey(),
                        tableCrud.name(),
                        "",
                        new Location(file, line)));
            }
            out.add(new Statement(namespace, id, crud, sql, tables, line, daoNode, tableNodes));
        }
        return out;
    }

    private static String expandIncludes(String body, Map<String, String> fragments) {
        String current = body;
        for (int i = 0; i < 8; i++) {
            Matcher m = INCLUDE.matcher(current);
            if (!m.find()) {
                break;
            }
            StringBuffer sb = new StringBuffer();
            m.reset();
            while (m.find()) {
                String ref = m.group(1);
                String local = ref.contains(".") ? ref.substring(ref.lastIndexOf('.') + 1) : ref;
                String repl = fragments.getOrDefault(local, fragments.getOrDefault(ref, " "));
                m.appendReplacement(sb, Matcher.quoteReplacement(repl));
            }
            m.appendTail(sb);
            current = sb.toString();
        }
        return current;
    }

    private static String unwrapCdata(String body) {
        if (body == null) {
            return "";
        }
        Matcher m = CDATA.matcher(body);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String simpleName(String fqcn) {
        int dot = fqcn.lastIndexOf('.');
        return dot < 0 ? fqcn : fqcn.substring(dot + 1);
    }

    private static String compact(String sql, int max) {
        String one = sql.replaceAll("\\s+", " ").trim();
        if (one.length() <= max) {
            return one;
        }
        return one.substring(0, max - 1) + "…";
    }

    private static int lineAt(String text, int index) {
        int line = 1;
        int end = Math.min(index, text.length());
        for (int i = 0; i < end; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }
}
