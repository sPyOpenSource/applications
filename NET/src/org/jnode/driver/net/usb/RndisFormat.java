package org.jnode.driver.net.usb;

import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;

import org.jnode.driver.bus.usb.USBException;

/**
 * RNDIS, the protocol that most Android phones use when they share their network by USB. There are
 * messages for the control pipe, with a response to each one, and a header for each frame.
 */
final class RndisFormat extends FrameFormat {

    private static final int SEND_ENCAPSULATED_COMMAND = 0x00;
    private static final int GET_ENCAPSULATED_RESPONSE = 0x01;

    private static final int MSG_PACKET = 1;
    private static final int MSG_INIT = 2;
    private static final int MSG_QUERY = 4;
    private static final int MSG_SET = 5;
    private static final int MSG_KEEPALIVE = 8;
    private static final int COMPLETION = 0x80000000;

    private static final int OID_PACKET_FILTER = 0x0001010E;
    private static final int OID_PERMANENT_ADDRESS = 0x01010101;
    private static final int OID_CURRENT_ADDRESS = 0x01010102;
    private static final int FILTER_DIRECTED_AND_BROADCAST = 0x09;

    private static final int PACKET_HEADER = 44;
    /** Offsets in the messages count from here */
    private static final int OFFSET_BASE = 8;
    private static final int RX_SIZE = 2048;
    private static final int CONTROL_SIZE = 1024;
    /** Some devices want this space in the question for the address */
    private static final int ADDRESS_SPACE = 48;

    private static final int RESPONSE_ATTEMPTS = 50;
    private static final int RESPONSE_DELAY = 20;

    private final Memory message;
    private int requestId;

    RndisFormat() {
        message = ((MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager")).alloc(CONTROL_SIZE);
    }

    @Override
    String getName() {
        return "RNDIS";
    }

    @Override
    byte[] init(Control control) throws USBException {
        clear(24);
        put(12, 1); // version 1.0
        put(16, 0);
        put(20, RX_SIZE);
        command(control, MSG_INIT, 24);

        byte[] address = queryAddress(control, OID_PERMANENT_ADDRESS);
        if (address == null) {
            address = queryAddress(control, OID_CURRENT_ADDRESS);
        }
        if (address == null) {
            // Any address of our own will do: the phone sends to it, nobody else sees it
            address = new byte[] {0x02, 0x4A, 0x58, 0x00, 0x00, 0x01};
            final int t = ((Clock) InitialNaming.getInitialNaming().lookup("Clock")).getTimeInMillis();
            address[3] = (byte) (t >> 16);
            address[4] = (byte) (t >> 8);
            address[5] = (byte) t;
            Debug.out.println("RNDIS: the device has no Ethernet address for us ("
                + addressProblem + "), using a local one");
        }
        return address;
    }

    /** Why the last query for an address gave none */
    private String addressProblem;

    /** The 6 bytes the device answers for this OID, or null */
    private byte[] queryAddress(Control control, int oid) {
        try {
            clear(28 + ADDRESS_SPACE);
            put(12, oid);
            put(16, ADDRESS_SPACE);
            put(20, 28 - OFFSET_BASE);
            final int length = command(control, MSG_QUERY, 28 + ADDRESS_SPACE);
            final int size = get(16);
            final int offset = get(20) + OFFSET_BASE;
            if (size < 6 || offset < 24 || offset > length - 6) {
                addressProblem = "answer of " + length + " bytes, " + size + " at " + offset;
                return null;
            }
            final byte[] address = new byte[6];
            int any = 0;
            for (int i = 0; i < 6; i++) {
                address[i] = message.get8(offset + i);
                any |= address[i];
            }
            if (any == 0 || (address[0] & 1) != 0) {
                addressProblem = "not a unicast address";
                return null;
            }
            return address;
        } catch (USBException ex) {
            addressProblem = ex.getMessage();
            return null;
        }
    }

    @Override
    void enableReceive(Control control) throws USBException {
        clear(32);
        put(12, OID_PACKET_FILTER);
        put(16, 4);
        put(20, 28 - OFFSET_BASE);
        put(28, FILTER_DIRECTED_AND_BROADCAST);
        command(control, MSG_SET, 32);
    }

    /**
     * Send the message and wait for its response, which replaces it.
     *
     * @return the length of the response
     */
    private int command(Control control, int type, int length) throws USBException {
        final int id = ++requestId;
        put(0, type);
        put(4, length);
        put(8, id);
        control.send(SEND_ENCAPSULATED_COMMAND, 0, message, length);
        // The device tells by an interrupt endpoint when the response is ready. Asking works too.
        for (int i = 0; i < RESPONSE_ATTEMPTS; i++) {
            control.delay(RESPONSE_DELAY);
            int received = 0;
            try {
                received = control.receive(GET_ENCAPSULATED_RESPONSE, 0, message, CONTROL_SIZE);
            } catch (USBException ex) {
                continue; // not ready yet
            }
            if (received >= 16 && get(0) == (type | COMPLETION) && get(8) == id) {
                if (get(12) != 0) {
                    throw new USBException("RNDIS: message " + type + " refused, status 0x"
                        + Integer.toHexString(get(12)));
                }
                return received;
            }
            if (received >= 12 && get(0) == MSG_KEEPALIVE) {
                final int keepAlive = get(8);
                clear(16);
                put(0, MSG_KEEPALIVE | COMPLETION);
                put(4, 16);
                put(8, keepAlive);
                control.send(SEND_ENCAPSULATED_COMMAND, 0, message, 16);
            }
            // anything else is a status message or an old response
        }
        throw new USBException("RNDIS: no response to message " + type);
    }

    private void clear(int length) {
        for (int i = 0; i < length; i++) {
            message.set8(i, (byte) 0);
        }
    }

    private int get(int offset) {
        return message.getLittleEndian32(offset);
    }

    private void put(int offset, int value) {
        message.setLittleEndian32(offset, value);
    }

    @Override
    int getReceiveSize() {
        return RX_SIZE;
    }

    @Override
    int getHeaderSize() {
        return PACKET_HEADER;
    }

    @Override
    int finish(Memory transfer, int length, int maxPacketSize) {
        final int size = PACKET_HEADER + length;
        for (int i = 16; i < PACKET_HEADER; i += 4) {
            transfer.setLittleEndian32(i, 0);
        }
        transfer.setLittleEndian32(0, MSG_PACKET);
        transfer.setLittleEndian32(4, size);
        transfer.setLittleEndian32(8, PACKET_HEADER - OFFSET_BASE);
        transfer.setLittleEndian32(12, length);
        if (size % maxPacketSize == 0) {
            transfer.set8(size, (byte) 0); // after the end of the message
            return size + 1;
        }
        return size;
    }

    @Override
    void unpack(Memory transfer, int length, Receiver receiver) {
        int start = 0;
        while (length - start >= PACKET_HEADER) {
            final int left = length - start;
            final int size = transfer.getLittleEndian32(start + 4);
            if (size < PACKET_HEADER || size > left) {
                return;
            }
            if (transfer.getLittleEndian32(start) == MSG_PACKET) {
                final int offset = transfer.getLittleEndian32(start + 8);
                final int data = transfer.getLittleEndian32(start + 12);
                // Subtractions, because the sum of two wrong numbers can look right
                if (offset >= PACKET_HEADER - OFFSET_BASE && offset <= size - OFFSET_BASE
                    && data > 0 && data <= size - OFFSET_BASE - offset) {
                    receiver.frameReceived(transfer, start + OFFSET_BASE + offset, data);
                }
            }
            start += size;
        }
    }
}
