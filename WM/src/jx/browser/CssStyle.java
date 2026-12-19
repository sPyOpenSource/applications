package jx.browser;

/** A computed style for a piece of text: what CSS can change in this browser. */
final class CssStyle {
    int textColor = -1;      // -1 = not set by CSS, use the HTML style instead
    int bgColor = -1;        // -1 = not set by CSS
    boolean bold = false;
    boolean italic = false;
    boolean underline = false;
    boolean displayNone = false;

    CssStyle() {
    }
}
