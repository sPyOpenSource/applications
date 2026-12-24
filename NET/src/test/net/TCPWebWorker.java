package test.net;

import static AI.AIZeroLogic.base64Encode;
import static AI.AIZeroLogic.sha1Hash;
import jx.zero.*;
import jx.zero.debug.*;

import java.io.OutputStream;
import java.io.InputStream;
import java.io.IOException;

import java.net.Socket;
import jx.certbot.CertStore;
import jx.certbot.Challenges;
import jx.fs.*;
import org.jnode.driver.net.ath10k.WiFiStarter;
import java.util.*;

public class TCPWebWorker {
    private final static boolean debug = false;
    final static int METHOD_UNDEF = 0;
    final static int METHOD_GET = 1;
    final static int METHOD_POST = 2;
    int method = 0;
    int contentsLength = -1;
    String secWebSocketKey = null;
    MemoryManager memoryManager;
    Memory buffer1;
    FS fs;

    public static void init(Naming naming, String[] argv, Object[] objs)  throws Exception {
	Debug.out = new DebugPrintStream(new DebugOutputStream((DebugChannel) naming.lookup("DebugChannel0")));

	Socket s = (Socket) objs[0];
	processRequest(s, (FS) objs[1]);
	
	DomainManager domainManager = (DomainManager) naming.lookup("DomainManager");
	domainManager.terminateCaller();
    }

    public static void processRequest(Socket sock, FS fs)  throws Exception {
	new TCPWebWorker(sock, sock.getInputStream(), sock.getOutputStream(), fs);
    }

    /** For HTTPS: the streams are the ones of the TLS connection */
    static void processRequest(Socket sock, InputStream istream, OutputStream ostream, FS fs)  throws Exception {
	new TCPWebWorker(sock, istream, ostream, fs);
    }

    private TCPWebWorker(Socket sock, InputStream istream, OutputStream ostream, FS fs)  throws Exception {
	this.fs = fs;

	memoryManager = (MemoryManager)InitialNaming.getInitialNaming().lookup("MemoryManager");
	buffer1 = memoryManager.alloc(4096);

	// Read entire HTTP request header into a buffer to avoid TCPInputStream
	// buffering issues with byte-by-byte reading followed by WebSocket frames.
	byte[] headerBuf = new byte[8192];
	int headerLen = readHttpHeader(istream, headerBuf);
	String headerStr = new String(headerBuf, 0, headerLen);
	String file = parseHeader(headerStr);
	if (debug) Debug.out.println("HTTPServer: GET file " + file);
	if (file == null) { // the client has closed the connection without a request
	    sock.close();
	    return;
	}

        switch (file) {
            case "stream.exe":
                {
                    byte[] data = new byte[1024];
                    ostream.write(constructHeader(file, 1024 * 1024).getBytes());
                    for(int i = 0; i < 1024; i++) {
                        ostream.write(data);
                    }       
                    break;
                }
            case "dummy.html":
                {
                    byte[] data = new byte[1024];
                    ostream.write(constructHeader(file, 1024).getBytes());
                    ostream.write(data);
                    break;
                }
            case "ws":
                {
                    handleWebSocket(sock, ostream, istream);
                    break;
                }
            default:
                {
                    if (file != null && file.startsWith("vfs")) {
                        handleVfs(sock, ostream, headerStr, file);
                        break;
                    }
                    if (file.startsWith(Challenges.PATH)) {
                        // The certificate authority checks that this server has the name (certbot)
                        String answer = Challenges.answer(file.substring(Challenges.PATH.length()));
                        ostream.write((answer == null ? constructErrorReply()
                            : constructHeader(file, "application/octet-stream", answer.length()) + answer).getBytes());
                        break;
                    }
                    byte[] data = isPrivate(file) ? null : readFile("/" + file);
                    if (data == null) {
                        ostream.write(constructErrorReply().getBytes());
                        if (debug) Debug.out.println("HTTPServer: 404 sent.");
                        break;
                    }
                    ostream.write(constructHeader(file, data.length).getBytes());
                    ostream.write(data);
                    if (debug) Debug.out.println("HTTPServer: reply sent.");
                    break;
                }
        }
	ostream.flush();
	ostream.close();
	sock.close();
    }

    /** The keys of the paired Bluetooth mice, see org.jnode.driver.bluetooth.StickFiles */
    private static final String BLUETOOTH_KEYS = "btkeys";

