package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Layer;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaTrace.View;
import org.junit.jupiter.api.Test;

import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JakartaTraceTest {

    @Test
    void serviceMethodFilterKeepsRelatedChain() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path serviceFile = root.resolve("src/main/java/com/example/service/OrderService.java");
        View base = JakartaTrace.forFile(model, serviceFile);
        assertFalse(base.scope().isEmpty(), "expected symbols for OrderService");

        assertEquals(Layer.SERVICE, base.anchorLayer());
        Node findOrders = model.get(JakartaModel.serviceId("OrderService", "findOrders"));
        assertNotNull(findOrders, "OrderService.findOrders");
        View filtered = JakartaTrace.filterWithin(model, base, findOrders);

        // Anchor layer itself stays; both directions filter.
        assertEquals(labels(base, Layer.SERVICE), labels(filtered, Layer.SERVICE));
        assertTrue(labels(filtered, Layer.BEAN).size() <= labels(base, Layer.BEAN).size());
        assertTrue(labels(filtered, Layer.XHTML).size() <= labels(base, Layer.XHTML).size());
        assertTrue(labels(filtered, Layer.BEAN).stream().anyMatch(s -> s.contains("search") || s.contains("init")),
                labels(filtered, Layer.BEAN).toString());

        Set<String> daos = labels(filtered, Layer.DAO);
        Set<String> tables = labels(filtered, Layer.TABLE);
        assertTrue(daos.stream().anyMatch(s -> s.contains("select")), daos.toString());
        assertTrue(daos.stream().noneMatch(s -> s.contains("insert")), daos.toString());
        assertTrue(tables.stream().anyMatch(s -> s.contains("orders") || s.contains("customers")), tables.toString());
    }

    @Test
    void beanSelectionAboveAnchorFiltersXhtmlOnly() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path serviceFile = root.resolve("src/main/java/com/example/service/OrderService.java");
        View base = JakartaTrace.forFile(model, serviceFile);
        Node bean = model.get(JakartaModel.beanId("OrderBean", "search"));
        if (bean == null) {
            bean = model.get(JakartaModel.beanId("orderBean", "search"));
        }
        assertNotNull(bean);
        View filtered = JakartaTrace.filterWithin(model, base, bean);

        assertEquals(labels(base, Layer.SERVICE), labels(filtered, Layer.SERVICE));
        assertEquals(labels(base, Layer.DAO), labels(filtered, Layer.DAO));
        assertEquals(labels(base, Layer.BEAN), labels(filtered, Layer.BEAN));
        assertTrue(labels(filtered, Layer.XHTML).size() < labels(base, Layer.XHTML).size()
                || labels(filtered, Layer.XHTML).stream().allMatch(s -> s.contains("search")),
                labels(filtered, Layer.XHTML).toString());
    }

    @Test
    void daoSelectionAfterServiceKeepsServiceFilter() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path file = root.resolve("src/main/java/com/example/service/impl/OrderServiceImpl.java");
        View base = JakartaTrace.forFile(model, file);
        Node delete = model.get(JakartaModel.serviceId("OrderService", "delete"));
        assertNotNull(delete);
        View afterService = JakartaTrace.filterWithin(model, base, base, delete);
        int daoAfterService = afterService.layers().getOrDefault(Layer.DAO, List.of()).size();
        assertTrue(daoAfterService > 0);
        assertTrue(daoAfterService < base.layers().getOrDefault(Layer.DAO, List.of()).size());

        Node deleteOrder = model.get(JakartaModel.daoId("OrderMapper", "deleteOrder"));
        assertNotNull(deleteOrder);
        View afterDao = JakartaTrace.filterWithin(model, base, afterService, deleteOrder);
        assertEquals(daoAfterService, afterDao.layers().getOrDefault(Layer.DAO, List.of()).size());
        assertEquals(labels(afterService, Layer.SERVICE), labels(afterDao, Layer.SERVICE));
        assertFalse(afterDao.layers().getOrDefault(Layer.TABLE, List.of()).isEmpty());
    }

    @Test
    void repeatedBeanSelectionStillShowsXhtml() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path file = root.resolve("src/main/java/com/example/service/OrderService.java");
        View base = JakartaTrace.forFile(model, file);
        Node search = model.get(JakartaModel.beanId("OrderBean", "search"));
        Node register = model.get(JakartaModel.beanId("OrderBean", "register"));
        if (search == null) {
            search = model.get(JakartaModel.beanId("orderBean", "search"));
        }
        if (register == null) {
            register = model.get(JakartaModel.beanId("orderBean", "register"));
        }
        assertNotNull(search);
        assertNotNull(register);

        View first = JakartaTrace.filterWithin(model, base, base, search);
        assertFalse(first.layers().getOrDefault(Layer.XHTML, List.of()).isEmpty(), labels(first, Layer.XHTML).toString());

        View second = JakartaTrace.filterWithin(model, base, first, register);
        assertFalse(second.layers().getOrDefault(Layer.XHTML, List.of()).isEmpty(), labels(second, Layer.XHTML).toString());

        View third = JakartaTrace.filterWithin(model, base, second, search);
        assertFalse(third.layers().getOrDefault(Layer.XHTML, List.of()).isEmpty(), labels(third, Layer.XHTML).toString());
        assertEquals(labels(base, Layer.DAO), labels(third, Layer.DAO));
    }

    @Test
    void repeatedDaoSelectionStillShowsTables() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path file = root.resolve("src/main/java/com/example/service/impl/OrderServiceImpl.java");
        View base = JakartaTrace.forFile(model, file);
        Node deleteOrder = model.get(JakartaModel.daoId("OrderMapper", "deleteOrder"));
        Node deleteDetails = model.get(JakartaModel.daoId("OrderMapper", "deleteDetails"));
        assertNotNull(deleteOrder);
        assertNotNull(deleteDetails);

        View first = JakartaTrace.filterWithin(model, base, base, deleteOrder);
        assertFalse(first.layers().getOrDefault(Layer.TABLE, List.of()).isEmpty(), labels(first, Layer.TABLE).toString());

        View second = JakartaTrace.filterWithin(model, base, first, deleteDetails);
        assertFalse(second.layers().getOrDefault(Layer.TABLE, List.of()).isEmpty(), labels(second, Layer.TABLE).toString());

        View third = JakartaTrace.filterWithin(model, base, second, deleteOrder);
        assertFalse(third.layers().getOrDefault(Layer.TABLE, List.of()).isEmpty(), labels(third, Layer.TABLE).toString());
    }

    @Test
    void daoSelectionFiltersOnlyTables() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path serviceFile = root.resolve("src/main/java/com/example/service/OrderService.java");
        View base = JakartaTrace.forFile(model, serviceFile);
        Node dao = model.get(JakartaModel.daoId("OrderMapper", "selectByCustomer"));
        assertNotNull(dao);
        View filtered = JakartaTrace.filterWithin(model, base, dao);

        assertEquals(labels(base, Layer.DAO), labels(filtered, Layer.DAO));
        assertEquals(labels(base, Layer.SERVICE), labels(filtered, Layer.SERVICE));
        assertTrue(labels(filtered, Layer.TABLE).stream().anyMatch(s -> s.contains("orders")),
                labels(filtered, Layer.TABLE).toString());
        assertTrue(labels(filtered, Layer.TABLE).size() <= labels(base, Layer.TABLE).size());
    }

    @Test
    void tableRowsAreDedupedByNameAndCrud() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path file = root.resolve("src/main/java/com/example/service/OrderService.java");
        View view = JakartaTrace.forFile(model, file);
        Set<String> keys = view.layers().getOrDefault(Layer.TABLE, List.of()).stream()
                .map(n -> n.col1().toLowerCase() + "|" + n.col2())
                .collect(Collectors.toSet());
        assertEquals(keys.size(), view.layers().getOrDefault(Layer.TABLE, List.of()).size(), keys.toString());
        assertTrue(keys.stream().anyMatch(k -> k.startsWith("sales.orders|")), keys.toString());
    }

    @Test
    void xhtmlLegacyReportResolvesManagedBeanChain() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path xhtml = root.resolve("src/main/webapp/order/orderList.xhtml");
        View view = JakartaTrace.forFile(model, xhtml);
        assertTrue(labels(view, Layer.XHTML).stream().anyMatch(s -> s.contains("legacyReport.export")),
                labels(view, Layer.XHTML).toString());
        assertTrue(labels(view, Layer.BEAN).stream().anyMatch(s ->
                        s.contains("LegacyReportBean.export") || s.contains("legacyReport.export")),
                labels(view, Layer.BEAN).toString());
        assertTrue(labels(view, Layer.DAO).stream().anyMatch(s -> s.contains("CustomerDao") || s.contains("findAll")),
                labels(view, Layer.DAO).toString());
    }

    @Test
    void inventoryServiceDoesNotPullSiblingOrderService() throws Exception {
        Path root = sampleRoot();
        JakartaModel model = JakartaProjectIndex.build(root);
        Path file = root.resolve("src/main/java/com/example/service/InventoryService.java");
        View view = JakartaTrace.forFile(model, file);
        Set<String> services = labels(view, Layer.SERVICE);
        assertTrue(services.stream().anyMatch(s -> s.startsWith("InventoryService.")), services.toString());
        assertTrue(services.stream().noneMatch(s -> s.startsWith("OrderService.")), services.toString());
        assertTrue(labels(view, Layer.BEAN).stream().anyMatch(s -> s.contains("register")), labels(view, Layer.BEAN).toString());
    }

    /** Repo fixture: {@code src/test/resources/fixtures/jakarta-sample}. */
    private static Path sampleRoot() throws URISyntaxException {
        URL resource = JakartaTraceTest.class.getResource("/fixtures/jakarta-sample");
        if (resource != null && "file".equals(resource.getProtocol())) {
            Path fromClasspath = Path.of(resource.toURI());
            if (Files.isDirectory(fromClasspath)) {
                return fromClasspath;
            }
        }
        Path fromModule = Path.of("src/test/resources/fixtures/jakarta-sample").toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(fromModule), "missing fixture: " + fromModule);
        return fromModule;
    }

    private static Set<String> labels(View view, Layer layer) {
        return view.layers().getOrDefault(layer, List.of()).stream()
                .map(n -> n.col1() + "." + n.col2() + "." + n.col3())
                .collect(Collectors.toSet());
    }
}
