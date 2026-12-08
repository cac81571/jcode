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
}
