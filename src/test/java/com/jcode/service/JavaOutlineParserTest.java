package com.jcode.service;

import com.jcode.service.JavaOutlineParser.Kind;
import com.jcode.service.JavaOutlineParser.Symbol;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaOutlineParserTest {

    @Test
    void interfaceMethodsAppearInOutline() {
        String source = """
                package demo;

                public interface OrderMapper {
                    int CONSTANT = 1;

                    Order findById(long id);

                    void delete(long id) throws Exception;

                    default String label() {
                        return "x";
                    }
                }
                """;
        List<Symbol> roots = JavaOutlineParser.parse(source);
        assertEquals(1, roots.size());
        Symbol type = roots.getFirst();
        assertEquals("OrderMapper", type.label());
        assertEquals("public", type.access());

        List<String> methods = type.children().stream()
                .filter(s -> s.kind() == Kind.METHOD)
                .map(Symbol::label)
                .toList();
        assertTrue(methods.contains("findById(long) : Order"), methods.toString());
        assertTrue(methods.contains("delete(long) : void"), methods.toString());
        assertTrue(methods.contains("label() : String"), methods.toString());

        assertEquals(
                "findById(long) : Order",
                JavaOutlineParser.formatMethodLabel("findById", "long id", "Order", false));

        List<String> fields = type.children().stream()
                .filter(s -> s.kind() == Kind.FIELD)
                .map(Symbol::label)
                .toList();
        assertTrue(fields.stream().anyMatch(f -> f.startsWith("CONSTANT")), fields.toString());
    }

    @Test
    void abstractClassMethodsWithoutBodyAppear() {
        String source = """
                public abstract class Base {
                    abstract void run(String name);
                    public void ok() {}
                }
                """;
        Symbol type = JavaOutlineParser.parse(source).getFirst();
        List<String> methods = type.children().stream()
                .filter(s -> s.kind() == Kind.METHOD)
                .map(Symbol::label)
                .toList();
        assertTrue(methods.stream().anyMatch(m -> m.startsWith("run(")), methods.toString());
        assertTrue(methods.stream().anyMatch(m -> m.startsWith("ok(")), methods.toString());
    }

    @Test
    void annotationsAppearOnTypeFieldAndMethod() {
        String source = """
                package demo;
                import jakarta.inject.Inject;
                import jakarta.inject.Named;
                @Named("orderBean")
                public class OrderBean {
                    @Inject
                    private OrderService orderService;

                    @Override
                    public String search() {
                        return null;
                    }
                }
                """;
        Symbol type = JavaOutlineParser.parse(source).getFirst();
        assertEquals("OrderBean", type.label());
        assertEquals("public", type.access());
        assertEquals("@Named(\"orderBean\")", type.annotations());

        Symbol field = type.children().stream()
                .filter(s -> s.kind() == Kind.FIELD)
                .findFirst()
                .orElseThrow();
        assertTrue(field.label().startsWith("orderService"), field.label());
        assertEquals("private", field.access());
        assertEquals("@Inject", field.annotations());

        Symbol method = type.children().stream()
                .filter(s -> s.kind() == Kind.METHOD)
                .findFirst()
                .orElseThrow();
        assertEquals("search() : String", method.label());
        assertEquals("public", method.access());
        assertEquals("@Override", method.annotations());
    }

    @Test
    void accessModifiersCoverPublicProtectedPrivateAndPackage() {
        String source = """
                class Pack {
                    public int a;
                    protected int b;
                    private int c;
                    int d;

                    public void pub() {}
                    protected void prot() {}
                    private void priv() {}
                    void pack() {}
                }
                """;
        Symbol type = JavaOutlineParser.parse(source).getFirst();
        assertEquals("", type.access());

        assertEquals("public", accessOf(type, Kind.FIELD, "a"));
        assertEquals("protected", accessOf(type, Kind.FIELD, "b"));
        assertEquals("private", accessOf(type, Kind.FIELD, "c"));
        assertEquals("", accessOf(type, Kind.FIELD, "d"));

        assertEquals("public", accessOf(type, Kind.METHOD, "pub"));
        assertEquals("protected", accessOf(type, Kind.METHOD, "prot"));
        assertEquals("private", accessOf(type, Kind.METHOD, "priv"));
        assertEquals("", accessOf(type, Kind.METHOD, "pack"));
    }

    private static String accessOf(Symbol type, Kind kind, String namePrefix) {
        return type.children().stream()
                .filter(s -> s.kind() == kind && s.label().startsWith(namePrefix))
                .map(Symbol::access)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void annotationWithArgumentsAndFqcnIsShortened() {
        var parts = JavaOutlineParser.splitAnnotations(
                "@jakarta.inject.Named(\"orderBean\") public class OrderBean");
        assertEquals("@Named(\"orderBean\")", parts.display());
        assertTrue(parts.rest().contains("class OrderBean"), parts.rest());
    }

    @Test
    void arrayInitializerFieldsAppearInOutline() {
        String source = """
                public class Headers {
                    private static final String[] CACHE_HEADER = {"SHA1", "GAV", "JARファイル名"};
                    private static final String[] TSV_HEADER = {"JARファイル名", "配置フォルダ", "SHA-1", "GAV"};

                    private int[][] matrix = {{1, 2}, {3, 4}};

                    public void ok() {}
                }
                """;
        Symbol type = JavaOutlineParser.parse(source).getFirst();
        List<String> fields = type.children().stream()
                .filter(s -> s.kind() == Kind.FIELD)
                .map(Symbol::label)
                .toList();
        assertTrue(fields.stream().anyMatch(f -> f.startsWith("CACHE_HEADER")), fields.toString());
        assertTrue(fields.stream().anyMatch(f -> f.startsWith("TSV_HEADER")), fields.toString());
        assertTrue(fields.stream().anyMatch(f -> f.startsWith("matrix")), fields.toString());
        assertEquals("private", accessOf(type, Kind.FIELD, "CACHE_HEADER"));
        assertEquals("private", accessOf(type, Kind.FIELD, "TSV_HEADER"));

        List<String> methods = type.children().stream()
                .filter(s -> s.kind() == Kind.METHOD)
                .map(Symbol::label)
                .toList();
        assertTrue(methods.stream().anyMatch(m -> m.startsWith("ok(")), methods.toString());
    }
}
