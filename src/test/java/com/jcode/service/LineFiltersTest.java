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
        assertEquals(List.of("a,b"), LineFilters.parseTerms(" a,b ", true));
    }

    @Test
    void matchCaseWholeWordAndRegex() {
        String source = """
                Hit
                hit
                hitList
                """;
        LineFilters.Options caseSensitive = new LineFilters.Options(false, true, false, false);
        LineFilters.Options whole = new LineFilters.Options(false, false, true, false);
        LineFilters.Options pattern = new LineFilters.Options(false, false, false, true);

        List<Row> caseRows = LineFilters.filterWithContext(source, List.of("Hit"), 0, caseSensitive);
        assertEquals(1, caseRows.size());
        assertEquals(0, caseRows.getFirst().spans()[0][0]);
        assertEquals(3, caseRows.getFirst().spans()[0][1]);
        assertEquals(2, LineFilters.filterWithContext(source, List.of("hit"), 0, whole).size());
        List<Row> regexRows = LineFilters.filterWithContext(source, List.of("hit.?"), 0, pattern);
        assertEquals(3, regexRows.size(), regexRows.toString());
    }

    @Test
    void andRequiresEveryTermOnTheSameLine() {
        String source = """
                alpha only
                alpha beta together
                beta only
                """;
        List<Row> orRows = LineFilters.filterWithContext(source, List.of("alpha", "beta"), 0, false);
        List<Row> andRows = LineFilters.filterWithContext(source, List.of("alpha", "beta"), 0, true);

        assertEquals(3, orRows.size(), orRows.toString());
        assertEquals(1, andRows.size(), andRows.toString());
        assertEquals("alpha beta together", andRows.getFirst().text());
        assertTrue(LineFilters.matchesAll("Alpha BETA", List.of("alpha", "beta")));
        assertFalse(LineFilters.matchesAll("alpha only", List.of("alpha", "beta")));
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
