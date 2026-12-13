package com.jcode.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight Java outline: types, fields, and methods.
 * Not a full parser — good enough for typical source layouts.
 */
public final class JavaOutlineParser {

    public enum Kind {
        TYPE, FIELD, METHOD, CONSTRUCTOR
    }

    public record Symbol(
            Kind kind, String label, String access, String annotations, int line, List<Symbol> children) {
        public Symbol {
            label = label == null ? "" : label;
            access = access == null ? "" : access;
            annotations = annotations == null ? "" : annotations;
            children = children == null ? List.of() : List.copyOf(children);
        }
    }

    private static final Pattern TYPE_DECL = Pattern.compile(
            "(?:^|\\s)(?:class|interface|enum|record)\\s+(\\w+)");
    private static final Pattern METHOD_DECL = Pattern.compile(
            "^(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp)\\s+)*"
                    + "(?:<[^;]*>\\s+)?"
                    + "([\\w.\\[\\]]+(?:\\s*<[^;]*>)?(?:\\s*[\\[\\]])*)\\s+"
                    + "(\\w+)\\s*\\((.*)\\)\\s*(?:throws\\s+.+)?$");

    private JavaOutlineParser() {
    }

    public static List<Symbol> parse(String source) {
        if (source == null || source.isBlank()) {
            return List.of();
        }
        Scanner scanner = new Scanner(source);
        scanner.scan();
        return scanner.roots;
    }

    /**
     * Maps source lines to the enclosing method / constructor label (e.g. {@code search()}).
     * Built from {@link #parse(String)}; approximate ranges end at the next member.
     */
    public static MethodIndex methodIndex(String source) {
        if (source == null || source.isBlank()) {
            return MethodIndex.EMPTY;
        }
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        int lineCount = 1;
        for (int i = 0; i < normalized.length(); i++) {
            if (normalized.charAt(i) == '\n') {
                lineCount++;
            }
        }
        List<MethodRange> ranges = new ArrayList<>();
        collectMethodRanges(parse(source), lineCount + 1, ranges);
        return new MethodIndex(ranges);
    }

    public static final class MethodIndex {
        static final MethodIndex EMPTY = new MethodIndex(List.of());
        private final List<MethodRange> ranges;

        MethodIndex(List<MethodRange> ranges) {
            this.ranges = ranges == null ? List.of() : List.copyOf(ranges);
        }

        /** @return method label for {@code line} (1-based), or {@code ""} */
        public String at(int line) {
            if (line < 1 || ranges.isEmpty()) {
                return "";
            }
            String best = "";
            int bestStart = -1;
            for (MethodRange range : ranges) {
                if (range.start <= line && line <= range.end && range.start >= bestStart) {
                    best = range.label;
                    bestStart = range.start;
                }
            }
            return best;
        }
    }

    private record MethodRange(int start, int end, String label) {
    }

    private static void collectMethodRanges(List<Symbol> symbols, int endExclusive, List<MethodRange> out) {
        if (symbols == null || symbols.isEmpty()) {
            return;
        }
        for (int i = 0; i < symbols.size(); i++) {
            Symbol symbol = symbols.get(i);
            int nextStart = i + 1 < symbols.size() ? symbols.get(i + 1).line() : endExclusive;
            if (symbol.kind() == Kind.METHOD || symbol.kind() == Kind.CONSTRUCTOR) {
                int end = Math.max(symbol.line(), nextStart - 1);
                out.add(new MethodRange(symbol.line(), end, methodDisplayName(symbol.label())));
            } else if (symbol.kind() == Kind.TYPE) {
                collectMethodRanges(symbol.children(), nextStart, out);
            }
        }
    }

    /** {@code search(String) : void} → {@code search()}. */
    static String methodDisplayName(String label) {
        if (label == null || label.isBlank()) {
            return "";
        }
        int paren = label.indexOf('(');
        if (paren < 0) {
            return label.trim();
        }
        return label.substring(0, paren).trim() + "()";
    }

    private static final class TypeFrame {
        final String name;
        final String access;
        final String annotations;
        final boolean isEnum;
        final int bodyDepth;
        final List<Symbol> children = new ArrayList<>();
        final int line;
        TypeFrame parent;

