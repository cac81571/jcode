package com.jcode.ui.editor;

import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import javax.swing.text.LayeredHighlighter;
import javax.swing.text.Position;
import javax.swing.text.View;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.Shape;

/**
 * Draws a 1px box around a marked occurrence and leaves the text itself unfilled,
 * so syntax colors stay visible.
 */
final class OccurrenceBoxPainter extends LayeredHighlighter.LayerPainter {

    private final Color border;

    OccurrenceBoxPainter(Color border) {
        this.border = border;
    }

    Color border() {
        return border;
    }

    @Override
    public void paint(java.awt.Graphics g, int offs0, int offs1, Shape bounds, JTextComponent c) {
        // Layered highlights use paintLayer.
    }

    @Override
    public Shape paintLayer(
            Graphics g,
            int p0,
            int p1,
            Shape viewBounds,
            JTextComponent c,
            View view
    ) {
        p1 = Math.min(p1, c.getDocument().getLength());
        if (p0 >= p1) {
            return null;
        }
        try {
            Rectangle box;
            if (p0 == view.getStartOffset() && p1 == view.getEndOffset()) {
                box = viewBounds instanceof Rectangle rect ? rect : viewBounds.getBounds();
            } else {
                Shape shape = view.modelToView(
                        p0, Position.Bias.Forward, p1, Position.Bias.Backward, viewBounds);
                box = shape instanceof Rectangle rect ? rect : shape.getBounds();
            }
            if (box.width <= 0 || box.height <= 0) {
                return box;
            }
            g.setColor(border);
            g.drawRect(box.x, box.y, Math.max(0, box.width - 1), Math.max(0, box.height - 1));
            return box;
        } catch (BadLocationException ignored) {
            return null;
        }
    }
}
