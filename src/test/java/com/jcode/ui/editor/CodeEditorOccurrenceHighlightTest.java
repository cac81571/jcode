package com.jcode.ui.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.text.Highlighter;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodeEditorOccurrenceHighlightTest {

    @TempDir
    Path dir;

    @Test
    void doubleClickWordMarksWholeWordMatchesOnly() throws Exception {
        Path file = dir.resolve("Sample.java");
        Files.writeString(file, "foo fooBar Foo foo\nbar foo\n");
        AtomicReference<CodeEditorPane> editorRef = new AtomicReference<>();
        AtomicInteger marked = new AtomicInteger();

        SwingUtilities.invokeAndWait(() -> {
            try {
                CodeEditorPane editor = new CodeEditorPane(file);
                editor.getTextArea().select(0, 3);
                marked.set(editor.highlightSelectedWordOccurrences());
                editorRef.set(editor);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        assertEquals(3, marked.get());
        assertEquals(3, editorRef.get().occurrenceHighlightCount());
        assertTrue(CodeEditorPane.isHighlightableWord("foo"));
        assertTrue(CodeEditorPane.isHighlightableWord("foo$1"));
        assertFalse(CodeEditorPane.isHighlightableWord("foo bar"));
        assertFalse(CodeEditorPane.isHighlightableWord("=="));
    }

    @Test
    void clearingTheSelectionRemovesOccurrenceMarks() throws Exception {
        Path file = dir.resolve("Sample.java");
        Files.writeString(file, "alpha alpha\n");
        AtomicInteger remaining = new AtomicInteger(-1);

        SwingUtilities.invokeAndWait(() -> {
            try {
                CodeEditorPane editor = new CodeEditorPane(file);
                editor.getTextArea().select(0, 5);
                editor.highlightSelectedWordOccurrences();
                editor.getTextArea().setCaretPosition(0);
                remaining.set(editor.occurrenceHighlightCount());
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        assertEquals(0, remaining.get());
    }

    @Test
    void findAllHighlightsStayIndependentOfOccurrenceMarks() throws Exception {
        Path file = dir.resolve("Sample.java");
        Files.writeString(file, "alpha alpha beta\n");
        AtomicInteger occurrences = new AtomicInteger();
        AtomicInteger findHits = new AtomicInteger();

        SwingUtilities.invokeAndWait(() -> {
            try {
                CodeEditorPane editor = new CodeEditorPane(file);
                findHits.set(editor.highlightAllMatches("beta", true, true, false));
                editor.getTextArea().select(0, 5);
                editor.highlightSelectedWordOccurrences();
                editor.highlightAllMatches("beta", true, true, false);
                occurrences.set(editor.occurrenceHighlightCount());
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        assertEquals(1, findHits.get());
        assertEquals(2, occurrences.get());
    }

    @Test
    void occurrenceMarksUseABoxPainter() throws Exception {
        Path file = dir.resolve("Sample.java");
        Files.writeString(file, "notifier notifier\n");
        AtomicBoolean boxed = new AtomicBoolean();

        SwingUtilities.invokeAndWait(() -> {
            try {
                CodeEditorPane editor = new CodeEditorPane(file);
                editor.getTextArea().select(0, 8);
                editor.highlightSelectedWordOccurrences();
                Highlighter.Highlight[] highlights = editor.getTextArea().getHighlighter().getHighlights();
                for (Highlighter.Highlight highlight : highlights) {
                    if (highlight.getPainter() instanceof OccurrenceBoxPainter) {
                        boxed.set(true);
                        break;
                    }
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        });

        assertTrue(boxed.get());
    }

    @Test
    void paintedOccurrenceShowsABorderAroundTheWord() throws Exception {
        Path file = dir.resolve("Sample.java");
        Files.writeString(file, "notifier notifier\n");
        AtomicBoolean foundBorder = new AtomicBoolean();
        AtomicReference<Color> borderRef = new AtomicReference<>();

        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame();
            try {
                CodeEditorPane editor = new CodeEditorPane(file);
                var area = editor.getTextArea();
                frame.setUndecorated(true);
                frame.add(editor.getComponent());
                frame.setSize(420, 160);
                frame.addNotify();
                frame.validate();
                area.select(0, 8);
                editor.highlightSelectedWordOccurrences();
                Color border = null;
                for (Highlighter.Highlight highlight : area.getHighlighter().getHighlights()) {
                    if (highlight.getPainter() instanceof OccurrenceBoxPainter painter) {
                        border = painter.border();
                        break;
                    }
                }
                borderRef.set(border);
                BufferedImage image = new BufferedImage(
                        Math.max(1, area.getWidth()), Math.max(1, area.getHeight()), BufferedImage.TYPE_INT_RGB);
                var g = image.createGraphics();
                area.paint(g);
                g.dispose();
                if (border != null) {
                    int target = border.getRGB();
                    outer:
                    for (int y = 0; y < image.getHeight(); y++) {
                        for (int x = 0; x < image.getWidth(); x++) {
                            if ((image.getRGB(x, y) & 0x00FFFFFF) == (target & 0x00FFFFFF)) {
                                foundBorder.set(true);
                                break outer;
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            } finally {
                frame.dispose();
            }
        });

        assertTrue(borderRef.get() != null);
        assertTrue(foundBorder.get(), "occurrence box border was not painted");
    }
}
