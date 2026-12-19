package jx.browser;

/** One CSS rule: a selector and its declarations. */
final class CssRule {
    /** The selector, e.g. "a", ".warning", "#top", "div p", "*". */
    String selector;
    /** Parallel arrays of declaration names and values. */
    String[] names;
    String[] values;
    int count;

    CssRule(String selector, int capacity) {
        this.selector = selector;
        this.names = new String[capacity];
        this.values = new String[capacity];
    }
}
