package jx.browser;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Vector;

import jx.fs.FS;
import jx.net.tls.Bytes;
import jx.net.tls.Entropy;
import jx.net.tls.TlsClient;
import jx.net.IPAddress;
import jx.net.IPv4Address;
import jx.net.NetInit;
import jx.fs.Node;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.InitialNaming;
import jx.zero.LookupHelper;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;
import jx.zero.Debug;

/**
 * Fetches a page in its own thread, so the window keeps working, and hands it
 * to the window as a message.
 *
 * file: reads the USB stick through the USBFS portal, the file system the web
 * server uses as well; before the stick is mounted it waits for it.
 * http:// talks HTTP/1.0 to a web server, https:// the same over TLS 1.3
 * (jx.net.tls.TlsClient): encrypted, but the certificate is not checked yet.
 */
final class PageLoader implements Runnable {

    /** The USB stick's file system, as the web server names it */
    static final String FS_PORTAL = "USBFS";

    private static final boolean debug = true;

    private static final int MAX_SIZE = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    /** Give up waiting for more data of an answer without Content-Length after this */
    private static final int QUIET_MILLIS = 3000;
    /** ... and for the first data after this */
    private static final int ANSWER_MILLIS = 20000;

    /** A fetched page */
    static final class Page {
        String url;
        HtmlDocument document;
        /** For the status line: how safe the connection was, or null */
        String security;
        /** Htmx: if non-null, this load was triggered by an htmx element */
        String hmxTarget;
        /** Htmx: swap method for the htmx load */
        String hmxSwap;
    }

    private final BrowserWindow window;
    private final String url;
    private final int generation;
    private final Naming naming = InitialNaming.getInitialNaming();
    /** Htmx target and swap, or null for a normal page load */
    private final String hmxTarget;
    private final String hmxSwap;

    PageLoader(BrowserWindow window, String url, int generation) {
        this(window, url, generation, null, null);
    }

    /** Htmx-aware constructor. */
    PageLoader(BrowserWindow window, String url, int generation, String hmxTarget, String hmxSwap) {
        this.window = window;
        this.url = url;
        this.generation = generation;
        this.hmxTarget = hmxTarget;
        this.hmxSwap = hmxSwap;
    }

    void start() {
        new Thread(this, "Browser-Loader").start();
    }

    @Override
    public void run() {
        final Page page = new Page();
        page.url = url;
        page.hmxTarget = hmxTarget;
        page.hmxSwap = hmxSwap;
        if (debug) {
            Debug.out.println("PageLoader: start loading " + url + " (generation " + generation + ")");
        }
        try {
            if (Url.isFile(url)) {
                page.document = loadFile(Url.path(url));
            } else if (Url.isHttp(url)) {
                loadHttp(page);
            } else {
                page.document = HtmlDocument.message("Not supported",
                    "This browser opens file: (the USB stick), http:// and https:// addresses, not " + url);
            }
        } catch (Throwable t) {
            if (debug) {
                Debug.out.println("PageLoader: failed loading " + url + ": " + t.getClass().getName()
                    + ": " + (t.getMessage() != null ? t.getMessage() : ""));
            }
            final String cause = describe(t);
            page.document = HtmlDocument.message("Cannot open the page",
                url + ": " + t.getClass().getName() + " — " + cause);
        }
        if (debug) {
            Debug.out.println("PageLoader: done loading " + url + " (generation " + generation + ")");
        }
        window.pageLoaded(generation, page);
    }

    private static String describe(Throwable t) {
        final String m = t.getMessage();
        return m != null && m.length() > 0 ? m : t.getClass().getName();
    }

    // ---------------------------------------------------------------- file:

