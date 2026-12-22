package jx.awt.peer;

import java.awt.Canvas;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import jx.wm.WindowManager;

/**
 * The part of the task bar right of the start button: a button for each window
 * and the time. A click on a button shows the window, a click on the one of the
 * active window minimizes it.
 */
public final class TaskStrip extends Canvas implements MouseListener, MouseMotionListener {

    private static final int CHARWIDTH = 9;
    private static final int CHARHEIGHT = 14;
    private static final int GAP = 4;
    private static final int MAX_BUTTON_WIDTH = 190;
    private static final int PADDING = 8;
    private static final Color ACTIVE_COLOR = new Color(214, 229, 243);

    private final WindowManager wm;
    private final int height;
    private int[] ids = new int[0];
    private String time = "";
    /** The place of the button under the mouse, or -1 */
    private int hover = -1;

    public TaskStrip(WindowManager wm, int height) {
	this.wm = wm;
	this.height = height;
	addMouseListener(this);
	addMouseMotionListener(this);
    }

    /** Shows the time, or whatever text belongs there. */
    public void setTime(String newTime) {
	if (!newTime.equals(time)) {
	    time = newTime;
	    repaint();
	}
    }

    public Dimension getPreferredSize() {
	return new Dimension(200, height);
    }

    public Dimension getMinimumSize() {
	return getPreferredSize();
    }

    /** The room for the window buttons */
    private int listWidth() {
	return getWidth() - (time.length() * CHARWIDTH + 2 * PADDING);
    }

    private int buttonWidth() {
	final int n = ids.length;
	if (n == 0)
	    return MAX_BUTTON_WIDTH;
	final int w = listWidth() / n - GAP;
	return w < MAX_BUTTON_WIDTH ? w : MAX_BUTTON_WIDTH;
    }

    /** The place of the button at x, or -1 */
    private int buttonAt(int x) {
	final int step = buttonWidth() + GAP;
	if (x < 0 || step <= GAP)
	    return -1;
	final int i = x / step;
	return i < ids.length && x % step < step - GAP ? i : -1;
    }

    public void paint(Graphics g) {
	ids = wm.getWindowIds();
	final int active = wm.getActiveWindowId();
	final int w = getWidth();
	final int h = getHeight();
	final int textY = (h - CHARHEIGHT) / 2;
	final int buttonW = buttonWidth();
	final int chars = (buttonW - 2 * PADDING) / CHARWIDTH;
	int x = 0;
	for (int i = 0; i < ids.length && buttonW > 2; i++) {
	    final boolean on = ids[i] == active;
	    FlatPainter.fill(g, x, 0, buttonW + GAP, h, JXColors.normalBgColor);
	    FlatPainter.box(g, x, 2, buttonW, h - 4,
			    on ? ACTIVE_COLOR : i == hover ? JXColors.buttonPressedColor : JXColors.buttonBgColor,
			    on ? JXColors.focusColor : JXColors.borderColor);
	    String title = wm.getWindowTitle(ids[i]);
	    if (title == null)
		title = "";
	    if (title.length() > chars)
		title = chars > 3 ? title.substring(0, chars - 2) + ".." : title.substring(0, chars > 0 ? chars : 0);
	    g.setColor(JXColors.normalTextColor);
	    ((jx.awt.JXGraphics) g).drawJXString(title, x + PADDING, textY);
	    if (on)
		FlatPainter.fill(g, x + 2, h - 5, buttonW - 4, 2, JXColors.accentColor);
	    x += buttonW + GAP;
	}
	FlatPainter.fill(g, x, 0, w - x, h, JXColors.normalBgColor);
	g.setColor(JXColors.normalTextColor);
	((jx.awt.JXGraphics) g).drawJXString(time, w - PADDING - time.length() * CHARWIDTH, textY);
    }

    private void setHover(int i) {
	if (i != hover) {
	    hover = i;
	    repaint();
	}
    }

    public void mousePressed(MouseEvent e) {}

    public void mouseClicked(MouseEvent e) {
	final int i = buttonAt(e.getX());
	if (i >= 0)
	    wm.selectWindow(ids[i]);
    }

    public void mouseReleased(MouseEvent e) {}

    public void mouseEntered(MouseEvent e) {
	setHover(buttonAt(e.getX()));
    }

    public void mouseExited(MouseEvent e) {
	setHover(-1);
    }

    public void mouseMoved(MouseEvent e) {
	setHover(buttonAt(e.getX()));
    }

    public void mouseDragged(MouseEvent e) {}
}