        TypeFrame(String name, String access, String annotations, boolean isEnum, int bodyDepth, int line) {
            this.name = name;
            this.access = access == null ? "" : access;
            this.annotations = annotations == null ? "" : annotations;
            this.isEnum = isEnum;
            this.bodyDepth = bodyDepth;
            this.line = line;
        }

        Symbol toSymbol() {
            return new Symbol(Kind.TYPE, name, access, annotations, line, children);
        }
    }

    private static final class Scanner {
        private final String src;
        private final List<Symbol> roots = new ArrayList<>();
        private final List<TypeFrame> stack = new ArrayList<>();
        private int line = 1;
        private int depth;
        /** Brace depth inside a field initializer ({@code = { ... }} / anonymous class). */
        private int initDepth;
        private final StringBuilder buf = new StringBuilder();
        /** Source line of each character stored in {@link #buf}. */
        private final List<Integer> bufLines = new ArrayList<>();

        Scanner(String src) {
            this.src = src;
        }

        void scan() {
            boolean lineComment = false;
            boolean blockComment = false;
            boolean string = false;
            boolean textBlock = false;
            boolean chr = false;
            for (int i = 0; i < src.length(); i++) {
                char c = src.charAt(i);
                char n = i + 1 < src.length() ? src.charAt(i + 1) : 0;
                if (c == '\n') {
                    line++;
                    if (lineComment) {
                        lineComment = false;
                    }
                }
                if (lineComment) {
                    continue;
                }
                if (blockComment) {
                    if (c == '*' && n == '/') {
                        blockComment = false;
                        i++;
                    }
                    continue;
                }
                if (textBlock) {
                    // Keep text-block content in the declaration buffer (annotation args).
                    appendBuf(c);
                    if (c == '"' && n == '"' && i + 2 < src.length() && src.charAt(i + 2) == '"') {
                        appendBuf('"');
                        appendBuf('"');
                        textBlock = false;
                        i += 2;
                    }
                    continue;
                }
                if (string) {
                    if (c == '\\' && n != 0) {
                        appendBuf(c);
                        appendBuf(n);
                        i++;
                        continue;
                    }
                    appendBuf(c);
                    if (c == '"') {
                        string = false;
                    }
                    continue;
                }
                if (chr) {
                    if (c == '\\' && n != 0) {
                        appendBuf(c);
                        appendBuf(n);
                        i++;
                        continue;
                    }
                    appendBuf(c);
                    if (c == '\'') {
                        chr = false;
                    }
                    continue;
                }
                if (c == '/' && n == '/') {
                    lineComment = true;
                    i++;
                    continue;
                }
                if (c == '/' && n == '*') {
                    blockComment = true;
                    i++;
                    continue;
                }
                if (c == '"' && n == '"' && i + 2 < src.length() && src.charAt(i + 2) == '"') {
                    appendBuf('"');
                    appendBuf('"');
                    appendBuf('"');
                    textBlock = true;
                    i += 2;
                    continue;
                }
                if (c == '"') {
                    appendBuf('"');
                    string = true;
                    continue;
                }
                if (c == '\'') {
                    appendBuf('\'');
                    chr = true;
                    continue;
                }
                if (c == '{') {
                    // Array / block initializers and anonymous classes after '=' are not members.
                    if (initDepth > 0 || isFieldInitializerBrace()) {
                        initDepth++;
                        continue;
                    }
                    onOpenBrace();
                    depth++;
                    clearBuf();
                    continue;
                }
                if (c == '}') {
                    if (initDepth > 0) {
                        initDepth--;
                        continue;
                    }
                    depth = Math.max(0, depth - 1);
                    popTypesDeeperThan(depth);
                    clearBuf();
                    continue;
                }
                if (c == ';' && currentType() != null && currentType().bodyDepth == depth) {
                    // Interface / abstract methods end with ';' instead of '{'.
                    if (!addMethodDeclIfPresent()) {
                        addFieldLike(false);
                    }
                    clearBuf();
                    continue;
                }
                if (c == ',' && currentType() != null && currentType().isEnum && currentType().bodyDepth == depth
                        && buf.indexOf("(") < 0) {
                    addFieldLike(true);
                    clearBuf();
                    continue;
                }
                appendBuf(c);
            }
            popTypesDeeperThan(-1);
        }

