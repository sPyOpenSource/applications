package jx.bluetooth;

/** A packet that grows. Bluetooth has the lowest byte of a number first. */
final class Packet {

    private byte[] data;
    private int length;

    Packet() {
        data = new byte[32];
    }

    Packet add8(int v) {
        room(1);
        data[length] = (byte) v;
        length++;
        return this;
    }

    Packet add16(int v) {
        return add8(v).add8(v >> 8);
    }

    /** The highest byte first, as SDP wants it */
    Packet add16BigEndian(int v) {
        return add8(v >> 8).add8(v);
    }

    Packet add(byte[] b) {
        return add(b, 0, b.length);
    }

    Packet add(byte[] b, int offset, int n) {
        room(n);
        System.arraycopy(b, offset, data, length, n);
        length += n;
        return this;
    }

    Packet addZeros(int n) {
        for (int i = 0; i < n; i++) {
            add8(0);
        }
        return this;
    }

    byte[] toArray() {
        return copy(data, 0, length);
    }

    private void room(int n) {
        if (length + n > data.length) {
            final byte[] more = new byte[2 * (length + n)];
            System.arraycopy(data, 0, more, 0, length);
            data = more;
        }
    }

    // ---------------------------------------------------------------- static helpers

    static int get8(byte[] b, int at) {
        return b[at] & 0xff;
    }

    static int get16(byte[] b, int at) {
        return (b[at] & 0xff) | ((b[at + 1] & 0xff) << 8);
    }

    static int get24(byte[] b, int at) {
        return get16(b, at) | ((b[at + 2] & 0xff) << 16);
    }

    /** Checks the limits itself: the lengths come from devices */
    static byte[] copy(byte[] b, int offset, int n) {
        if (offset < 0 || n < 0 || n > b.length - offset) {
            throw new ArrayIndexOutOfBoundsException();
        }
        final byte[] r = new byte[n];
        System.arraycopy(b, offset, r, 0, n);
        return r;
    }

    static byte[] tail(byte[] b, int offset) {
        return copy(b, offset, b.length - offset);
    }

    /** The other way round: from the order of the packets to the order of the cryptography, and back */
    static byte[] reversed(byte[] b) {
        final byte[] r = new byte[b.length];
        for (int i = 0; i < b.length; i++) {
            r[i] = b[b.length - 1 - i];
        }
        return r;
    }

    static boolean equal(byte[] a, byte[] b) {
        if (a.length != b.length) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length; i++) {
            diff |= a[i] ^ b[i];
        }
        return diff == 0;
    }

    static boolean isZero(byte[] a) {
        int any = 0;
        for (int i = 0; i < a.length; i++) {
            any |= a[i];
        }
        return any == 0;
    }

    /** Text from a device, only the printable characters of ASCII */
    static String text(byte[] b, int offset, int n) {
        final StringBuffer s = new StringBuffer();
        for (int i = offset; i < offset + n && i < b.length && b[i] != 0 && s.length() < 40; i++) {
            final int c = b[i] & 0xff;
            s.append(c >= 0x20 && c < 0x7f ? (char) c : '?');
        }
        return s.toString();
    }

    static String hex(int value, int digits) {
        final StringBuffer s = new StringBuffer();
        for (int i = digits - 1; i >= 0; i--) {
            s.append("0123456789ABCDEF".charAt((value >> (4 * i)) & 15));
        }
        return s.toString();
    }

    /** A device address as people write it */
    static String address(byte[] address) {
        final StringBuffer s = new StringBuffer();
        for (int i = 5; i >= 0; i--) {
            s.append(hex(address[i], 2));
            if (i > 0) {
                s.append(':');
            }
        }
        return s.toString();
    }
}
