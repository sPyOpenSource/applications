package jx.wm.decorator;

import jx.devices.fb.*;
import jx.wm.WFontHeight;
import jx.wm.WView;
import jx.wm.WindowFlags;

/**
 * Window borders in a flat look, in the style of FlatLaf: a one pixel
 * outline, a plain title bar with the title on the left and the buttons
 * on the right (to back, zoom, close), and no shading.
 */
public class FlatDecorator extends WindowDecorator {

    // the colors of FlatLaf's light theme
    private static final PixelColor TITLE_ACTIVE = new PixelColor(255, 255, 255, 0);
    private static final PixelColor TITLE_INACTIVE = new PixelColor(242, 242, 242, 0);
    private static final PixelColor TEXT_ACTIVE = new PixelColor(0, 0, 0, 0);
    private static final PixelColor TEXT_INACTIVE = new PixelColor(140, 140, 140, 0);
    private static final PixelColor OUTLINE_ACTIVE = new PixelColor(122, 122, 122, 0);
    private static final PixelColor OUTLINE_INACTIVE = new PixelColor(194, 194, 194, 0);
    private static final PixelColor SEPARATOR = new PixelColor(218, 218, 218, 0);
    private static final PixelColor BUTTON_PRESSED = new PixelColor(204, 204, 204, 0);
    private static final PixelColor CLOSE_PRESSED = new PixelColor(232, 17, 35, 0);
    private static final PixelColor ICON_ON_RED = new PixelColor(255, 255, 255, 0);

    /** Width of the left, right and bottom border, outline included */
    private static final int SIDE = 4;
    /** The edge in which the mouse resizes the window */
    private static final int GRIP = 4;

    private final WFontHeight fontHeight = new WFontHeight();
    private final PixelRect bounds = new PixelRect();
    private final WindowFlags flags;
    private String title = "";

    private final PixelRect closeRect = new PixelRect();
    private final PixelRect zoomRect = new PixelRect();
    private final PixelRect depthRect = new PixelRect();
    private final PixelRect dragRect = new PixelRect();

    private int left;
    private int top;
    private int right;
    private int bottom;

    private boolean focus;
    private boolean closePressed;
    private boolean zoomPressed;
    private boolean depthPressed;

    public FlatDecorator(WView view, WindowFlags windowFlags) {
        super(view);
        flags = new WindowFlags(windowFlags);
        view.getFontHeight(fontHeight);
        calculateBorderSizes();
    }

    private boolean has(int flag) {
        return (flags.getValue() & flag) != 0;
    }

    private void calculateBorderSizes() {
        if (has(WindowFlags.WND_NO_BORDER)) {
            left = right = top = bottom = 0;
            return;
        }
        final int noTitle = WindowFlags.WND_NOT_MOVABLE | WindowFlags.WND_NOT_CLOSABLE
                | WindowFlags.WND_NOT_ZOOMABLE | WindowFlags.WND_NOT_MINIMIZABLE;
        if ((flags.getValue() & noTitle) == noTitle) {
            top = SIDE;
        } else {
            top = fontHeight.nAscender + fontHeight.nDescender + 12;
        }
        left = right = bottom = SIDE;
    }

    @Override
    public int hitTest(PixelPoint p) {
        final boolean atLeft = p.m_nX < GRIP;
        final boolean atRight = p.m_nX > bounds.m_nX1 - GRIP;
        final boolean atTop = p.m_nY < GRIP;
        final boolean atBottom = p.m_nY > bounds.m_nY1 - GRIP;
        if (atLeft) {
            return atTop ? HIT_SIZE_LT : atBottom ? HIT_SIZE_LB : HIT_SIZE_LEFT;
        }
        if (atRight) {
            return atTop ? HIT_SIZE_RT : atBottom ? HIT_SIZE_RB : HIT_SIZE_RIGHT;
        }
        if (atTop) {
            return HIT_SIZE_TOP;
        }
        if (atBottom) {
            return HIT_SIZE_BOTTOM;
        }
        if (closeRect.intersects(p)) {
            return HIT_CLOSE;
        }
        if (zoomRect.intersects(p)) {
            return HIT_ZOOM;
        }
        if (depthRect.intersects(p)) {
            return HIT_DEPTH;
        }
        if (dragRect.intersects(p)) {
            return HIT_DRAG;
        }
        return HIT_NONE;
    }

