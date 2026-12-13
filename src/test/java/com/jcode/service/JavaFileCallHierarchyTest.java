package com.jcode.service;

import com.jcode.service.JavaFileCallHierarchy.CallNode;
import com.jcode.service.JavaFileCallHierarchy.Index;
import com.jcode.service.JavaFileCallHierarchy.Method;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaFileCallHierarchyTest {

    @Test
    void calleeHierarchyIsDepthFirst() {
        String source = """
                public class Demo {
                    public void a() {
                        b();
                    }
                    void b() {
                        this.c();
                    }
                    private void c() {
                    }
                }
                """;
        Index index = JavaFileCallHierarchy.parse(source);
        List<String> names = index.methods().stream().map(Method::name).toList();
        assertTrue(names.containsAll(List.of("a", "b", "c")), names.toString());

        List<CallNode> fromA = index.calleeHierarchy("a");
        assertEquals(List.of("b", "c"), fromA.stream().map(CallNode::name).toList(), fromA.toString());
        assertEquals(List.of(1, 2), fromA.stream().map(CallNode::depth).toList());

        List<CallNode> fromB = index.calleeHierarchy("b");
        assertEquals(List.of("c"), fromB.stream().map(CallNode::name).toList());
        assertEquals(1, fromB.getFirst().depth());

        assertTrue(index.calleeHierarchy("c").isEmpty());
    }

    @Test
    void cyclicCallsDoNotLoopForever() {
        String source = """
                class Cycle {
                    void a() { b(); }
                    void b() { a(); }
                }
                """;
        Index index = JavaFileCallHierarchy.parse(source);
        List<CallNode> fromA = index.calleeHierarchy("a");
        assertEquals(List.of("b", "a"), fromA.stream().map(CallNode::name).toList(), fromA.toString());
        assertEquals(2, fromA.size());
        assertFalse(fromA.stream().anyMatch(n -> n.depth() > 2));
    }

    @Test
    void ignoresKeywordsAndForeignCalls() {
        String source = """
                class X {
                    Helper helper;
                    void run() {
                        if (true) {
                            helper.work();
                            help();
                        }
                    }
                    void help() {}
                }
                """;
        Index index = JavaFileCallHierarchy.parse(source);
        List<CallNode> fromRun = index.calleeHierarchy("run");
        assertEquals(List.of("help"), fromRun.stream().map(CallNode::name).toList(), fromRun.toString());
    }

    @Test
    void arrayInitializerFieldsDoNotHideMethods() {
        String source = """
                public class Headers {
                    private static final String[] CACHE_HEADER = {"SHA1", "GAV", "JARファイル名"};
                    private static final String[] TSV_HEADER = {"JARファイル名", "配置フォルダ", "SHA-1", "GAV"};

                    public void start() {
                        finish();
                    }
                    private void finish() {}
                }
                """;
        Index index = JavaFileCallHierarchy.parse(source);
        assertTrue(index.methods().stream().anyMatch(m -> m.name().equals("start")));
        assertTrue(index.methods().stream().anyMatch(m -> m.name().equals("finish")));
        assertEquals(List.of("finish"), index.calleeHierarchy("start").stream().map(CallNode::name).toList());
    }
}
