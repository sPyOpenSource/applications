package jx.netmanager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

import jx.net.IPAddress;
import jx.net.IPv4Address;
import jx.zero.Debug;

/**
 * Finds the IPv4 address of a host name: asks the name servers the network named in its DHCP
 * answer, or the gateway, which often is one. Answers are kept for their time to live, at least a
 * minute, at most an hour.
 */
final class DNSResolver {

    private static final int DNS_PORT = 53;
    private static final int TYPE_A = 1;
    private static final int TYPE_CNAME = 5;
    private static final int CLASS_IN = 1;
    private static final int TIMEOUT_MILLIS = 2000;
    private static final int ATTEMPTS = 2;
    private static final int CACHE_SIZE = 32;
    private static final int SEND_ATTEMPTS = 4;
    private static final int ARP_WAIT_MILLIS = 300;
    private static final int MIN_TTL = 60;
    private static final int MAX_TTL = 3600;

    private final NetInit net;
    private final jx.zero.Clock clock =
        (jx.zero.Clock) jx.zero.InitialNaming.getInitialNaming().lookup("Clock");

    private final jx.zero.CPUManager cpu =
        (jx.zero.CPUManager) jx.zero.InitialNaming.getInitialNaming().lookup("CPUManager");

    private final String[] cacheNames = new String[CACHE_SIZE];
    private final byte[][] cacheAddresses = new byte[CACHE_SIZE][];
    private final int[] cacheExpiry = new int[CACHE_SIZE];
    private int cacheNext;

    /** Local ports for the questions: a new one for each, so a late answer goes nowhere */
    private int nextPort = 49200;
    private int nextId = 0x2a17;

    DNSResolver(NetInit net) {
        this.net = net;
    }

    /** @return the address of the name, or null if there is none or no server answers */
    /** The name server that gave the last answer. */
    private byte[] lastGood;

    IPAddress resolve(String host, byte[][] servers) {
        return resolve(host, servers, true);
    }

    /**
     * @param report false: no message when no server answers, for callers that ask again and
     *        again by themselves (the time client) and report a failure once
     */
    IPAddress resolve(String host, byte[][] servers, boolean report) {
        if (host == null) {
            return null;
        }
        String name = host.trim().toLowerCase();
        while (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        final byte[] literal = parseIPv4(name);
        if (literal != null) {
            return new IPv4Address(literal);
        }
        if (!validName(name)) {
            Debug.out.println("DNS: not a host name: " + host);
            return null;
        }
        final byte[] cached = fromCache(name);
        if (cached != null) {
            return new IPv4Address(cached);
        }
        if (servers == null || servers.length == 0) {
            Debug.out.println("DNS: no name server");
            return null;
        }
        // The server that answered last time first: the others may not answer at all
        final byte[][] order = new byte[servers.length][];
        final byte[] good = lastGood;
        int first = -1;
        for (int i = 0; i < servers.length && good != null; i++) {
            if (servers[i][0] == good[0] && servers[i][1] == good[1]
                    && servers[i][2] == good[2] && servers[i][3] == good[3]) {
                first = i;
            }
        }
        int k = 0;
        if (first >= 0) {
            order[k++] = servers[first];
        }
        for (int i = 0; i < servers.length; i++) {
            if (i != first) {
                order[k++] = servers[i];
            }
        }
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            for (byte[] server : order) {
                final int[] ttl = new int[1];
                final byte[] address = ask(server, name, ttl);
                if (address != null) {
                    lastGood = server;
                    toCache(name, address, ttl[0]);
                    Debug.out.println("DNS: " + name + " is " + new IPv4Address(address));
                    return new IPv4Address(address);
                }
                if (ttl[0] < 0) {
                    // The server says the name does not exist: asking again does not help
                    Debug.out.println("DNS: " + name + " does not exist");
                    return null;
                }
            }
        }
        if (report) {
            Debug.out.println("DNS: no answer for " + name);
        }
        return null;
    }

