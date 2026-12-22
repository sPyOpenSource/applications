package jx.bluetooth;

/** Asks a classic device for its HID report descriptor (Service Discovery Protocol). */
final class ServiceDiscovery {

    private static final int ERROR_RESPONSE = 0x01;
    private static final int SEARCH_ATTRIBUTE_REQUEST = 0x06;
    private static final int SEARCH_ATTRIBUTE_RESPONSE = 0x07;
    private static final int HID_DESCRIPTOR_LIST = 0x0206;
    private static final int REPORT_DESCRIPTOR = 0x22;
    private static final int TIMEOUT = 5000;
    private static final int MAX_SIZE = 8192;

    /** The types of data elements */
    private static final int UNSIGNED = 1;
    private static final int STRING = 4;
    private static final int SEQUENCE = 6;

    private ServiceDiscovery() {
    }

    /** @return the report descriptor, or an empty array if the device has none */
    static byte[] reportDescriptor(BluetoothHost host, Link link) throws BluetoothException {
        final Link.Channel c = host.l2cap.open(link, L2cap.PSM_SDP);
        final Packet all = new Packet();
        byte[] continuation = {0};
        int size = 0;
        int transaction = 0;
        do {
            transaction++;
            host.hci.send(link, c.remote, request(transaction, continuation));
            final int deadline = host.hci.now() + TIMEOUT;
            while (c.received.size() == 0) {
                if (c.failed) {
                    throw new BluetoothException("the service list of the device was closed");
                }
                host.pump(link, deadline);
            }
            final byte[] p = (byte[]) c.received.elementAt(0);
            c.received.removeElementAt(0);
            if (p.length < 5 || p[0] == ERROR_RESPONSE) {
                break;
            }
            if (p[0] != SEARCH_ATTRIBUTE_RESPONSE || ((p[1] & 0xff) << 8 | (p[2] & 0xff)) != transaction) {
                continue;
            }
            final int count = p.length < 7 ? 0 : (p[5] & 0xff) << 8 | (p[6] & 0xff);
            if (p.length < 8 + count || p.length < 8 + count + (p[7 + count] & 0xff)) {
                break;
            }
            all.add(p, 7, count);
            size += count;
            continuation = Packet.copy(p, 7 + count, 1 + (p[7 + count] & 0xff));
        } while (continuation[0] != 0 && size < MAX_SIZE);
        host.l2cap.close(link, c);
        return find(all.toArray());
    }

    /** All records of the HID service, only the attribute with the descriptors */
    static byte[] request(int transaction, byte[] continuation) {
        final byte[] body = new Packet()
            .add8(0x35).add8(3).add8(0x19).add16BigEndian(0x1124)
            .add16BigEndian(0x0200)
            .add8(0x35).add8(3).add8(0x09).add16BigEndian(HID_DESCRIPTOR_LIST)
            .add(continuation).toArray();
        return new Packet().add8(SEARCH_ATTRIBUTE_REQUEST).add16BigEndian(transaction)
            .add16BigEndian(body.length).add(body).toArray();
    }

    // ---------------------------------------------------------------- data elements

    /** Finds the first report descriptor in the lists of attributes */
    static byte[] find(byte[] d) {
        final int[] e = new int[3];
        if (element(d, 0, d.length, e) && e[0] == SEQUENCE) {
            final int end = e[1] + e[2];
            for (int at = e[1]; element(d, at, end, e); at = e[1] + e[2]) {
                if (e[0] == SEQUENCE) {
                    final byte[] found = inRecord(d, e[1], e[1] + e[2]);
                    if (found.length > 0) {
                        return found;
                    }
                    element(d, at, end, e);
                }
            }
        }
        return new byte[0];
    }

    /** A record is a sequence of attribute numbers and values */
    private static byte[] inRecord(byte[] d, int from, int end) {
        final int[] e = new int[3];
        int at = from;
        while (element(d, at, end, e)) {
            final boolean wanted = e[0] == UNSIGNED && e[2] == 2
                && ((d[e[1]] & 0xff) << 8 | (d[e[1] + 1] & 0xff)) == HID_DESCRIPTOR_LIST;
            if (!element(d, e[1] + e[2], end, e)) {
                break;
            }
            if (wanted && e[0] == SEQUENCE) {
                return inList(d, e[1], e[1] + e[2]);
            }
            at = e[1] + e[2];
        }
        return new byte[0];
    }

    /** Each descriptor is a sequence of its type and its content */
    private static byte[] inList(byte[] d, int from, int end) {
        final int[] e = new int[3];
        for (int at = from; element(d, at, end, e); ) {
            final int next = e[1] + e[2];
            if (e[0] == SEQUENCE && element(d, e[1], next, e) && e[0] == UNSIGNED && e[2] == 1
                && d[e[1]] == REPORT_DESCRIPTOR && element(d, e[1] + 1, next, e) && e[0] == STRING) {
                return Packet.copy(d, e[1], e[2]);
            }
            at = next;
        }
        return new byte[0];
    }

    /**
     * Reads the head of a data element.
     *
     * @param e gets the type, the position of the content and its size
     * @return false if there is no complete element
     */
    private static boolean element(byte[] d, int at, int end, int[] e) {
        if (at >= end) {
            return false;
        }
        final int head = d[at] & 0xff;
        final int index = head & 7;
        int content = at + 1;
        int size = 0;
        if (index < 5) {
            size = head == 0 ? 0 : 1 << index;
        } else {
            final int bytes = 1 << (index - 5);
            if (content + bytes > end) {
                return false;
            }
            for (int i = 0; i < bytes; i++) {
                size = (size << 8) | (d[content + i] & 0xff);
            }
            content += bytes;
        }
        if (size < 0 || size > end - content) {
            return false;
        }
        e[0] = head >> 3;
        e[1] = content;
        e[2] = size;
        return true;
    }
}
