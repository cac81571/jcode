package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Layer;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;
import com.jcode.service.jakartaee.JavaCallParser.TypeInfo;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaCallParserTest {

    @Test
    void beanCallsServicesAndSkipsStringLiterals() {
        String source = """
                package com.example.web;
                import jakarta.inject.Inject;
                import jakarta.inject.Named;
                @Named("orderBean")
                public class OrderBean {
                    @Inject
                    private OrderService orderService;
                    public String search() {
                        orders = orderService.findOrders(customerId);
                        addMessage("orderService.fake()");
                        return null;
                    }
                    public void delete(Long id) {
                        orderService.delete(id);
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("OrderBean.java"), source);
        assertNotNull(info);
        assertEquals(JavaCallParser.Kind.BEAN, info.kind());
        assertEquals("orderBean", info.named());

        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);
        Set<String> serviceKeys = model.allNodes().stream()
                .filter(n -> n.layer() == Layer.SERVICE)
                .map(n -> n.col1() + "." + n.col2())
                .collect(Collectors.toSet());
        // Call-site stubs keep the bare name until the callee definition is indexed.
        assertTrue(serviceKeys.contains("OrderService.findOrders"), serviceKeys.toString());
        assertTrue(serviceKeys.contains("OrderService.delete"), serviceKeys.toString());
        assertTrue(serviceKeys.stream().noneMatch(k -> k.contains("fake")), serviceKeys.toString());

        Node search = model.get(JakartaModel.beanId("OrderBean", "search"));
        assertNotNull(search);
        assertEquals("search() : String", search.col2());
        Node delete = model.get(JakartaModel.beanId("OrderBean", "delete"));
        assertNotNull(delete);
        assertEquals("delete(Long) : void", delete.col2());
    }

    @Test
    void managedBeanAndManagedPropertyAreLinked() {
        String source = """
                package com.example.web;
                import jakarta.faces.bean.ManagedBean;
                import jakarta.faces.bean.ManagedProperty;
                @ManagedBean(name = "legacyReport")
                public class LegacyReportBean {
                    @ManagedProperty("#{customerDao}")
                    private CustomerDao customerDao;
                    public void export() {
                        customerDao.findAll();
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("LegacyReportBean.java"), source);
        assertNotNull(info);
        assertEquals(JavaCallParser.Kind.BEAN, info.kind());
        assertEquals("legacyReport", info.named());

        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);
        assertNotNull(model.get(JakartaModel.beanId("legacyReport", "export")));
        assertNotNull(model.get(JakartaModel.beanId("LegacyReportBean", "export")));
        assertTrue(model.allNodes().stream().anyMatch(n ->
                n.layer() == Layer.DAO && n.col1().equals("CustomerDao") && n.col2().startsWith("findAll")),
                model.allNodes().toString());
        Node export = model.get(JakartaModel.beanId("LegacyReportBean", "export"));
        assertNotNull(export);
        assertEquals("export() : void", export.col2());
    }

    @Test
    void interfaceMapperAnnotationSqlIsCaptured() {
        String source = """
                package com.example.dao;
                import org.apache.ibatis.annotations.Select;
                public interface InventoryMapper {
                    @Select("SELECT stock FROM inv.inventory WHERE item_id = #{itemId}")
                    int countStock(Long itemId);

                    int decrease(Long itemId, int qty);
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("InventoryMapper.java"), source);
        assertNotNull(info);
        assertEquals(JavaCallParser.Kind.DAO, info.kind());

        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);
        Node countStock = model.get(JakartaModel.daoId("InventoryMapper", "countStock"));
        assertNotNull(countStock);
        assertTrue(countStock.col3().contains("SELECT stock FROM inv.inventory"), countStock.col3());
        assertTrue(model.allNodes().stream().anyMatch(n ->
                n.layer() == Layer.TABLE && n.col1().contains("inventory")), model.allNodes().toString());
    }

    @Test
    void serviceImplLinksDaoCalls() {
        String source = """
                package com.example.service.impl;
                import jakarta.inject.Inject;
                public class OrderServiceImpl implements OrderService {
                    private final OrderMapper orderMapper;
                    @Inject
                    public OrderServiceImpl(OrderMapper orderMapper) {
                        this.orderMapper = orderMapper;
                    }
                    public java.util.List findOrders(Long customerId) {
                        if (customerId == null) {
                            return orderMapper.selectAll();
                        }
                        return orderMapper.selectByCustomer(customerId);
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("OrderServiceImpl.java"), source);
        assertNotNull(info);
        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);
        Set<String> dao = model.allNodes().stream()
                .filter(n -> n.layer() == Layer.DAO)
                .map(n -> n.col1() + "." + n.col2())
                .collect(Collectors.toSet());
        assertTrue(dao.stream().anyMatch(k -> k.startsWith("OrderMapper.selectAll")), dao.toString());
        assertTrue(dao.stream().anyMatch(k -> k.startsWith("OrderMapper.selectByCustomer")), dao.toString());
        Node service = model.get(JakartaModel.serviceId("OrderService", "findOrders"));
        assertNotNull(service);
        assertEquals("findOrders(Long) : java.util.List", service.col2());
    }

    @Test
    void daoMethodLabelMatchesOutlineStyle() {
        String source = """
                package com.example.dao;
                import org.apache.ibatis.annotations.Select;
                public interface InventoryMapper {
                    @Select("SELECT stock FROM inv.inventory WHERE item_id = #{itemId}")
                    int countStock(Long itemId);

                    int decrease(Long itemId, int qty);
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("InventoryMapper.java"), source);
        assertNotNull(info);
        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);
        Node countStock = model.get(JakartaModel.daoId("InventoryMapper", "countStock"));
        assertNotNull(countStock);
        assertEquals("countStock(Long) : int", countStock.col2());
        Node decrease = model.get(JakartaModel.daoId("InventoryMapper", "decrease"));
        assertNotNull(decrease);
        assertEquals("decrease(Long, int) : int", decrease.col2());
    }

    @Test
    void beanLinksSameClassMethodCalls() {
        String source = """
                package com.example.web;
                import jakarta.inject.Inject;
                import jakarta.inject.Named;
                @Named("orderBean")
                public class OrderBean {
                    @Inject
                    private OrderService orderService;
                    public void onCustomerChange() {
                        search();
                    }
                    public String search() {
                        orders = orderService.findOrders(customerId);
                        addMessage("hi");
                        return null;
                    }
                    public void delete(Long id) {
                        orderService.delete(id);
                        this.search();
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("OrderBean.java"), source);
        assertNotNull(info);
        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);

        NodeId search = JakartaModel.beanId("OrderBean", "search");
        NodeId change = JakartaModel.beanId("OrderBean", "onCustomerChange");
        NodeId delete = JakartaModel.beanId("OrderBean", "delete");
        assertTrue(model.callees(Set.of(change)).contains(search), model.edges().toString());
        assertTrue(model.callees(Set.of(delete)).contains(search), model.edges().toString());
        assertTrue(model.callers(Set.of(search)).contains(change), model.edges().toString());
        assertTrue(info.methods().stream()
                .filter(m -> m.name().equals("search"))
                .flatMap(m -> m.calls().stream())
                .noneMatch(c -> "addMessage".equals(c.method())), "parent method must not be linked");
    }

    @Test
    void serviceLinksSameClassMethodCalls() {
        String source = """
                package com.example.service.impl;
                import jakarta.inject.Inject;
                public class OrderServiceImpl implements OrderService {
                    private final OrderMapper orderMapper;
                    @Inject
                    public OrderServiceImpl(OrderMapper orderMapper) {
                        this.orderMapper = orderMapper;
                    }
                    public void register(Order order) {
                        prepare(order);
                        orderMapper.insertOrder(order);
                    }
                    private void prepare(Order order) {
                        this.validate(order);
                    }
                    private void validate(Order order) {
                        orderMapper.selectByCustomer(order.getCustomerId());
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("OrderServiceImpl.java"), source);
        assertNotNull(info);
        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, info);

        NodeId register = JakartaModel.serviceId("OrderService", "register");
        NodeId prepare = JakartaModel.serviceId("OrderService", "prepare");
        NodeId validate = JakartaModel.serviceId("OrderService", "validate");
        assertTrue(model.callees(Set.of(register)).contains(prepare), model.edges().toString());
        assertTrue(model.callees(Set.of(prepare)).contains(validate), model.edges().toString());
        assertTrue(model.callees(Set.of(validate)).stream()
                .anyMatch(id -> id.equals(JakartaModel.daoId("OrderMapper", "selectByCustomer"))),
                model.edges().toString());
    }
}
