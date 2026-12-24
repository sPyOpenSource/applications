package jx.bluetooth;

import java.util.ArrayList;

/**
 * Puts the packets of a controller together again: USB delivers an event in pieces of 16 or 64
 * bytes, and only the length in its header tells where it ends.
 */
public final class PacketAssembler {

    private static final int EVENT_HEADER = 2;
    private static final int ACL_HEADER = 4;

    private final int type;
    private final int header;
    private final ArrayList packets;
    private byte[] buffer = new byte[300];
    private int length;

    /**
     * @param type EVENT or ACL of {@link HciTransport}
     * @param packets gets the complete packets, with their type in the first byte
     */
    public PacketAssembler(int type, ArrayList packets) {
        this.type = type;
        this.header = type == HciTransport.EVENT ? EVENT_HEADER : ACL_HEADER;
        this.packets = packets;
    }

    /** Forgets an incomplete packet, because a piece is lost */
    public void reset() {
        length = 0;
    }

    public void add(byte[] data, int offset, int count) {
        int from = offset;
        final int end = offset + count;
        while (from < end) {
            int wanted = length < header ? header : header + payload();
            if (wanted > length) {
                final int n = Math.min(wanted - length, end - from);
                room(length + n);
                System.arraycopy(data, from, buffer, length, n);
                length += n;
                from += n;
            }
            if (length >= header) {
                wanted = header + payload();
                if (length == wanted) {
                    final byte[] packet = new byte[1 + length];
                    packet[0] = (byte) type;
                    System.arraycopy(buffer, 0, packet, 1, length);
                    packets.add(packet);
                    length = 0;
                }
            }
        }
    }

    private int payload() {
        return type == HciTransport.EVENT ? buffer[1] & 0xff : Packet.get16(buffer, 2);
    }

    private void room(int size) {
        if (size > buffer.length) {
            final byte[] more = new byte[2 * size];
            System.arraycopy(buffer, 0, more, 0, length);
            buffer = more;
        }
    }
}
