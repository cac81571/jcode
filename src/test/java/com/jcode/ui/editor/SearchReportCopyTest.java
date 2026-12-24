package com.jcode.ui.editor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SearchReportCopyTest {

    @Test
    void wholeLineCopyRestoresTheFullClippedLine() {
        String display = "     1: …running…\n     2  short\n";
        String full = "     1: aaa running zzz\n     2  short\n";
        int start = 0;
        int end = display.indexOf('\n') + 1;

        assertEquals("     1: aaa running zzz\n",
                CodeEditorPane.expandSearchReportCopy(display, full, start, end));
    }

    @Test
    void partialSelectionKeepsTheVisibleSubstring() {
        String display = "     1: …running…\n";
        String full = "     1: aaa running zzz\n";
        int start = display.indexOf("running");
        int end = start + "running".length();

        assertEquals("running", CodeEditorPane.expandSearchReportCopy(display, full, start, end));
    }

    @Test
    void mismatchedLineCountsFallBack() {
        assertNull(CodeEditorPane.expandSearchReportCopy("a\nb", "only-one", 0, 1));
    }
}