    @Override
    public void frameSized(PixelRect frame) {
        final int dx = frame.width() - bounds.width();
        final int dy = frame.height() - bounds.height();
        final int oldButtons = firstButtonX();
        bounds.setTo(frame.bounds());
        layout();
        if (dx != 0) {
            // the buttons and the right border moved
            PixelRect damage = new PixelRect(bounds);
            damage.m_nX0 = Math.min(oldButtons, firstButtonX()) - 2;
            getView().invalidate(damage);
        }
        if (dy != 0) {
            PixelRect damage = new PixelRect(bounds);
            damage.m_nY0 = damage.m_nY1 - Math.max(bottom, bottom + dy) - 1;
            getView().invalidate(damage);
        }
    }

    /** The left edge of the leftmost button */
    private int firstButtonX() {
        return Math.min(depthRect.m_nX0, Math.min(zoomRect.m_nX0, closeRect.m_nX0));
    }

    @Override
    public PixelRect getBorderSize() {
        return new PixelRect(left, top, right, bottom);
    }

    @Override
    public PixelPoint getMinimumSize() {
        final int buttons = closeRect.width() + zoomRect.width() + depthRect.width();
        return new PixelPoint(Math.max(buttons + 40, left + right), top + bottom);
    }

    @Override
    public void setTitle(String newTitle) {
        title = newTitle != null ? newTitle : "";
        render(bounds);
    }

    @Override
    public void setFlags(WindowFlags newFlags) {
        flags.setValue(newFlags.getValue());
        calculateBorderSizes();
        getView().invalidate();
        layout();
        render(bounds);
    }

    @Override
    public void fontChanged() {
        getView().getFontHeight(fontHeight);
        calculateBorderSizes();
        getView().invalidate();
        layout();
    }

    @Override
    public void setWindowFlags(WindowFlags newFlags) {
        flags.setValue(newFlags.getValue());
    }

    @Override
    public void setFocusState(boolean hasFocus) {
        focus = hasFocus;
        render(bounds);
    }

    @Override
    public void setCloseButtonState(boolean pushed) {
        closePressed = pushed;
        render(closeRect);
    }

    @Override
    public void setZoomButtonState(boolean pushed) {
        zoomPressed = pushed;
        render(zoomRect);
    }

    @Override
    public void setDepthButtonState(boolean pushed) {
        depthPressed = pushed;
        render(depthRect);
    }

    /** Puts the buttons at the right end of the title bar: to back, zoom, close */
    private void layout() {
        final int w = top + top / 2; // button width
        int x = bounds.m_nX1;        // right edge of the next button
        x = place(closeRect, x, has(WindowFlags.WND_NOT_CLOSABLE) ? 0 : w);
        x = place(zoomRect, x, has(WindowFlags.WND_NOT_ZOOMABLE) ? 0 : w);
        x = place(depthRect, x, has(WindowFlags.WND_NOT_MINIMIZABLE) ? 0 : w);
        dragRect.m_nX0 = 0;
        dragRect.m_nX1 = x;
        dragRect.m_nY0 = 0;
        dragRect.m_nY1 = top - 1;
    }

    /** Places a button of width w left of x; returns its left edge */
    private int place(PixelRect r, int x, int w) {
        r.m_nY0 = 1;
        r.m_nY1 = top - 2;
        if (w == 0) { // no button: an empty rectangle that is never hit
            r.m_nX0 = x;
            r.m_nX1 = x - 1;
            return x;
        }
        r.m_nX1 = x - 1;
        r.m_nX0 = x - w;
        return r.m_nX0;
    }

