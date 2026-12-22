package jx.certbot;

import java.io.IOException;
import java.net.Socket;

import jx.net.tls.Bytes;
import jx.net.tls.Entropy;
import jx.net.tls.TlsClient;

/** One request to an https:// address, over a connection of its own, and the answer */
final class HttpsRequest {

    private static final int READ_TIMEOUT = 30000;
    private static final int MAX_HEADER = 16384;
    private static final int MAX_BODY = 262144;

    /** Of the answer */
    int status;
    String body = "";
    private String header = "";

    private HttpsRequest() {
    }

    /**
     * @param contentType of the text to send, null if there is none
     * @throws IOException if there is no whole answer
     */
    static HttpsRequest send(String method, String url, String contentType, String text) throws IOException {
        if (!url.startsWith("https://")) {
            throw new IOException("not an https address: " + url);
        }
        final int slash = url.indexOf('/', 8);
        final String authority = slash < 0 ? url.substring(8) : url.substring(8, slash);
        final String path = slash < 0 ? "/" : url.substring(slash);
        final int colon = authority.indexOf(':');
        final String host = colon < 0 ? authority : authority.substring(0, colon);
        int port = 443;
        if (colon >= 0) {
            port = number(authority.substring(colon + 1), 10);
        }
        if (host.length() == 0 || port <= 0 || port > 65535 || path.indexOf(' ') >= 0) {
            throw new IOException("a bad address: " + url);
        }
        Socket socket = null;
        try {
            socket = new Socket(host, port);
        } catch (Throwable t) {
            throw new IOException("no connection to " + authority + ": " + t.getMessage());
        }
        try {
            socket.setSoTimeout(READ_TIMEOUT);
            final TlsClient tls = new TlsClient(socket.getInputStream(), socket.getOutputStream(), host, Entropy.next());
            tls.handshake();
            final StringBuffer q = new StringBuffer();
            q.append(method).append(' ').append(path).append(" HTTP/1.1\r\nHost: ").append(authority);
            q.append("\r\nUser-Agent: JX-certbot/1.0\r\nAccept: */*\r\nConnection: close\r\n");
            if (contentType != null) {
                q.append("Content-Type: ").append(contentType).append("\r\nContent-Length: ")
                    .append(text.length()).append("\r\n");
            }
            q.append("\r\n");
            if (contentType != null) {
                q.append(text);
            }
            tls.write(CertStore.bytes(q.toString()));
            final HttpsRequest answer = new HttpsRequest();
            answer.receive(tls, method.equals("HEAD"));
            return answer;
        } finally {
            try {
                socket.close();
            } catch (Throwable t) {
                // the answer is complete, or there is another error to report
            }
        }
    }

    private void receive(TlsClient tls, boolean headerOnly) throws IOException {
        final StringBuffer h = new StringBuffer();
        int newLines = 0;
        while (newLines < 2) {
            final int c = tls.read();
            if (c < 0 || h.length() > MAX_HEADER) {
                throw new IOException("the header of the answer is " + (c < 0 ? "cut off" : "too long"));
            }
            if (c == '\n') {
                newLines++;
            } else if (c != '\r') {
                newLines = 0;
            }
            h.append((char) c);
        }
        header = h.toString();
        final int space = header.indexOf(' ');
        status = space < 0 ? -1 : number(header.substring(space + 1), 10);
        if (headerOnly || status == 204) {
            return;
        }
        final Bytes data = new Bytes(4096);
        final String encoding = headerValue("transfer-encoding");
        final String length = headerValue("content-length");
        if (encoding != null && encoding.toLowerCase().equals("chunked")) {
            while (true) {
                final StringBuffer line = new StringBuffer();
                int c;
                while ((c = tls.read()) != '\n') {
                    if (c < 0 || line.length() > 100) {
                        throw new IOException("the answer is cut off");
                    }
                    line.append((char) c);
                }
                final int size = number(line.toString().trim(), 16);
                if (size < 0) {
                    throw new IOException("a bad chunk in the answer");
                }
                if (size == 0) {
                    break;
                }
                readBody(tls, data, size);
                tls.read();
                tls.read(); // the line end after the chunk
            }
        } else if (length != null) {
            readBody(tls, data, number(length, 10));
        } else {
            int c;
            while ((c = tls.read()) >= 0) {
                if (data.length() >= MAX_BODY) {
                    throw new IOException("the answer is too long");
                }
                data.add8(c);
            }
        }
        body = CertStore.text(data.toArray());
    }

    private static void readBody(TlsClient tls, Bytes data, int size) throws IOException {
        if (size < 0 || size > MAX_BODY || data.length() + size > MAX_BODY) {
            throw new IOException("the answer is too long");
        }
        for (int i = 0; i < size; i++) {
            final int c = tls.read();
            if (c < 0) {
                throw new IOException("the answer is cut off");
            }
            data.add8(c);
        }
    }

    /** The number at the start of the text, or -1 */
    private static int number(String text, int base) {
        int n = -1;
        for (int i = 0; i < text.length() && i < 7; i++) {
            final int digit = "0123456789abcdef".indexOf(text.substring(i, i + 1).toLowerCase());
            if (digit < 0 || digit >= base) {
                break;
            }
            n = (n < 0 ? 0 : n * base) + digit;
        }
        return n;
    }

    /** @param name in lower case. @return null if the answer has no such line */
    String headerValue(String name) {
        int from = header.indexOf('\n') + 1;
        while (from > 0 && from < header.length()) {
            int to = header.indexOf('\n', from);
            if (to < 0) {
                to = header.length();
            }
            final String line = header.substring(from, to);
            final int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).toLowerCase().equals(name)) {
                return line.substring(colon + 1).trim();
            }
            from = to + 1;
        }
        return null;
    }
}