        private void appendBuf(char c) {
            if (depth <= typeBodyDepth()) {
                buf.append(c);
                bufLines.add(line);
            }
        }

        private int typeBodyDepth() {
            TypeFrame type = currentType();
            return type == null ? 0 : type.bodyDepth;
        }

        private void onOpenBrace() {
            String header = normalize(buf.toString());
            if (header.isEmpty()) {
                return;
            }
            Matcher type = TYPE_DECL.matcher(buf);
            if (type.find()) {
                String name = type.group(1);
                boolean isEnum = header.matches("(?s).*\\benum\\s+" + Pattern.quote(name) + "\\b.*");
                AnnotationParts parts = splitAnnotations(header);
                TypeFrame frame = new TypeFrame(
                        name,
                        accessModifierForType(header),
                        parts.display(),
                        isEnum,
                        depth + 1,
                        lineAt(type.start(1)));
                frame.parent = currentType();
                stack.add(frame);
                return;
            }
            TypeFrame owner = currentType();
            if (owner != null && owner.bodyDepth == depth) {
                addMethodLike(header, lineOfMethodName(), owner);
            }
        }

        /**
         * {@code Type name = { ... }} / {@code = new X() { ... }} — keep the field header
         * until {@code ;} instead of treating {@code {} as a member body.
         */
        private boolean isFieldInitializerBrace() {
            TypeFrame owner = currentType();
            if (owner == null || owner.bodyDepth != depth) {
                return false;
            }
            String header = normalize(buf.toString());
            if (header.isEmpty() || TYPE_DECL.matcher(header).find()) {
                return false;
            }
            return header.indexOf('=') >= 0;
        }

        /** Line of the identifier immediately before the parameter list. */
        private int lineOfMethodName() {
            int paren = buf.lastIndexOf("(");
            if (paren < 0) {
                return lineAt(0);
            }
            int i = paren - 1;
            while (i >= 0 && Character.isWhitespace(buf.charAt(i))) {
                i--;
            }
            while (i >= 0 && Character.isJavaIdentifierPart(buf.charAt(i))) {
                i--;
            }
            return lineAt(i + 1);
        }

        /** Line of the last standalone occurrence of {@code name} in the current buffer. */
        private int lineOfToken(String name) {
            int from = 0;
            int found = -1;
            while (from < buf.length()) {
                int i = buf.indexOf(name, from);
                if (i < 0) {
                    break;
                }
                boolean leftOk = i == 0 || !Character.isJavaIdentifierPart(buf.charAt(i - 1));
                int after = i + name.length();
                boolean rightOk = after >= buf.length() || !Character.isJavaIdentifierPart(buf.charAt(after));
                if (leftOk && rightOk) {
                    found = i;
                }
                from = i + name.length();
            }
            return found < 0 ? lineAt(0) : lineAt(found);
        }

        private int lineAt(int index) {
            if (bufLines.isEmpty()) {
                return Math.max(1, line);
            }
            if (index < 0) {
                return bufLines.getFirst();
            }
            if (index >= bufLines.size()) {
                return bufLines.getLast();
            }
            return bufLines.get(index);
        }

        private void popTypesDeeperThan(int newDepth) {
            while (!stack.isEmpty() && stack.getLast().bodyDepth > newDepth) {
                TypeFrame frame = stack.removeLast();
                Symbol symbol = frame.toSymbol();
                if (frame.parent == null) {
                    roots.add(symbol);
                } else {
                    frame.parent.children.add(symbol);
                }
            }
        }

        /**
         * Detects a method / abstract method declaration ending at {@code ;}
         * (typical in interfaces and abstract classes).
         *
         * @return true if a method symbol was added
         */
        private boolean addMethodDeclIfPresent() {
            TypeFrame owner = currentType();
            if (owner == null) {
                return false;
            }
            String header = normalize(buf.toString());
            if (header.isEmpty() || !header.contains("(")) {
                return false;
            }
            // Field initializers may contain '(' (e.g. lambdas); those have '=' before '('.
            int eq = header.indexOf('=');
            int paren = header.indexOf('(');
            if (eq >= 0 && eq < paren) {
                return false;
            }
            int before = owner.children.size();
            addMethodLike(header, lineOfMethodName(), owner);
            return owner.children.size() > before;
        }

