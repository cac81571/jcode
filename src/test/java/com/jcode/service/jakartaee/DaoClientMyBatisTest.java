package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Layer;
import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.JakartaModel.NodeId;
import com.jcode.service.jakartaee.JavaCallParser.MapperRef;
import com.jcode.service.jakartaee.JavaCallParser.TypeInfo;
import com.jcode.service.jakartaee.MyBatisXmlParser.Statement;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pattern: {@code OrderDao} / {@code OrderDaoImpl} (SqlSession) / {@code OrderClient} / {@code OrderSqlClient.xml}.
 */
class DaoClientMyBatisTest {

    @TempDir
    Path temp;

    @Test
    void sqlClientXmlIsParsed() {
        String xml = """
                <mapper namespace="com.example.dao.OrderClient">
                    <select id="selectAll" resultType="map">
                        SELECT * FROM sales.orders
                    </select>
                </mapper>
                """;
        List<Statement> stmts = MyBatisXmlParser.parse(Path.of("OrderSqlClient.xml"), xml);
        assertEquals(1, stmts.size());
        assertEquals("OrderClient", stmts.getFirst().daoNode().col1());
        assertFalse(stmts.getFirst().daoNode().col3().isBlank());
        assertTrue(stmts.getFirst().tables().contains("sales.orders"));
    }

    @Test
    void detectsGetMapperCallOnSqlSession() {
        String source = """
                package com.example.dao;
                import jakarta.inject.Inject;
                import org.apache.ibatis.session.SqlSession;
                public class OrderDaoImpl implements OrderDao {
                    @Inject
                    private SqlSession sqlSession;
                    public java.util.List<?> findAll() {
                        return sqlSession.getMapper(OrderClient.class).selectAll();
                    }
                }
                """;
        TypeInfo info = JavaCallParser.parse(Path.of("OrderDaoImpl.java"), source);
        assertNotNull(info);
        assertEquals(JavaCallParser.Kind.DAO, info.kind());
        List<MapperRef> refs = info.methods().stream()
                .filter(m -> m.name().equals("findAll"))
                .flatMap(m -> m.mapperRefs().stream())
                .toList();
        assertEquals(List.of(new MapperRef("OrderClient", "selectAll")), refs);
    }

    @Test
    void daoImplViaSqlSessionGetMapperAttachesSql() {
        Path clientFile = Path.of("OrderClient.java");
        Path daoImplFile = Path.of("OrderDaoImpl.java");
        Path xmlFile = Path.of("OrderSqlClient.xml");

        String xml = """
                <mapper namespace="com.example.dao.OrderClient">
                    <select id="selectAll" resultType="map">
                        SELECT id FROM sales.orders
                    </select>
                </mapper>
                """;
        String clientSource = """
                package com.example.dao;
                public interface OrderClient {
                    java.util.List<?> selectAll();
                }
                """;
        String daoImplSource = """
                package com.example.dao;
                import jakarta.inject.Inject;
                import org.apache.ibatis.session.SqlSession;
                public class OrderDaoImpl implements OrderDao {
                    @Inject
                    private SqlSession sqlSession;
                    public java.util.List<?> findAll() {
                        return sqlSession.getMapper(OrderClient.class).selectAll();
                    }
                }
                """;

        JakartaModel model = new JakartaModel();
        for (Statement st : MyBatisXmlParser.parse(xmlFile, xml)) {
            model.putForce(st.daoNode());
            for (Node table : st.tableNodes()) {
                model.put(table);
                model.link(st.daoNode().id(), table.id());
            }
        }
        JavaCallParser.contribute(model, JavaCallParser.parse(clientFile, clientSource));
        JavaCallParser.contribute(model, JavaCallParser.parse(daoImplFile, daoImplSource));

        NodeId daoFind = JakartaModel.daoId("OrderDao", "findAll");
        Node resolved = model.get(daoFind);
        assertNotNull(resolved);
        assertEquals("OrderClient", resolved.col1());
        assertFalse(resolved.col3().isBlank(), "SQL from SqlClient.xml should attach via getMapper");
        assertTrue(model.callees(List.of(daoFind)).stream()
                .anyMatch(id -> id.layer() == Layer.TABLE));
    }

    @Test
    void projectIndexPicksUpSqlClientXmlAndLinksDaoViaSqlSession() throws Exception {
        Path root = temp.resolve("proj");
        Path javaDir = root.resolve("src/main/java/com/example/dao");
        Path resDir = root.resolve("src/main/resources/com/example/dao");
        Files.createDirectories(javaDir);
        Files.createDirectories(resDir);

        Files.writeString(javaDir.resolve("OrderDao.java"), """
                package com.example.dao;
                public interface OrderDao {
                    java.util.List<?> findAll();
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(javaDir.resolve("OrderDaoImpl.java"), """
                package com.example.dao;
                import jakarta.inject.Inject;
                import org.apache.ibatis.session.SqlSession;
                public class OrderDaoImpl implements OrderDao {
                    @Inject
                    private SqlSession sqlSession;
                    public java.util.List<?> findAll() {
                        return sqlSession.getMapper(OrderClient.class).selectAll();
                    }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(javaDir.resolve("OrderClient.java"), """
                package com.example.dao;
                public interface OrderClient {
                    java.util.List<?> selectAll();
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(resDir.resolve("OrderSqlClient.xml"), """
                <mapper namespace="com.example.dao.OrderClient">
                    <select id="selectAll" resultType="map">
                        SELECT id FROM sales.orders
                    </select>
                </mapper>
                """, StandardCharsets.UTF_8);
        Files.writeString(javaDir.resolve("OrderService.java"), """
                package com.example.dao;
                import jakarta.inject.Inject;
                public class OrderService {
                    @Inject
                    private OrderDao orderDao;
                    public void list() {
                        orderDao.findAll();
                    }
                }
                """, StandardCharsets.UTF_8);

        JakartaModel model = JakartaProjectIndex.build(root);
        NodeId service = JakartaModel.serviceId("OrderService", "list");
        var related = model.related(List.of(service));
        assertTrue(related.stream().anyMatch(id -> id.layer() == Layer.DAO), related.toString());
        assertTrue(related.stream().anyMatch(id -> id.layer() == Layer.TABLE), related.toString());

        Node dao = model.get(JakartaModel.daoId("OrderDao", "findAll"));
        assertNotNull(dao);
        assertFalse(dao.col3().isBlank(), "resolved DAO should carry SQL: " + dao);
    }
}
