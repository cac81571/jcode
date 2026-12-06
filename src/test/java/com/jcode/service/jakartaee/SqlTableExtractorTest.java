package com.jcode.service.jakartaee;

import com.jcode.service.jakartaee.JakartaModel.Crud;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SqlTableExtractorTest {

    @Test
    void subqueryTableIsReadNotDelete() {
        String sql = """
                DELETE FROM sales.order_details
                WHERE order_id IN (SELECT id FROM sales.orders WHERE id = ?)
                """;
        Map<String, Crud> cruds = SqlTableExtractor.tableCruds(sql);
        assertEquals(Crud.D, cruds.get("sales.order_details"), cruds.toString());
        assertEquals(Crud.R, cruds.get("sales.orders"), cruds.toString());
    }

    @Test
    void insertSelectKeepsTargetAsCreate() {
        String sql = """
                INSERT INTO order_history (order_id, action)
                SELECT id, 'REGISTER' FROM sales.orders WHERE id = ?
                """;
        Map<String, Crud> cruds = SqlTableExtractor.tableCruds(sql);
        assertEquals(Crud.C, cruds.get("order_history"), cruds.toString());
        assertEquals(Crud.R, cruds.get("sales.orders"), cruds.toString());
    }
}
