package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Crud;
import com.jcode.service.jakartaee.MyBatisXmlParser.Statement;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MyBatisXmlParserTest {

    @Test
    void extractsTablesAndCrudWithIncludes() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <mapper namespace="com.example.dao.OrderMapper">
                    <sql id="orderFrom">
                        FROM sales.orders o
                        INNER JOIN sales.customers c ON c.id = o.customer_id
                    </sql>
                    <select id="selectByCustomer" resultType="com.example.entity.Order">
                        SELECT o.id
                        <include refid="orderFrom"/>
                        WHERE o.customer_id = #{customerId}
                    </select>
                    <insert id="insertOrder">
                        INSERT INTO sales.orders (id, customer_id) VALUES (#{id}, #{customerId})
                    </insert>
                    <update id="deleteOrder">
                        UPDATE sales.orders SET deleted = 1 WHERE id = #{id}
                    </update>
                    <delete id="deleteDetails">
                        DELETE FROM sales.order_details
                        WHERE order_id IN (SELECT id FROM sales.orders WHERE id = #{orderId})
                    </delete>
                </mapper>
                """;
        List<Statement> statements = MyBatisXmlParser.parse(Path.of("OrderMapper.xml"), xml);
        assertEquals(4, statements.size());

        Statement select = statements.stream().filter(s -> s.id().equals("selectByCustomer")).findFirst().orElseThrow();
        assertEquals(Crud.R, select.crud());
        assertTrue(select.tables().contains("sales.orders"), select.tables().toString());
        assertTrue(select.tables().contains("sales.customers"), select.tables().toString());
        assertFalse(select.sql().contains("<include"), select.sql());
        assertTrue(select.sql().toUpperCase().contains("FROM SALES.ORDERS"), select.sql());
        assertTrue(select.daoNode().hasSql());
        assertEquals(select.sql(), select.daoNode().assembledSql());

        Statement insert = statements.stream().filter(s -> s.id().equals("insertOrder")).findFirst().orElseThrow();
        assertEquals(Crud.C, insert.crud());
        assertTrue(insert.tables().contains("sales.orders"));

        Statement update = statements.stream().filter(s -> s.id().equals("deleteOrder")).findFirst().orElseThrow();
        assertEquals(Crud.U, update.crud());

        Statement delete = statements.stream().filter(s -> s.id().equals("deleteDetails")).findFirst().orElseThrow();
        assertEquals(Crud.D, delete.crud());
        assertTrue(delete.tables().contains("sales.order_details"));
        assertTrue(delete.tables().contains("sales.orders"));
        Map<String, String> deleteCruds = delete.tableNodes().stream()
                .collect(Collectors.toMap(n -> n.col1(), n -> n.col2(), (a, b) -> a));
        assertEquals("D", deleteCruds.get("sales.order_details"), deleteCruds.toString());
        assertEquals("R", deleteCruds.get("sales.orders"), deleteCruds.toString());

        Set<String> daoLabels = statements.stream()
                .map(s -> s.daoNode().col1() + "." + s.daoNode().col2())
                .collect(Collectors.toSet());
        assertTrue(daoLabels.contains("OrderMapper.selectByCustomer"));
    }
}