    private HtmlDocument loadFile(String path) throws Exception {
        String name = path;
        final int q = name.indexOf('?');
        if (q >= 0) {
            name = name.substring(0, q);
        }
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        if (name.length() == 0 || name.endsWith("/")) {
            name = name + "index.html";
        }
        FS fs = (FS) naming.lookup(FS_PORTAL);
        if (fs == null) {
            window.status(generation, "Waiting for the USB stick ...");
            fs = (FS) LookupHelper.waitUntilPortalAvailable(naming, FS_PORTAL);
        }
        window.status(generation, "Reading " + name + " ...");
        Node node = lookup(fs, name);
        if (node != null && node.isDirectory()) {
            name = name + "/index.html";
            node = lookup(fs, name);
        }
        if (node == null) {
            return HtmlDocument.message("File not found",
                "There is no " + name + " on the USB stick.");
        }
        final int length = node.getLength();
        if (length > MAX_SIZE) {
            return HtmlDocument.message("File too large", name + " has " + length + " bytes.");
        }
        final MemoryManager mm = (MemoryManager) naming.lookup("MemoryManager");
        final Memory buffer = mm.alloc(4096);
        final byte[] data = new byte[length];
        int pos = 0;
        while (pos < length) {
            final int n = node.read(buffer, pos, Math.min(length - pos, buffer.size()));
            if (n <= 0) {
                return HtmlDocument.message("Cannot read the file",
                    name + ": read " + pos + " of " + length + " bytes. Is the USB stick still there?");
            }
            buffer.copyToByteArray(data, pos, 0, n);
            pos += n;
        }
        String bodyText = decode(data, 0, length);
        // Fetch linked stylesheets from the USB stick and build CSS rules
        CssRule[] cssRules = loadFileStyleSheets(bodyText, name, fs);
        return HtmlDocument.parse(bodyText, !isHtmlName(name), cssRules);
    }