        private void addMethodLike(String header, int atLine, TypeFrame owner) {
            AnnotationParts ann = splitAnnotations(header);
            String cleaned = ann.rest();
            if (cleaned.startsWith("static") && !cleaned.contains("(")) {
                return;
            }
            int paren = cleaned.indexOf('(');
            if (paren < 0) {
                return;
            }
            String before = cleaned.substring(0, paren).trim();
            String params = cleaned.substring(paren + 1);
            int close = params.lastIndexOf(')');
            if (close >= 0) {
                params = params.substring(0, close);
            }
            String[] parts = splitName(before);
            if (parts == null) {
                return;
            }
            String name = parts[1];
            boolean ctor = name.equals(owner.name);
            String label = name + "(" + compactParams(params) + ")";
            if (!ctor && !parts[0].isBlank()) {
                label = label + " : " + shortType(parts[0]);
            }
            owner.children.add(new Symbol(
                    ctor ? Kind.CONSTRUCTOR : Kind.METHOD,
                    label,
                    accessModifier(cleaned),
                    ann.display(),
                    atLine,
                    List.of()));
        }

        private void addFieldLike(boolean enumConst) {
            TypeFrame owner = currentType();
            if (owner == null) {
                return;
            }
            AnnotationParts ann = splitAnnotations(normalize(buf.toString()));
            String cleaned = ann.rest();
            if (cleaned.isEmpty() || cleaned.startsWith("import ") || cleaned.startsWith("package ")) {
                return;
            }
            String access = accessModifier(cleaned);
            if (enumConst || (owner.isEnum && !cleaned.contains("(") && cleaned.matches("[A-Z_][A-Z0-9_]*"))) {
                owner.children.add(new Symbol(
                        Kind.FIELD,
                        cleaned + " : enum",
                        access,
                        ann.display(),
                        lineOfToken(cleaned),
                        List.of()));
                return;
            }
            String noInit = cleaned.split("=", 2)[0].trim();
            String[] parts = splitName(noInit);
            if (parts == null) {
                return;
            }
            String type = shortType(parts[0]);
            for (String name : parts[1].split(",")) {
                String trimmed = name.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                int bracket = trimmed.indexOf('[');
                String shown = bracket >= 0 ? trimmed.substring(0, bracket) : trimmed;
                owner.children.add(new Symbol(
                        Kind.FIELD,
                        shown + " : " + type,
                        access,
                        ann.display(),
                        lineOfToken(shown),
                        List.of()));
            }
        }

        private TypeFrame currentType() {
            return stack.isEmpty() ? null : stack.getLast();
        }

        private void clearBuf() {
            buf.setLength(0);
            bufLines.clear();
        }
    }

    private static String normalize(String text) {
        return text.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
    }

    record AnnotationParts(String display, String rest) {
    }