    @Override
    public void render(PixelRect update) {
        if (has(WindowFlags.WND_NO_BORDER)) {
            return;
        }
        final WView view = getView();
        final PixelRect o = view.getBounds();
        final PixelColor bar = focus ? TITLE_ACTIVE : TITLE_INACTIVE;

        // outline, then the border and the title bar in the title color
        view.drawRect(o, focus ? OUTLINE_ACTIVE : OUTLINE_INACTIVE);
        view.fillRect(new PixelRect(o.m_nX0 + 1, o.m_nY0 + 1, o.m_nX1 - 1, o.m_nY0 + top - 2), bar);
        view.fillRect(new PixelRect(o.m_nX0 + 1, o.m_nY0 + top - 1, o.m_nX1 - 1, o.m_nY0 + top - 1),
                top > SIDE ? SEPARATOR : bar);
        view.fillRect(new PixelRect(o.m_nX0 + 1, o.m_nY0 + top, o.m_nX0 + left - 1, o.m_nY1 - 1), bar);
        view.fillRect(new PixelRect(o.m_nX1 - right + 1, o.m_nY0 + top, o.m_nX1 - 1, o.m_nY1 - 1), bar);
        view.fillRect(new PixelRect(o.m_nX0 + 1, o.m_nY1 - bottom + 1, o.m_nX1 - 1, o.m_nY1 - 1), bar);

        if (top <= SIDE) {
            return; // no title bar
        }
        if (!has(WindowFlags.WND_NOT_MOVABLE)) {
            // the title, cut off before the buttons
            final int textH = fontHeight.nAscender + fontHeight.nDescender;
            final int room = dragRect.m_nX1 - 10 - 8;
            String shown = title;
            if (view.getStringWidth(shown) > room) {
                // drop characters until the rest and "..." fit
                int n = shown.length();
                while (n > 0 && view.getStringWidth(shown.substring(0, n) + "...") > room) {
                    n--;
                }
                shown = n > 0 ? shown.substring(0, n) + "..." : "";
            }
            view.setFgColor(focus ? TEXT_ACTIVE : TEXT_INACTIVE);
            view.setBgColor(bar);
            view.movePenTo(10, (top - textH) / 2);
            view.drawString(shown, -1);
        }
        if (!has(WindowFlags.WND_NOT_MINIMIZABLE)) {
            drawDepth(depthRect, bar, depthPressed);
        }
        if (!has(WindowFlags.WND_NOT_ZOOMABLE)) {
            drawZoom(zoomRect, bar, zoomPressed);
        }
        if (!has(WindowFlags.WND_NOT_CLOSABLE)) {
            drawClose(closeRect, bar, closePressed);
        }
    }

    /** Size of the button icons */
    private int iconSize() {
        return Math.max(7, (fontHeight.nAscender + fontHeight.nDescender) * 2 / 3) | 1;
    }

    private PixelColor iconColor() {
        return focus ? TEXT_ACTIVE : TEXT_INACTIVE;
    }

    /** "×" */
    private void drawClose(PixelRect r, PixelColor bar, boolean pressed) {
        final WView view = getView();
        view.fillRect(r, pressed ? CLOSE_PRESSED : bar);
        final int s = iconSize() - 1;
        final int x = r.m_nX0 + (r.width() - s) / 2;
        final int y = r.m_nY0 + (r.height() - s) / 2;
        view.setFgColor(pressed ? ICON_ON_RED : iconColor());
        line(view, x, y, x + s, y + s);
        line(view, x + 1, y, x + s, y + s - 1);
        line(view, x + s, y, x, y + s);
        line(view, x + s - 1, y, x, y + s - 1);
    }

    /** "□" */
    private void drawZoom(PixelRect r, PixelColor bar, boolean pressed) {
        final WView view = getView();
        view.fillRect(r, pressed ? BUTTON_PRESSED : bar);
        final int s = iconSize() - 1;
        final int x = r.m_nX0 + (r.width() - s) / 2;
        final int y = r.m_nY0 + (r.height() - s) / 2;
        view.drawRect(new PixelRect(x, y, x + s, y + s), iconColor());
        view.drawRect(new PixelRect(x, y + 1, x + s, y + 1), iconColor()); // thicker top edge
    }

    /** Two overlapping squares: put the window behind the others */
    private void drawDepth(PixelRect r, PixelColor bar, boolean pressed) {
        final WView view = getView();
        final PixelColor fill = pressed ? BUTTON_PRESSED : bar;
        view.fillRect(r, fill);
        final int s = iconSize() - 3;
        final int x = r.m_nX0 + (r.width() - s - 2) / 2;
        final int y = r.m_nY0 + (r.height() - s - 2) / 2;
        // the square behind, then the one in front over it
        view.drawRect(new PixelRect(x + 2, y, x + s + 2, y + s), iconColor());
        view.fillRect(new PixelRect(x, y + 2, x + s, y + s + 2), fill);
        view.drawRect(new PixelRect(x, y + 2, x + s, y + s + 2), iconColor());
    }

    private static void line(WView view, int x0, int y0, int x1, int y1) {
        view.movePenTo(x0, y0);
        view.drawLine(x1, y1);
    }
}
