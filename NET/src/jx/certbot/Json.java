package jx.certbot;

import java.io.IOException;
import java.util.Hashtable;
import java.util.ArrayList;

/** Reads JSON: objects become Hashtable, arrays ArrayList, everything else String (null is left out) */
final class Json {

    private static final int MAX_DEPTH = 20;

    private final String s;
    private int at;

    private Json(String s) {
        this.s = s;
    }

    static Hashtable parse(String text) throws IOException {
        final Json json = new Json(text);
        final Object value = json.value(0);
        if (!(value instanceof Hashtable)) {
            throw new IOException("the answer is not a JSON object");
        }
        return (Hashtable) value;
    }

    static String string(Hashtable object, String name) {
        final Object v = object.get(name);
        return v instanceof String ? (String) v : null;
    }

    /** @return empty if there is no such array */
    static ArrayList array(Hashtable object, String name) {
        final Object v = object.get(name);
        return v instanceof ArrayList ? (ArrayList) v : new ArrayList();
    }

    /** The text as a JSON string */
    static String quote(String text) {
        final StringBuffer b = new StringBuffer("\"");
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == '"' || c == '\\') {
                b.append('\\').append(c);
            } else if (c < 32) {
                b.append(' ');
            } else {
                b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private char next() throws IOException {
        while (at < s.length() && s.charAt(at) <= ' ') {
            at++;
        }
        if (at >= s.length()) {
            throw new IOException("the JSON text is cut off");
        }
        return s.charAt(at);
    }

    private void expect(char c) throws IOException {
        if (next() != c) {
            throw new IOException("JSON: no '" + c + "' at position " + at);
        }
        at++;
    }

    private Object value(int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IOException("JSON: too deep");
        }
        final char c = next();
        if (c == '{') {
            final Hashtable object = new Hashtable();
            at++;
            if (next() == '}') {
                at++;
                return object;
            }
            while (true) {
                next();
                final String name = string();
                expect(':');
                final Object v = value(depth + 1);
                if (v != null) {
                    object.put(name, v);
                }
                if (next() == '}') {
                    at++;
                    return object;
                }
                expect(',');
            }
        }
        if (c == '[') {
            final ArrayList array = new ArrayList();
            at++;
            if (next() == ']') {
                at++;
                return array;
            }
            while (true) {
                final Object v = value(depth + 1);
                if (v != null) {
                    array.add(v);
                }
                if (next() == ']') {
                    at++;
                    return array;
                }
                expect(',');
            }
        }
        if (c == '"') {
            return string();
        }
        // a number, true, false, null
        final int from = at;
        while (at < s.length() && ",]} \t\r\n".indexOf(s.charAt(at)) < 0) {
            at++;
        }
        final String word = s.substring(from, at);
        if (word.length() == 0) {
            throw new IOException("JSON: no value at position " + at);
        }
        return word.equals("null") ? null : word;
    }

    private String string() throws IOException {
        expect('"');
        final StringBuffer b = new StringBuffer();
        while (at < s.length()) {
            final char c = s.charAt(at++);
            if (c == '"') {
                return b.toString();
            }
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (at >= s.length()) {
                break;
            }
            final char e = s.charAt(at++);
            if (e == 'u') {
                if (at + 4 > s.length()) {
                    break;
                }
                int code = 0;
                for (int i = 0; i < 4; i++) {
                    final int digit = "0123456789abcdef".indexOf(s.substring(at, at + 1).toLowerCase());
                    if (digit < 0) {
                        throw new IOException("JSON: a bad \\u at position " + at);
                    }
                    code = code * 16 + digit;
                    at++;
                }
                b.append((char) code);
            } else {
                b.append(e == 'n' ? '\n' : e == 't' ? '\t' : e == 'r' ? '\r' : e == 'b' || e == 'f' ? ' ' : e);
            }
        }
        throw new IOException("the JSON text is cut off");
    }
}
