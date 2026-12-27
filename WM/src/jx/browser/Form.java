package jx.browser;

import java.util.ArrayList;

/** A parsed HTML form with its fields and urlencoded submission helpers. */
final class Form {
    private static final String HEX = "0123456789ABCDEF";

    final String action;
    final String method;
    final ArrayList fields = new ArrayList();

    Form(String action, String method) {
        this.action = action != null ? action : "";
        this.method = method != null && method.trim().equalsIgnoreCase("post") ? "post" : "get";
    }

    FormField addField(int kind, String name, String value, String label) {
        final FormField field = new FormField(this, kind, name, value, label);
        fields.add(field);
        return field;
    }

    boolean isPost() {
        return "post".equals(method);
    }

    String targetUrl(String baseUrl) {
        final String a = action.trim();
        if (a.length() == 0) {
            return baseUrl;
        }
        return Url.resolve(baseUrl, a);
    }

    /** Encoded form data in document order, including the clicked submit control if named. */
    String encode(FormField submit) {
        final StringBuffer out = new StringBuffer();
        for (int i = 0; i < fields.size(); i++) {
            final FormField f = (FormField) fields.get(i);
            if (f == submit) {
                if (f.kind == FormField.SUBMIT && f.name.length() > 0) {
                    appendPair(out, f.name, f.value);
                }
                continue;
            }
            if (f.kind == FormField.SUBMIT || f.name.length() == 0) {
                continue;
            }
            appendPair(out, f.name, f.value);
        }
        return out.toString();
    }

    String getUrl(String baseUrl, FormField submit) {
        return Url.appendQuery(targetUrl(baseUrl), encode(submit));
    }

    private static void appendPair(StringBuffer out, String name, String value) {
        if (out.length() > 0) {
            out.append('&');
        }
        encodeValue(out, name);
        out.append('=');
        encodeValue(out, value);
    }

    private static void encodeValue(StringBuffer out, String s) {
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == ' ') {
                out.append('+');
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '*') {
                out.append(c);
            } else if (c < 0x80) {
                percent(out, c);
            } else if (c < 0x800) {
                percent(out, 0xc0 | (c >> 6));
                percent(out, 0x80 | (c & 0x3f));
            } else if (c >= 0xd800 && c <= 0xdbff && i + 1 < s.length()
                    && s.charAt(i + 1) >= 0xdc00 && s.charAt(i + 1) <= 0xdfff) {
                final int cp = 0x10000 + ((c - 0xd800) << 10) + (s.charAt(++i) - 0xdc00);
                percent(out, 0xf0 | (cp >> 18));
                percent(out, 0x80 | ((cp >> 12) & 0x3f));
                percent(out, 0x80 | ((cp >> 6) & 0x3f));
                percent(out, 0x80 | (cp & 0x3f));
            } else {
                percent(out, 0xe0 | (c >> 12));
                percent(out, 0x80 | ((c >> 6) & 0x3f));
                percent(out, 0x80 | (c & 0x3f));
            }
        }
    }

    private static void percent(StringBuffer out, int b) {
        out.append('%');
        out.append(HEX.charAt((b >> 4) & 0x0f));
        out.append(HEX.charAt(b & 0x0f));
    }
}
