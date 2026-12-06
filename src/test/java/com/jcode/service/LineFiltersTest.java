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

    @Test
    void methodColumnUsesEnclosingMethod() {
        String source = """
                public class Demo {
                    public void search() {
                        String q = "hit";
                        return;
                    }
                    public void other() {
                        int x = 1;
                    }
                }
                """;
        List<Row> rows = LineFilters.filterWithContext(source, List.of("hit"), 0);
        assertEquals(1, rows.size(), rows.toString());
        assertTrue(rows.getFirst().hit());
        assertEquals("search()", rows.getFirst().method(), rows.toString());
    }

    @Test
    void hitRowsIncludeMergedTermSpans() {
        List<Row> rows = LineFilters.filterWithContext(
                "alpha Hit beta hitGAMMA\ncontext only\n",
                List.of("hit", "gamma"),
                1
        );
        assertEquals(2, rows.size(), rows.toString());
        Row hit = rows.getFirst();
        assertTrue(hit.hit());
        assertEquals(2, hit.spans().length);
        assertEquals(6, hit.spans()[0][0]);
        assertEquals(9, hit.spans()[0][1]);
        assertEquals(15, hit.spans()[1][0]);
        assertEquals(23, hit.spans()[1][1]); // "hitGAMMA" merged
        assertFalse(rows.get(1).hit());
        assertEquals(0, rows.get(1).spans().length);
    }
}