    private static Node lookup(FS fs, String name) {
        try {
            return fs.lookup(name);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isHtmlName(String name) {
        final String n = name.toLowerCase();
        return n.endsWith(".html") || n.endsWith(".htm") || n.indexOf('.') < 0;
    }

    // ---------------------------------------------------------------- file: stylesheets

    /** Fetch every <link rel="stylesheet" href="..."> referenced in html, resolved
     *  relative to the current file's directory on the USB stick, and return the
     *  combined CSS rules. */
    private CssRule[] loadFileStyleSheets(String html, String currentFile, FS fs) {
        Vector urls = extractStyleSheetUrls(html, currentFile);
        if (debug) {
            Debug.out.println("PageLoader: found " + urls.size() + " stylesheet(s) for file: " + currentFile);
        }
        StringBuffer allCss = new StringBuffer();
        for (int k = 0; k < urls.size(); k++) {
            String resolved = (String) urls.elementAt(k);
            if (debug) {
                Debug.out.println("PageLoader: reading stylesheet " + resolved);
            }
            try {
                String cssText = readCssFile(fs, resolved);
                if (cssText != null && cssText.length() > 0) {
                    if (debug) {
                        Debug.out.println("PageLoader: stylesheet " + resolved + " loaded "
                            + cssText.length() + " bytes");
                    }
                    if (allCss.length() > 0) {
                        allCss.append('\n');
                    }
                    allCss.append(cssText);
                } else if (debug) {
                    Debug.out.println("PageLoader: stylesheet " + resolved + " returned no content");
                }
            } catch (Throwable t) {
                if (debug) {
                    Debug.out.println("PageLoader: stylesheet " + resolved + " failed: "
                        + t.getClass().getName() + ": " + (t.getMessage() != null ? t.getMessage() : ""));
                }
                // A failed stylesheet must not break the page
            }
        }
        if (allCss.length() == 0) {
            if (debug) {
                Debug.out.println("PageLoader: no CSS loaded for file: " + currentFile);
            }
            return new CssRule[0];
        }
        CssRule[] rules = CssParser.parse(allCss.toString());
        if (debug) {
            Debug.out.println("PageLoader: parsed " + rules.length + " CSS rules for file: " + currentFile);
        }
        return rules;
    }

    /** Read a CSS file from the USB stick and return its text, or null. */
    private String readCssFile(FS fs, String path) throws Exception {
        String name = path;
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        if (name.length() == 0) {
            if (debug) {
                Debug.out.println("PageLoader: readCssFile: empty path " + path);
            }
            return null;
        }
        Node node = lookup(fs, name);
        if (node == null || node.isDirectory()) {
            if (debug) {
                Debug.out.println("PageLoader: readCssFile: not found or directory " + path);
            }
            return null;
        }
        int length = node.getLength();
        if (length > MAX_SIZE) {
            if (debug) {
                Debug.out.println("PageLoader: readCssFile: too large " + path + " (" + length + " bytes)");
            }
            return null;
        }
        if (debug) {
            Debug.out.println("PageLoader: readCssFile: reading " + path + " (" + length + " bytes)");
        }
        MemoryManager mm = (MemoryManager) naming.lookup("MemoryManager");
        Memory buffer = mm.alloc(4096);
        byte[] data = new byte[length];
        int pos = 0;
        while (pos < length) {
            int n = node.read(buffer, pos, Math.min(length - pos, buffer.size()));
            if (n <= 0) {
                break;
            }
            buffer.copyToByteArray(data, pos, 0, n);
            pos += n;
        }
        return decode(data, 0, length);
    }

    // ---------------------------------------------------------------- http://

    private void loadHttp(Page page) throws Exception {
        String current = url;
        for (int redirects = 0; ; redirects++) {
            final String root = Url.root(current);
            final boolean secure = Url.isHttps(current);
            String hostPort = root.substring(Url.schemeLength(current));
            String host = hostPort;
            int port = secure ? 443 : 80;
            final int colon = hostPort.indexOf(':');
            if (colon >= 0) {
                host = hostPort.substring(0, colon);
                port = toInt(hostPort.substring(colon + 1));
            }
            if (port <= 0 || port > 65535) {
                page.document = HtmlDocument.message("Bad address", "The port in " + current + " is not valid.");
                return;
            }
            final NetInit net = (NetInit) naming.lookup("NET");
            if (net == null) {
                page.document = HtmlDocument.message("No network", "There is no network to reach " + host + ".");
                return;
            }
            IPAddress address;
            if (isIPv4(host)) {
                address = new IPv4Address(host);
            } else {
                window.status(generation, "Looking up " + host + " ...");
                address = net.resolve(host);
                if (address == null) {
                    page.document = HtmlDocument.message("Server not found",
                        "The name servers know no address for " + host + ".");
                    return;
                }
            }
            window.status(generation, "Connecting to " + host + " (" + address + "):" + port + " ...");
            final Receiver receiver = request(address, host, port, Url.path(current), secure);
            final byte[] answer = receiver.answer();
            if (receiver.error != null && answer.length == 0) {
                page.document = HtmlDocument.message("Connection failed",
                    "The connection to " + host + ":" + port + " failed: " + receiver.error);
                return;
            }
            page.security = secure ? "encrypted (TLS 1.3), certificate not verified" : null;
            final int headerEnd = headerEnd(answer, answer.length);
            if (headerEnd < 0) {
                page.document = HtmlDocument.message("No answer",
                    host + ":" + port + " sent no HTTP answer (" + answer.length + " bytes).");
                return;
            }
            final String header = decode(answer, 0, headerEnd);
            final int status = statusCode(header);
            final String location = headerValue(header, "location");
            if (status >= 300 && status < 400 && location != null && redirects < MAX_REDIRECTS) {
                current = Url.resolve(current, location);
                page.url = current;
                if (!Url.isHttp(current)) {
                    page.document = HtmlDocument.message("Not supported", "The server sent the browser to " + current);
                    return;
                }
                continue;
            }
            int bodyLength = answer.length - headerEnd;
            final String contentLength = headerValue(header, "content-length");
            if (contentLength != null) {
                bodyLength = Math.min(bodyLength, toInt(contentLength));
            }
            final String type = headerValue(header, "content-type");
            final boolean plain = type != null && !type.toLowerCase().startsWith("text/html");
            if (type != null && !type.toLowerCase().startsWith("text/")) {
                page.document = HtmlDocument.message("Cannot show this page",
                    current + " is " + type + ", not text.");
                return;
            }
            String bodyText = decode(answer, headerEnd, bodyLength);
            // Fetch linked stylesheets and build CSS rules
            CssRule[] cssRules = loadStyleSheets(bodyText, current);
            page.document = HtmlDocument.parse(bodyText, plain, cssRules);
            return;
        }
    }

    // ---------------------------------------------------------------- stylesheets

    /** Fetch every <link rel="stylesheet" href="..."> referenced in html, resolved
     *  relative to base, and return the combined CSS rules. */
    private CssRule[] loadStyleSheets(String html, String base) {
        Vector urls = extractStyleSheetUrls(html, base);
        if (debug) {
            Debug.out.println("PageLoader: found " + urls.size() + " stylesheet(s) for " + base);
        }
        StringBuffer allCss = new StringBuffer();
        for (int k = 0; k < urls.size(); k++) {
            String cssUrl = (String) urls.elementAt(k);
            if (debug) {
                Debug.out.println("PageLoader: fetching stylesheet " + cssUrl);
            }
            try {
                String cssText = fetchCssText(cssUrl);
                if (cssText != null && cssText.length() > 0) {
                    if (debug) {
                        Debug.out.println("PageLoader: stylesheet " + cssUrl + " loaded "
                            + cssText.length() + " bytes");
                    }
                    if (allCss.length() > 0) {
                        allCss.append('\n');
                    }
                    allCss.append(cssText);
                } else if (debug) {
                    Debug.out.println("PageLoader: stylesheet " + cssUrl + " returned no content");
                }
            } catch (Throwable t) {
                if (debug) {
                    Debug.out.println("PageLoader: stylesheet " + cssUrl + " failed: "
                        + t.getClass().getName() + ": " + (t.getMessage() != null ? t.getMessage() : ""));
                }
                // A failed stylesheet must not break the page
            }
        }
        if (allCss.length() == 0) {
            if (debug) {
                Debug.out.println("PageLoader: no CSS loaded for " + base);
            }
            return new CssRule[0];
        }
        CssRule[] rules = CssParser.parse(allCss.toString());
        if (debug) {
            Debug.out.println("PageLoader: parsed " + rules.length + " CSS rules for " + base);
        }
        return rules;
    }

    /** Extract stylesheet URLs from HTML, resolved relative to base. */
    private static Vector extractStyleSheetUrls(String html, String base) {
        Vector urls = new Vector();
        int i = 0;
        while (i < html.length()) {
            int link = html.indexOf("<link", i);
            if (link < 0) {
                break;
            }
            int end = html.indexOf('>', link);
            if (end < 0) {
                break;
            }
            String tag = html.substring(link, end + 1);
            String rel = HtmlDocument.attribute(tag, "rel");
            if ("stylesheet".equalsIgnoreCase(rel)) {
                String href = HtmlDocument.attribute(tag, "href");
                if (href != null && href.length() > 0) {
                    urls.addElement(Url.resolve(base, href));
                }
            }
            i = end + 1;
        }
        return urls;
    }

    /** Fetch a URL over HTTP(S) and return the body as text, or null on failure. */
    private String fetchCssText(String urlString) throws Exception {
        final String root = Url.root(urlString);
        final boolean secure = Url.isHttps(urlString);
        String hostPort = root.substring(Url.schemeLength(urlString));
        String host = hostPort;
        int port = secure ? 443 : 80;
        final int colon = hostPort.indexOf(':');
        if (colon >= 0) {
            host = hostPort.substring(0, colon);
            port = toInt(hostPort.substring(colon + 1));
        }
        if (port <= 0 || port > 65535) {
            return null;
        }
        final NetInit net = (NetInit) naming.lookup("NET");
        if (net == null) {
            return null;
        }
        IPAddress address;
        if (isIPv4(host)) {
            address = new IPv4Address(host);
        } else {
            address = net.resolve(host);
            if (address == null) {
                return null;
            }
        }
        final Socket socket = new Socket(address.toString(), port);
        String path = Url.path(urlString);
        final String request = "GET " + path + " HTTP/1.0\r\n"
            + "Host: " + host + (port != (secure ? 443 : 80) ? ":" + port : "") + "\r\n"
            + "User-Agent: JavaOS-Browser\r\n"
            + "Accept: text/css\r\n"
            + "Connection: close\r\n\r\n";
        Receiver receiver;
        if (secure) {
            final Clock clock = (Clock) naming.lookup("Clock");
            final CPUManager cpu0 = (CPUManager) naming.lookup("CPUManager");
            final TlsClient tls = new TlsClient(socket.getInputStream(), socket.getOutputStream(), host,
                seed(clock, cpu0));
            receiver = new Receiver(tls, toBytes(request));
        } else {
            final OutputStream out = socket.getOutputStream();
            out.write(toBytes(request));
            out.flush();
            receiver = new Receiver(socket.getInputStream());
        }
        new Thread(receiver, "Browser-CssLoader").start();
        final Clock clock = (Clock) naming.lookup("Clock");
        final CPUManager cpu = (CPUManager) naming.lookup("CPUManager");
        int lastCount = 0;
        int lastChange = clock.getTimeInMillis();
        while (!receiver.done) {
            final int count = receiver.count;
            final int now = clock.getTimeInMillis();
            if (count != lastCount) {
                lastCount = count;
                lastChange = now;
                if (complete(receiver.data, count)) {
                    break;
                }
            } else if (now - lastChange > (count == 0 ? ANSWER_MILLIS : QUIET_MILLIS)) {
                break;
            }
            if (count >= MAX_SIZE) {
                break;
            }
            cpu.yield();
        }
        new Thread(new Closer(socket), "Browser-CssClose").start();
        final byte[] answer = receiver.answer();
        if (answer.length == 0) {
            return null;
        }
        final int headerEnd = headerEnd(answer, answer.length);
        if (headerEnd < 0) {
            return null;
        }
        int bodyLength = answer.length - headerEnd;
        final String contentLength = headerValue(decode(answer, 0, headerEnd), "content-length");
        if (contentLength != null) {
            bodyLength = Math.min(bodyLength, toInt(contentLength));
        }
        return decode(answer, headerEnd, bodyLength);
    }

    /** Sends the request and receives the whole answer, header and body */
    private Receiver request(IPAddress address, String host, int port, String path, boolean secure)
            throws Exception {
        // The dotted address: the system's Socket(IPAddress, int) is not in the JDK
        final Socket socket = new Socket(address.toString(), port);
        final String request = "GET " + path + " HTTP/1.0\r\n"
            + "Host: " + host + (port != (secure ? 443 : 80) ? ":" + port : "") + "\r\n"
            + "User-Agent: JavaOS-Browser\r\n"
            + "Accept: text/html, text/plain\r\n"
            + "Connection: close\r\n\r\n";
        final Clock clock = (Clock) naming.lookup("Clock");
        final CPUManager cpu0 = (CPUManager) naming.lookup("CPUManager");

        // TCPInputStream.read() does not return -1 at the end: read in another thread,
        // and stop at Content-Length or when nothing more comes. Over TLS that thread also
        // does the handshake and sends the request, as both wait for the server.
        final Receiver receiver;
        if (secure) {
            window.status(generation, "Secure connection to " + host + " (TLS 1.3) ...");
            final TlsClient tls = new TlsClient(socket.getInputStream(), socket.getOutputStream(), host,
                seed(clock, cpu0));
            receiver = new Receiver(tls, toBytes(request));
        } else {
            final OutputStream out = socket.getOutputStream();
            out.write(toBytes(request));
            out.flush();
            window.status(generation, "Waiting for " + host + ":" + port + " ...");
            receiver = new Receiver(socket.getInputStream());
        }
        new Thread(receiver, "Browser-Receiver").start();
        final CPUManager cpu = cpu0;
        int lastCount = 0;
        int lastChange = clock.getTimeInMillis();
        while (!receiver.done) {
            final int count = receiver.count;
            final int now = clock.getTimeInMillis();
            if (count != lastCount) {
                lastCount = count;
                lastChange = now;
                if (complete(receiver.data, count)) {
                    break;
                }
            } else if (now - lastChange > (count == 0 ? ANSWER_MILLIS : QUIET_MILLIS)) {
                break;
            }
            if (count >= MAX_SIZE) {
                break;
            }
            cpu.yield();
        }
        // The system's TCP close can wait for a long time: close in another thread
        new Thread(new Closer(socket), "Browser-Close").start();
        return receiver;
    }

    /**
     * Bytes for the keys of a TLS connection: from the processor's random number generator, if
     * it has one, and the cycle counter read between thread switches (when exactly they happen
     * depends on interrupts and the network), the time of day and a counter, hashed by the TLS
     * client.
     */
    private static int connections;

    private static byte[] seed(Clock clock, CPUManager cpu) {
        final byte[] seed = new byte[4 * 40];
        connections++;
        int at = 0;
        Bytes.put32(seed, at, connections);
        at += 4;
        Bytes.put32(seed, at, clock.getTimeInMillis());
        at += 4;
        while (at < seed.length) {
            cpu.yield();
            Bytes.put32(seed, at, clock.getTicks_low() ^ (clock.getTicks_high() << 13));
            at += 4;
        }
        Entropy.add(seed);
        return Entropy.next();
    }

    /** Has the whole answer arrived, as its Content-Length says? */
    private static boolean complete(byte[] data, int count) {
        final int end = headerEnd(data, count);
        if (end < 0) {
            return false;
        }
        final String length = headerValue(decode(data, 0, end), "content-length");
        return length != null && count - end >= toInt(length);
    }

    /** Closes a connection */
    private static final class Closer implements Runnable {
        private final Socket socket;

        Closer(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                socket.close();
            } catch (Throwable t) {
                // closed already
            }
        }
    }

    /** Reads the answer into data */
    private static final class Receiver implements Runnable {
        private final InputStream in;
        private final TlsClient tls;
        private final byte[] tlsRequest;
        volatile byte[] data = new byte[8192];
        volatile int count;
        volatile boolean done;
        /** What went wrong in the handshake or read, or null */
        volatile String error;

        Receiver(InputStream in) {
            this.in = in;
            this.tls = null;
            this.tlsRequest = null;
        }

        /** Does the handshake, sends the request, receives the decrypted answer */
        Receiver(TlsClient tls, byte[] request) {
            this.in = null;
            this.tls = tls;
            this.tlsRequest = request;
        }

        /** What has arrived */
        byte[] answer() {
            final int n = count;
            final byte[] answer = new byte[n];
            System.arraycopy(data, 0, answer, 0, n);
            return answer;
        }

        @Override
        public void run() {
            try {
                if (tls != null) {
                    tls.handshake();
                    tls.write(tlsRequest);
                }
                while (count < MAX_SIZE) {
                    final int b = tls != null ? tls.read() : in.read();
                    if (b < 0) {
                        break;
                    }
                    if (count == data.length) {
                        final byte[] more = new byte[data.length * 2];
                        System.arraycopy(data, 0, more, 0, count);
                        data = more;
                    }
                    data[count] = (byte) b;
                    count++;
                }
            } catch (Throwable t) {
                // the connection failed or was closed; report why
                if (count == 0) {
                    error = t.getMessage() != null ? t.getMessage() : t.getClass().getName();
                }
            }
            done = true;
        }
    }

    /** The position after the empty line that ends the header, or -1 */
    private static int headerEnd(byte[] d, int count) {
        for (int i = 0; i + 1 < count; i++) {
            if (d[i] == '\n' && d[i + 1] == '\n') {
                return i + 2;
            }
            if (i + 3 < count && d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') {
                return i + 4;
            }
        }
        return -1;
    }

    private static int statusCode(String header) {
        // HTTP/1.1 200 OK
        final int space = header.indexOf(' ');
        return space < 0 ? 0 : toInt(header.substring(space + 1));
    }

    /** The value of a header line, name in lower case; or null */
    private static String headerValue(String header, String name) {
        int i = 0;
        while (i < header.length()) {
            int end = header.indexOf('\n', i);
            if (end < 0) {
                end = header.length();
            }
            final String line = header.substring(i, end);
            final int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
            i = end + 1;
        }
        return null;
    }

    private static boolean isIPv4(String host) {
        int dots = 0;
        int digits = 0;
        for (int i = 0; i < host.length(); i++) {
            final char c = host.charAt(i);
            if (c == '.') {
                if (digits == 0) {
                    return false;
                }
                dots++;
                digits = 0;
            } else if (c >= '0' && c <= '9') {
                digits++;
                if (digits > 3) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return dots == 3 && digits > 0;
    }

    private static int toInt(String s) {
        int v = 0;
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        boolean any = false;
        for (; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            v = v * 10 + (c - '0');
            any = true;
            if (v > 100000000) {
                break;
            }
        }
        return any ? v : -1;
    }

    private static byte[] toBytes(String s) {
        final byte[] b = new byte[s.length()];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) s.charAt(i);
        }
        return b;
    }

    /** The bytes as text: UTF-8 if they are valid UTF-8, else Latin-1; characters the font lacks are replaced */
    static String decode(byte[] d, int off, int len) {
        final StringBuffer b = new StringBuffer(len);
        final int end = off + len;
        final boolean utf8 = isUtf8(d, off, end);
        int i;
        i = off;
        while (i < end) {
            final int c = d[i] & 0xff;
            if (!utf8 || c < 0x80) {
                if (c == '\t' || c == '\n' || c == '\r' || (c >= 32 && c != 0x7f && (c < 0x80 || c >= 0xa0))) {
                    b.append((char) c);
                } else {
                    b.append('?');
                }
                i++;
                continue;
            }
            int n;
            int v;
            if (c >= 0xf0) {
                n = 3;
                v = c & 0x07;
            } else if (c >= 0xe0) {
                n = 2;
                v = c & 0x0f;
            } else {
                n = 1;
                v = c & 0x1f;
            }
            for (int k = 1; k <= n && i + k < end; k++) {
                v = (v << 6) | (d[i + k] & 0x3f);
            }
            b.append(HtmlDocument.toLatin1(v));
            i += n + 1;
        }
        return b.toString();
    }

    /** Are the bytes valid UTF-8? Plain ASCII is; a sequence cut off at the end is accepted */
    private static boolean isUtf8(byte[] d, int off, int end) {
        int i = off;
        while (i < end) {
            final int c = d[i] & 0xff;
            if (c < 0x80) {
                i++;
                continue;
            }
            final int n = c >= 0xc2 && c < 0xe0 ? 1 : c >= 0xe0 && c < 0xf0 ? 2 : c >= 0xf0 && c < 0xf5 ? 3 : -1;
            if (n < 0) {
                return false;
            }
            for (int k = 1; k <= n; k++) {
                if (i + k >= end) {
                    return true;
                }
                if ((d[i + k] & 0xc0) != 0x80) {
                    return false;
                }
            }
            i += n + 1;
        }
        return true;
    }
}
