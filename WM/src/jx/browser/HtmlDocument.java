package jx.browser;

import java.util.ArrayList;

import jx.zero.Debug;

/**
 * A web page for the browser: a tolerant HTML parser and a layout in lines of
 * a fixed width font.
 *
 * The parser turns the page into a flat list of items (words, spaces, line
 * breaks, paragraphs, rules) with their style; layout() wraps them into lines
 * for a given number of columns. It knows the tags that matter for reading a
 * page: headings, paragraphs, line breaks, bold, links, lists, block quotes,
 * preformatted text, rules, tables (cells side by side) and image alt texts.
 * Scripts and style sheets are skipped.
 */
final class HtmlDocument {

    private static final boolean debug = false;

    // Styles of a piece of text
    static final int BOLD = 1;
    static final int ITALIC = 2;
    static final int UNDERLINE = 4;
    static final int LINK = 8;
    static final int HEADING = 16;
    static final int CODE = 32;
    static final int BUTTON = 64;
    static final int FIELD = 128;

    // Kinds of items
    private static final int WORD = 0;
    private static final int SPACE = 1;
    private static final int NEWLINE = 2;   // end the line if something is on it
    private static final int BREAK = 3;     // end the line, also an empty one (<br>)
    private static final int PARAGRAPH = 4; // an empty line before the next text
    private static final int RULE = 5;
    static final int IMAGE = 6;

    static final class Item {
        int kind;
        String text;
        int style;
        String href;
        int indent;
        CssStyle css;          // computed CSS style for this item
        String[] elementPath;  // ancestor chain: tags from root to this item
        boolean isHmx;         // this item is inside an htmx element (hx-get)
        String hmxTarget;      // hx-target value for swap
        String hmxSwap;        // hx-swap value for swap
        String hmxTrigger;     // hx-trigger value (click, load, ...)
        String imageSrc;
        String imageAlt;
        int imageWidth;
        int imageHeight;
        ImageResource image;
        FormField field;
    }

    // One open element while parsing: tag, id and classes for CSS matching
    private static final class Elem {
        String tag;
        String id;
        String classes; // space-separated class names

        /** A selector fragment like "div#main.warning" for matching. */
        String fragment() {
            StringBuilder b = new StringBuilder();
            b.append(tag);
            if (id != null && id.length() > 0) {
                b.append('#').append(id);
            }
            if (classes != null) {
                // Split by hand: String.split() uses the regex classes, whose
                // loading is not implemented in JX (Error: NOT IMPLEMENTED).
                int start = 0;
                for (int i = 0; i <= classes.length(); i++) {
                    if (i == classes.length() || isCssSpace(classes.charAt(i))) {
                        if (i > start) {
                            b.append('.').append(classes.substring(start, i));
                        }
                        start = i + 1;
                    }
                }
            }
            return b.toString();
        }
    }

    // CSS rules gathered from <style> blocks and linked stylesheets
    private CssRule[] rules = new CssRule[0];
    // The stack of open elements while parsing
    private final ArrayList elementStack = new ArrayList();
    // htmx stacks: parallel to elementStack, one entry per open element
    private final ArrayList hmxUrls = new ArrayList();    // hx-get URL or null
    private final ArrayList hmxTargets = new ArrayList(); // hx-target or null
    private final ArrayList hmxSwaps = new ArrayList();   // hx-swap or null
    private final ArrayList hmxTriggers = new ArrayList();// hx-trigger or null
    // Text collected inside a <style> block
    private StringBuilder styleText;

    /** A piece of text on a line, starting at a column */
    static final class Run {
        int col;
        String text;
        int style;
        String href;
        CssStyle css;
        boolean isHmx;
        String hmxTarget;
        String hmxSwap;
        String hmxTrigger;
        FormField field;
        int fieldOffset;
    }

    /** A line of the laid out page */
    static final class Line {
        Run[] runs;
        boolean rule;
        int height = 16;
        int width;
        ImageResource image;
        String href;
        boolean isHmx;
        String hmxTarget;
        String hmxSwap;
        String hmxTrigger;
    }

    private String title = "";
    private boolean error;
    private final ArrayList items = new ArrayList();
    private final ArrayList forms = new ArrayList();
    private final ArrayList formStack = new ArrayList();
    private final ArrayList buttonStack = new ArrayList();

    private static final class ButtonState {
        int itemStart;
        FormField field;
    }

    private Line[] lines = new Line[0];
    private int columns = -1;
    private int contentWidth = -1;
    private boolean layoutDirty = true;

    // Parser state
    private int bold, italic, underline, heading, code, pre;
    private int indent;
    private final ArrayList links = new ArrayList();
    private final ArrayList lists = new ArrayList(); // int[]{ordered ? 1 : 0, next number}
    private boolean cellInRow;

    private HtmlDocument() {
    }

    /** All forms in the document, in parse order. */
    ArrayList getForms() {
        return forms;
    }

