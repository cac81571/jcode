package com.jcode.service.jakartaee;

import com.jcode.service.JavaOutlineParser;
import com.jcode.service.jakartaee.JakartaModel.Crud;
import com.jcode.service.jakartaee.JakartaModel.Location;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    /** Unqualified {@code method(} — not preceded by {@code .} (avoids {@code field.method}). */
    private static final Pattern LOCAL_CALL = Pattern.compile(
            "(?<![.\\w$])([a-zA-Z_][\\w$]*)\\s*\\(");
    /** {@code anySqlSession.selectList("ns.id")} — field name captured in group 1. */
    private static final Pattern SQLSESSION_STMT = Pattern.compile(
            "\\b([a-zA-Z_][\\w$]*)\\.(?:selectList|selectOne|selectMap|insert|update|delete)\\s*\\(\\s*\"([^\"]+)\"");
    /**
     * {@code sqlSession.getMapper(OrderClient.class).selectAll(}.
     * Group 1 = session field, 2 = mapper type, 3 = method.
     */
    private static final Pattern GET_MAPPER_CALL = Pattern.compile(
            "\\b([a-zA-Z_][\\w$]*)\\.getMapper\\s*\\(\\s*(?:[\\w.]+\\.)?([A-Z][\\w$]*)\\.class\\s*\\)\\s*\\.\\s*([a-zA-Z_][\\w$]*)\\s*\\(");
    private static final Pattern ANN_SQL = Pattern.compile(
            "@(Select|Insert|Update|Delete)\\s*\\(\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Set<String> NON_CALL_NAMES = Set.of(
            "if", "for", "while", "switch", "catch", "return", "synchronized", "assert",
            "try", "else", "do", "new", "throw", "instanceof");

    /** Sentinel {@link Call#field()} for same-class method calls ({@code this.x()} / {@code x()}). */
    public static final String SELF = "this";

    public enum Kind {
        BEAN, SERVICE, SERVICE_IMPL, DAO, OTHER
    }

    public record Injected(String type, String field) {
    }

    /**
     * A call site. {@code field} is an injected field name, or {@link #SELF} for same-class calls.
     */
    public record Call(String field, String method, int line) {
    }

    /** {@code sqlSession.getMapper(OrderClient.class).selectAll()} → type=OrderClient, method=selectAll. */
    public record MapperRef(String type, String method) {
    }

    public record MethodInfo(
            String name,
            /** Outline-style display label: {@code name(Type) : Return}. */
            String label,
            int line,
            boolean abstractOrInterface,
            List<Call> calls,
            List<String> sqlSessionKeys,
            List<MapperRef> mapperRefs,
            String annotationSql,
            Crud annotationCrud
    ) {
        public MethodInfo {
            label = label == null || label.isBlank() ? name : label;
            mapperRefs = mapperRefs == null ? List.of() : List.copyOf(mapperRefs);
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
            List<MethodInfo> methods,
            JakartaLayerConfig layers
    ) {
        public TypeInfo {
            layers = layers == null ? JakartaLayerConfig.DEFAULT : layers;
        }
    }

    private JavaCallParser() {
    }

    public static TypeInfo parse(Path file, String source) {
        return parse(file, source, JakartaLayerConfig.DEFAULT);
    }

    public static TypeInfo parse(Path file, String source, JakartaLayerConfig layers) {
        if (source == null || source.isBlank()) {
            return null;
        }
        JakartaLayerConfig config = layers == null ? JakartaLayerConfig.DEFAULT : layers;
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

        Kind kind = config.classify(simple);
        List<MethodInfo> methods = parseMethods(source, fieldTypes, isInterface, simple);

        return new TypeInfo(file, packageName, simple, fqcn, kind, named, interfaces, injected, methods, config);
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
            default -> { }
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
            JakartaLayerConfig layers = info.layers();
            for (Call call : method.calls()) {
                if (SELF.equals(call.field())) {
                    NodeId target = JakartaModel.beanId(info.simpleName(), call.method());
                    model.put(new Node(target, info.simpleName(), call.method(), "",
                            new Location(file, call.line())));
                    model.link(classId, target);
                    if (info.named() != null) {
                        model.alias(JakartaModel.beanId(info.named(), call.method()), target);
                    }
                    continue;
                }
                String type = typeOf(info, call.field());
                if (type == null) {
                    continue;
                }
                if (layers.isServiceType(type) || layers.isDaoType(type)) {
                    NodeId target = layers.isDaoType(type)
                            ? JakartaModel.daoId(type, call.method())
                            : JakartaModel.serviceId(layers.serviceKey(type), call.method());
                    // Call-site stub: no location — definition (Service/DAO/XML) owns the jump target.
                    if (layers.isDaoType(type)) {
                        model.put(new Node(target, type, call.method(), "", null));
                    } else {
                        model.put(new Node(target, layers.serviceKey(type), call.method(), "", null));
                    }
                    model.link(classId, target);
                }
            }
        }
    }

    private static void contributeService(JakartaModel model, TypeInfo info, Path file) {
        JakartaLayerConfig layers = info.layers();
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
                if (SELF.equals(call.field())) {
                    NodeId target = JakartaModel.serviceId(serviceName, call.method());
                    model.put(new Node(target, serviceName, call.method(), "",
                            new Location(file, call.line())));
                    model.link(serviceId, target);
                    if (!serviceName.equals(info.simpleName())) {
                        model.alias(JakartaModel.serviceId(info.simpleName(), call.method()), target);
                    }
                    continue;
                }
                String type = typeOf(info, call.field());
                if (type == null || !layers.isDaoType(type)) {
                    continue;
                }
                NodeId daoId = JakartaModel.daoId(type, call.method());
                // Call-site stub: no location — Mapper/DAO definition or XML owns the jump target.
                model.put(new Node(daoId, type, call.method(), "", null));
                model.link(serviceId, daoId);
            }
            for (String key : method.sqlSessionKeys()) {
                linkSqlSession(model, serviceId, key);
            }
        }
    }

    private static void contributeDao(JakartaModel model, TypeInfo info, Path file) {
        JakartaLayerConfig layers = info.layers();
        String daoName = daoDisplayName(info);
        for (MethodInfo method : info.methods()) {
            if (isAccessor(method.name())) {
                continue;
            }
            NodeId daoId = JakartaModel.daoId(daoName, method.name());
            String fullSql = method.annotationSql() == null ? "" : method.annotationSql().trim();
            String preview = fullSql.isBlank() ? "" : compact(fullSql, 120);
            Location javaLoc = new Location(file, method.line());
            // Force so a prior Service/Bean call stub cannot keep a wrong jump location.
            // When XML already owns SQL, putForce keeps that jump target and records javaLoc.
            model.putForce(new Node(
                    daoId, daoName, method.label(), preview, javaLoc, fullSql, javaLoc));
            if (!daoName.equals(info.simpleName())) {
                model.alias(JakartaModel.daoId(info.simpleName(), method.name()), daoId);
            }
            for (String iface : info.interfaces()) {
                if (layers.isDaoType(iface) && !iface.equals(daoName)) {
                    model.alias(JakartaModel.daoId(iface, method.name()), daoId);
                }
            }
            // DaoImpl → injected Client field (if any).
            for (Call call : method.calls()) {
                if (SELF.equals(call.field())) {
                    continue;
                }
                String type = typeOf(info, call.field());
                if (type == null || !layers.isDaoType(type)) {
                    continue;
                }
                linkDaoToMapper(model, daoId, type, call.method());
            }
            // DaoImpl → sqlSession.getMapper(XxxClient.class).method(...)
            for (MapperRef ref : method.mapperRefs()) {
                linkDaoToMapper(model, daoId, ref.type(), ref.method());
            }
            for (String key : method.sqlSessionKeys()) {
                String stmt = key.contains(".") ? key.substring(key.lastIndexOf('.') + 1) : key;
                String type = key.contains(".")
                        ? simpleName(key.substring(0, key.lastIndexOf('.')))
                        : daoName;
                NodeId xmlId = JakartaModel.daoId(type, stmt);
                if (!xmlId.equals(daoId)) {
                    model.alias(daoId, xmlId);
                    model.link(daoId, xmlId);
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
            // After aliases (e.g. Dao → Client/XML), keep the Java jump on the resolved node.
            model.setJavaLocation(daoId, javaLoc);
        }
    }

    /**
     * Display/key name for a DAO type: {@code OrderDaoImpl} → {@code OrderDao} when it implements
     * a DAO interface (or by stripping a trailing {@code Impl}).
     */
    private static String daoDisplayName(TypeInfo info) {
        JakartaLayerConfig layers = info.layers();
        for (String iface : info.interfaces()) {
            if (layers.isDaoType(iface) && !iface.endsWith("Client")) {
                return iface;
            }
        }
        for (String iface : info.interfaces()) {
            if (layers.isDaoType(iface)) {
                return iface;
            }
        }
        String name = info.simpleName();
        if (name.endsWith("Impl") && name.length() > 4) {
            String stripped = name.substring(0, name.length() - 4);
            if (layers.isDaoType(stripped)) {
                return stripped;
            }
        }
        return name;
    }

    private static void linkDaoToMapper(JakartaModel model, NodeId from, String mapperType, String mapperMethod) {
        if (mapperType == null || mapperType.isBlank() || mapperMethod == null || mapperMethod.isBlank()) {
            return;
        }
        NodeId target = JakartaModel.daoId(mapperType, mapperMethod);
        model.put(new Node(target, mapperType, mapperMethod, "", null));
        model.alias(from, target);
        model.link(from, target);
    }

    private static void linkSqlSession(JakartaModel model, NodeId from, String key) {
        String stmt = key.contains(".") ? key.substring(key.lastIndexOf('.') + 1) : key;
        String type = key.contains(".")
                ? simpleName(key.substring(0, key.lastIndexOf('.')))
                : stmt;
        NodeId daoId = JakartaModel.daoId(type, stmt);
        // Call-site stub from sqlSession.*("namespace.id") — definition/XML owns the jump target.
        model.put(new Node(daoId, type, stmt, "", null));
        model.link(from, daoId);
    }

    private static boolean isSqlSessionField(Map<String, String> fieldTypes, String field) {
        if (field == null || fieldTypes == null) {
            return false;
        }
        String type = fieldTypes.get(field);
        return type != null && (type.equals("SqlSession") || type.endsWith("SqlSession"));
    }

    private static List<MethodInfo> parseMethods(
            String source,
            Map<String, String> fieldTypes,
            boolean isInterface,
            String typeName
    ) {
        record RawMethod(
                String name,
                String label,
                int line,
                boolean abstractOrInterface,
                boolean constructor,
                int bodyStartInCode,
                String body,
                List<String> sqlKeys,
                List<MapperRef> mapperRefs,
                String annotationSql,
                Crud annotationCrud
        ) {
        }

        List<RawMethod> raws = new ArrayList<>();
        String code = maskCommentsAndStrings(source);
        Matcher m = METHOD.matcher(code);
        while (m.find()) {
            String returnType = m.group(1);
            String name = m.group(2);
            String params = m.group(3) == null ? "" : m.group(3);
            if (name == null || NON_CALL_NAMES.contains(name)) {
                continue;
            }
            boolean constructor = returnType == null && name.equals(typeName);
            boolean noBody = ";".equals(m.group(4));
            // Call statements like {@code search();} or {@code addMessage("x");} look like
            // method declarations with no return type; real abstract/interface methods have one.
            if (noBody && returnType == null) {
                continue;
            }
            int start = m.end();
            int line = lineAt(source, m.start(2));
            String body = "";
            if (!noBody) {
                int end = matchingBrace(code, start - 1);
                if (end > start) {
                    body = code.substring(start, end);
                }
            }
            List<String> sqlKeys = new ArrayList<>();
            List<MapperRef> mapperRefs = new ArrayList<>();
            int bodyEnd = noBody ? m.end() : matchingBrace(code, start - 1);
            String region = sourceRegion(source, m.start(), bodyEnd);
            Matcher ssReal = SQLSESSION_STMT.matcher(region);
            while (ssReal.find()) {
                if (isSqlSessionField(fieldTypes, ssReal.group(1))) {
                    sqlKeys.add(ssReal.group(2));
                }
            }
            Matcher gm = GET_MAPPER_CALL.matcher(region);
            while (gm.find()) {
                if (isSqlSessionField(fieldTypes, gm.group(1))) {
                    mapperRefs.add(new MapperRef(gm.group(2), gm.group(3)));
                }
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
            raws.add(new RawMethod(
                    name, label, line, isInterface || noBody, constructor, start, body,
                    sqlKeys, mapperRefs, annSql, annCrud));
        }

        Set<String> localMethods = new HashSet<>();
        for (RawMethod raw : raws) {
            if (!raw.constructor && !isAccessor(raw.name)) {
                localMethods.add(raw.name);
            }
        }

        List<MethodInfo> methods = new ArrayList<>();
        for (RawMethod raw : raws) {
            List<Call> calls = collectCalls(source, raw.body, raw.bodyStartInCode, raw.line, raw.name,
                    fieldTypes, localMethods);
            methods.add(new MethodInfo(
                    raw.name, raw.label, raw.line, raw.abstractOrInterface, calls,
                    raw.sqlKeys, raw.mapperRefs, raw.annotationSql, raw.annotationCrud));
        }
        return methods;
    }

    private static List<Call> collectCalls(
            String source,
            String body,
            int bodyStartInCode,
            int methodLine,
            String methodName,
            Map<String, String> fieldTypes,
            Set<String> localMethods
    ) {
        List<Call> calls = new ArrayList<>();
        if (body == null || body.isEmpty()) {
            return calls;
        }
        Matcher call = CALL.matcher(body);
        while (call.find()) {
            String field = call.group(1);
            String callee = call.group(2);
            int callLine = Math.max(methodLine, lineAt(source, bodyStartInCode + call.start()));
            if (SELF.equals(field)) {
                if (localMethods.contains(callee) && !callee.equals(methodName)) {
                    calls.add(new Call(SELF, callee, callLine));
                }
                continue;
            }
            if (fieldTypes.containsKey(field)) {
                calls.add(new Call(field, callee, callLine));
            }
        }
        Matcher local = LOCAL_CALL.matcher(body);
        while (local.find()) {
            String callee = local.group(1);
            if (NON_CALL_NAMES.contains(callee)
                    || !localMethods.contains(callee)
                    || callee.equals(methodName)) {
                continue;
            }
            int callLine = Math.max(methodLine, lineAt(source, bodyStartInCode + local.start()));
            calls.add(new Call(SELF, callee, callLine));
        }
        return calls;
    }

    private static String sourceRegion(String source, int from, int to) {
        int end = to < 0 ? Math.min(source.length(), from + 400) : Math.min(source.length(), to);
        int start = Math.max(0, from);
        if (start >= end) {
            return "";
        }
        return source.substring(start, end);
    }

    private static String serviceDisplayName(TypeInfo info) {
        JakartaLayerConfig layers = info.layers();
        for (String iface : info.interfaces()) {
            if (layers.isServiceType(iface)) {
                return iface;
            }
        }
        if (info.kind() == Kind.SERVICE_IMPL) {
            return layers.serviceKey(info.simpleName());
        }
        return info.simpleName();
    }

    private static String typeOf(TypeInfo info, String field) {
        for (Injected i : info.injected()) {
            if (i.field().equals(field)) {
                return i.type();
            }
        }
        return null;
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
