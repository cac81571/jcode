package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Location;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts JSF EL action bindings from XHTML. */
public final class XhtmlCallParser {

    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern TAG = Pattern.compile(
            "(?is)<([a-zA-Z0-9:_-]+)([^>]*?)/?>");
    private static final Pattern ATTR = Pattern.compile(
            "(?is)([a-zA-Z0-9:_-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')");
    private static final Pattern EL = Pattern.compile(
            "#\\{\\s*([A-Za-z_][\\w$]*)\\.([A-Za-z_][\\w$]*)\\s*(?:\\([^)]*\\))?\\s*}");

    public record Binding(Node node, String bean, String method) {
    }

    private XhtmlCallParser() {
    }

    public static List<Binding> parse(Path file, String source) {
        List<Binding> out = new ArrayList<>();
        if (source == null || source.isBlank()) {
            return out;
        }
        String cleaned = COMMENT.matcher(source).replaceAll(match -> " ".repeat(match.group().length()));
        String fileName = file == null || file.getFileName() == null
                ? ""
                : file.getFileName().toString();
        Matcher tag = TAG.matcher(cleaned);
        while (tag.find()) {
            String attrs = tag.group(2);
            if (attrs == null || attrs.isBlank()) {
                continue;
            }
            String value = null;
            String actionEl = null;
            Matcher attr = ATTR.matcher(attrs);
            while (attr.find()) {
                String name = attr.group(1).toLowerCase();
                String raw = attr.group(3) != null ? attr.group(3) : attr.group(4);
                if (raw == null) {
                    continue;
                }
                if ("value".equals(name)) {
                    value = raw.trim();
                } else if ("action".equals(name)
                        || "actionlistener".equals(name)
                        || "listener".equals(name)) {
                    actionEl = raw.trim();
                }
            }
            if (actionEl == null || !actionEl.contains("#{")) {
                continue;
            }
            Matcher el = EL.matcher(actionEl);
            if (!el.find()) {
                continue;
            }
            String bean = el.group(1);
            String method = el.group(2);
            int line = lineAt(cleaned, tag.start());
            String button = value == null ? "" : value;
            NodeId id = JakartaModel.xhtmlId(fileName, bean, method, button);
            Node node = new Node(id, fileName, bean + "." + method, button, new Location(file, line));
            out.add(new Binding(node, bean, method));
        }
        return out;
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