    private Form currentForm() {
        for (int i = formStack.size() - 1; i >= 0; i--) {
            final Form f = (Form) formStack.get(i);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    /** Parses a page; plain text is shown as it is */
    static HtmlDocument parse(String source, boolean plainText) {
        return parse(source, plainText, new CssRule[0]);
    }

    /** Parses a page with CSS rules; plain text is shown as it is */
    static HtmlDocument parse(String source, boolean plainText, CssRule[] cssRules) {
        final HtmlDocument doc = new HtmlDocument();
        doc.rules = cssRules;
        if (plainText) {
            doc.pre = 1;
            doc.text(source);
        } else {
            doc.parseHtml(source);
        }
        return doc;
    }

    /** A page with a heading and a message, for errors */
    static HtmlDocument message(String heading, String text) {
        final HtmlDocument doc = new HtmlDocument();
        doc.error = true;
        doc.title = heading;
        doc.heading++;
        doc.bold++;
        doc.text(heading);
        doc.bold--;
        doc.heading--;
        doc.add(PARAGRAPH, null);
        doc.text(text);
        return doc;
    }

    /** Is this the message about a page that could not be shown? */
    boolean isError() {
        return error;
    }

    String getTitle() {
        return title;
    }

    /** The lines for a width in columns and available pixel width inside the page margins. */
    Line[] layout(int cols, int contentWidthPx) {
        if (cols < 10) {
            cols = 10;
        }
        if (contentWidthPx < 1) {
            contentWidthPx = 1;
        }
        if (layoutDirty || cols != columns || contentWidthPx != contentWidth) {
            lines = wrap(cols, contentWidthPx);
            columns = cols;
            contentWidth = contentWidthPx;
            layoutDirty = false;
        }
        return lines;
    }

    /** Force the next layout() to recompute lines (image state or content changes). */
    void invalidateLayout() {
        layoutDirty = true;
    }

    // ---------------------------------------------------------------- parser

    private void parseHtml(String s) {
        final int n = s.length();
        int i = 0;
        while (i < n) {
            final char c = s.charAt(i);
            if (c != '<') {
                int j = s.indexOf('<', i);
                if (j < 0) {
                    j = n;
                }
                text(decodeEntities(s.substring(i, j)));
                i = j;
                continue;
            }
            if (s.startsWith("<!--", i)) {
                final int end = s.indexOf("-->", i + 4);
                i = end < 0 ? n : end + 3;
                continue;
            }
            final int end = s.indexOf('>', i);
            if (end < 0) {
                // A '<' that starts no tag
                text("<");
                i++;
                continue;
            }
            final String tag = s.substring(i + 1, end);
            i = end + 1;
            if (tag.length() == 0 || tag.charAt(0) == '!' || tag.charAt(0) == '?') {
                continue;
            }
            final boolean closing = tag.charAt(0) == '/';
            final String name = tagName(tag, closing ? 1 : 0);
            if (name.length() == 0) {
                text("<" + tag + ">");
                continue;
            }
            if (!closing && name.equals("script")) {
                i = skipTo(s, i, "</" + name);
                continue;
            }
            if (!closing && name.equals("style")) {
                // Capture everything up to the closing </style> tag
                final int close = indexIgnoreCase(s, i, "</style");
                if (close >= 0) {
                    styleText = new StringBuilder(s.substring(i, close));
                    i = skipTo(s, i, "</style");
                } else {
                    styleText = new StringBuilder(s.substring(i));
                    i = n;
                }
                continue;
            }
            if (!closing && name.equals("link")) {
                continue;
            }
            if (!closing && name.equals("title")) {
                final int close = indexIgnoreCase(s, i, "</title");
                title = collapse(decodeEntities(s.substring(i, close)));
                i = skipTo(s, i, "</title");
                continue;
            }
            if (closing) {
                endTag(name);
            } else {
                startTag(name, tag);
            }
        }
        // Apply CSS from <style> blocks found in this page
        if (styleText != null && styleText.length() > 0) {
            CssRule[] styleRules = CssParser.parse(styleText.toString());
            rules = concat(rules, styleRules);
            if (debug) {
                Debug.out.println("HtmlDocument: parsed " + styleRules.length
                    + " CSS rules from <style> block; total now " + rules.length);
            }
        }
    }

    /** Append b after a. */
    private static CssRule[] concat(CssRule[] a, CssRule[] b) {
        CssRule[] out = new CssRule[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** The position after the '>' that follows "end" (case ignored), or the end of s */
    private static int skipTo(String s, int from, String end) {
        final int at = indexIgnoreCase(s, from, end);
        final int gt = s.indexOf('>', at);
        return gt < 0 ? s.length() : gt + 1;
    }

    /** The position of "what" in s from "from" on, case ignored; the end of s if it is not there */
    private static int indexIgnoreCase(String s, int from, String what) {
        final int n = s.length();
        final int len = what.length();
        for (int i = from; i + len <= n; i++) {
            if (s.regionMatches(true, i, what, 0, len)) {
                return i;
            }
        }
        return n;
    }

    private static String tagName(String tag, int start) {
        int i = start;
        while (i < tag.length() && isNameChar(tag.charAt(i))) {
            i++;
        }
        return tag.substring(start, i).toLowerCase();
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    /** Whitespace between CSS class names (no regex, JX has no regex support). */
    private static boolean isCssSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private void startTag(String name, String tag) {
        // Push this element so CSS can match against the ancestor chain
        final Elem elem = new Elem();
        elem.tag = name;
        elem.id = attribute(tag, "id");
        elem.classes = attribute(tag, "class");
        elementStack.add(elem);

        // --- htmx attributes ---
        final String hxGet = attribute(tag, "hx-get");
        final String hxTarget = attribute(tag, "hx-target");
        final String hxSwap = attribute(tag, "hx-swap");
        final String hxTrigger = attribute(tag, "hx-trigger");
        final boolean hxBoost = "true".equalsIgnoreCase(attribute(tag, "hx-boost"));

        String hmxUrl = null;
        String hmxTgt = null;
        String hmxSwp = null;
        String hmxTrg = null;
        if (hxGet != null || hxTarget != null || hxBoost || "load".equalsIgnoreCase(hxTrigger)) {
            hmxUrl = hxGet != null ? decodeEntities(hxGet.trim()) : null;
            hmxTgt = hxTarget != null ? hxTarget.trim() : null;
            hmxSwp = hxSwap != null ? hxSwap.trim() : "innerHTML";
            hmxTrg = hxTrigger != null ? hxTrigger.trim() : "click";
        }
        hmxUrls.add(hmxUrl);
        hmxTargets.add(hmxTgt);
        hmxSwaps.add(hmxSwp);
        hmxTriggers.add(hmxTrg);

        if (name.equals("form")) {
            if (currentForm() == null) {
                final String action = attribute(tag, "action");
                final String method = attribute(tag, "method");
                final Form form = new Form(
                    action != null ? decodeEntities(action.trim()) : "",
                    method != null ? decodeEntities(method.trim()) : "get");
                forms.add(form);
                formStack.add(form);
            } else {
                formStack.add(null);
            }
        }

        if (name.equals("br")) {
            add(BREAK, null);
        } else if (name.equals("p") || name.equals("table") || name.equals("dl") || name.equals("form")) {
            add(PARAGRAPH, null);
        } else if (isHeading(name)) {
            add(PARAGRAPH, null);
            heading++;
            bold++;
        } else if (name.equals("div") || name.equals("section") || name.equals("article")
                || name.equals("header") || name.equals("footer") || name.equals("nav")
                || name.equals("main") || name.equals("center") || name.equals("address")
                || name.equals("figure") || name.equals("dt") || name.equals("caption")) {
            add(NEWLINE, null);
        } else if (name.equals("tr")) {
            add(NEWLINE, null);
            cellInRow = false;
        } else if (name.equals("td") || name.equals("th")) {
            if (cellInRow) {
                add(SPACE, null);
                word("|");
                add(SPACE, null);
            }
            cellInRow = true;
            if (name.equals("th")) {
                bold++;
            }
        } else if (name.equals("dd")) {
            add(NEWLINE, null);
            indent += 4;
        } else if (name.equals("ul") || name.equals("ol")) {
            add(lists.isEmpty() ? PARAGRAPH : NEWLINE, null);
            int first = 1;
            if (name.equals("ol")) {
                final String start = attribute(tag, "start");
                if (start != null) {
                    first = toInt(start, 1);
                }
            }
            lists.add(new int[]{name.equals("ol") ? 1 : 0, first});
            indent += 4;
        } else if (name.equals("li")) {
            add(NEWLINE, null);
            String marker = "*";
            if (!lists.isEmpty()) {
                final int[] list = (int[]) lists.get(lists.size() - 1);
                if (list[0] == 1) {
                    marker = list[1] + ".";
                    list[1]++;
                }
            }
            // The marker hangs to the left of the item's text
            final int saved = indent;
            indent = Math.max(0, indent - marker.length() - 1);
            word(marker);
            indent = saved;
            add(SPACE, null);
        } else if (name.equals("blockquote")) {
            add(PARAGRAPH, null);
            indent += 4;
        } else if (name.equals("pre")) {
            add(PARAGRAPH, null);
            pre++;
        } else if (name.equals("hr")) {
            add(RULE, null);
        } else if (name.equals("b") || name.equals("strong")) {
            bold++;
        } else if (name.equals("i") || name.equals("em") || name.equals("cite")) {
            italic++;
        } else if (name.equals("u") || name.equals("ins")) {
            underline++;
        } else if (name.equals("code") || name.equals("tt") || name.equals("kbd") || name.equals("samp")) {
            code++;
        } else if (name.equals("a")) {
            final String href = attribute(tag, "href");
            links.add(href == null ? "" : decodeEntities(href.trim()));
        } else if (name.equals("img")) {
            final String altAttr = attribute(tag, "alt");
            final String src = attribute(tag, "src");
            final String alt = altAttr != null ? collapse(decodeEntities(altAttr)) : "";
            add(IMAGE, alt.length() > 0 ? "[" + alt + "]" : "[image]");
            final Item item = (Item) items.get(items.size() - 1);
            item.imageSrc = src != null ? decodeEntities(src).trim() : "";
            item.imageAlt = alt;
            item.imageWidth = parseDimension(attribute(tag, "width"));
            item.imageHeight = parseDimension(attribute(tag, "height"));
        } else if (name.equals("input")) {
            final String typeAttr = attribute(tag, "type");
            final String type = typeAttr == null ? "text" : decodeEntities(typeAttr).trim().toLowerCase();
            final String rawName = attribute(tag, "name");
            final String rawValue = attribute(tag, "value");
            final String fieldName = rawName != null ? decodeEntities(rawName) : "";
            final String value = rawValue != null ? decodeEntities(rawValue) : "";
            final Form form = currentForm();
            if (type.equals("hidden")) {
                if (form != null) {
                    form.addField(FormField.HIDDEN, fieldName, value, "");
                }
            } else if (type.equals("text")) {
                if (form != null) {
                    final FormField field = form.addField(FormField.TEXT, fieldName, value, "");
                    add(WORD, field.displayText(), FIELD);
                    ((Item) items.get(items.size() - 1)).field = field;
                } else {
                    word("[" + (rawValue != null ? value : "text") + "]");
                }
            } else if (type.equals("submit")) {
                final String label = value.length() > 0 ? value : "Submit";
                if (form != null) {
                    final FormField field = form.addField(FormField.SUBMIT, fieldName, label, label);
                    add(WORD, label, BUTTON);
                    ((Item) items.get(items.size() - 1)).field = field;
                } else {
                    word("[" + label + "]");
                }
            } else {
                word("[" + (rawValue != null ? value : type) + "]");
            }
        } else if (name.equals("button")) {
            final String typeAttr = attribute(tag, "type");
            final String type = typeAttr == null ? "submit" : decodeEntities(typeAttr).trim().toLowerCase();
            final Form form = currentForm();
            FormField field = null;
            if (form != null && type.equals("submit")) {
                final String rawName = attribute(tag, "name");
                final String rawValue = attribute(tag, "value");
                final String fieldName = rawName != null ? decodeEntities(rawName) : "";
                final String value = rawValue != null ? decodeEntities(rawValue) : "";
                field = form.addField(FormField.SUBMIT, fieldName, value, "");
            }
            final ButtonState state = new ButtonState();
            state.itemStart = items.size();
            state.field = field;
            buttonStack.add(state);
        } else if (name.equals("span") || name.equals("html") || name.equals("head")
                || name.equals("body") || name.equals("small") || name.equals("sub")
                || name.equals("sup") || name.equals("mark")) {
            // Inline or structural element: no layout effect, but stays on the
            // element stack for CSS matching.
        }
    }

    private void finishButton() {
        if (buttonStack.isEmpty()) {
            return;
        }
        final ButtonState state = (ButtonState) buttonStack.remove(buttonStack.size() - 1);
        final StringBuffer text = new StringBuffer();
        for (int i = state.itemStart; i < items.size(); i++) {
            final Item item = (Item) items.get(i);
            if (item.kind == WORD && item.text != null) {
                text.append(item.text);
            } else if (item.kind == SPACE || item.kind == BREAK || item.kind == NEWLINE) {
                text.append(' ');
            }
        }
        while (items.size() > state.itemStart) {
            items.remove(items.size() - 1);
        }
        String label = collapse(text.toString());
        if (label.length() == 0 && state.field != null) {
            label = "Submit";
        }
        if (state.field != null) {
            state.field.label = label;
            add(WORD, label, BUTTON);
            ((Item) items.get(items.size() - 1)).field = state.field;
        } else if (label.length() > 0) {
            add(WORD, label, BUTTON);
        } else {
            add(WORD, "", BUTTON);
        }
    }

    private void endTag(String name) {
        // <script> and <style> were never pushed onto the stack, so don't pop them
        if (name.equals("script") || name.equals("style")) {
            return;
        }
        if (name.equals("form") && !formStack.isEmpty()) {
            formStack.remove(formStack.size() - 1);
        }
        if (name.equals("button")) {
            finishButton();
            add(PARAGRAPH, null);
        } else if (name.equals("p") || name.equals("table") || name.equals("dl")
                || name.equals("form")) {
            add(PARAGRAPH, null);
        } else if (isHeading(name)) {
            heading = Math.max(0, heading - 1);
            bold = Math.max(0, bold - 1);
            add(PARAGRAPH, null);
        } else if (name.equals("div") || name.equals("section") || name.equals("article")
                || name.equals("header") || name.equals("footer") || name.equals("nav")
                || name.equals("main") || name.equals("center") || name.equals("address")
                || name.equals("figure") || name.equals("tr") || name.equals("li")
                || name.equals("dt") || name.equals("caption")) {
            add(NEWLINE, null);
        } else if (name.equals("th")) {
            bold = Math.max(0, bold - 1);
        } else if (name.equals("dd")) {
            indent = Math.max(0, indent - 4);
            add(NEWLINE, null);
        } else if (name.equals("ul") || name.equals("ol")) {
            if (!lists.isEmpty()) {
                lists.remove(lists.size() - 1);
            }
            indent = Math.max(0, indent - 4);
            add(lists.isEmpty() ? PARAGRAPH : NEWLINE, null);
        } else if (name.equals("blockquote")) {
            indent = Math.max(0, indent - 4);
            add(PARAGRAPH, null);
        } else if (name.equals("pre")) {
            pre = Math.max(0, pre - 1);
            add(PARAGRAPH, null);
        } else if (name.equals("b") || name.equals("strong")) {
            bold = Math.max(0, bold - 1);
        } else if (name.equals("i") || name.equals("em") || name.equals("cite")) {
            italic = Math.max(0, italic - 1);
        } else if (name.equals("u") || name.equals("ins")) {
            underline = Math.max(0, underline - 1);
        } else if (name.equals("code") || name.equals("tt") || name.equals("kbd") || name.equals("samp")) {
            code = Math.max(0, code - 1);
        } else if (name.equals("a")) {
            if (!links.isEmpty()) {
                links.remove(links.size() - 1);
            }
        }
        // Pop this element from the stack
        if (!elementStack.isEmpty()) {
            elementStack.remove(elementStack.size() - 1);
        }
        // Pop htmx stacks
        if (!hmxUrls.isEmpty()) {
            hmxUrls.remove(hmxUrls.size() - 1);
            hmxTargets.remove(hmxTargets.size() - 1);
            hmxSwaps.remove(hmxSwaps.size() - 1);
            hmxTriggers.remove(hmxTriggers.size() - 1);
        }
    }

    // ---------------------------------------------------------------- htmx

    /** Find [first, last] item indices belonging to an element with the given id,
     *  or null if no such element. Items are contiguous in the flat list. */
    int[] findItemsRangeById(String id) {
        int first = -1;
        int last = -1;
        for (int k = 0; k < items.size(); k++) {
            Item item = (Item) items.get(k);
            if (item.elementPath != null) {
                boolean found = false;
                for (String frag : item.elementPath) {
                    int hash = frag.indexOf('#');
                    if (hash >= 0) {
                        int end = hash + 1;
                        while (end < frag.length() && frag.charAt(end) != '.') {
                            end++;
                        }
                        String fragId = frag.substring(hash + 1, end);
                        if (fragId.equals(id)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (found) {
                    if (first < 0) {
                        first = k;
                    }
                    last = k;
                }
            }
        }
        if (first < 0) {
            return null;
        }
        return new int[]{first, last};
    }

    /** Returns the items vector (for htmx swap from another document). */
    ArrayList getItems() {
        return items;
    }

    /** Replace items in [first, last] inclusive with the given new items. */
    void replaceRange(int first, int last, ArrayList newItems) {
        // Remove old items, from highest index down so indices stay valid
        for (int k = last; k >= first; k--) {
            items.remove(k);
        }
        // Insert new items at first
        for (int k = 0; k < newItems.size(); k++) {
            items.add(first + k, newItems.get(k));
        }
        layoutDirty = true;
    }

    private static boolean isHeading(String name) {
        return name.length() == 2 && name.charAt(0) == 'h' && name.charAt(1) >= '1' && name.charAt(1) <= '6';
    }

    /** The value of an attribute in a tag, or null */
    static String attribute(String tag, String name) {
        final int n = tag.length();
        int i = 0;
        // Skip the tag name
        while (i < n && isNameChar(tag.charAt(i))) {
            i++;
        }
        while (i < n) {
            while (i < n && !isNameChar(tag.charAt(i))) {
                i++;
            }
            final int start = i;
            while (i < n && (isNameChar(tag.charAt(i)) || tag.charAt(i) == '-' || tag.charAt(i) == ':')) {
                i++;
            }
            final String attr = tag.substring(start, i);
            while (i < n && tag.charAt(i) == ' ') {
                i++;
            }
            String value = null;
            if (i < n && tag.charAt(i) == '=') {
                i++;
                while (i < n && tag.charAt(i) == ' ') {
                    i++;
                }
                if (i < n && (tag.charAt(i) == '"' || tag.charAt(i) == '\'')) {
                    final char quote = tag.charAt(i);
                    int end = tag.indexOf(quote, i + 1);
                    if (end < 0) {
                        end = n;
                    }
                    value = tag.substring(i + 1, end);
                    i = end + 1;
                } else {
                    final int vs = i;
                    while (i < n && tag.charAt(i) != ' ' && tag.charAt(i) != '>') {
                        i++;
                    }
                    value = tag.substring(vs, i);
                }
            }
            if (attr.length() > 0 && attr.equalsIgnoreCase(name)) {
                return value != null ? value : "";
            }
            if (attr.length() == 0) {
                i++;
            }
        }
        return null;
    }

    private static int toInt(String s, int otherwise) {
        int v = 0;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            v = v * 10 + (c - '0');
            any = true;
        }
        return any ? v : otherwise;
    }

    private static int parseDimension(String s) {
        if (s == null) {
            return 0;
        }
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        int v = 0;
        boolean any = false;
        while (i < s.length()) {
            final char c = s.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            v = v * 10 + (c - '0');
            any = true;
            if (v > 1000000) {
                return 1000000;
            }
            i++;
        }
        return any && v > 0 ? v : 0;
    }

    /** Text of the page: words and spaces, or kept as it is inside <pre> */
    private void text(String s) {
        if (pre > 0) {
            int col = 0;
            final StringBuffer word = new StringBuffer();
            for (int i = 0; i < s.length(); i++) {
                final char c = s.charAt(i);
                if (c == '\r') {
                    continue;
                }
                switch (c) {
                    case '\n':
                        flushPre(word);
                        add(BREAK, null);
                        col = 0;
                        break;
                    case '\t':
                        do {
                            word.append(' ');
                            col++;
                        } while ((col & 7) != 0);
                        break;
                    default:
                        word.append(c);
                        col++;
                        break;
                }
            }
            flushPre(word);
            return;
        }
        int i = 0;
        final int n = s.length();
        while (i < n) {
            if (isSpace(s.charAt(i))) {
                add(SPACE, null);
                while (i < n && isSpace(s.charAt(i))) {
                    i++;
                }
                continue;
            }
            final int start = i;
            while (i < n && !isSpace(s.charAt(i))) {
                i++;
            }
            word(s.substring(start, i));
        }
    }

    private void flushPre(StringBuffer word) {
        if (word.length() > 0) {
            word(word.toString());
            word.setLength(0);
        }
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\f' || c == 0x3000;
    }

    /** True for characters after which a line break is allowed: CJK ideographs,
     * Hangul syllables, and kana. These scripts write without spaces, so a break
     * after any such character lets multilanguage text wrap instead of being
     * hard-cut mid-run. */
    static boolean isBreakAfter(char c) {
        // CJK Unified Ideographs
        if (c >= 0x4e00 && c <= 0x9fff) {
            return true;
        }
        // CJK Unified Ideographs Extension A
        if (c >= 0x3400 && c <= 0x4dbf) {
            return true;
        }
        // Hangul syllables
        if (c >= 0xac00 && c <= 0xd7a3) {
            return true;
        }
        // Hiragana
        if (c >= 0x3040 && c <= 0x309f) {
            return true;
        }
        // Katakana
        if (c >= 0x30a0 && c <= 0x30ff) {
            return true;
        }
        return false;
    }

    private void word(String text) {
        add(WORD, text);
    }

    private void add(int kind, String text) {
        add(kind, text, 0);
    }

    private void add(int kind, String text, int extraStyle) {
        if (kind == SPACE && pre == 0) {
            // One space between words is enough
            if (items.isEmpty() || ((Item) items.get(items.size() - 1)).kind != WORD) {
                return;
            }
        }
        final Item item = new Item();
        item.kind = kind;
        item.text = text;
        item.indent = indent;
        int style = extraStyle;
        if (bold > 0) {
            style |= BOLD;
        }
        if (italic > 0) {
            style |= ITALIC;
        }
        if (underline > 0) {
            style |= UNDERLINE;
        }
        if (heading > 0) {
            style |= HEADING;
        }
        if (code > 0 || pre > 0) {
            style |= CODE;
        }
        if (!links.isEmpty()) {
            final String href = (String) links.get(links.size() - 1);
            if (href.length() > 0) {
                style |= LINK;
                item.href = href;
            }
        }
        // Htmx: make hx-get elements clickable (unless already a regular link)
        if ((style & LINK) == 0 && !hmxUrls.isEmpty()) {
            final String hmxUrl = (String) hmxUrls.get(hmxUrls.size() - 1);
            if (hmxUrl != null && hmxUrl.length() > 0) {
                style |= LINK;
                item.href = hmxUrl;
                item.isHmx = true;
                item.hmxTarget = (String) hmxTargets.get(hmxTargets.size() - 1);
                item.hmxSwap = (String) hmxSwaps.get(hmxSwaps.size() - 1);
                item.hmxTrigger = (String) hmxTriggers.get(hmxTriggers.size() - 1);
            }
        }
        item.style = style;
        // Snapshot the element path for CSS matching
        int stackSize = elementStack.size();
        item.elementPath = new String[stackSize];
        for (int k = 0; k < stackSize; k++) {
            Elem e = (Elem) elementStack.get(k);
            item.elementPath[k] = e.fragment();
        }
        // Compute CSS style: later rules override earlier ones
        CssStyle css = new CssStyle();
        for (CssRule rule : rules) {
            if (selectorMatches(rule.selector, item.elementPath)) {
                for (int d = 0; d < rule.count; d++) {
                    applyDeclaration(css, rule.names[d], rule.values[d]);
                }
            }
        }
        item.css = css;
        items.add(item);
    }

    // ---------------------------------------------------------------- layout

    private Line[] wrap(int cols, int contentWidthPx) {
        final ArrayList result = new ArrayList();
        final ArrayList runs = new ArrayList();
        int col = 0;
        boolean atStart = true;
        boolean space = false;
        boolean blank = false;     // an empty line is wanted before the next text
        for (int k = 0; k < items.size(); k++) {
            final Item item = (Item) items.get(k);
            final int itemIndent = Math.min(item.indent, cols / 2);
            switch (item.kind) {
                case WORD: {
                    if (blank) {
                        if (!result.isEmpty() && !isEmpty((Line) result.get(result.size() - 1))) {
                            result.add(new Line());
                        }
                        blank = false;
                    }
                    String text = item.field != null && item.field.kind == FormField.TEXT
                        ? item.field.displayText() : item.text;
                    int offset = 0;
                    if (atStart) {
                        col = itemIndent;
                    } else if (space) {
                        if (col + 1 + text.length() > cols) {
                            endLine(result, runs);
                            col = itemIndent;
                        } else {
                            addRun(runs, col, " ", item, true, 0);
                            col++;
                        }
                    }
                    // A word longer than the line is cut. Prefer breaking after a
                    // CJK/Hangul/kana character so multilanguage text wraps at
                    // character boundaries instead of being hard-cut mid-run.
                    while (col + text.length() > cols && text.length() > cols - itemIndent) {
                        int fit = Math.max(1, cols - col);
                        if (fit < text.length()) {
                            int best = fit;
                            while (best > 1 && !isBreakAfter(text.charAt(best - 1))) {
                                best--;
                            }
                            if (best > 1) {
                                fit = best;
                            }
                        }
                        addRun(runs, col, text.substring(0, fit), item, false, offset);
                        text = text.substring(fit);
                        offset += fit;
                        endLine(result, runs);
                        col = itemIndent;
                    }
                    if (col + text.length() > cols && col > itemIndent) {
                        endLine(result, runs);
                        col = itemIndent;
                    }
                    addRun(runs, col, text, item, false, offset);
                    col += text.length();
                    atStart = false;
                    space = false;
                    break;
                }
                case SPACE:
                    if (!atStart) {
                        space = true;
                    }
                    break;
                case BREAK:
                    if (blank && atStart) {
                        blank = false;
                    }
                    endLine(result, runs);
                    atStart = true;
                    space = false;
                    break;
                case NEWLINE:
                    if (!atStart) {
                        endLine(result, runs);
                        atStart = true;
                    }
                    space = false;
                    break;
                case PARAGRAPH:
                    if (!atStart) {
                        endLine(result, runs);
                        atStart = true;
                    }
                    space = false;
                    blank = true;
                    break;
                case RULE: {
                    if (!atStart) {
                        endLine(result, runs);
                        atStart = true;
                    }
                    final Line rule = new Line();
                    rule.rule = true;
                    rule.runs = new Run[0];
                    result.add(rule);
                    space = false;
                    blank = false;
                    break;
                }
                case IMAGE: {
                    if (blank) {
                        if (!result.isEmpty() && !isEmpty((Line) result.get(result.size() - 1))) {
                            result.add(new Line());
                        }
                        blank = false;
                    }
                    if (!atStart) {
                        endLine(result, runs);
                        atStart = true;
                    }
                    space = false;
                    final ImageResource image = item.image;
                    if (image != null && image.state == ImageResource.LOADED
                            && image.width > 0 && image.height > 0) {
                        final int[] size = imageSize(image, item, contentWidthPx);
                        final Line line = new Line();
                        line.runs = new Run[0];
                        line.image = image;
                        line.width = size[0];
                        line.height = size[1];
                        line.href = item.href;
                        line.isHmx = item.isHmx;
                        line.hmxTarget = item.hmxTarget;
                        line.hmxSwap = item.hmxSwap;
                        line.hmxTrigger = item.hmxTrigger;
                        result.add(line);
                    } else {
                        addPlaceholderLines(result, item, cols);
                    }
                    atStart = true;
                    break;
                }
                default:
                    break;
            }
        }
        if (!atStart) {
            endLine(result, runs);
        }
        final Line[] out = new Line[result.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (Line) result.get(i);
            if (out[i].runs == null) {
                out[i].runs = new Run[0];
            }
        }
        return out;
    }

    private static boolean isEmpty(Line line) {
        return !line.rule && line.image == null && (line.runs == null || line.runs.length == 0);
    }

    /** Adds text to the line; joins it with the previous run if that has the same style and link */
    private static void addRun(ArrayList runs, int col, String text, Item item, boolean isSpace,
            int fieldOffset) {
        final Run last = !runs.isEmpty() ? (Run) runs.get(runs.size() - 1) : null;
        int style = item.style;
        String href = item.href;
        CssStyle css = item.css;
        boolean isHmx = item.isHmx;
        String hmxTarget = item.hmxTarget;
        String hmxSwap = item.hmxSwap;
        String hmxTrigger = item.hmxTrigger;
        FormField field = isSpace ? null : item.field;
        int offset = field != null ? fieldOffset : 0;
        if (isSpace) {
            // A space between two words of the same link belongs to the link, other spaces are plain
            if (last != null && last.href != null && same(last.href, href) && last.isHmx == isHmx
                && same(last.hmxTrigger, hmxTrigger)) {
                style = last.style;
            } else {
                style = 0;
                href = null;
                css = null;
                isHmx = false;
                hmxTarget = null;
                hmxSwap = null;
                hmxTrigger = null;
            }
        }
        final boolean sameField = last != null && last.field == field
            && (field == null || last.fieldOffset + last.text.length() == offset);
        if (last != null && last.col + last.text.length() == col
                && last.style == style && same(last.href, href)
                && sameCss(last.css, css) && last.isHmx == isHmx
                && same(last.hmxTarget, hmxTarget) && same(last.hmxSwap, hmxSwap)
                && same(last.hmxTrigger, hmxTrigger) && sameField) {
            last.text = last.text + text;
            return;
        }
        final Run run = new Run();
        run.col = col;
        run.text = text;
        run.style = style;
        run.href = href;
        run.css = css;
        run.isHmx = isHmx;
        run.hmxTarget = hmxTarget;
        run.hmxSwap = hmxSwap;
        run.hmxTrigger = hmxTrigger;
        run.field = field;
        run.fieldOffset = offset;
        runs.add(run);
    }

    private static void addPlaceholderLines(ArrayList result, Item item, int cols) {
        final String text = item.text != null ? item.text : "[image]";
        final int width = Math.max(1, cols);
        int off = 0;
        do {
            final int end = Math.min(text.length(), off + width);
            final Line line = new Line();
            final Run run = new Run();
            run.col = 0;
            run.text = text.substring(off, end);
            run.style = item.style;
            run.href = item.href;
            run.css = item.css;
            run.isHmx = item.isHmx;
            run.hmxTarget = item.hmxTarget;
            run.hmxSwap = item.hmxSwap;
            run.hmxTrigger = item.hmxTrigger;
            line.runs = new Run[]{run};
            result.add(line);
            off = end;
        } while (off < text.length());
    }

    private static int[] imageSize(ImageResource image, Item item, int contentWidthPx) {
        int width = image.width;
        int height = image.height;
        if (item.imageWidth > 0 && item.imageHeight > 0) {
            width = item.imageWidth;
            height = item.imageHeight;
        } else if (item.imageWidth > 0) {
            width = item.imageWidth;
            height = scale(image.height, width, image.width);
        } else if (item.imageHeight > 0) {
            height = item.imageHeight;
            width = scale(image.width, height, image.height);
        }
        final int maxWidth = Math.max(1, contentWidthPx);
        if (width > maxWidth) {
            height = scale(height, maxWidth, width);
            width = maxWidth;
        }
        if (width < 1) {
            width = 1;
        }
        if (height < 1) {
            height = 1;
        }
        return new int[]{width, height};
    }

    private static int scale(int value, int numerator, int denominator) {
        if (denominator <= 0) {
            return 1;
        }
        final long scaled = (long) value * numerator / denominator;
        if (scaled < 1) {
            return 1;
        }
        if (scaled > 1000000) {
            return 1000000;
        }
        return (int) scaled;
    }

    private static boolean sameCss(CssStyle a, CssStyle b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.textColor == b.textColor && a.bgColor == b.bgColor
            && a.bold == b.bold && a.italic == b.italic && a.underline == b.underline;
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static void endLine(ArrayList result, ArrayList runs) {
        final Line line = new Line();
        line.runs = new Run[runs.size()];
        for (int i = 0; i < line.runs.length; i++) {
            line.runs[i] = (Run) runs.get(i);
        }
        runs.clear();
        result.add(line);
    }

    // ---------------------------------------------------------------- text

    /** Collapses white space to single blanks and trims */
    static String collapse(String s) {
        final StringBuffer b = new StringBuffer();
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (isSpace(c)) {
                space = b.length() > 0;
            } else {
                if (space) {
                    b.append(' ');
                    space = false;
                }
                b.append(c);
            }
        }
        return b.toString();
    }

    /** Replaces &amp;, &#65;, &#x41; and the common named entities */
    static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        final StringBuffer b = new StringBuffer(s.length());
        final int n = s.length();
        int i = 0;
        while (i < n) {
            final char c = s.charAt(i);
            if (c != '&') {
                b.append(c);
                i++;
                continue;
            }
            int end = i + 1;
            while (end < n && end - i <= 10 && (isNameChar(s.charAt(end)) || s.charAt(end) == '#')) {
                end++;
            }
            final String name = s.substring(i + 1, end);
            final String value = entity(name);
            if (value == null) {
                b.append('&');
                i++;
                continue;
            }
            b.append(value);
            i = end < n && s.charAt(end) == ';' ? end + 1 : end;
        }
        return b.toString();
    }

    private static final String[] ENTITY_NAMES = {
        "amp", "lt", "gt", "quot", "apos", "nbsp", "copy", "reg", "deg", "middot", "laquo", "raquo", "times", "divide", "auml", "ouml", "uuml", "Auml", "Ouml", "Uuml", "szlig", "eacute", "egrave", "aacute", "agrave", "ccedil", "euro", "hellip", "mdash", "ndash", "lsquo", "rsquo", "ldquo", "rdquo", "bull", "trade", "shy"
    };
    /** The character of each entity, or -1 for the text in ENTITY_TEXTS: no non-ASCII string constants */
    private static final int[] ENTITY_CHARS = {
        '&', '<', '>', '"', '\'', 0x00a0, 0x00a9, 0x00ae, 0x00b0, 0x00b7, 0x00ab, 0x00bb, 0x00d7, 0x00f7, 0x00e4, 0x00f6, 0x00fc, 0x00c4, 0x00d6, 0x00dc, 0x00df, 0x00e9, 0x00e8, 0x00e1, 0x00e0, 0x00e7, -1, -1, -1, '-', '\'', '\'', '"', '"', 0x00b7, -1, -1
    };
    private static final String[] ENTITY_TEXTS = {
        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, "EUR", "...", "--", null, null, null, null, null, null, "(TM)", ""
    };

    private static String entity(String name) {
        if (name.length() > 1 && name.charAt(0) == '#') {
            int v = 0;
            boolean hex = name.charAt(1) == 'x' || name.charAt(1) == 'X';
            final int start = hex ? 2 : 1;
            if (start >= name.length()) {
                return null;
            }
            for (int i = start; i < name.length(); i++) {
                final char c = name.charAt(i);
                int d;
                if (c >= '0' && c <= '9') {
                    d = c - '0';
                } else if (hex && c >= 'a' && c <= 'f') {
                    d = c - 'a' + 10;
                } else if (hex && c >= 'A' && c <= 'F') {
                    d = c - 'A' + 10;
                } else {
                    return null;
                }
                v = v * (hex ? 16 : 10) + d;
                if (v > 0x10ffff) {
                    return "?";
                }
            }
            return codePointToString(v);
        }
        // No switch on strings: the native compiler gets that wrong
        for (int i = 0; i < ENTITY_NAMES.length; i++) {
            if (ENTITY_NAMES[i].equals(name)) {
                return ENTITY_CHARS[i] >= 0 ? String.valueOf((char) ENTITY_CHARS[i]) : ENTITY_TEXTS[i];
            }
        }
        return null;
    }

    /** A character the font can show: Latin-1, or a close replacement */
    static String toLatin1(int c) {
        if (c == 0x2018 || c == 0x2019 || c == 0x201a || c == 0x2032) {
            return "'";
        }
        if (c == 0x201c || c == 0x201d || c == 0x201e || c == 0x2033) {
            return "\"";
        }
        if (c == 0x2013 || c == 0x2010 || c == 0x2011 || c == 0x2212) {
            return "-";
        }
        if (c == 0x2014) {
            return "--";
        }
        if (c == 0x2026) {
            return "...";
        }
        if (c == 0x2022 || c == 0x2219) {
            return String.valueOf((char) 0xb7);
        }
        if (c == 0x20ac) {
            return "EUR";
        }
        if (c == 0x2122) {
            return "(TM)";
        }
        if (c == 0x200b || c == 0xfeff || c == 0x200e || c == 0x200f) {
            return "";
        }
        if (c == 9 || c == 10 || c == 13) {
            return " ";
        }
        if (c < 32 || (c >= 0x7f && c < 0xa0) || c > 0xff) {
            return "?";
        }
        return String.valueOf((char) c);
    }

    /** Converts a Unicode code point to a UTF-16 String (one char for BMP, a surrogate pair beyond). */
    static String codePointToString(int v) {
        if (v < 0x10000) {
            return String.valueOf((char) v);
        }
        v -= 0x10000;
        return new String(new char[] {
            (char) (0xd800 | (v >> 10)),
            (char) (0xdc00 | (v & 0x3ff))
        });
    }

    // ---------------------------------------------------------------- CSS

    /** True if the CSS selector matches the element path (root to item). */
    private boolean selectorMatches(String selector, String[] path) {
        String[] parts = splitSelectorParts(selector);
        int pi = path.length - 1;
        for (int si = parts.length - 1; si >= 0; si--) {
            SelPart part = parseSelectorPart(parts[si]);
            boolean found = false;
            while (pi >= 0) {
                if (partMatches(part, path[pi])) {
                    found = true;
                    break;
                }
                pi--;
            }
            if (!found) {
                return false;
            }
            pi--;
        }
        return true;
    }

    /** Split a selector into descendant parts on spaces. */
    private static String[] splitSelectorParts(String selector) {
        ArrayList v = new ArrayList();
        int start = 0;
        for (int i = 0; i < selector.length(); i++) {
            if (selector.charAt(i) == ' ') {
                String part = selector.substring(start, i).trim();
                if (part.length() > 0) {
                    v.add(part);
                }
                start = i + 1;
            }
        }
        String last = selector.substring(start).trim();
        if (last.length() > 0) {
            v.add(last);
        }
        String[] out = new String[v.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = (String) v.get(k);
        }
        return out;
    }

    /** Parse a selector part like "div#main.warning" into tag/id/classes. */
    private SelPart parseSelectorPart(String s) {
        SelPart p = new SelPart();
        p.classes = new ArrayList();
        int i = 0;
        int n = s.length();
        int tagEnd = n;
        for (int k = 0; k < n; k++) {
            char c = s.charAt(k);
            if (c == '.' || c == '#') {
                tagEnd = k;
                break;
            }
        }
        String tag = s.substring(0, tagEnd);
        if (tag.length() == 0 || tag.equals("*")) {
            p.tag = null;
        } else {
            p.tag = tag;
        }
        i = tagEnd;
        while (i < n) {
            char c = s.charAt(i);
            switch (c) {
                case '.':
                    {
                        int end = i + 1;
                        while (end < n && s.charAt(end) != '.' && s.charAt(end) != '#') {
                            end++;
                        }       p.classes.add(s.substring(i + 1, end));
                        i = end;
                        break;
                    }
                case '#':
                    {
                        int end = i + 1;
                        while (end < n && s.charAt(end) != '.' && s.charAt(end) != '#') {
                            end++;
                        }       p.id = s.substring(i + 1, end);
                        i = end;
                        break;
                    }
                default:
                    i++;
                    break;
            }
        }
        return p;
    }

    /** True if the parsed part matches a parsed element fragment. */
    private boolean partMatches(SelPart part, String fragment) {
        SelPart f = parseSelectorPart(fragment);
        if (part.tag != null && !part.tag.equals(f.tag)) {
            return false;
        }
        if (part.id != null && !part.id.equals(f.id)) {
            return false;
        }
        for (int k = 0; k < part.classes.size(); k++) {
            String c = (String) part.classes.get(k);
            boolean found = false;
            for (int m = 0; m < f.classes.size(); m++) {
                if (c.equals(f.classes.get(m))) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    /** Apply one CSS declaration to a style. Unknown properties/values are ignored. */
    private void applyDeclaration(CssStyle css, String name, String value) {
        switch (name) {
            case "color":
                {
                    int c = parseColor(value);
                    if (c != -1) {
                        css.textColor = c;
                    }       break;
                }
            case "background-color":
                {
                    int c = parseColor(value);
                    if (c != -1) {
                        css.bgColor = c;
                    }       break;
                }
            case "font-weight":
                css.bold = value.equalsIgnoreCase("bold") || toInt(value, 0) >= 700;
                break;
            case "font-style":
                css.italic = value.equalsIgnoreCase("italic");
                break;
            case "text-decoration":
                css.underline = value.equalsIgnoreCase("underline");
                break;
            case "display":
                css.displayNone = value.equalsIgnoreCase("none");
                break;
            default:
                break;
        }
    }

    /** Parse a CSS color to 0xRRGGBB, or -1 if unknown. */
    private int parseColor(String value) {
        if (value.equalsIgnoreCase("black")) return 0x000000;
        if (value.equalsIgnoreCase("silver")) return 0xC0C0C0;
        if (value.equalsIgnoreCase("gray") || value.equalsIgnoreCase("grey")) return 0x808080;
        if (value.equalsIgnoreCase("white")) return 0xFFFFFF;
        if (value.equalsIgnoreCase("maroon")) return 0x800000;
        if (value.equalsIgnoreCase("red")) return 0xFF0000;
        if (value.equalsIgnoreCase("purple")) return 0x800080;
        if (value.equalsIgnoreCase("fuchsia")) return 0xFF00FF;
        if (value.equalsIgnoreCase("green")) return 0x008000;
        if (value.equalsIgnoreCase("lime")) return 0x00FF00;
        if (value.equalsIgnoreCase("olive")) return 0x808000;
        if (value.equalsIgnoreCase("yellow")) return 0xFFFF00;
        if (value.equalsIgnoreCase("navy")) return 0x000080;
        if (value.equalsIgnoreCase("blue")) return 0x0000FF;
        if (value.equalsIgnoreCase("teal")) return 0x008080;
        if (value.equalsIgnoreCase("aqua")) return 0x00FFFF;
        if (value.startsWith("#") && value.length() == 7) {
            try {
                int r = Integer.parseInt(value.substring(1, 3), 16);
                int g = Integer.parseInt(value.substring(3, 5), 16);
                int b = Integer.parseInt(value.substring(5, 7), 16);
                return (r << 16) | (g << 8) | b;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }

    /** One half of a selector match: tag, optional id, optional classes. */
    private static final class SelPart {
        String tag;
        String id;
        ArrayList classes;
    }
}

