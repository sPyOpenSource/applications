package jx.browser;

import java.util.ArrayList;

/** Parses a CSS stylesheet into CssRule objects. Handles comments, comma-separated
 *  selectors and simple selectors: type, .class, #id, * and space-separated
 *  descendant selectors. Declarations are name: value pairs separated by ';'. */
final class CssParser {

    /** Parse CSS text into an array of rules. */
    static CssRule[] parse(String css) {
        ArrayList rules = new ArrayList();
        int i = 0;
        int n = css.length();
        while (i < n) {
            i = skipWs(css, i);
            if (i >= n) {
                break;
            }
            // Skip a block comment /* ... */
            if (i + 1 < n && css.charAt(i) == '/' && css.charAt(i + 1) == '*') {
                int end = css.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                continue;
            }
            // Read selectors up to the opening brace
            int brace = css.indexOf('{', i);
            if (brace < 0) {
                break;
            }
            String selectors = css.substring(i, brace).trim();
            i = brace + 1;
            // Read declarations up to the closing brace
            int endBrace = css.indexOf('}', i);
            if (endBrace < 0) {
                break;
            }
            String decls = css.substring(i, endBrace);
            i = endBrace + 1;

            String[] selList = splitSelectors(selectors);
            for (int s = 0; s < selList.length; s++) {
                String sel = selList[s].trim();
                if (sel.length() == 0) {
                    continue;
                }
                CssRule rule = new CssRule(sel, 8);
                parseDeclarations(decls, rule);
                if (rule.count > 0) {
                    rules.add(rule);
                }
            }
        }
        CssRule[] out = new CssRule[rules.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = (CssRule) rules.get(k);
        }
        return out;
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && isWs(s.charAt(i))) {
            i++;
        }
        return i;
    }

    /** CSS whitespace (space, tab, CR, LF, form feed). Kept here so the
     *  parser does not depend on Character.isWhitespace in the OS library. */
    private static boolean isWs(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    /** Split a selector list on commas that are not inside () or []. */
    private static String[] splitSelectors(String s) {
        ArrayList v = new ArrayList();
        int start = 0;
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[') {
                depth++;
            } else if (c == ')' || c == ']') {
                depth--;
            } else if (c == ',' && depth == 0) {
                v.add(s.substring(start, i));
                start = i + 1;
            }
        }
        v.add(s.substring(start));
        String[] out = new String[v.size()];
        for (int k = 0; k < out.length; k++) {
            out[k] = (String) v.get(k);
        }
        return out;
    }

    /** Fill a rule's declarations from a declaration block string. */
    private static void parseDeclarations(String decls, CssRule rule) {
        ArrayList names = new ArrayList();
        ArrayList values = new ArrayList();
        int i = 0;
        int n = decls.length();
        while (i < n) {
            i = skipWs(decls, i);
            if (i >= n) {
                break;
            }
            int colon = decls.indexOf(':', i);
            if (colon < 0) {
                break;
            }
            String name = decls.substring(i, colon).trim().toLowerCase();
            i = colon + 1;
            int semi = decls.indexOf(';', i);
            if (semi < 0) {
                semi = n;
            }
            String value = decls.substring(i, semi).trim();
            i = semi + 1;
            if (name.length() > 0) {
                names.add(name);
                values.add(value);
            }
        }
        rule.names = new String[names.size()];
        rule.values = new String[names.size()];
        rule.count = names.size();
        for (int k = 0; k < names.size(); k++) {
            rule.names[k] = (String) names.get(k);
            rule.values[k] = (String) values.get(k);
        }
    }
}
