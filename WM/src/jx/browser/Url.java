package jx.browser;

/**
 * The addresses the browser knows:
 *   file:/path                    a file on the USB stick (the USBFS portal)
 *   http://a.b.c.d[:port]/path    a web server; an IP address, as there is no DNS
 */
final class Url {

    static final String FILE = "file:";
    static final String HTTP = "http://";

    private Url() {
    }

    static boolean isFile(String url) {
        return url.startsWith(FILE);
    }

    static boolean isHttp(String url) {
        return url.startsWith(HTTP);
    }

    /** What the user typed, as an address; relative to the current page if it has no scheme */
    static String fromInput(String typed, String current) {
        String s = typed.trim();
        if (s.length() == 0) {
            return current;
        }
        if (isFile(s) || isHttp(s)) {
            return normalize(s);
        }
        if (s.regionMatches(true, 0, HTTP, 0, HTTP.length())) {
            return normalize(HTTP + s.substring(HTTP.length()));
        }
        // "10.0.2.2:8000/x" and "example.com/x" are web servers, "page.html" is a file
        if (looksLikeHost(s)) {
            return normalize(HTTP + s);
        }
        return resolve(current, s);
    }

    private static final String[] FILE_TYPES = {
        "html", "htm", "txt", "css", "js", "xml", "json", "png", "jpg", "jpeg", "gif", "md"
    };

    /** Is the text before the first '/' a host name or address, like "www.example.com:8080"? */
    private static boolean looksLikeHost(String s) {
        int end = s.indexOf('/');
        if (end < 0) {
            end = s.length();
        }
        String host = s.substring(0, end);
        final int colon = host.indexOf(':');
        if (colon >= 0) {
            final String port = host.substring(colon + 1);
            host = host.substring(0, colon);
            boolean digits = port.length() > 0 && host.length() > 0;
            for (int i = 0; i < port.length(); i++) {
                if (port.charAt(i) < '0' || port.charAt(i) > '9') {
                    digits = false;
                }
            }
            if (digits) {
                return true; // "localhost:8000"
            }
        }
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        final int dot = host.lastIndexOf('.');
        if (host.length() == 0 || host.charAt(0) == '.' || dot < 0 || dot == host.length() - 1) {
            return false;
        }
        if (host.charAt(0) >= '0' && host.charAt(0) <= '9') {
            return true;
        }
        if (colon >= 0 || host.startsWith("www.")) {
            return true;
        }
        final String last = host.substring(dot + 1).toLowerCase();
        for (int i = 0; i < FILE_TYPES.length; i++) {
            if (FILE_TYPES[i].equals(last)) {
                return false;
            }
        }
        for (int i = 0; i < last.length(); i++) {
            final char c = last.charAt(i);
            if (c < 'a' || c > 'z') {
                return false;
            }
        }
        return last.length() >= 2;
    }

    /** A link of the page at base, as an address */
    static String resolve(String base, String ref) {
        String r = ref.trim();
        final int hash = r.indexOf('#');
        if (hash >= 0) {
            r = r.substring(0, hash);
        }
        if (r.length() == 0) {
            return base;
        }
        if (isFile(r) || isHttp(r)) {
            return normalize(r);
        }
        if (r.startsWith("//")) {
            return normalize("http:" + r);
        }
        if (hasScheme(r)) {
            // mailto:, javascript:, https: and the like: kept, the loader explains
            return r;
        }
        final String root = root(base);
        if (r.charAt(0) == '/') {
            return normalize(root + r);
        }
        String path = base.substring(root.length());
        final int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        final int slash = path.lastIndexOf('/');
        final String dir = slash >= 0 ? path.substring(0, slash + 1) : "/";
        return normalize(root + dir + r);
    }

    private static boolean hasScheme(String s) {
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == ':') {
                return i > 0;
            }
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '-' || c == '.')) {
                return false;
            }
        }
        return false;
    }

    /** "file:" or "http://host:port" */
    static String root(String url) {
        if (isHttp(url)) {
            final int slash = url.indexOf('/', HTTP.length());
            return slash < 0 ? url : url.substring(0, slash);
        }
        if (isFile(url)) {
            return FILE;
        }
        return "";
    }

    /** The path, from the '/' on, with the query */
    static String path(String url) {
        final String p = url.substring(root(url).length());
        return p.length() == 0 ? "/" : p;
    }

    /** Removes "." and ".." from the path, and makes sure it starts with '/' */
    static String normalize(String url) {
        final String root = root(url);
        String path = url.substring(root.length());
        String query = "";
        final int q = path.indexOf('?');
        if (q >= 0) {
            query = path.substring(q);
            path = path.substring(0, q);
        }
        if (path.length() == 0 || path.charAt(0) != '/') {
            path = "/" + path;
        }
        final java.util.Vector parts = new java.util.Vector();
        int i = 1;
        while (i <= path.length()) {
            int j = path.indexOf('/', i);
            if (j < 0) {
                j = path.length();
            }
            final String part = path.substring(i, j);
            if (part.equals("..")) {
                if (!parts.isEmpty()) {
                    parts.removeElementAt(parts.size() - 1);
                }
            } else if (!part.equals(".") && !(part.length() == 0 && j < path.length())) {
                parts.addElement(part);
            }
            i = j + 1;
        }
        final StringBuffer b = new StringBuffer(root);
        for (int k = 0; k < parts.size(); k++) {
            b.append('/').append((String) parts.elementAt(k));
        }
        final boolean dir = path.endsWith("/") || path.endsWith("/.") || path.endsWith("/..");
        if (parts.isEmpty() || (dir && !b.toString().endsWith("/"))) {
            b.append('/');
        }
        return b.append(query).toString();
    }
}