    /**
     * One question to one server.
     * @param ttl gets the time to live of the answer, or -1 if the name does not exist
     */
    private byte[] ask(byte[] server, String name, int[] ttl) {
        final int id = (nextId++) & 0xffff;
        final int port = nextPort++;
        if (nextPort > 65000) {
            nextPort = 49200;
        }
        final byte[] query = query(id, name);
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket(port);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            final DatagramPacket packet = new DatagramPacket(query, query.length, InetAddress.getByAddress(server), DNS_PORT);
            // The first try asks ARP for the server's hardware address and fails: try again soon
            for (int i = 0; ; i++) {
                try {
                    socket.send(packet);
                    break;
                } catch (Throwable t) {
                    if (i == SEND_ATTEMPTS - 1) {
                        return null;
                    }
                    pause(ARP_WAIT_MILLIS);
                }
            }
            final int start = clock.getTimeInMillis();
            while (clock.getTimeInMillis() - start < TIMEOUT_MILLIS) {
                // The system's DatagramSocket gives the UDP data without its header and
                // without its length: the counts in the DNS header tell where it ends
                final byte[] answer = new byte[1024];
                socket.receive(new DatagramPacket(answer, answer.length));
                if (u16(answer, 0) != id) {
                    continue; // a late answer to an older question
                }
                return parse(answer, ttl);
            }
        } catch (Throwable t) {
            // a timeout: no answer from this server
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable t) {
                    // closed
                }
            }
        }
        return null;
    }

    /** Waits without Thread.sleep, which the system does not have */
    private void pause(int millis) {
        final int start = clock.getTimeInMillis();
        while (clock.getTimeInMillis() - start < millis) {
            cpu.yield();
        }
    }

    /** A question for the A record of name, recursion desired */
    private static byte[] query(int id, String name) {
        final byte[] q = new byte[12 + name.length() + 2 + 4];
        q[0] = (byte) (id >> 8);
        q[1] = (byte) id;
        q[2] = 0x01; // RD
        q[5] = 1;    // one question
        int p = 12;
        int start = 0;
        while (start <= name.length()) {
            int dot = name.indexOf('.', start);
            if (dot < 0) {
                dot = name.length();
            }
            q[p++] = (byte) (dot - start);
            for (int i = start; i < dot; i++) {
                q[p++] = (byte) name.charAt(i);
            }
            start = dot + 1;
        }
        q[p++] = 0;
        q[p++] = 0;
        q[p++] = TYPE_A;
        q[p++] = 0;
        q[p] = CLASS_IN;
        return q;
    }

    /** The first A record of the answer; ttl[0] gets -1 if the name does not exist */
    private static byte[] parse(byte[] m, int[] ttl) {
        final int flags = u16(m, 2);
        if ((flags & 0x8000) == 0) {
            return null; // not an answer
        }
        final int rcode = flags & 0x0f;
        if (rcode == 3) {
            ttl[0] = -1;
            return null;
        }
        if (rcode != 0) {
            return null;
        }
        final int questions = u16(m, 4);
        final int answers = u16(m, 6);
        int p = 12;
        for (int i = 0; i < questions; i++) {
            p = skipName(m, p);
            if (p < 0) {
                return null;
            }
            p += 4;
        }
        for (int i = 0; i < answers && p < m.length; i++) {
            p = skipName(m, p);
            if (p < 0 || p + 10 > m.length) {
                return null;
            }
            final int type = u16(m, p);
            final int cls = u16(m, p + 2);
            final int recordTtl = (u16(m, p + 4) << 16) | u16(m, p + 6);
            final int length = u16(m, p + 8);
            p += 10;
            if (p + length > m.length) {
                return null;
            }
            // CNAME records come first; the server adds the A records of the canonical name
            if (type == TYPE_A && cls == CLASS_IN && length == 4) {
                ttl[0] = recordTtl;
                return new byte[] {m[p], m[p + 1], m[p + 2], m[p + 3]};
            }
            p += length;
        }
        return null;
    }

    /** The position after a name, which may end with a pointer; -1 if it is broken */
    private static int skipName(byte[] m, int p) {
        while (p < m.length) {
            final int len = m[p] & 0xff;
            if (len == 0) {
                return p + 1;
            }
            if ((len & 0xc0) == 0xc0) {
                return p + 2;
            }
            p += 1 + len;
        }
        return -1;
    }

    private static int u16(byte[] m, int p) {
        return ((m[p] & 0xff) << 8) | (m[p + 1] & 0xff);
    }

    /** The bytes of a dotted address such as 10.0.2.2, or null */
    static byte[] parseIPv4(String s) {
        final byte[] a = new byte[4];
        int part = 0;
        int value = -1;
        for (int i = 0; i <= s.length(); i++) {
            final char c = i < s.length() ? s.charAt(i) : '.';
            if (c >= '0' && c <= '9') {
                value = (value < 0 ? 0 : value * 10) + (c - '0');
                if (value > 255) {
                    return null;
                }
            } else if (c == '.' && value >= 0 && part < 4) {
                a[part++] = (byte) value;
                value = -1;
            } else {
                return null;
            }
        }
        return part == 4 ? a : null;
    }

    private static boolean validName(String name) {
        if (name.length() == 0 || name.length() > 253) {
            return false;
        }
        int label = 0;
        for (int i = 0; i < name.length(); i++) {
            final char c = name.charAt(i);
            if (c == '.') {
                if (label == 0) {
                    return false;
                }
                label = 0;
            } else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_') {
                if (++label > 63) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return label > 0;
    }

    private byte[] fromCache(String name) {
        final int now = clock.getTimeInMillis();
        for (int i = 0; i < CACHE_SIZE; i++) {
            if (name.equals(cacheNames[i])) {
                if (cacheExpiry[i] - now > 0) {
                    return cacheAddresses[i];
                }
                cacheNames[i] = null;
            }
        }
        return null;
    }

    private void toCache(String name, byte[] address, int ttl) {
        final int seconds = Math.max(MIN_TTL, Math.min(MAX_TTL, ttl));
        cacheNames[cacheNext] = name;
        cacheAddresses[cacheNext] = address;
        cacheExpiry[cacheNext] = clock.getTimeInMillis() + seconds * 1000;
        cacheNext = (cacheNext + 1) % CACHE_SIZE;
    }

    /** Forgets all answers, for a new network */
    void clear() {
        for (int i = 0; i < CACHE_SIZE; i++) {
            cacheNames[i] = null;
        }
        lastGood = null;
    }
}
