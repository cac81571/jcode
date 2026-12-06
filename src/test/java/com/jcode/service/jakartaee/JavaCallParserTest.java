package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Layer;
import com.jcode.service.jakartaee.JakartaModel.Node;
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
        assertTrue(serviceKeys.contains("OrderService.findOrders"), serviceKeys.toString());
        assertTrue(serviceKeys.contains("OrderService.delete"), serviceKeys.toString());
        assertTrue(serviceKeys.stream().noneMatch(k -> k.contains("fake")), serviceKeys.toString());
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
                n.layer() == Layer.DAO && n.col1().equals("CustomerDao") && n.col2().equals("findAll")),
                model.allNodes().toString());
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
        assertTrue(dao.contains("OrderMapper.selectAll"), dao.toString());
        assertTrue(dao.contains("OrderMapper.selectByCustomer"), dao.toString());
        Node service = model.get(JakartaModel.serviceId("OrderService", "findOrders"));
        assertNotNull(service);
    }
}