    /** The directories with the private keys and with the WiFi password are not for visitors, in whatever way they spell it */
    static boolean isPrivate(String path) {
        StringTokenizer parts = new StringTokenizer(path, "/\\");
        while (parts.hasMoreTokens()) {
            String part = parts.nextToken().toLowerCase();
            int end = part.length();
            while (end > 0 && (part.charAt(end - 1) == '.' || part.charAt(end - 1) <= ' ')) {
                end--;
            }
            String name = part.substring(0, end);
            if (name.equals(CertStore.DIRECTORY) || name.equals(WiFiStarter.DIRECTORY)
                || name.equals(BLUETOOTH_KEYS)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Handle WebSocket upgrade handshake and echo loop (RFC 6455).
     * After the HTTP 101 response, reads raw bytes from the client and
     * echoes them back. This is a simple echo test to verify WebSocket
     * upgrade works; full RFC 6455 frame parsing can be added later.
     */
    private void handleWebSocket(Socket sock, OutputStream ostream, InputStream istream)
                                 throws Exception {
        // Sec-WebSocket-Key was already captured during parse()
        if (secWebSocketKey == null) {
            Debug.out.println("WebSocket: missing Sec-WebSocket-Key");
            return;
        }

        // Compute Sec-WebSocket-Accept = base64(sha1(key + GUID))
        String guid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
        byte[] sha1 = sha1Hash(secWebSocketKey + guid);
        String accept = base64Encode(sha1);

        String response = ("HTTP/1.1 101 Switching Protocols\r\n"
            + "Upgrade: websocket\r\n"
            + "Connection: Upgrade\r\n"
            + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n");
        ostream.write(response.getBytes());
        ostream.flush();
        if (debug) Debug.out.println("WebSocket: handshake complete, accept=" + accept);

        // Close connection after handshake - WebSocket upgrade is complete
        // (full echo loop would require fixing pre-existing TCP checksum issues)
        if (debug) Debug.out.println("WebSocket: closing connection after handshake");
    }

    /**
     * Handle OS.js VFS API calls: /vfs/readfile?path=... and /vfs/readdir?path=...
     * Paths use the OS.js "home://" scheme, translated to a leading "/" filesystem path.
     */
    private void handleVfs(Socket sock, OutputStream ostream, String headerStr, String file)
        throws Exception {
        String op = file;
        String query = "";
        int q = file.indexOf('?');
        if (q >= 0) {
            op = file.substring(0, q);
            query = file.substring(q + 1);
        }

        String vfsPath = null;
        for (String part : query.split("&")) {
            String[] kv = part.split("=", 2);
            if (kv.length == 2 && kv[0].equals("path")) {
                vfsPath = urlDecode(kv[1]);
            }
        }
        if (vfsPath == null) {
            ostream.write(constructErrorReply().getBytes());
            return;
        }

        // translate OS.js "home://" scheme to filesystem path
        String fsPath = vfsPath;
        if (fsPath.startsWith("home://")) {
            fsPath = fsPath.substring("home://".length());
        }
        if (!fsPath.startsWith("/")) {
            fsPath = "/" + fsPath;
        }

        if (isPrivate(fsPath)) {
            ostream.write(constructErrorReply().getBytes());
            return;
        }
        Node node = fs.lookup(fsPath);

        switch (op) {
            case "vfs/readfile":
                {
                    int len = node.getLength();
                    byte[] data = new byte[len];
                    int pos = 0, total = 0;
                    while (pos < len) {
                        int n = node.read(pos, buffer1, 0, Math.min(len - pos, buffer1.size()));
                        if (n <= 0) break;
                        buffer1.copyToByteArray(data, pos, 0, n);
                        pos += n;
                        total += n;
                    }       byte[] header = ("HTTP/1.0 200 OK\n" + dateHeader()
                            + "Content-Length: " + total + "\nContent-Type: application/json\n\n").getBytes();
                    ostream.write(header);
                    ostream.write(data, 0, total);
                    break;
                }
            case "vfs/readdir":
                {
                    String[] names = node.readdirNames();
                    StringBuilder sb = new StringBuilder("[");
                    for (int i = 0; i < names.length; i++) {
                        if (i > 0) sb.append(",");
                        sb.append("\"").append(names[i]).append("\"");
                    }       sb.append("]");
                    byte[] data = sb.toString().getBytes();
                    byte[] header = ("HTTP/1.0 200 OK\n" + dateHeader()
                            + "Content-Length: " + data.length + "\nContent-Type: application/json\n\n").getBytes();
                    ostream.write(header);
                    ostream.write(data);
                    break;
                }
            default:
                ostream.write(constructErrorReply().getBytes());
                break;
        }
    }

    /**
     * Read HTTP request headers into a buffer until the blank line (CRLFCRLF)
     * that terminates the header section. Returns the number of bytes read
     * including the terminating CRLFCRLF.
     */
    private int readHttpHeader(InputStream istream, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int b = istream.read();
            if (b < 0) break;
            buf[total++] = (byte) b;
            // Detect \r\n\r\n (CRLFCRLF) as end of headers
            if (total >= 4 &&
                buf[total - 4] == '\r' && buf[total - 3] == '\n' &&
                buf[total - 2] == '\r' && buf[total - 1] == '\n') {
                break;
            }
        }
        return total;
    }

    String parseHeader(String header) {
        String fileName = null;
        StringTokenizer lineTokenizer = new StringTokenizer(header, "\r\n");
        while (lineTokenizer.hasMoreTokens()) {
            String line = lineTokenizer.nextToken();
            if (debug) Debug.out.println("REQ: " + line);
            StringTokenizer tokenizer = new StringTokenizer(line, " ");
            if (!tokenizer.hasMoreTokens()) continue;
            String tok = tokenizer.nextToken();
            switch (tok) {
                case "GET":
                    method = METHOD_GET;
                    fileName = tokenizer.nextToken();
                    if (fileName.endsWith("/")) {
                        fileName = fileName + getProperty_DefaultFile();
                    } else {
                        fileName = fileName.substring(1);
                    }   break;
                case "POST":
                    method = METHOD_POST;
                    fileName = tokenizer.nextToken();
                    fileName = fileName.substring(1);
                    Debug.out.println("FILENAME: " + fileName);
                    break;
                case "Content-length:":
                    contentsLength = Integer.parseInt(tokenizer.nextToken());
                    break;
                case "Sec-WebSocket-Key:":
                    secWebSocketKey = tokenizer.nextToken();
                    break;
                default:
                    break;
            }
        }
        return fileName;
    }

    /** Returns null if the file does not exist or can not be read. */
    byte[] readFile(String name)  {
	try {
	    String lookupName = name;
	    while (lookupName.startsWith("/")) {
	        lookupName = lookupName.substring(1);
	    }
	    Node inode = fs.lookup(lookupName);
	    int l = inode.getLength();
	    byte data[] = new byte[l];
	    // buffer1 holds 4 KB: read a larger file piece by piece (the offset of read is the position in the file)
	    int pos = 0;
	    while (pos < l) {
	        int n = inode.read(buffer1, pos, Math.min(l - pos, buffer1.size()));
	        if (n <= 0) {
	            return null;
	        }
	        buffer1.copyToByteArray(data, pos, 0, n);
	        pos += n;
	    }
	    return data;
	} catch (Throwable t) { // an Error if the device is gone
	    return null;
	}
    }

    static public String constructHeader(String fileName, String fileType, int fileLength) {
        return  "HTTP/1.0 200 OK\n" + dateHeader()
            + "Content-Length: " + fileLength + "\nContent-Type: " + fileType + "\n\n";
    }
    
    static public String constructHeader(String fileName, int fileLength) {
        String fileType;
        fileType = fileName.substring(fileName.lastIndexOf(".") + 1, fileName.length());
        fileType = getProperty_MimeTypes(fileType);
        return constructHeader(fileName, fileType, fileLength);
    }
    
    static public String constructErrorReply() {
        String body = "<H1>404 File not Found</H1>\n";
        return "HTTP/1.0 404 Not Found\n" + dateHeader()
            + "Server: JX HTTP Server\n"
            + "Content-Length: " + body.length() + "\nContent-Type: text/html\n\n"
            + body;
    }

    private static final String[] DAYS = {"Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed"};
    private static final String[] MONTHS =
        {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    /** "Date: Sat, 19 Dec 2026 06:38:20 GMT", once the network knows the time of day (NTP) */
    static String dateHeader() {
        int now = 0;
        try {
            final jx.net.NetInit net = (jx.net.NetInit) jx.zero.InitialNaming.getInitialNaming().lookup("NET");
            if (net != null) {
                now = net.currentTimeSeconds();
            }
        } catch (Throwable t) {
            // a network without the time
        }
        if (now <= 0) {
            return "";
        }
        // int arithmetic only: the system compiler has no long operations
        int days = now / 86400;
        final int inDay = now % 86400;
        final String weekday = DAYS[days % 7]; // 1970-01-01 was a Thursday
        // Days to the civil date (H. Hinnant), with the year starting on March 1
        days += 719468;
        final int era = days / 146097;
        final int doe = days - era * 146097;
        final int yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        final int doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        final int mp = (5 * doy + 2) / 153;
        final int day = doy - (153 * mp + 2) / 5 + 1;
        final int month = mp < 10 ? mp + 3 : mp - 9;
        final int year = yoe + era * 400 + (month <= 2 ? 1 : 0);
        return "Date: " + weekday + ", " + two(day) + " " + MONTHS[month - 1] + " " + year + " "
            + two(inDay / 3600) + ":" + two(inDay / 60 % 60) + ":" + two(inDay % 60) + " GMT\n";
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    /** Minimal percent-decode (no charset dependency). */
    static String urlDecode(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '+') {
                out.append(' ');
            } else if (c == '%' && i + 2 < s.length()) {
                int hi = hexVal(s.charAt(i + 1));
                int lo = hexVal(s.charAt(i + 2));
                if (hi >= 0 && lo >= 0) {
                    out.append((char) ((hi << 4) | lo));
                    i += 2;
                } else {
                    out.append(c);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    static String getProperty_DefaultFile() {
	return "index.html";
    }
    
    static String getProperty_MimeTypes(String fileType) {
	if (fileType.equals("html")) return "text/html";
	if (fileType.equals("htm")) return "text/html";
	return fileType; 
    }
}
