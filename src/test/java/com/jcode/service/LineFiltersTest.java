package com.jcode.service;

import com.jcode.service.LineFilters.Row;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LineFiltersTest {

    @Test
    void commaOrAndContextLines() {
        String source = """
                aaa
                hit one
                bbb
                ccc
                hit two
                ddd
                """;
        List<Row> rows = LineFilters.filterWithContext(source, List.of("hit"), 1);
        assertEquals(6, rows.size(), rows.toString());
        assertFalse(rows.get(0).hit());
        assertEquals(1, rows.get(0).line());
        assertTrue(rows.get(1).hit());
        assertEquals("hit one", rows.get(1).text());
        assertTrue(rows.get(4).hit());
        assertEquals("hit two", rows.get(4).text());
    }

    @Test
    void parseTermsTrimsAndSkipsEmpty() {
        assertEquals(List.of("a", "b"), LineFilters.parseTerms(" a, ,b ,"));
    }
}
