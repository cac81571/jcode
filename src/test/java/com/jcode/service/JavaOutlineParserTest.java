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
        assertEquals("@Named(\"orderBean\")", type.annotations());

        Symbol field = type.children().stream()
                .filter(s -> s.kind() == Kind.FIELD)
                .findFirst()
                .orElseThrow();
        assertTrue(field.label().startsWith("orderService"), field.label());
        assertEquals("@Inject", field.annotations());

        Symbol method = type.children().stream()
                .filter(s -> s.kind() == Kind.METHOD)
                .findFirst()
                .orElseThrow();
        assertEquals("search() : String", method.label());
        assertEquals("@Override", method.annotations());
    }

    @Test
    void annotationWithArgumentsAndFqcnIsShortened() {
        var parts = JavaOutlineParser.splitAnnotations(
                "@jakarta.inject.Named(\"orderBean\") public class OrderBean");
        assertEquals("@Named(\"orderBean\")", parts.display());
        assertTrue(parts.rest().contains("class OrderBean"), parts.rest());
    }
}
