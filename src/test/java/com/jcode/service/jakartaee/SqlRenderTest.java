package com.jcode.service.jakartaee;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlRenderTest {

    @Test
    void expandsIncludeAndWhereForeachTags() {
        Map<String, String> fragments = new LinkedHashMap<>();
        fragments.put("cols", "o.id, o.customer_id");
        String body = """
                SELECT
                <include refid="cols"/>
                FROM sales.orders o
                <where>
                  <if test="id != null">AND o.id = #{id}</if>
                  <if test="ids != null">
                    AND o.id IN
                    <foreach collection="ids" item="x" open="(" separator="," close=")">
                      #{x}
                    </foreach>
                  </if>
                </where>
                """;
        String sql = SqlRender.render(
                body,
                "com.example.dao.OrderMapper",
                SqlRender.localResolver(fragments, "com.example.dao.OrderMapper"));
        assertTrue(sql.matches("(?s).*o\\.id, o\\.customer_id.*"), sql);
        assertTrue(sql.toUpperCase().contains("FROM SALES.ORDERS O"), sql);
        assertTrue(sql.toUpperCase().contains("WHERE"), sql);
        assertTrue(sql.contains("("), sql);
        assertTrue(sql.contains(")"), sql);
        assertFalse(sql.contains("<where"), sql);
        assertFalse(sql.contains("<include"), sql);
    }

    @Test
    void appliesIncludePropertySubstitution() {
        Map<String, String> fragments = Map.of("frag", "SELECT ${col} FROM t");
        String body = """
                <include refid="frag">
                  <property name="col" value="id"/>
                </include>
                """;
        String sql = SqlRender.render(body, "ns", SqlRender.localResolver(fragments, "ns"));
        assertTrue(sql.contains("SELECT id FROM t"), sql);
    }
}
