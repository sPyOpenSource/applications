package jx.browser;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

import jx.fs.FS;
import jx.fs.Node;
import jx.net.IPAddress;
import jx.net.IPv4Address;
import jx.net.NetInit;
import jx.net.tls.Bytes;
import jx.net.tls.Entropy;
import jx.net.tls.TlsClient;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.LookupHelper;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;
import jx.zero.Debug;

/**
 * Raw byte fetching shared by page/CSS loading and image loading.
 * File URLs read the USB stick; http(s) URLs speak HTTP/1.0 (TLS 1.3 for https).
 */
final class ResourceFetcher {
    static final String FS_PORTAL = "USBFS";
    static final String USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static final int MAX_SIZE = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final int QUIET_MILLIS = 3000;
    private static final int ANSWER_MILLIS = 20000;

    static final class FetchException extends Exception {
        final String title;

        FetchException(String title, String message) {
            super(message);
            this.title = title;
        }
    }

    static final class Response {
        String url;
        String security;
        int status;
        String contentType;
        byte[] body;
    }

    private ResourceFetcher() {
    }

    /** Fetch raw bytes for an image or stylesheet; failures throw. */
    static byte[] fetchBytes(Naming naming, String url) throws Exception {
        return fetch(naming, url, "*/*", null, 0, false).body;
    }

    /**
     * Fetch a URL and return metadata plus the raw body. reportStatus is true
     * for page loads (existing status-line messages) and false for images/CSS.
     */
    static Response fetch(Naming naming, String url, String accept, BrowserWindow window,
            int generation, boolean reportStatus) throws Exception {
        return fetch(naming, url, accept, window, generation, reportStatus, "GET", null, null);
    }