    /**
     * Pulls annotations out of a declaration header (before {@code (} / {@code =}).
     * Display keeps short names ({@code @Named("x")}).
     */
    static AnnotationParts splitAnnotations(String text) {
        if (text == null || text.isBlank()) {
            return new AnnotationParts("", "");
        }
        List<String> anns = new ArrayList<>();
        StringBuilder rest = new StringBuilder();
        String s = text.trim();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '@') {
                // `@interface` is a type keyword, not an annotation.
                if (s.regionMatches(true, i, "@interface", 0, 10)
                        && (i + 10 >= s.length() || !Character.isJavaIdentifierPart(s.charAt(i + 10)))) {
                    rest.append(s.substring(i));
                    break;
                }
                int start = i;
                i = skipAnnotation(s, i);
                anns.add(shortAnnotation(s.substring(start, i)));
                continue;
            }
            // Method / ctor parameter list or field initializer — stop collecting member annotations.
            if (c == '(' || c == '=') {
                rest.append(s.substring(i));
                break;
            }
            rest.append(c);
            i++;
        }
        return new AnnotationParts(String.join(", ", anns), normalize(rest.toString()));
    }

    /** @return index just past the annotation that starts at {@code at} */
    private static int skipAnnotation(String s, int at) {
        int i = at + 1;
        while (i < s.length() && (Character.isJavaIdentifierPart(s.charAt(i)) || s.charAt(i) == '.')) {
            i++;
        }
        if (i >= s.length() || s.charAt(i) != '(') {
            return i;
        }
        int depth = 0;
        boolean inString = false;
        boolean inChar = false;
        for (; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (c == '\\' && i + 1 < s.length()) {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inChar) {
                if (c == '\\' && i + 1 < s.length()) {
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '\'') {
                inChar = true;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i + 1;
                }
            }
        }
        return i;
    }

    /** {@code @jakarta.inject.Named("x")} → {@code @Named("x")}. */
    private static String shortAnnotation(String ann) {
        String a = ann.trim();
        if (!a.startsWith("@")) {
            return a;
        }
        int paren = a.indexOf('(');
        String namePart = paren < 0 ? a.substring(1) : a.substring(1, paren);
        int dot = namePart.lastIndexOf('.');
        String simple = dot < 0 ? namePart : namePart.substring(dot + 1);
        return paren < 0 ? "@" + simple : "@" + simple + a.substring(paren);
    }

    /**
     * Leading {@code public} / {@code protected} / {@code private}, or empty for package-private.
     */
    static String accessModifier(String declaration) {
        if (declaration == null || declaration.isBlank()) {
            return "";
        }
        for (String token : declaration.trim().split("\\s+")) {
            if (token.equals("public") || token.equals("protected") || token.equals("private")) {
                return token;
            }
            if (!isModifierKeyword(token)) {
                break;
            }
        }
        return "";
    }

    /**
     * Access modifier immediately before {@code class}/{@code interface}/{@code enum}/{@code record}.
     * Type headers may still contain {@code package}/{@code import} text in the scan buffer.
     */
    static String accessModifierForType(String declaration) {
        if (declaration == null || declaration.isBlank()) {
            return "";
        }
        Matcher m = Pattern.compile(
                "\\b(public|protected|private)(?:\\s+(?:static|final|abstract|sealed|non-sealed))*\\s+"
                        + "(?:class|interface|enum|record)\\b").matcher(declaration);
        return m.find() ? m.group(1) : "";
    }

    private static boolean isModifierKeyword(String token) {
        return switch (token) {
            case "public", "protected", "private", "static", "final", "abstract",
                 "synchronized", "native", "default", "strictfp", "transient", "volatile",
                 "sealed", "non-sealed" -> true;
            default -> false;
        };
    }

    /** @return [type, name] or null */
    private static String[] splitName(String beforeParen) {
        String s = beforeParen.trim();
        if (s.isEmpty()) {
            return null;
        }
        int nameStart = s.length();
        for (int i = s.length() - 1; i >= 0; i--) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                nameStart = i + 1;
                break;
            }
            if (i == 0) {
                nameStart = 0;
            }
        }
        String name = s.substring(nameStart).trim();
        String type = nameStart == 0 ? "" : s.substring(0, nameStart).trim();
        type = type.replaceAll(
                "^(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp|transient|volatile)\\s+)+",
                "");
        if (!name.matches("[A-Za-z_][\\w]*(\\[\\])*")) {
            return null;
        }
        return new String[]{type, name.replace("[]", "")};
    }

    /**
     * Outline-style method display: {@code name(Type, Type) : Return}.
     * Constructors omit the return type suffix.
     */
    public static String formatMethodLabel(String name, String params, String returnType, boolean constructor) {
        String label = name + "(" + compactParams(params == null ? "" : params) + ")";
        if (!constructor && returnType != null && !returnType.isBlank()) {
            label = label + " : " + shortType(returnType);
        }
        return label;
    }

    static String shortType(String type) {
        String t = type.trim();
        if (t.isEmpty()) {
            return "";
        }
        int space = t.lastIndexOf(' ');
        return space >= 0 ? t.substring(space + 1) : t;
    }

    static String compactParams(String params) {
        String p = params.trim();
        if (p.isEmpty()) {
            return "";
        }
        String[] bits = p.split(",");
        StringBuilder sb = new StringBuilder();
        for (String bit : bits) {
            String part = bit.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            String[] name = splitName(part.replace("...", "[]"));
            sb.append(name == null ? part : shortType(name[0]));
        }
        return sb.toString();
    }
}
