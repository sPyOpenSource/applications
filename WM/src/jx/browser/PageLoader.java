package jx.browser;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

import jx.fs.FS;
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

/**
 * Fetches a page in its own thread, so the window keeps working, and hands it
 * to the window as a message.
 *
 * file: reads the USB stick through the USBFS portal, the file system the web
 * server uses as well; before the stick is mounted it waits for it.
 * http:// talks HTTP/1.0 to a server given by its IP address.
 */
final class PageLoader implements Runnable {

    /** The USB stick's file system, as the web server names it */
    static final String FS_PORTAL = "USBFS";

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
    }

    private final BrowserWindow window;
    private final String url;
    private final int generation;
    private final Naming naming = InitialNaming.getInitialNaming();

    PageLoader(BrowserWindow window, String url, int generation) {
        this.window = window;
        this.url = url;
        this.generation = generation;
    }

    void start() {
        new Thread(this, "Browser-Loader").start();
    }

    @Override
    public void run() {
        final Page page = new Page();
        page.url = url;
        try {
            if (Url.isFile(url)) {
                page.document = loadFile(Url.path(url));
            } else if (Url.isHttp(url)) {
                loadHttp(page);
            } else {
                page.document = HtmlDocument.message("Not supported",
                    "This browser opens file: (the USB stick) and http:// addresses, not " + url);
            }
        } catch (Throwable t) {
            page.document = HtmlDocument.message("Cannot open the page", url + ": " + describe(t));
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
        return HtmlDocument.parse(decode(data, 0, length), !isHtmlName(name));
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

    // ---------------------------------------------------------------- http://

    private void loadHttp(Page page) throws Exception {
        String current = url;
        for (int redirects = 0; ; redirects++) {
            final String root = Url.root(current);
            String hostPort = root.substring(Url.HTTP.length());
            String host = hostPort;
            int port = 80;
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
            final byte[] answer = request(address, host, port, Url.path(current));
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
            page.document = HtmlDocument.parse(decode(answer, headerEnd, bodyLength), plain);
            return;
        }
    }

    /** Sends the request and returns the whole answer, header and body */
    private byte[] request(IPAddress address, String host, int port, String path) throws Exception {
        // The dotted address: the system's Socket(IPAddress, int) is not in the JDK
        final Socket socket = new Socket(address.toString(), port);
        final String request = "GET " + path + " HTTP/1.0\r\n"
            + "Host: " + host + (port != 80 ? ":" + port : "") + "\r\n"
            + "User-Agent: JavaOS-Browser\r\n"
            + "Accept: text/html, text/plain\r\n"
            + "Connection: close\r\n\r\n";
        final OutputStream out = socket.getOutputStream();
        out.write(toBytes(request));
        out.flush();
        window.status(generation, "Waiting for " + host + ":" + port + " ...");

        // TCPInputStream.read() does not return -1 at the end: read in another thread,
        // and stop at Content-Length or when nothing more comes
        final Receiver receiver = new Receiver(socket.getInputStream());
        new Thread(receiver, "Browser-Receiver").start();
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
        // The system's TCP close can wait for a long time: close in another thread
        new Thread(new Closer(socket), "Browser-Close").start();
        final int count = receiver.count;
        final byte[] answer = new byte[count];
        System.arraycopy(receiver.data, 0, answer, 0, count);
        return answer;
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
        volatile byte[] data = new byte[8192];
        volatile int count;
        volatile boolean done;

        Receiver(InputStream in) {
            this.in = in;
        }

        @Override
        public void run() {
            try {
                while (count < MAX_SIZE) {
                    final int b = in.read();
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
                // the connection is closed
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
