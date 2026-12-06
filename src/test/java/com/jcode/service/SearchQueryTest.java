package com.jcode.service;

import com.jcode.model.SearchMatch;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchQueryTest {

    @Test
    void commaSeparatedTermsBecomeOrWhenNotRegex() {
        assertEquals(List.of("orderMapper", "customerDao"), SearchQuery.orTerms("orderMapper, customerDao", false));
        assertEquals("orderMapper\ncustomerDao", SearchQuery.toRipgrepPatternFile("orderMapper, customerDao", false));
        assertEquals("\\QorderMapper\\E|\\QcustomerDao\\E", SearchQuery.toJavaPattern("orderMapper, customerDao", false, false));
    }

    @Test
    void regexModeKeepsCommasInPattern() {
        assertEquals(List.of("a,b"), SearchQuery.orTerms("a,b", true));
        assertEquals("a,b", SearchQuery.toRipgrepPatternFile("a,b", true));
        assertEquals("a,b", SearchQuery.toJavaPattern("a,b", false, true));
    }

    @Test
    void findInTextMatchesAnyCommaSeparatedTerm() {
        Path file = Path.of("Sample.java");
        String text = "class X { OrderMapper m; CustomerDao d; }\n";
        List<SearchMatch> hits = SearchService.findInText(text, file, "orderMapper, customerDao", false, false, false);
        assertEquals(2, hits.size());
        assertTrue(hits.stream().anyMatch(m -> m.lineText().contains("OrderMapper")));
        assertTrue(hits.stream().anyMatch(m -> m.lineText().contains("CustomerDao")));
    }

    @Test
    void findInTextDoesNotTreatCommaAsLiteralWhenSplit() {
        Path file = Path.of("Sample.java");
        String text = "onlyHere\n";
        assertEquals(1, SearchService.findInText(text, file, "missing, onlyHere", false, false, false).size());
        assertEquals(0, SearchService.findInText(text, file, "missing, alsoMissing", false, false, false).size());
    }
}
