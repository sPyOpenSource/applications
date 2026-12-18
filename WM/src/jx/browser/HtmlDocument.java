package jx.browser;

import java.util.Vector;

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

    // Styles of a piece of text
    static final int BOLD = 1;
    static final int ITALIC = 2;
    static final int UNDERLINE = 4;
    static final int LINK = 8;
    static final int HEADING = 16;
    static final int CODE = 32;

    // Kinds of items
    private static final int WORD = 0;
    private static final int SPACE = 1;
    private static final int NEWLINE = 2;   // end the line if something is on it
    private static final int BREAK = 3;     // end the line, also an empty one (<br>)
    private static final int PARAGRAPH = 4; // an empty line before the next text
    private static final int RULE = 5;

    private static final class Item {
        int kind;
        String text;
        int style;
        String href;
        int indent;
    }

    /** A piece of text on a line, starting at a column */
    static final class Run {
        int col;
        String text;
        int style;
        String href;
    }

    /** A line of the laid out page */
    static final class Line {
        Run[] runs;
        boolean rule;
    }

    private String title = "";
    private final Vector items = new Vector();
    private Line[] lines = new Line[0];
    private int columns = -1;

    // Parser state
    private int bold, italic, underline, heading, code, pre;
    private int indent;
    private final Vector links = new Vector();
    private final Vector lists = new Vector(); // int[]{ordered ? 1 : 0, next number}
    private boolean cellInRow;

    private HtmlDocument() {
    }

    /** Parses a page; plain text is shown as it is */
    static HtmlDocument parse(String source, boolean plainText) {
        final HtmlDocument doc = new HtmlDocument();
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

    String getTitle() {
        return title;
    }

    /** The lines for a width in columns; laid out again only when the width changes */
    Line[] layout(int cols) {
        if (cols < 10) {
            cols = 10;
        }
        if (cols != columns) {
            lines = wrap(cols);
            columns = cols;
        }
        return lines;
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
            if (!closing && (name.equals("script") || name.equals("style"))) {
                i = skipTo(s, i, "</" + name);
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

    private void startTag(String name, String tag) {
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
            add(lists.size() == 0 ? PARAGRAPH : NEWLINE, null);
            int first = 1;
            if (name.equals("ol")) {
                final String start = attribute(tag, "start");
                if (start != null) {
                    first = toInt(start, 1);
                }
            }
            lists.addElement(new int[]{name.equals("ol") ? 1 : 0, first});
            indent += 4;
        } else if (name.equals("li")) {
            add(NEWLINE, null);
            String marker = "*";
            if (!lists.isEmpty()) {
                final int[] list = (int[]) lists.lastElement();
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
            links.addElement(href == null ? "" : decodeEntities(href.trim()));
        } else if (name.equals("img")) {
            final String alt = attribute(tag, "alt");
            word(alt != null && alt.trim().length() > 0 ? "[" + collapse(decodeEntities(alt)) + "]" : "[image]");
        } else if (name.equals("input")) {
            final String type = attribute(tag, "type");
            final String value = attribute(tag, "value");
            if (type != null && !type.equalsIgnoreCase("hidden")) {
                word("[" + (value != null ? decodeEntities(value) : type) + "]");
            }
        }
    }

    private void endTag(String name) {
        if (name.equals("p") || name.equals("table") || name.equals("dl") || name.equals("form")) {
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
                lists.removeElementAt(lists.size() - 1);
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
                links.removeElementAt(links.size() - 1);
            }
        }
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
                if (c == '\n') {
                    flushPre(word);
                    add(BREAK, null);
                    col = 0;
                } else if (c == '\t') {
                    do {
                        word.append(' ');
                        col++;
                    } while ((col & 7) != 0);
                } else {
                    word.append(c);
                    col++;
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
        return c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\f';
    }

    private void word(String text) {
        add(WORD, text);
    }

    private void add(int kind, String text) {
        if (kind == SPACE && pre == 0) {
            // One space between words is enough
            if (items.isEmpty() || ((Item) items.lastElement()).kind != WORD) {
                return;
            }
        }
        final Item item = new Item();
        item.kind = kind;
        item.text = text;
        item.indent = indent;
        int style = 0;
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
            final String href = (String) links.lastElement();
            if (href.length() > 0) {
                style |= LINK;
                item.href = href;
            }
        }
        item.style = style;
        items.addElement(item);
    }

    // ---------------------------------------------------------------- layout

    private Line[] wrap(int cols) {
        final Vector result = new Vector();
        final Vector runs = new Vector();
        int col = 0;
        boolean atStart = true;
        boolean space = false;
        boolean blank = false;     // an empty line is wanted before the next text
        for (int k = 0; k < items.size(); k++) {
            final Item item = (Item) items.elementAt(k);
            final int itemIndent = Math.min(item.indent, cols / 2);
            switch (item.kind) {
                case WORD: {
                    if (blank) {
                        if (!result.isEmpty() && !isEmpty((Line) result.lastElement())) {
                            result.addElement(new Line());
                        }
                        blank = false;
                    }
                    String text = item.text;
                    if (atStart) {
                        col = itemIndent;
                    } else if (space) {
                        if (col + 1 + text.length() > cols) {
                            endLine(result, runs);
                            col = itemIndent;
                        } else {
                            addRun(runs, col, " ", item, true);
                            col++;
                        }
                    }
                    // A word longer than the line is cut
                    while (col + text.length() > cols && text.length() > cols - itemIndent) {
                        final int fit = Math.max(1, cols - col);
                        addRun(runs, col, text.substring(0, fit), item, false);
                        text = text.substring(fit);
                        endLine(result, runs);
                        col = itemIndent;
                    }
                    if (col + text.length() > cols && col > itemIndent) {
                        endLine(result, runs);
                        col = itemIndent;
                    }
                    addRun(runs, col, text, item, false);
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
                    result.addElement(rule);
                    space = false;
                    blank = false;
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
            out[i] = (Line) result.elementAt(i);
            if (out[i].runs == null) {
                out[i].runs = new Run[0];
            }
        }
        return out;
    }

    private static boolean isEmpty(Line line) {
        return !line.rule && (line.runs == null || line.runs.length == 0);
    }

    /** Adds text to the line; joins it with the previous run if that has the same style and link */
    private static void addRun(Vector runs, int col, String text, Item item, boolean isSpace) {
        final Run last = !runs.isEmpty() ? (Run) runs.lastElement() : null;
        int style = item.style;
        String href = item.href;
        if (isSpace) {
            // A space between two words of the same link belongs to the link, other spaces are plain
            if (last != null && last.href != null && same(last.href, href)) {
                style = last.style;
            } else {
                style = 0;
                href = null;
            }
        }
        if (last != null && last.col + last.text.length() == col
                && last.style == style && same(last.href, href)) {
            last.text = last.text + text;
            return;
        }
        final Run run = new Run();
        run.col = col;
        run.text = text;
        run.style = style;
        run.href = href;
        runs.addElement(run);
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static void endLine(Vector result, Vector runs) {
        final Line line = new Line();
        line.runs = new Run[runs.size()];
        for (int i = 0; i < line.runs.length; i++) {
            line.runs[i] = (Run) runs.elementAt(i);
        }
        runs.removeAllElements();
        result.addElement(line);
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
            return toLatin1(v);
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
}
