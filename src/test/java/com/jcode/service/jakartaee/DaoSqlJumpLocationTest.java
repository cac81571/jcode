package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Node;
import com.jcode.service.jakartaee.MyBatisXmlParser.Statement;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** DAO rows that show SQL should jump to the mapper XML (or annotation), not the Java interface. */
class DaoSqlJumpLocationTest {

    @Test
    void mapperInterfaceContributeKeepsXmlJumpTarget() {
        Path xmlFile = Path.of("OrderMapper.xml");
        Path javaFile = Path.of("OrderMapper.java");
        String xml = """
                <mapper namespace="com.example.dao.OrderMapper">
                    <select id="selectAll" resultType="map">
                        SELECT id FROM sales.orders
                    </select>
                </mapper>
                """;
        String java = """
                package com.example.dao;
                public interface OrderMapper {
                    java.util.List selectAll();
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
        JavaCallParser.contribute(model, JavaCallParser.parse(javaFile, java));

        Node dao = model.get(JakartaModel.daoId("OrderMapper", "selectAll"));
        assertNotNull(dao);
        assertFalse(dao.col3().isBlank());
        assertEquals(xmlFile, dao.location().file());
        assertNotNull(dao.javaLocation());
        assertEquals(javaFile, dao.javaLocation().file());
        assertTrue(dao.assembledSql().toUpperCase().contains("FROM SALES.ORDERS"), dao.assembledSql());

        Node table = model.get(JakartaModel.tableId("sales.orders", JakartaModel.Crud.R));
        assertNotNull(table);
        assertEquals(xmlFile, table.location().file());
    }
}
