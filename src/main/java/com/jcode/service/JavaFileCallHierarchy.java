package com.jcode.service;

import com.jcode.service.JavaOutlineParser.Kind;
import com.jcode.service.JavaOutlineParser.Symbol;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Same-file method call hierarchy (callees only).
 * Lightweight: {@code foo(} / {@code this.foo(} to methods declared in the file.
 */
public final class JavaFileCallHierarchy {

    private static final Pattern THIS_CALL = Pattern.compile(
            "\\bthis\\.([a-zA-Z_][\\w$]*)\\s*\\(");
    private static final Pattern LOCAL_CALL = Pattern.compile(
            "(?<![.\\w$])([a-zA-Z_][\\w$]*)\\s*\\(");
    private static final Set<String> NON_CALL_NAMES = Set.of(
            "if", "for", "while", "switch", "catch", "return", "synchronized", "assert",
            "try", "else", "do", "new", "throw", "instanceof", "super", "this",
            "class", "record", "yield", "when");

    public record Method(String name, String label, String access, int line) {
        public Method {
            name = name == null ? "" : name;
            label = label == null || label.isBlank() ? name + "()" : label;
            access = access == null ? "" : access;
        }
    }

    /** One row in a flattened callee tree. {@code line} is the callee declaration line. */
    public record CallNode(int depth, String name, String label, int line, int callLine) {
        public CallNode {
            name = name == null ? "" : name;
            label = label == null || label.isBlank() ? name + "()" : label;
        }
    }

    public static final class Index {
        private final List<Method> methods;
        private final Map<String, Method> byName;
        private final Map<String, List<DirectCall>> direct;

        Index(List<Method> methods, Map<String, List<DirectCall>> direct) {
            this.methods = List.copyOf(methods);
            this.byName = new LinkedHashMap<>();
            for (Method method : this.methods) {
                this.byName.putIfAbsent(method.name(), method);
            }
            this.direct = Map.copyOf(direct);
        }

        public static final Index EMPTY = new Index(List.of(), Map.of());

        public List<Method> methods() {
            return methods;
        }

        /** Depth-first callee hierarchy from {@code methodName}; cycles are cut. */
        public List<CallNode> calleeHierarchy(String methodName) {
            if (methodName == null || methodName.isBlank() || !byName.containsKey(methodName)) {
                return List.of();
            }
            List<CallNode> out = new ArrayList<>();
            Set<String> path = new LinkedHashSet<>();
            path.add(methodName);
            walk(methodName, 1, path, out);
            return List.copyOf(out);
        }

        private void walk(String from, int depth, Set<String> path, List<CallNode> out) {
            List<DirectCall> calls = direct.getOrDefault(from, List.of());
            for (DirectCall call : calls) {
                Method target = byName.get(call.callee());
                if (target == null) {
                    continue;
                }
                out.add(new CallNode(depth, target.name(), target.label(), target.line(), call.callLine()));
                if (path.contains(call.callee())) {
                    continue;
                }
                path.add(call.callee());
                walk(call.callee(), depth + 1, path, out);
                path.remove(call.callee());
            }
        }
    }

    private record DirectCall(String callee, int callLine) {
    }

    private JavaFileCallHierarchy() {
    }

    public static Index parse(String source) {
        if (source == null || source.isBlank()) {
            return Index.EMPTY;
        }
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        List<Symbol> roots = JavaOutlineParser.parse(normalized);
        List<Method> methods = new ArrayList<>();
        collectMethods(roots, methods);
        if (methods.isEmpty()) {
            return Index.EMPTY;
        }

        Set<String> names = new HashSet<>();
        for (Method method : methods) {
            names.add(method.name());
        }

        Map<String, List<DirectCall>> direct = new LinkedHashMap<>();
        for (Method method : methods) {
            direct.putIfAbsent(method.name(), new ArrayList<>());
        }
        for (Method method : methods) {
            String body = methodBody(normalized, method);
            if (body.isEmpty()) {
                continue;
            }
            List<DirectCall> calls = collectCalls(normalized, body, methodBodyStart(normalized, method),
                    method.name(), names);
            List<DirectCall> bucket = direct.get(method.name());
            for (DirectCall call : calls) {
                if (!containsCall(bucket, call)) {
                    bucket.add(call);
                }
            }
        }
        return new Index(methods, direct);
    }

    private static boolean containsCall(List<DirectCall> calls, DirectCall call) {
        for (DirectCall existing : calls) {
            if (existing.callee().equals(call.callee()) && existing.callLine() == call.callLine()) {
                return true;
            }
        }
        return false;
    }

    private static void collectMethods(List<Symbol> symbols, List<Method> out) {
        if (symbols == null) {
            return;
        }
        for (Symbol symbol : symbols) {
            if (symbol.kind() == Kind.METHOD || symbol.kind() == Kind.CONSTRUCTOR) {
                out.add(new Method(methodName(symbol.label()), symbol.label(), symbol.access(), symbol.line()));
            } else if (symbol.kind() == Kind.TYPE) {
                collectMethods(symbol.children(), out);
            }
        }
    }

    static String methodName(String label) {
        if (label == null || label.isBlank()) {
            return "";
        }
        int paren = label.indexOf('(');
        String head = paren < 0 ? label.trim() : label.substring(0, paren).trim();
        return head;
    }

    private static List<DirectCall> collectCalls(
            String source, String body, int bodyStartInSource, String selfName, Set<String> localNames) {
        String stripped = stripCommentsAndStrings(body);
        List<DirectCall> calls = new ArrayList<>();
        Matcher thisCall = THIS_CALL.matcher(stripped);
        while (thisCall.find()) {
            addCall(calls, thisCall.group(1), selfName, localNames,
                    callLine(source, bodyStartInSource, body, stripped, thisCall.start()));
        }
        Matcher local = LOCAL_CALL.matcher(stripped);
        while (local.find()) {
            addCall(calls, local.group(1), selfName, localNames,
                    callLine(source, bodyStartInSource, body, stripped, local.start()));
        }
        return calls;
    }

    private static void addCall(
            List<DirectCall> calls, String callee, String selfName, Set<String> localNames, int callLine) {
        if (callee == null
                || NON_CALL_NAMES.contains(callee)
                || !localNames.contains(callee)
                || callee.equals(selfName)) {
            return;
        }
        calls.add(new DirectCall(callee, callLine));
    }

    /**
     * Approximate line of a match in the stripped body by counting newlines in the
     * original body up to a comparable offset (best-effort after stripping).
     */
    private static int callLine(String source, int bodyStart, String body, String stripped, int strippedOffset) {
        int approx = Math.min(strippedOffset, body.length());
        int line = lineAt(source, bodyStart);
        for (int i = 0; i < approx && i < body.length(); i++) {
            if (body.charAt(i) == '\n') {
                line++;
            }
        }
        return Math.max(1, line);
    }

    private static int methodBodyStart(String source, Method method) {
        int decl = offsetOfLine(source, method.line());
        int brace = indexOfMethodBodyBrace(source, decl, method.name());
        return brace < 0 ? decl : brace + 1;
    }

    private static String methodBody(String source, Method method) {
        int decl = offsetOfLine(source, method.line());
        int brace = indexOfMethodBodyBrace(source, decl, method.name());
        if (brace < 0) {
            return "";
        }
        int end = matchingCloseBrace(source, brace);
        if (end < 0 || end <= brace + 1) {
            return "";
        }
        return source.substring(brace + 1, end);
    }

    /** Finds the '{' that opens the method body after {@code name(}. */
    private static int indexOfMethodBodyBrace(String source, int from, String name) {
        int nameAt = indexOfIdentifier(source, from, name);
        if (nameAt < 0) {
            nameAt = from;
        }
        int paren = source.indexOf('(', nameAt);
        if (paren < 0) {
            return -1;
        }
        int depth = 0;
        boolean string = false;
        boolean chr = false;
        boolean lineComment = false;
        boolean blockComment = false;
        boolean textBlock = false;
        for (int i = paren; i < source.length(); i++) {
            char c = source.charAt(i);
            char n = i + 1 < source.length() ? source.charAt(i + 1) : 0;
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                }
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
                if (c == '"' && n == '"' && i + 2 < source.length() && source.charAt(i + 2) == '"') {
                    i += 2;
                    textBlock = false;
                }
                continue;
            }
            if (string) {
                if (c == '\\' && n != 0) {
                    i++;
                } else if (c == '"') {
                    string = false;
                }
                continue;
            }
            if (chr) {
                if (c == '\\' && n != 0) {
                    i++;
                } else if (c == '\'') {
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
            if (c == '"' && n == '"' && i + 2 < source.length() && source.charAt(i + 2) == '"') {
                textBlock = true;
                i += 2;
                continue;
            }
            if (c == '"') {
                string = true;
                continue;
            }
            if (c == '\'') {
                chr = true;
                continue;
            }
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth = Math.max(0, depth - 1);
            } else if (c == '{' && depth == 0) {
                return i;
            } else if (c == ';' && depth == 0) {
                return -1; // abstract / interface method
            }
        }
        return -1;
    }

    private static int matchingCloseBrace(String source, int openBrace) {
        int depth = 0;
        boolean string = false;
        boolean chr = false;
        boolean lineComment = false;
        boolean blockComment = false;
        boolean textBlock = false;
        for (int i = openBrace; i < source.length(); i++) {
            char c = source.charAt(i);
            char n = i + 1 < source.length() ? source.charAt(i + 1) : 0;
            if (lineComment) {
                if (c == '\n') {
                    lineComment = false;
                }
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
                if (c == '"' && n == '"' && i + 2 < source.length() && source.charAt(i + 2) == '"') {
                    i += 2;
                    textBlock = false;
                }
                continue;
            }
            if (string) {
                if (c == '\\' && n != 0) {
                    i++;
                } else if (c == '"') {
                    string = false;
                }
                continue;
            }
            if (chr) {
                if (c == '\\' && n != 0) {
                    i++;
                } else if (c == '\'') {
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
            if (c == '"' && n == '"' && i + 2 < source.length() && source.charAt(i + 2) == '"') {
                textBlock = true;
                i += 2;
                continue;
            }
            if (c == '"') {
                string = true;
                continue;
            }
            if (c == '\'') {
                chr = true;
                continue;
            }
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

    private static int indexOfIdentifier(String source, int from, String name) {
        if (name == null || name.isEmpty()) {
            return -1;
        }
        int i = from;
        while (i < source.length()) {
            int at = source.indexOf(name, i);
            if (at < 0) {
                return -1;
            }
            boolean leftOk = at == 0 || !Character.isJavaIdentifierPart(source.charAt(at - 1));
            int after = at + name.length();
            boolean rightOk = after >= source.length() || !Character.isJavaIdentifierPart(source.charAt(after));
            if (leftOk && rightOk) {
                return at;
            }
            i = at + name.length();
        }
        return -1;
    }

    private static int offsetOfLine(String source, int line) {
        if (line <= 1) {
            return 0;
        }
        int current = 1;
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == '\n') {
                current++;
                if (current == line) {
                    return i + 1;
                }
            }
        }
        return source.length();
    }

    private static int lineAt(String source, int offset) {
        int line = 1;
        int lim = Math.min(Math.max(0, offset), source.length());
        for (int i = 0; i < lim; i++) {
            if (source.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /** Replaces comments and string literals with spaces (preserves length / newlines). */
    static String stripCommentsAndStrings(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean string = false;
        boolean chr = false;
        boolean lineComment = false;
        boolean blockComment = false;
        boolean textBlock = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char n = i + 1 < text.length() ? text.charAt(i + 1) : 0;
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
                    blockComment = false;
                    i++;
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
                continue;
            }
            if (textBlock) {
                if (c == '"' && n == '"' && i + 2 < text.length() && text.charAt(i + 2) == '"') {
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
                    out.append(' ');
                    out.append(' ');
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
                    out.append(' ');
                    out.append(' ');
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
                out.append(' ');
                out.append(' ');
                lineComment = true;
                i++;
                continue;
            }
            if (c == '/' && n == '*') {
                out.append(' ');
                out.append(' ');
                blockComment = true;
                i++;
                continue;
            }
            if (c == '"' && n == '"' && i + 2 < text.length() && text.charAt(i + 2) == '"') {
                out.append("   ");
                textBlock = true;
                i += 2;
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
