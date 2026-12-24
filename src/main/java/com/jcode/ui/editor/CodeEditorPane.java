package com.jcode.ui.editor;

import com.jcode.service.SearchQuery;
import com.jcode.service.SearchService;
import com.jcode.ui.EditorFonts;
import com.jcode.ui.EditorSyntaxThemes;
import com.jcode.ui.RowSelection;
import com.jcode.ui.ThemeManager;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.SyntaxConstants;
import org.fife.ui.rsyntaxtextarea.Theme;
import org.fife.ui.rtextarea.RTextScrollPane;
import org.fife.ui.rtextarea.SmartHighlightPainter;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.DocumentFilter;
import javax.swing.text.Highlighter;
import java.awt.Color;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CodeEditorPane {

    private final Path file;
    private final String virtualTitle;
    private final boolean virtual;
    private final RSyntaxTextArea textArea;
    private final RTextScrollPane scrollPane;
    private boolean dirty;
    private String lastSavedText;
    /** Line ending to write back. The document itself always uses {@code \n}. */
    private String lineEnding = "\n";
    private final List<Object> matchHighlights = new ArrayList<>();
    private final List<Object> occurrenceHighlights = new ArrayList<>();
    private final List<Object> lineHighlights = new ArrayList<>();
    private Object jumpHighlight;
    /** Word currently marked after a double-click; {@code null} when none. */
    private String occurrenceWord;
    private boolean occurrenceRefreshQueued;
    /** Full Search Editor report; display text may clip long lines. */
    private String searchReportFull;
    private String searchReportDisplay;
    private boolean searchCopyInstalled;
    private Runnable onTextChanged = () -> {
    };
    private java.util.function.IntConsumer onCaretLineChanged = line -> {
    };
    private int lastReportedCaretLine = -1;

    public CodeEditorPane(Path file) throws IOException {
        this(file, null, Files.exists(file) ? readFileText(file) : "",
                detectSyntax(file), false);
    }

    public static CodeEditorPane virtual(String title, Path storageKey, String content, String syntaxStyle) {
        return new CodeEditorPane(storageKey, title, content == null ? "" : content, syntaxStyle, true);
    }

    private CodeEditorPane(Path file, String virtualTitle, String content, String syntaxStyle, boolean virtual) {
        this.file = file;
        this.virtualTitle = virtualTitle;
        this.virtual = virtual;
        this.textArea = new RSyntaxTextArea();
        textArea.setSyntaxEditingStyle(syntaxStyle);
        textArea.setCodeFoldingEnabled(!virtual);
        textArea.setAntiAliasingEnabled(true);
        textArea.setTabSize(4);
        textArea.setTabsEmulated(true);
        textArea.setFont(EditorFonts.mono());
        // Virtual docs stay editable so results can be selected / copied freely
        textArea.setEditable(true);
        applyEditorTheme();
        installNewlineFilter();
        this.lineEnding = detectLineEnding(content);

        textArea.setText(content);
        textArea.setCaretPosition(0);
        this.lastSavedText = textArea.getText();
        this.dirty = false;

        if (!virtual) {
            textArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                @Override
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    markDirty();
                    clearJumpHighlight();
                    queueOccurrenceRefresh();
                    onTextChanged.run();
                }

                @Override
                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    markDirty();
                    clearJumpHighlight();
                    queueOccurrenceRefresh();
                    onTextChanged.run();
                }

                @Override
                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    markDirty();
                    onTextChanged.run();
                }
            });
        }
        textArea.addCaretListener(e -> {
            notifyCaretLineChanged();
            syncOccurrenceHighlights();
        });
        textArea.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    highlightSelectedWordOccurrences();
                }
            }
        });
        if (virtual) {
            installSearchReportCopy();
        }

        this.scrollPane = new RTextScrollPane(textArea);
        scrollPane.setLineNumbersEnabled(true);
        scrollPane.setFoldIndicatorEnabled(!virtual);
        installFontZoomWheel();
    }

    public void setOnTextChanged(Runnable onTextChanged) {
        this.onTextChanged = onTextChanged != null ? onTextChanged : () -> {
        };
    }

    /** Fires only when the 1-based caret line number changes. */
    public void setOnCaretLineChanged(java.util.function.IntConsumer onCaretLineChanged) {
        this.onCaretLineChanged = onCaretLineChanged != null ? onCaretLineChanged : line -> {
        };
    }

    private void notifyCaretLineChanged() {
        int line = getCaretLine();
        if (line < 1 || line == lastReportedCaretLine) {
            return;
        }
        lastReportedCaretLine = line;
        onCaretLineChanged.accept(line);
    }

    public Path getFile() {
        return file;
    }

    public boolean isVirtual() {
        return virtual;
    }

    public String displayName() {
        return virtual ? virtualTitle : file.getFileName().toString();
    }

    public void replaceContent(String content) {
        clearCustomHighlights();
        clearOccurrenceHighlights();
        searchReportFull = null;
        searchReportDisplay = null;
        textArea.setText(content == null ? "" : content);
        textArea.setCaretPosition(0);
        lastSavedText = textArea.getText();
        dirty = false;
    }

    /**
     * Remembers the unclipped Search Editor report so Copy can restore full lines
     * after the editor loaded a display-clipped version.
     */
    public void keepSearchReportCopy(String fullText, String displayText) {
        searchReportFull = fullText;
        searchReportDisplay = displayText == null ? textArea.getText() : displayText;
        installSearchReportCopy();
    }

    /** Reload file from disk (used after workspace replace). Skips virtual tabs. */
    public void reloadFromDisk() throws IOException {
        if (virtual) {
            return;
        }
        String content = Files.exists(file) ? readFileText(file) : "";
        lineEnding = detectLineEnding(content);
        int caret = textArea.getCaretPosition();
        clearCustomHighlights();
        clearOccurrenceHighlights();
        textArea.setText(content);
        textArea.setCaretPosition(Math.min(caret, textArea.getDocument().getLength()));
        lastSavedText = textArea.getText();
        dirty = false;
    }

    /**
     * Highlights hit lines (those marked with {@code N:}) and the matched query text inside them.
     * Line wash uses RSyntaxTextArea line-highlight layer; matches use SmartHighlightPainter
     * so the two do not paint over each other.
     */
    public void highlightSearchReport(
            String query,
            boolean matchCase,
            boolean wholeWord,
            boolean regex
    ) {
        clearCustomHighlights();
        if (query == null || query.isEmpty()) {
            return;
        }

        String text = textArea.getText();
        Highlighter highlighter = textArea.getHighlighter();
        boolean darkEditor = editorLooksDark();
        Color lineColor = darkEditor ? new Color(36, 58, 88) : new Color(210, 230, 255);
        SmartHighlightPainter matchPainter = new SmartHighlightPainter(matchHighlightColor(darkEditor));
        matchPainter.setPaintBorder(true);

        Pattern hitLine = Pattern.compile("(?m)^[ \\t]*\\d+:.*$");
        Pattern queryPattern = compileQuery(query, matchCase, wholeWord, regex);
        Matcher lineMatcher = hitLine.matcher(text);
        while (lineMatcher.find()) {
            try {
                int docLine = textArea.getLineOfOffset(lineMatcher.start());
                lineHighlights.add(textArea.addLineHighlight(docLine, lineColor));

                // Match only in the source text after "123:"
                String line = lineMatcher.group();
                if (line.length() > SearchService.MAX_LINE_CHARS) {
                    continue;
                }
                int colon = line.indexOf(':');
                int contentOffset = colon >= 0 ? colon + 1 : 0;
                Matcher qm = queryPattern.matcher(line);
                while (qm.find()) {
                    if (qm.start() < contentOffset) {
                        continue;
                    }
                    matchHighlights.add(highlighter.addHighlight(
                            lineMatcher.start() + qm.start(),
                            lineMatcher.start() + qm.end(),
                            matchPainter));
                }
            } catch (BadLocationException ignored) {
                // skip bad ranges
            }
        }
    }

    /**
     * Highlights every match of {@code query} in the document (Find All).
     *
     * @return number of matches highlighted
     */
    public int highlightAllMatches(String query, boolean matchCase, boolean wholeWord, boolean regex) {
        clearCustomHighlights();
        if (query == null || query.isEmpty()) {
            return 0;
        }
        Pattern pattern = compileQuery(query, matchCase, wholeWord, regex);
        String text = textArea.getText();
        Highlighter highlighter = textArea.getHighlighter();
        SmartHighlightPainter painter = new SmartHighlightPainter(matchHighlightColor(editorLooksDark()));
        painter.setPaintBorder(true);
        int count = 0;
        // Line-by-line + length cap: CASE_INSENSITIVE + ".+" on 100k+ lines can take minutes.
        final int maxLine = SearchService.MAX_LINE_CHARS;
        int lineStart = 0;
        final int length = text.length();
        while (lineStart <= length) {
            int nl = text.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? length : nl;
            if (lineEnd - lineStart <= maxLine) {
                Matcher matcher = pattern.matcher(text.substring(lineStart, lineEnd));
                while (matcher.find()) {
                    try {
                        matchHighlights.add(highlighter.addHighlight(
                                lineStart + matcher.start(), lineStart + matcher.end(), painter));
                        count++;
                    } catch (BadLocationException ignored) {
                        // skip
                    }
                }
            }
            if (nl < 0) {
                break;
            }
            lineStart = nl + 1;
        }
        return count;
    }

    public void clearCustomHighlights() {
        Highlighter highlighter = textArea.getHighlighter();
        for (Object tag : matchHighlights) {
            highlighter.removeHighlight(tag);
        }
        matchHighlights.clear();
        for (Object tag : lineHighlights) {
            textArea.removeLineHighlight(tag);
        }
        lineHighlights.clear();
    }

    /**
     * Marks every whole-word occurrence of the current selection in this editor.
     * Used after a double-click word selection.
     *
     * @return number of occurrences highlighted
     */
    int highlightSelectedWordOccurrences() {
        String selected = textArea.getSelectedText();
        if (!isHighlightableWord(selected) || !selectionIsWholeWord()) {
            clearOccurrenceHighlights();
            return 0;
        }
        return highlightOccurrences(selected);
    }

    int occurrenceHighlightCount() {
        return occurrenceHighlights.size();
    }

    private void syncOccurrenceHighlights() {
        if (occurrenceWord == null) {
            return;
        }
        String selected = textArea.getSelectedText();
        if (occurrenceWord.equals(selected) && selectionIsWholeWord()) {
            return;
        }
        clearOccurrenceHighlights();
    }

    private void queueOccurrenceRefresh() {
        if (occurrenceWord == null || occurrenceRefreshQueued) {
            return;
        }
        occurrenceRefreshQueued = true;
        SwingUtilities.invokeLater(() -> {
            occurrenceRefreshQueued = false;
            if (occurrenceWord == null) {
                return;
            }
            String selected = textArea.getSelectedText();
            if (occurrenceWord.equals(selected) && selectionIsWholeWord()) {
                highlightOccurrences(occurrenceWord);
            } else {
                clearOccurrenceHighlights();
            }
        });
    }

    private int highlightOccurrences(String word) {
        clearOccurrenceHighlightMarks();
        occurrenceWord = word;
        String text = textArea.getText();
        Highlighter highlighter = textArea.getHighlighter();
        OccurrenceBoxPainter painter = new OccurrenceBoxPainter(occurrenceBorderColor(editorLooksDark()));
        int count = 0;
        final int maxLine = SearchService.MAX_LINE_CHARS;
        final int maxMarks = 4000;
        int lineStart = 0;
        final int length = text.length();
        while (lineStart <= length && count < maxMarks) {
            int nl = text.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? length : nl;
            if (lineEnd - lineStart <= maxLine) {
                int from = lineStart;
                while (from <= lineEnd - word.length() && count < maxMarks) {
                    int hit = text.indexOf(word, from);
                    if (hit < 0 || hit + word.length() > lineEnd) {
                        break;
                    }
                    int end = hit + word.length();
                    if (isOccurrenceBoundary(text, hit, end)) {
                        try {
                            occurrenceHighlights.add(highlighter.addHighlight(hit, end, painter));
                            count++;
                        } catch (BadLocationException ignored) {
                            // skip
                        }
                    }
                    from = hit + 1;
                }
            }
            if (nl < 0) {
                break;
            }
            lineStart = nl + 1;
        }
        return count;
    }

    private void clearOccurrenceHighlights() {
        occurrenceWord = null;
        clearOccurrenceHighlightMarks();
    }

    private void clearOccurrenceHighlightMarks() {
        Highlighter highlighter = textArea.getHighlighter();
        for (Object tag : occurrenceHighlights) {
            highlighter.removeHighlight(tag);
        }
        occurrenceHighlights.clear();
    }

    private boolean selectionIsWholeWord() {
        int start = textArea.getSelectionStart();
        int end = textArea.getSelectionEnd();
        if (start >= end) {
            return false;
        }
        return isOccurrenceBoundary(textArea.getText(), start, end);
    }

    static boolean isHighlightableWord(String text) {
        if (text == null || text.isEmpty() || text.length() > 256) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (!isWordChar(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isOccurrenceBoundary(String text, int start, int end) {
        if (text == null || start < 0 || end > text.length() || start >= end) {
            return false;
        }
        if (start > 0 && isWordChar(text.charAt(start)) && isWordChar(text.charAt(start - 1))) {
            return false;
        }
        if (end < text.length() && isWordChar(text.charAt(end - 1)) && isWordChar(text.charAt(end))) {
            return false;
        }
        return true;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static Color occurrenceBorderColor(boolean darkEditor) {
        return darkEditor ? new Color(214, 146, 58) : new Color(176, 104, 24);
    }

    private static Pattern compileQuery(String query, boolean matchCase, boolean wholeWord, boolean regex) {
        String patternText = regex ? query : Pattern.quote(query);
        if (wholeWord) {
            patternText = "\\b" + patternText + "\\b";
        }
        int flags = 0;
        if (!matchCase) {
            flags |= Pattern.CASE_INSENSITIVE;
            if (!SearchQuery.isAscii(query)) {
                flags |= Pattern.UNICODE_CASE;
            }
        }
        return Pattern.compile(patternText, flags);
    }

    public JComponent getComponent() {
        return scrollPane;
    }

    public RSyntaxTextArea getTextArea() {
        return textArea;
    }

    public boolean isDirty() {
        return dirty;
    }

    public String getText() {
        return textArea.getText();
    }

    public void setText(String text) {
        textArea.setText(text);
        markDirty();
    }

    public void save() throws IOException {
        if (virtual) {
            dirty = false;
            return;
        }
        Files.createDirectories(file.getParent());
        String editorText = textArea.getText();
        Files.writeString(file, toFileText(editorText), StandardCharsets.UTF_8);
        lastSavedText = editorText;
        dirty = false;
    }

    /** 1-based caret line, or {@code -1} if unknown. */
    public int getCaretLine() {
        try {
            return textArea.getCaretLineNumber() + 1;
        } catch (Exception ignored) {
            return -1;
        }
    }

    public void goTo(int line, int column) {
        try {
            int lineIndex = Math.max(0, line - 1);
            int offset = textArea.getLineStartOffset(lineIndex) + Math.max(0, column - 1);
            textArea.setCaretPosition(Math.min(offset, textArea.getDocument().getLength()));
            markJumpLine(lineIndex);
            java.awt.Rectangle row = textArea.modelToView(textArea.getLineStartOffset(lineIndex));
            if (row != null) {
                java.awt.Rectangle visible = textArea.getVisibleRect();
                row.y = Math.max(0, row.y - visible.height / 3);
                row.height = visible.height / 2;
                textArea.scrollRectToVisible(row);
            }
            textArea.requestFocusInWindow();
        } catch (Exception ignored) {
            // out of range
        }
    }

    private void markJumpLine(int zeroBasedLine) {
        clearJumpHighlight();
        // Follow the editor chrome (syntax theme), not FlatLaf — dark editors need a dark wash.
        Color color = editorLooksDark()
                ? new Color(95, 72, 22)
                : new Color(255, 230, 120);
        try {
            jumpHighlight = textArea.addLineHighlight(zeroBasedLine, color);
        } catch (BadLocationException ignored) {
            jumpHighlight = null;
        }
    }

    private void clearJumpHighlight() {
        if (jumpHighlight == null) {
            return;
        }
        textArea.removeLineHighlight(jumpHighlight);
        jumpHighlight = null;
    }

    public void highlightRange(int line, int startColumn, int endColumn) {
        try {
            int lineIndex = Math.max(0, line - 1);
            int lineStart = textArea.getLineStartOffset(lineIndex);
            int lineEnd = textArea.getLineEndOffset(lineIndex);
            int start = lineStart + Math.max(0, startColumn - 1);
            int end = lineStart + Math.max(0, endColumn - 1);
            start = Math.min(Math.max(start, lineStart), lineEnd);
            end = Math.min(Math.max(end, start), lineEnd);
            markJumpLine(lineIndex);
            textArea.select(start, end);
            java.awt.Rectangle row = textArea.modelToView(lineStart);
            if (row != null) {
                java.awt.Rectangle visible = textArea.getVisibleRect();
                row.y = Math.max(0, row.y - visible.height / 3);
                row.height = visible.height / 2;
                textArea.scrollRectToVisible(row);
            }
            textArea.requestFocusInWindow();
        } catch (Exception ignored) {
            goTo(line, startColumn);
        }
    }

    private void markDirty() {
        dirty = !textArea.getText().equals(lastSavedText);
    }

    /**
     * Match wash must stay darker than light syntax text (and lighter than dark text).
     * Prefer the editor's actual background over FlatLaf, since Syntax Theme can diverge.
     */
    private static Color matchHighlightColor(boolean darkEditor) {
        return darkEditor ? new Color(120, 78, 24) : new Color(255, 214, 120);
    }

    private boolean editorLooksDark() {
        Color bg = textArea.getBackground();
        if (bg == null) {
            return ThemeManager.isDark();
        }
        int luminance = (bg.getRed() * 299 + bg.getGreen() * 587 + bg.getBlue() * 114) / 1000;
        return luminance < 140;
    }

    public void applyEditorTheme() {
        String resource = EditorSyntaxThemes.resolvedResource();
        try (InputStream in = CodeEditorPane.class.getResourceAsStream(resource)) {
            if (in != null) {
                Theme.load(in).apply(textArea);
            }
        } catch (IOException ignored) {
            // keep default
        }
        applyEditorFont();
        if (occurrenceWord != null) {
            highlightOccurrences(occurrenceWord);
        }
        textArea.setHighlightCurrentLine(true);
        textArea.setFadeCurrentLineHighlight(false);
        // Only nudge colors when following the UI theme; explicit themes keep their XML colors.
        if (EditorSyntaxThemes.isAuto()) {
            boolean dark = ThemeManager.isDark();
            textArea.setBackground(dark ? new Color(30, 30, 30) : Color.WHITE);
            textArea.setCurrentLineHighlightColor(dark ? new Color(32, 104, 136) : RowSelection.BACKGROUND);
        }
    }

    public void applyEditorFont() {
        textArea.setFont(EditorFonts.mono());
    }

    private void installFontZoomWheel() {
        // A MouseWheelListener on the text area swallows wheel events so the
        // scroll pane never sees them — forward non-Ctrl wheels back to it.
        MouseWheelListener zoom = e -> {
            if ((e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) == 0) {
                return;
            }
            if (e.getWheelRotation() < 0) {
                EditorFonts.increase();
            } else if (e.getWheelRotation() > 0) {
                EditorFonts.decrease();
            }
            e.consume();
        };
        scrollPane.addMouseWheelListener(zoom);
        textArea.addMouseWheelListener(e -> {
            if ((e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                zoom.mouseWheelMoved(e);
                return;
            }
            MouseWheelEvent forwarded = (MouseWheelEvent) SwingUtilities.convertMouseEvent(
                    textArea, e, scrollPane);
            scrollPane.dispatchEvent(forwarded);
        });
    }

    /** Swing only breaks lines on LF. A leftover CR is invisible here and becomes an extra line in external editors. */
    private void installNewlineFilter() {
        if (textArea.getDocument() instanceof AbstractDocument document) {
            document.setDocumentFilter(new DocumentFilter() {
                @Override
                public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr)
                        throws BadLocationException {
                    super.insertString(fb, offset, normalizeNewlines(string), attr);
                }

                @Override
                public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs)
                        throws BadLocationException {
                    super.replace(fb, offset, length, normalizeNewlines(text), attrs);
                }
            });
        }
    }

    private static String detectLineEnding(String text) {
        int crlf = 0;
        int lf = 0;
        int cr = 0;
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\r') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        crlf++;
                        i++;
                    } else {
                        cr++;
                    }
                } else if (c == '\n') {
                    lf++;
                }
            }
        }
        if (crlf >= lf && crlf >= cr && crlf > 0) {
            return "\r\n";
        }
        if (cr > lf && cr > 0) {
            return "\r";
        }
        if (lf > 0) {
            return "\n";
        }
        return System.lineSeparator();
    }

    private static String normalizeNewlines(String text) {
        if (text == null || text.indexOf('\r') < 0) {
            return text;
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private String toFileText(String editorText) {
        String normalized = normalizeNewlines(editorText);
        if (normalized == null || "\n".equals(lineEnding)) {
            return normalized == null ? "" : normalized;
        }
        return normalized.replace("\n", lineEnding);
    }

    private static String readFileText(Path file) throws IOException {
        String text = SearchService.readText(file);
        return text == null ? "" : text;
    }

    private static String detectSyntax(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".java")) return SyntaxConstants.SYNTAX_STYLE_JAVA;
        if (name.endsWith(".xml") || name.endsWith(".fxml")) return SyntaxConstants.SYNTAX_STYLE_XML;
        if (name.endsWith(".json")) return SyntaxConstants.SYNTAX_STYLE_JSON;
        if (name.endsWith(".js")) return SyntaxConstants.SYNTAX_STYLE_JAVASCRIPT;
        if (name.endsWith(".ts")) return SyntaxConstants.SYNTAX_STYLE_TYPESCRIPT;
        if (name.endsWith(".html") || name.endsWith(".htm") || name.endsWith(".xhtml")) {
            return SyntaxConstants.SYNTAX_STYLE_HTML;
        }
        if (name.endsWith(".css")) return SyntaxConstants.SYNTAX_STYLE_CSS;
        if (name.endsWith(".py")) return SyntaxConstants.SYNTAX_STYLE_PYTHON;
        if (name.endsWith(".md")) return SyntaxConstants.SYNTAX_STYLE_MARKDOWN;
        if (name.endsWith(".yml") || name.endsWith(".yaml")) return SyntaxConstants.SYNTAX_STYLE_YAML;
        if (name.endsWith(".properties")) return SyntaxConstants.SYNTAX_STYLE_PROPERTIES_FILE;
        if (name.endsWith(".sql")) return SyntaxConstants.SYNTAX_STYLE_SQL;
        if (name.endsWith(".sh")) return SyntaxConstants.SYNTAX_STYLE_UNIX_SHELL;
        if (name.endsWith(".c") || name.endsWith(".h")) return SyntaxConstants.SYNTAX_STYLE_C;
        if (name.endsWith(".cpp") || name.endsWith(".hpp")) return SyntaxConstants.SYNTAX_STYLE_CPLUSPLUS;
        if (name.endsWith(".cs")) return SyntaxConstants.SYNTAX_STYLE_CSHARP;
        if (name.endsWith(".go")) return SyntaxConstants.SYNTAX_STYLE_GO;
        if (name.endsWith(".rs")) return SyntaxConstants.SYNTAX_STYLE_RUST;
        return SyntaxConstants.SYNTAX_STYLE_NONE;
    }

    private void installSearchReportCopy() {
        if (searchCopyInstalled) {
            return;
        }
        Action original = textArea.getActionMap().get(DefaultEditorKit.copyAction);
        textArea.getActionMap().put(DefaultEditorKit.copyAction, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (copySearchReportSelection()) {
                    return;
                }
                if (original != null) {
                    original.actionPerformed(e);
                }
            }
        });
        searchCopyInstalled = true;
    }

    /** Copies the Search Editor selection, restoring clipped lines from the full report. */
    private boolean copySearchReportSelection() {
        if (searchReportFull == null || searchReportDisplay == null) {
            return false;
        }
        if (!textArea.getText().equals(searchReportDisplay)) {
            return false;
        }
        int selStart = textArea.getSelectionStart();
        int selEnd = textArea.getSelectionEnd();
        if (selStart == selEnd) {
            return false;
        }
        String expanded = expandSearchReportCopy(searchReportDisplay, searchReportFull, selStart, selEnd);
        if (expanded == null) {
            return false;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(expanded), null);
        return true;
    }

    /**
     * Maps a display selection back onto the full report. Whole display lines copy
     * the original line; a partial selection keeps the visible substring.
     *
     * @return expanded copy text, or {@code null} when line counts do not match
     */
    static String expandSearchReportCopy(String displayed, String full, int selStart, int selEnd) {
        if (displayed == null || full == null) {
            return null;
        }
        int start = Math.max(0, Math.min(selStart, selEnd));
        int end = Math.min(displayed.length(), Math.max(selStart, selEnd));
        if (start >= end) {
            return "";
        }
        String[] displayLines = displayed.split("\n", -1);
        String[] fullLines = full.split("\n", -1);
        if (displayLines.length != fullLines.length) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        int lineStart = 0;
        boolean wrote = false;
        boolean trailingNewline = false;
        for (int i = 0; i < displayLines.length; i++) {
            String displayLine = displayLines[i];
            int lineEnd = lineStart + displayLine.length();
            boolean hasNewline = i < displayLines.length - 1;
            int segmentEnd = hasNewline ? lineEnd + 1 : lineEnd;
            boolean overlaps = end > lineStart && start < segmentEnd;
            if (overlaps) {
                if (wrote) {
                    out.append('\n');
                }
                boolean wholeLine = start <= lineStart && end >= lineEnd;
                if (wholeLine) {
                    out.append(fullLines[i]);
                } else {
                    int from = Math.max(start, lineStart);
                    int to = Math.min(end, lineEnd);
                    if (from < to) {
                        out.append(displayed, from, to);
                    }
                }
                wrote = true;
                trailingNewline = hasNewline && end > lineEnd;
            }
            lineStart = segmentEnd;
        }
        if (wrote && trailingNewline) {
            out.append('\n');
        }
        return out.toString();
    }
}
