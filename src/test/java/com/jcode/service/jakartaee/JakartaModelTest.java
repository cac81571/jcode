package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Location;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class JakartaModelTest {

    @Test
    void definitionLocationReplacesCallSiteStub() {
        Path beanFile = Path.of("OrderBean.java");
        Path serviceFile = Path.of("OrderService.java");
        NodeId id = JakartaModel.serviceId("OrderService", "findOrders");

        JakartaModel model = new JakartaModel();
        // Bean indexes first and creates a call-site stub pointing at the Bean file.
        model.put(new Node(id, "OrderService", "findOrders", "", new Location(beanFile, 12)));
        // Service definition arrives later with a richer method label.
        model.put(new Node(id, "OrderService", "findOrders() : List", "", new Location(serviceFile, 8)));

        Node node = model.get(id);
        assertNotNull(node);
        assertEquals("findOrders() : List", node.col2());
        assertEquals(serviceFile, node.location().file());
        assertEquals(8, node.location().line());
    }

    @Test
    void callSiteStubDoesNotOverwriteDefinitionLocation() {
        Path beanFile = Path.of("OrderBean.java");
        Path serviceFile = Path.of("OrderService.java");
        NodeId id = JakartaModel.serviceId("OrderService", "findOrders");

        JakartaModel model = new JakartaModel();
        model.put(new Node(id, "OrderService", "findOrders() : List", "", new Location(serviceFile, 8)));
        model.put(new Node(id, "OrderService", "findOrders", "", new Location(beanFile, 12)));

        Node node = model.get(id);
        assertNotNull(node);
        assertEquals("findOrders() : List", node.col2());
        assertEquals(serviceFile, node.location().file());
        assertEquals(8, node.location().line());
    }

    @Test
    void contributeOrderBeanThenServiceJumpsToServiceFile() {
        Path beanFile = Path.of("src/OrderBean.java");
        Path serviceFile = Path.of("src/OrderService.java");

        String beanSource = """
                package com.example.web;
                import jakarta.inject.Inject;
                public class OrderBean {
                    @Inject
                    private OrderService orderService;
                    public void search() {
                        orderService.findOrders();
                    }
                }
                """;
        String serviceSource = """
                package com.example.service;
                public class OrderService {
                    public void findOrders() {
                    }
                }
                """;

        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, JavaCallParser.parse(beanFile, beanSource));
        JavaCallParser.contribute(model, JavaCallParser.parse(serviceFile, serviceSource));

        Node service = model.get(JakartaModel.serviceId("OrderService", "findOrders"));
        assertNotNull(service);
        assertEquals(serviceFile, service.location().file());
    }

    @Test
    void contributeServiceThenDaoJumpsToDaoFile() {
        Path serviceFile = Path.of("src/OrderService.java");
        Path daoFile = Path.of("src/OrderMapper.java");

        String serviceSource = """
                package com.example.service;
                import jakarta.inject.Inject;
                public class OrderService {
                    @Inject
                    private OrderMapper orderMapper;
                    public void findOrders() {
                        orderMapper.selectAll();
                    }
                }
                """;
        String daoSource = """
                package com.example.dao;
                public interface OrderMapper {
                    java.util.List<?> selectAll();
                }
                """;

        JakartaModel model = new JakartaModel();
        JavaCallParser.contribute(model, JavaCallParser.parse(serviceFile, serviceSource));
        JavaCallParser.contribute(model, JavaCallParser.parse(daoFile, daoSource));

        Node dao = model.get(JakartaModel.daoId("OrderMapper", "selectAll"));
        assertNotNull(dao);
        assertEquals(daoFile, dao.location().file());
    }

    @Test
    void mapperXmlLocationWinsOverServiceCallStub() {
        Path serviceFile = Path.of("OrderService.java");
        Path xmlFile = Path.of("OrderMapper.xml");
        NodeId id = JakartaModel.daoId("OrderMapper", "selectAll");

        JakartaModel model = new JakartaModel();
        // Service call stub used to pin location to the Service file (same bare method name).
        model.put(new Node(id, "OrderMapper", "selectAll", "", new Location(serviceFile, 20)));
        // Mapper XML definition: same method name, but fills SQL.
        model.put(new Node(id, "OrderMapper", "selectAll", "SELECT * FROM orders", new Location(xmlFile, 5)));

        Node dao = model.get(id);
        assertNotNull(dao);
        assertEquals(xmlFile, dao.location().file());
        assertEquals(5, dao.location().line());
    }

    @Test
    void putForceKeepsSqlBearingXmlLocation() {
        Path xmlFile = Path.of("OrderMapper.xml");
        Path javaFile = Path.of("OrderMapper.java");
        NodeId id = JakartaModel.daoId("OrderMapper", "selectAll");

        JakartaModel model = new JakartaModel();
        model.putForce(new Node(
                id, "OrderMapper", "selectAll", "SELECT * FROM orders",
                new Location(xmlFile, 5), "SELECT * FROM orders", null));
        // Later Java mapper interface must not steal the SQL jump target.
        model.putForce(new Node(id, "OrderMapper", "selectAll() : List", "", new Location(javaFile, 3)));

        Node dao = model.get(id);
        assertNotNull(dao);
        assertEquals("selectAll() : List", dao.col2());
        assertEquals("SELECT * FROM orders", dao.col3());
        assertEquals("SELECT * FROM orders", dao.assembledSql());
        assertEquals(xmlFile, dao.location().file());
        assertEquals(5, dao.location().line());
        assertNotNull(dao.javaLocation());
        assertEquals(javaFile, dao.javaLocation().file());
        assertEquals(3, dao.javaLocation().line());
    }
}