    static Response fetch(Naming naming, String url, String accept, BrowserWindow window,
            int generation, boolean reportStatus, String method, String contentType, String body)
            throws Exception {
        if (Url.isFile(url)) {
            final Response r = new Response();
            r.url = url;
            r.status = 200;
            r.body = readFile(naming, Url.path(url), window, generation, reportStatus);
            return r;
        }
        if (!Url.isHttp(url)) {
            throw new FetchException("Not supported",
                "This browser opens file: (the USB stick), http:// and https:// addresses, not " + url);
        }
        String current = url;
        String currentMethod = method;
        String currentType = contentType;
        String currentBody = body;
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
                throw new FetchException("Bad address", "The port in " + current + " is not valid.");
            }
            final NetInit net = (NetInit) naming.lookup("NET");
            if (net == null) {
                throw new FetchException("No network", "There is no network to reach " + host + ".");
            }
            IPAddress address;
            if (isIPv4(host)) {
                address = new IPv4Address(host);
            } else {
                if (reportStatus) {
                    window.status(generation, "Looking up " + host + " ...");
                }
                address = net.resolve(host);
                if (address == null) {
                    throw new FetchException("Server not found",
                        "The name servers know no address for " + host + ".");
                }
            }
            if (reportStatus) {
                window.status(generation, "Connecting to " + host + " (" + address + "):" + port + " ...");
            }
            final Receiver receiver = request(naming, address, host, port, Url.path(current), accept,
                secure, window, generation, reportStatus, currentMethod, currentType, currentBody);
            final byte[] answer = receiver.answer();
            if (receiver.error != null && answer.length == 0) {
                throw new FetchException("Connection failed",
                    "The connection to " + host + ":" + port + " failed: " + receiver.error);
            }
            final int headerEnd = headerEnd(answer, answer.length);
            if (headerEnd < 0) {
                throw new FetchException("No answer",
                    host + ":" + port + " sent no HTTP answer (" + answer.length + " bytes).");
            }
            final String header = decode(answer, 0, headerEnd);
            final int status = statusCode(header);
            final String location = headerValue(header, "location");
            if (status >= 300 && status < 400 && location != null) {
                if (redirects >= MAX_REDIRECTS) {
                    throw new FetchException("Too many redirects", "The page redirected too many times.");
                }
                current = Url.resolve(current, location);
                if (!Url.isHttp(current)) {
                    throw new FetchException("Not supported", "The server sent the browser to " + current);
                }
                if (switchesToGet(status, currentMethod)) {
                    currentMethod = "GET";
                    currentType = null;
                    currentBody = null;
                }
                continue;
            }
            int bodyLength = answer.length - headerEnd;
            final String contentLength = headerValue(header, "content-length");
            if (contentLength != null) {
                bodyLength = Math.min(bodyLength, toInt(contentLength));
            }
            if (bodyLength < 0) {
                bodyLength = 0;
            }
            final Response r = new Response();
            r.url = current;
            r.security = secure ? "encrypted (TLS 1.3), certificate not verified" : null;
            r.status = status;
            r.contentType = headerValue(header, "content-type");
            r.body = new byte[bodyLength];
            System.arraycopy(answer, headerEnd, r.body, 0, bodyLength);
            return r;
        }
    }

    static boolean switchesToGet(int status, String method) {
        return status == 303
            || ((status == 301 || status == 302) && "POST".equals(method));
    }

    // ---------------------------------------------------------------- file:

    private static byte[] readFile(Naming naming, String path, BrowserWindow window,
            int generation, boolean reportStatus) throws Exception {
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
            if (!reportStatus) {
                throw new FetchException("USB stick not available", "There is no USB stick file system.");
            }
            window.status(generation, "Waiting for the USB stick ...");
            fs = (FS) LookupHelper.waitUntilPortalAvailable(naming, FS_PORTAL);
        }
        if (reportStatus) {
            window.status(generation, "Reading " + name + " ...");
        }
        Node node = lookup(fs, name);
        if (node != null && node.isDirectory()) {
            name = name + "/index.html";
            node = lookup(fs, name);
        }
        if (node == null) {
            throw new FetchException("File not found", "There is no " + name + " on the USB stick.");
        }
        final int length = node.getLength();
        if (length < 0 || length > MAX_SIZE) {
            throw new FetchException("File too large", name + " has " + length + " bytes.");
        }
        final MemoryManager mm = (MemoryManager) naming.lookup("MemoryManager");
        final Memory buffer = mm.alloc(4096);
        final byte[] data = new byte[length];
        int pos = 0;
        while (pos < length) {
            final int n = node.read(buffer, pos, Math.min(length - pos, buffer.size()));
            if (n <= 0) {
                throw new FetchException("Cannot read the file",
                    name + ": read " + pos + " of " + length + " bytes. Is the USB stick still there?");
            }
            buffer.copyToByteArray(data, pos, 0, n);
            pos += n;
        }
        return data;
    }

    private static Node lookup(FS fs, String name) {
        try {
            return fs.lookup(name);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- network

    /** HTTP/1.0 request line and headers for a GET request. */
    static String requestHeaders(String host, int port, String path, String accept, boolean secure) {
        return requestHeaders("GET", host, port, path, accept, secure, null, null);
    }

    static String requestHeaders(String method, String host, int port, String path, String accept,
            boolean secure, String contentType, String body) {
        final StringBuffer b = new StringBuffer();
        b.append(method).append(' ').append(path).append(" HTTP/1.0\r\n");
        b.append("Host: ").append(host);
        if (port != (secure ? 443 : 80)) {
            b.append(':').append(port);
        }
        b.append("\r\n");
        b.append("User-Agent: ").append(USER_AGENT).append("\r\n");
        b.append("Accept: ").append(accept).append("\r\n");
        if (contentType != null) {
            b.append("Content-Type: ").append(contentType).append("\r\n");
        }
        if (body != null) {
            b.append("Content-Length: ").append(body.length()).append("\r\n");
        }
        b.append("Connection: close\r\n\r\n");
        return b.toString();
    }

    private static Receiver request(Naming naming, IPAddress address, String host, int port,
            String path, String accept, boolean secure, BrowserWindow window, int generation,
            boolean reportStatus, String method, String contentType, String body) throws Exception {
        final Socket socket = new Socket(address.toString(), port);
        final String headers = requestHeaders(method, host, port, path, accept, secure,
            contentType, body);
        final byte[] payload = toBytes(body != null ? headers + body : headers);
        final Clock clock = (Clock) naming.lookup("Clock");
        final CPUManager cpu0 = (CPUManager) naming.lookup("CPUManager");
        final Receiver receiver;
        if (secure) {
            if (reportStatus) {
                window.status(generation, "Secure connection to " + host + " (TLS 1.3) ...");
            }
            final TlsClient tls = new TlsClient(socket.getInputStream(), socket.getOutputStream(),
                host, seed(clock, cpu0));
            receiver = new Receiver(tls, payload);
        } else {
            final OutputStream out = socket.getOutputStream();
            out.write(payload);
            out.flush();
            if (reportStatus) {
                window.status(generation, "Waiting for " + host + ":" + port + " ...");
            }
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
        new Thread(new Closer(socket), "Browser-Close").start();
        return receiver;
    }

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

    private static boolean complete(byte[] data, int count) {
        final int end = headerEnd(data, count);
        if (end < 0) {
            return false;
        }
        final String length = headerValue(decode(data, 0, end), "content-length");
        return length != null && count - end >= toInt(length);
    }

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

    private static final class Receiver implements Runnable {
        private final InputStream in;
        private final TlsClient tls;
        private final byte[] tlsRequest;
        volatile byte[] data = new byte[8192];
        volatile int count;
        volatile boolean done;
        volatile String error;

        Receiver(InputStream in) {
            this.in = in;
            this.tls = null;
            this.tlsRequest = null;
        }

        Receiver(TlsClient tls, byte[] request) {
            this.in = null;
            this.tls = tls;
            this.tlsRequest = request;
        }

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
                if (count == 0) {
                    error = t.getMessage() != null ? t.getMessage() : t.getClass().getName();
                }
            }
            done = true;
        }
    }

    // ---------------------------------------------------------------- parsing helpers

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
        final int space = header.indexOf(' ');
        return space < 0 ? 0 : toInt(header.substring(space + 1));
    }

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

    /** UTF-8 if valid, else Latin-1; Unicode code points are preserved as characters. */
    static String decode(byte[] d, int off, int len) {
        final StringBuffer b = new StringBuffer(len);
        final int end = off + len;
        final boolean utf8 = isUtf8(d, off, end);
        int i = off;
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
            if (v < 0x10000) {
                b.append((char) v);
            } else {
                v -= 0x10000;
                b.append((char) (0xd800 | (v >> 10)));
                b.append((char) (0xdc00 | (v & 0x3ff)));
            }
            i += n + 1;
        }
        return b.toString();
    }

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
