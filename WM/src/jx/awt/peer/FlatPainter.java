package jx.awt.peer;

import java.awt.Color;
import java.awt.Graphics;

/**
 * Draws the parts of the flat look (in the style of FlatLaf) that the peers
 * share: boxes with rounded corners, plain frames and arrow chevrons.
 *
 * All sizes are the real size in pixels. JXGraphics.fillRect paints one
 * pixel more than its width and height, so fill() here makes up for that.
 */
final class FlatPainter {

    /** Arrow directions for chevron() */
    static final int UP = 0;
    static final int DOWN = 1;
    static final int LEFT = 2;
    static final int RIGHT = 3;

    private FlatPainter() {
    }

    /** Fills exactly w x h pixels. */
    static void fill(Graphics g, int x, int y, int w, int h, Color c) {
	if (w <= 0 || h <= 0 || c == null)
	    return;
	g.setColor(c);
	g.fillRect(x, y, w - 1, h - 1);
    }

    /**
     * A box with rounded corners: filled with fill and outlined with border;
     * either may be null. The four corner pixels are left as they are.
     */
    static void box(Graphics g, int x, int y, int w, int h, Color fill, Color border) {
	if (w < 3 || h < 3) {
	    fill(g, x, y, w, h, fill != null ? fill : border);
	    return;
	}
	if (border == null) {
	    fill(g, x + 1, y, w - 2, h, fill);
	    fill(g, x, y + 1, 1, h - 2, fill);
	    fill(g, x + w - 1, y + 1, 1, h - 2, fill);
	    return;
	}
	fill(g, x + 1, y + 1, w - 2, h - 2, fill);
	fill(g, x + 1, y, w - 2, 1, border);
	fill(g, x + 1, y + h - 1, w - 2, 1, border);
	fill(g, x, y + 1, 1, h - 2, border);
	fill(g, x + w - 1, y + 1, 1, h - 2, border);
    }

    /**
     * A control (button, text field, ...) on the panel background: box()
     * whose corners show the panel color.
     */
    static void control(Graphics g, int x, int y, int w, int h, Color fill, Color border) {
	fill(g, x, y, w, h, JXColors.normalBgColor);
	box(g, x, y, w, h, fill, border);
    }

    /** A control's border: the focus color if it has the focus. */
    static Color border(boolean focus) {
	return focus ? JXColors.focusColor : JXColors.borderColor;
    }

    /** A rectangle with square corners: filled with fill, outlined with border */
    static void frame(Graphics g, int x, int y, int w, int h, Color fill, Color border) {
	fill(g, x, y, w, h, border != null ? border : fill);
	if (border != null)
	    fill(g, x + 1, y + 1, w - 2, h - 2, fill);
    }

    /** A chevron (an open arrow head), two pixels thick, centered at cx, cy */
    static void chevron(Graphics g, int cx, int cy, int direction, Color c) {
	final int s = 3; // half the width of the arrow head
	g.setColor(c);
	for (int t = 0; t < 2; t++) {
	    switch (direction) {
	    case UP:      // tip at the top
		g.drawLine(cx - s, cy + 1 + t, cx, cy - 2 + t);
		g.drawLine(cx, cy - 2 + t, cx + s, cy + 1 + t);
		break;
	    case DOWN:    // tip at the bottom
		g.drawLine(cx - s, cy - 2 + t, cx, cy + 1 + t);
		g.drawLine(cx, cy + 1 + t, cx + s, cy - 2 + t);
		break;
	    case LEFT:    // tip on the left
		g.drawLine(cx + 1 + t, cy - s, cx - 2 + t, cy);
		g.drawLine(cx - 2 + t, cy, cx + 1 + t, cy + s);
		break;
	    default:      // RIGHT: tip on the right
		g.drawLine(cx - 2 + t, cy - s, cx + 1 + t, cy);
		g.drawLine(cx + 1 + t, cy, cx - 2 + t, cy + s);
		break;
	    }
	}
    }

    /**
     * A filled circle of the given diameter at x, y, drawn row by row
     * (JXGraphics has no fillOval). Integer arithmetic only.
     */
    static void disc(Graphics g, int x, int y, int diameter, Color c) {
	for (int row = 0; row < diameter; row++) {
	    // twice the distance of the row's middle from the center
	    int dy = 2 * row + 1 - diameter;
	    int width = isqrt(diameter * diameter - dy * dy);
	    fill(g, x + (diameter - width) / 2, y + row, width, 1, c);
	}
    }

    /** The square root of n, rounded to the nearest integer */
    private static int isqrt(int n) {
	int r = 0;
	while ((r + 1) * (r + 1) <= n)
	    r++;
	// round up if n is nearer to (r + 1)^2: n - r^2 > (r + 1)^2 - n
	return 2 * n > r * r + (r + 1) * (r + 1) ? r + 1 : r;
    }

    /** A check mark in a box of the given size at x, y */
    static void check(Graphics g, int x, int y, int size, Color c) {
	g.setColor(c);
	int x0 = x + size / 5;
	int y0 = y + size / 2;
	int x1 = x + size * 2 / 5;
	int y1 = y + size * 3 / 4 - 1;
	int x2 = x + size * 4 / 5;
	int y2 = y + size / 4;
	for (int t = 0; t < 2; t++) {
	    g.drawLine(x0, y0 + t, x1, y1 + t);
	    g.drawLine(x1, y1 + t, x2, y2 + t);
	}
    }
}
