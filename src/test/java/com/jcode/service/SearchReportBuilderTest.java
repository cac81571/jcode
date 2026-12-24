package com.jcode.service;

import com.jcode.model.SearchFileGroup;
import com.jcode.model.SearchMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchReportBuilderTest {

    @TempDir
    Path tempDir;

    @Test
    void editorDisplayClipsLongLinesAroundTheMatchAndKeepsFullCopyText() throws Exception {
        String prefix = "a".repeat(800);
        String suffix = "z".repeat(800);
        String line = prefix + "running" + suffix;
        Path file = tempDir.resolve("minified.js");
        Files.writeString(file, line);

        int start = prefix.length() + 1;
        int end = start + "running".length();
        SearchMatch match = new SearchMatch(file, 1, start, end, line);
        SearchFileGroup group = new SearchFileGroup(file, List.of(match));

        SearchReportBuilder.EditorReport report = SearchReportBuilder.buildEditorReport(
                "running", tempDir, List.of(group), 0);

        assertTrue(report.fullText().contains(line));
        assertFalse(report.displayText().contains(line));
        assertTrue(report.displayText().contains("running"));
        String hitLine = report.displayText().lines()
                .filter(text -> text.stripLeading().startsWith("1:"))
                .findFirst()
                .orElseThrow();
        assertTrue(hitLine.length() <= SearchReportBuilder.DISPLAY_LINE_MAX + 16);
        assertTrue(hitLine.contains("…"));
        assertEquals(report.fullText(), SearchReportBuilder.build("running", tempDir, List.of(group), 0));
    }

    @Test
    void shortLinesStayUnchangedInDisplayReport() throws Exception {
        Path file = tempDir.resolve("WatchLoop.java");
        Files.writeString(file, "while (running) {\n");
        SearchMatch match = new SearchMatch(file, 1, 8, 15, "while (running) {");
        SearchFileGroup group = new SearchFileGroup(file, List.of(match));

        SearchReportBuilder.EditorReport report = SearchReportBuilder.buildEditorReport(
                "running", tempDir, List.of(group), 0);

        assertEquals(report.fullText(), report.displayText());
        assertTrue(report.displayText().contains("while (running) {"));
    }
}
