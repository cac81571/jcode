package com.jcode.service.jakartaee;

import com.jcode.service.JavaOutlineParser;
import com.jcode.service.jakartaee.JakartaModel.Crud;
import com.jcode.service.jakartaee.JakartaModel.Location;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight scan of Jakarta Beans, Services, and DAO/Mapper Java sources.
 * Skips comments and string literals when collecting calls.
 */
public final class JavaCallParser {

    private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");
    private static final Pattern NAMED = Pattern.compile(
            "@(?:Named|ManagedBean)\\s*(?:\\(\\s*(?:name\\s*=\\s*)?\"([^\"]+)\"\\s*\\))?");
    private static final Pattern TYPE_DECL = Pattern.compile(
            "(?:^|\\s)(class|interface|enum|record)\\s+(\\w+)");
    private static final Pattern IMPLEMENTS = Pattern.compile(
            "\\bimplements\\s+([^{]+)");
    private static final Pattern INJECT_FIELD = Pattern.compile(
            "(?s)@(?:Inject|EJB|ManagedProperty)\\b[^;]*?\\b([A-Z][\\w$]*)\\s+([a-zA-Z_][\\w$]*)\\s*;");
    private static final Pattern CTOR_INJECT = Pattern.compile(
            "(?s)@Inject\\b[^\\{]*?\\(([^)]*)\\)");
    private static final Pattern CTOR_PARAM = Pattern.compile(
            "\\b([A-Z][\\w$]*)\\s+([a-zA-Z_][\\w$]*)\\b");
    private static final Pattern METHOD = Pattern.compile(
            // Modifiers are optional (interface methods often omit "public").
            "(?m)^[ \\t]*(?:(?:public|protected|private|static|final|abstract|default|synchronized|native|strictfp)\\s+)*"
                    + "(?:<[^;{]+>\\s+)?"
                    + "(?:([\\w.$]+(?:\\s*<[^;{]+>)?(?:\\s*\\[\\])*)\\s+)?"
                    + "(\\w+)\\s*\\(([^;{]*)\\)\\s*(?:throws\\s+[^{;]+)?\\s*(\\{|;)");
    private static final Pattern CALL = Pattern.compile(
            "\\b([a-zA-Z_][\\w$]*)\\.([a-zA-Z_][\\w$]*)\\s*\\(");
    private static final Pattern SQLSESSION = Pattern.compile(
            "sqlSession\\.(?:selectList|selectOne|selectMap|insert|update|delete)\\s*\\(\\s*\"([^\"]+)\"");
    private static final Pattern ANN_SQL = Pattern.compile(
            "@(Select|Insert|Update|Delete)\\s*\\(\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern MAPPER_ANN = Pattern.compile("@Mapper\\b");

    public enum Kind {
        BEAN, SERVICE, SERVICE_IMPL, DAO, OTHER
    }

    public record Injected(String type, String field) {
    }

    public record Call(String field, String method, int line) {
    }

    public record MethodInfo(
            String name,
            /** Outline-style display label: {@code name(Type) : Return}. */
            String label,
            int line,
            boolean abstractOrInterface,
            List<Call> calls,
            List<String> sqlSessionKeys,
            String annotationSql,
            Crud annotationCrud
    ) {
        public MethodInfo {
            label = label == null || label.isBlank() ? name : label;
        }
    }

    public record TypeInfo(
            Path file,
            String packageName,
            String simpleName,
            String fqcn,
            Kind kind,
            String named,
            List<String> interfaces,
            List<Injected> injected,
            List<MethodInfo> methods
    ) {
    }

    private JavaCallParser() {
    }

    public static TypeInfo parse(Path file, String source) {
        if (source == null || source.isBlank()) {
            return null;
        }
        String packageName = firstGroup(PACKAGE, source, "");
        Matcher typeMatch = TYPE_DECL.matcher(source);
        if (!typeMatch.find()) {
            return null;
        }
        boolean isInterface = "interface".equals(typeMatch.group(1));
        String simple = typeMatch.group(2);
        String fqcn = packageName.isEmpty() ? simple : packageName + "." + simple;

        String named = null;
        Matcher namedMatch = NAMED.matcher(source);
        if (namedMatch.find()) {
            named = namedMatch.group(1);
            if (named == null || named.isBlank()) {
                named = decapitalize(simple);
            }
        }

        List<String> interfaces = new ArrayList<>();
        Matcher impl = IMPLEMENTS.matcher(source);
        if (impl.find()) {
            for (String part : impl.group(1).split(",")) {
                String t = simpleType(part.trim());
                if (!t.isEmpty()) {
                    interfaces.add(t);
                }
            }
        }

        List<Injected> injected = new ArrayList<>();
        Matcher inj = INJECT_FIELD.matcher(source);
        while (inj.find()) {
            injected.add(new Injected(inj.group(1), inj.group(2)));
        }
        Matcher ctor = CTOR_INJECT.matcher(source);
        while (ctor.find()) {
            Matcher param = CTOR_PARAM.matcher(ctor.group(1));
            while (param.find()) {
                injected.add(new Injected(param.group(1), param.group(2)));
            }
        }

        Map<String, String> fieldTypes = new LinkedHashMap<>();
        for (Injected i : injected) {
            fieldTypes.put(i.field(), i.type());
        }

        Kind kind = classify(simple, named, isInterface, MAPPER_ANN.matcher(source).find(), interfaces);
        List<MethodInfo> methods = parseMethods(source, fieldTypes, isInterface, simple);

        return new TypeInfo(file, packageName, simple, fqcn, kind, named, interfaces, injected, methods);
    }

    public static void contribute(JakartaModel model, TypeInfo info) {
        if (model == null || info == null) {
            return;
        }
        Path file = info.file();
        switch (info.kind()) {
            case BEAN -> contributeBean(model, info, file);
            case SERVICE, SERVICE_IMPL -> contributeService(model, info, file);
            case DAO -> contributeDao(model, info, file);
            default -> {
                if (!info.interfaces().isEmpty() || !info.injected().isEmpty()) {
                    // Still useful as service-like if it injects DAOs.
                    if (looksLikeServiceImpl(info)) {
                        contributeService(model, info, file);
                    }
                }
            }
        }
    }

    private static void contributeBean(JakartaModel model, TypeInfo info, Path file) {
        for (MethodInfo method : info.methods()) {
            if (isAccessor(method.name())) {
                continue;
            }
            NodeId classId = JakartaModel.beanId(info.simpleName(), method.name());
            model.put(new Node(classId, info.simpleName(), method.label(), "", new Location(file, method.line())));
            if (info.named() != null) {
                NodeId namedId = JakartaModel.beanId(info.named(), method.name());
                model.alias(namedId, classId);
            }
            for (Call call : method.calls()) {
                String type = typeOf(info, call.field());
                if (type == null) {
                    continue;
                }
                if (isServiceType(type) || isDaoType(type)) {
                    NodeId target = isDaoType(type)
                            ? JakartaModel.daoId(type, call.method())
                            : JakartaModel.serviceId(serviceKey(type), call.method());
                    if (isDaoType(type)) {
                        model.put(new Node(target, type, call.method(), "", new Location(file, call.line())));
                    } else {
                        model.put(new Node(target, serviceKey(type), call.method(), "", new Location(file, call.line())));
                    }
                    model.link(classId, target);
                }
            }
        }
    }

    private static void contributeService(JakartaModel model, TypeInfo info, Path file) {
        String serviceName = serviceDisplayName(info);
        for (MethodInfo method : info.methods()) {
            if (isAccessor(method.name())) {
                continue;
            }
            NodeId serviceId = JakartaModel.serviceId(serviceName, method.name());
            Node serviceNode = new Node(serviceId, serviceName, method.label(), "", new Location(file, method.line()));
            if (info.kind() == Kind.SERVICE_IMPL) {
                model.putForce(serviceNode);
            } else {
                model.put(serviceNode);
            }
            if (!serviceName.equals(info.simpleName())) {
                model.alias(JakartaModel.serviceId(info.simpleName(), method.name()), serviceId);
            }
            for (String iface : info.interfaces()) {
                model.alias(JakartaModel.serviceId(iface, method.name()), serviceId);
            }
            for (Call call : method.calls()) {
                String type = typeOf(info, call.field());
                if (type == null || !isDaoType(type)) {
                    continue;
                }
                NodeId daoId = JakartaModel.daoId(type, call.method());
                model.put(new Node(daoId, type, call.method(), "", new Location(file, call.line())));
                model.link(serviceId, daoId);
            }
            for (String key : method.sqlSessionKeys()) {
                linkSqlSession(model, serviceId, key, file, method.line());
            }
        }
    }

    private static void contributeDao(JakartaModel model, TypeInfo info, Path file) {
        for (MethodInfo method : info.methods()) {
            NodeId daoId = JakartaModel.daoId(info.simpleName(), method.name());
            String sql = method.annotationSql() == null ? "" : compact(method.annotationSql(), 120);
            model.put(new Node(daoId, info.simpleName(), method.label(), sql, new Location(file, method.line())));
            for (String key : method.sqlSessionKeys()) {
                String stmt = key.contains(".") ? key.substring(key.lastIndexOf('.') + 1) : key;
                String type = key.contains(".")
                        ? simpleName(key.substring(0, key.lastIndexOf('.')))
                        : info.simpleName();
                NodeId xmlId = JakartaModel.daoId(type, stmt);
                if (!xmlId.equals(daoId)) {
                    model.alias(daoId, xmlId);
                }
            }
            if (method.annotationSql() != null && !method.annotationSql().isBlank()) {
                for (var entry : SqlTableExtractor.tableCruds(method.annotationSql()).entrySet()) {
                    Crud tableCrud = entry.getValue();
                    NodeId tableId = JakartaModel.tableId(entry.getKey(), tableCrud);
                    model.put(new Node(tableId, entry.getKey(), tableCrud.name(), "",
                            new Location(file, method.line())));
                    model.link(daoId, tableId);
                }
            }
        }
    }

    private static void linkSqlSession(JakartaModel model, NodeId from, String key, Path file, int line) {
        String stmt = key.contains(".") ? key.substring(key.lastIndexOf('.') + 1) : key;
        String type = key.contains(".")
                ? simpleName(key.substring(0, key.lastIndexOf('.')))
                : stmt;
        NodeId daoId = JakartaModel.daoId(type, stmt);
        model.put(new Node(daoId, type, stmt, "", new Location(file, line)));
        model.link(from, daoId);
    }

    private static List<MethodInfo> parseMethods(
            String source,
            Map<String, String> fieldTypes,
            boolean isInterface,
            String typeName
    ) {
        List<MethodInfo> methods = new ArrayList<>();
        String code = maskCommentsAndStrings(source);
        Matcher m = METHOD.matcher(code);
        while (m.find()) {
            String returnType = m.group(1);
            String name = m.group(2);
            String params = m.group(3) == null ? "" : m.group(3);
            if (name == null || "if".equals(name) || "for".equals(name) || "while".equals(name)
                    || "switch".equals(name) || "catch".equals(name) || "return".equals(name)) {
                continue;
            }
            boolean constructor = returnType == null && name.equals(typeName);
            boolean noBody = ";".equals(m.group(4));
            int start = m.end();
            int line = lineAt(source, m.start(2));
            String body = "";
            if (!noBody) {
                int end = matchingBrace(code, start - 1);
                if (end > start) {
                    body = code.substring(start, end);
                }
            }
            List<Call> calls = new ArrayList<>();
            Matcher call = CALL.matcher(body);
            while (call.find()) {
                String field = call.group(1);
                if (!fieldTypes.containsKey(field)) {
                    continue;
                }
                int callLine = lineAt(source, start + call.start());
                calls.add(new Call(field, call.group(2), Math.max(line, callLine)));
            }
            List<String> sqlKeys = new ArrayList<>();
            int bodyEnd = noBody ? m.end() : matchingBrace(code, start - 1);
            String region = sourceRegion(source, m.start(), bodyEnd);
            Matcher ssReal = SQLSESSION.matcher(region);
            while (ssReal.find()) {
                sqlKeys.add(ssReal.group(1));
            }
            String annSql = null;
            Crud annCrud = null;
            int lookBehind = Math.max(0, m.start() - 400);
            String ahead = source.substring(lookBehind, m.start());
            Matcher ann = ANN_SQL.matcher(ahead);
            int last = -1;
            String lastTag = null;
            String lastSql = null;
            while (ann.find()) {
                last = ann.start();
                lastTag = ann.group(1);
                lastSql = unescape(ann.group(2));
            }
            if (last >= 0 && lastTag != null) {
                annSql = lastSql;
                annCrud = SqlTableExtractor.crudFromTag(lastTag);
            }
            String label = JavaOutlineParser.formatMethodLabel(name, params, returnType, constructor);
            methods.add(new MethodInfo(
                    name, label, line, isInterface || noBody, calls, sqlKeys, annSql, annCrud));
        }
        return methods;
    }

    private static String sourceRegion(String source, int from, int to) {
        int end = to < 0 ? Math.min(source.length(), from + 400) : Math.min(source.length(), to);
        int start = Math.max(0, from);
        if (start >= end) {
            return "";
        }
        return source.substring(start, end);
    }

    private static Kind classify(
            String simple,
            String named,
            boolean isInterface,
            boolean mapperAnn,
            List<String> interfaces
    ) {
        if (named != null) {
            return Kind.BEAN;
        }
        if (mapperAnn || isDaoType(simple)) {
            return Kind.DAO;
        }
        if (simple.endsWith("ServiceImpl") || interfaces.stream().anyMatch(JavaCallParser::isServiceType)) {
            return Kind.SERVICE_IMPL;
        }
        if (isServiceType(simple) || (isInterface && simple.endsWith("Service"))) {
            return Kind.SERVICE;
        }
        if (simple.endsWith("Bean")) {
            return Kind.BEAN;
        }
        return Kind.OTHER;
    }

    private static boolean looksLikeServiceImpl(TypeInfo info) {
        for (Injected i : info.injected()) {
            if (isDaoType(i.type())) {
                return true;
            }
        }
        return info.simpleName().endsWith("Service") || info.simpleName().endsWith("ServiceImpl");
    }

    private static String serviceDisplayName(TypeInfo info) {
        for (String iface : info.interfaces()) {
            if (isServiceType(iface)) {
                return iface;
            }
        }
        if (info.simpleName().endsWith("ServiceImpl")) {
            return info.simpleName().substring(0, info.simpleName().length() - 4);
        }
        return info.simpleName();
    }

    private static String serviceKey(String type) {
        return type.endsWith("ServiceImpl") ? type.substring(0, type.length() - 4) : type;
    }

    private static String typeOf(TypeInfo info, String field) {
        for (Injected i : info.injected()) {
            if (i.field().equals(field)) {
                return i.type();
            }
        }
        return null;
    }

    private static boolean isServiceType(String type) {
        return type != null && (type.endsWith("Service") || type.endsWith("ServiceImpl"));
    }

    private static boolean isDaoType(String type) {
        if (type == null) {
            return false;
        }
        return type.endsWith("Mapper") || type.endsWith("Dao") || type.endsWith("DAO") || type.endsWith("Repository");
    }

    private static boolean isAccessor(String name) {
        return name.startsWith("get") || name.startsWith("set") || name.startsWith("is");
    }

    private static String simpleType(String raw) {
        String t = raw.replaceAll("<.*?>", "").trim();
        int dot = t.lastIndexOf('.');
        return dot < 0 ? t : t.substring(dot + 1);
    }

    private static String simpleName(String fqcn) {
        int dot = fqcn.lastIndexOf('.');
        return dot < 0 ? fqcn : fqcn.substring(dot + 1);
    }

    private static String firstGroup(Pattern pattern, String source, String fallback) {
        Matcher m = pattern.matcher(source);
        return m.find() ? m.group(1) : fallback;
    }

    private static String decapitalize(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private static String compact(String sql, int max) {
        String one = sql.replaceAll("\\s+", " ").trim();
        if (one.length() <= max) {
            return one;
        }
        return one.substring(0, max - 1) + "…";
    }

    private static String unescape(String s) {
        return s.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\");
    }

    private static int lineAt(String text, int index) {
        int line = 1;
        int end = Math.min(Math.max(0, index), text.length());
        for (int i = 0; i < end; i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static int matchingBrace(String code, int openIndex) {
        int depth = 0;
        for (int i = openIndex; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** Same length as input; comments/strings become spaces (newlines kept). */
    static String maskCommentsAndStrings(String src) {
        StringBuilder out = new StringBuilder(src.length());
        boolean lineComment = false;
        boolean blockComment = false;
        boolean string = false;
        boolean textBlock = false;
        boolean chr = false;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            char n = i + 1 < src.length() ? src.charAt(i + 1) : 0;
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                    out.append('\n');
                } else {
                    out.append(' ');
                }
                continue;
            }
            if (blockComment) {
                if (c == '*' && n == '/') {
                    out.append(' ');
                    out.append(' ');
                    i++;
                    blockComment = false;
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
                continue;
            }
            if (textBlock) {
                if (c == '"' && n == '"' && i + 2 < src.length() && src.charAt(i + 2) == '"') {
                    out.append("   ");
                    i += 2;
                    textBlock = false;
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
                continue;
            }
            if (string) {
                if (c == '\\' && n != 0) {
                    out.append("  ");
                    i++;
                } else if (c == '"') {
                    out.append(' ');
                    string = false;
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
                continue;
            }
            if (chr) {
                if (c == '\\' && n != 0) {
                    out.append("  ");
                    i++;
                } else if (c == '\'') {
                    out.append(' ');
                    chr = false;
                } else {
                    out.append(' ');
                }
                continue;
            }
            if (c == '/' && n == '/') {
                out.append("  ");
                i++;
                lineComment = true;
                continue;
            }
            if (c == '/' && n == '*') {
                out.append("  ");
                i++;
                blockComment = true;
                continue;
            }
            if (c == '"' && n == '"' && i + 2 < src.length() && src.charAt(i + 2) == '"') {
                out.append("   ");
                i += 2;
                textBlock = true;
                continue;
            }
            if (c == '"') {
                out.append(' ');
                string = true;
                continue;
            }
            if (c == '\'') {
                out.append(' ');
                chr = true;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }
}
