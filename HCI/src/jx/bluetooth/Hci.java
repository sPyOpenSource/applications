package jx.bluetooth;

import java.util.Vector;

/**
 * Commands to the controller and packets to the devices. It sends one command after the other, and
 * never more packets than the controller has buffers for.
 *
 * <p>While it waits for the answer to a command, everything else that arrives is kept for later. So
 * the code that handles an event can use commands, and never finds itself inside of another event.
 */
final class Hci {

    static final int INQUIRY = 0x0401;
    static final int INQUIRY_CANCEL = 0x0402;
    static final int CREATE_CONNECTION = 0x0405;
    static final int DISCONNECT = 0x0406;
    static final int ACCEPT_CONNECTION = 0x0409;
    static final int REJECT_CONNECTION = 0x040A;
    static final int LINK_KEY_REPLY = 0x040B;
    static final int LINK_KEY_NEGATIVE_REPLY = 0x040C;
    static final int PIN_CODE_REPLY = 0x040D;
    static final int PIN_CODE_NEGATIVE_REPLY = 0x040E;
    static final int AUTHENTICATION_REQUESTED = 0x0411;
    static final int SET_CONNECTION_ENCRYPTION = 0x0413;
    static final int REMOTE_NAME_REQUEST = 0x0419;
    static final int IO_CAPABILITY_REPLY = 0x042B;
    static final int USER_CONFIRMATION_REPLY = 0x042C;
    static final int USER_CONFIRMATION_NEGATIVE_REPLY = 0x042D;
    static final int USER_PASSKEY_NEGATIVE_REPLY = 0x042F;
    static final int REMOTE_OOB_NEGATIVE_REPLY = 0x0433;
    static final int IO_CAPABILITY_NEGATIVE_REPLY = 0x0434;
    static final int WRITE_DEFAULT_LINK_POLICY = 0x080F;
    static final int SET_EVENT_MASK = 0x0C01;
    static final int RESET = 0x0C03;
    static final int WRITE_LOCAL_NAME = 0x0C13;
    static final int WRITE_SCAN_ENABLE = 0x0C1A;
    static final int WRITE_CLASS_OF_DEVICE = 0x0C24;
    static final int WRITE_INQUIRY_MODE = 0x0C45;
    static final int WRITE_SIMPLE_PAIRING_MODE = 0x0C56;
    static final int WRITE_LE_HOST_SUPPORT = 0x0C6D;
    static final int READ_LOCAL_VERSION = 0x1001;
    static final int READ_LOCAL_FEATURES = 0x1003;
    static final int READ_BUFFER_SIZE = 0x1005;
    static final int READ_ADDRESS = 0x1009;
    static final int READ_ENCRYPTION_KEY_SIZE = 0x1408;
    static final int LE_SET_EVENT_MASK = 0x2001;
    static final int LE_READ_BUFFER_SIZE = 0x2002;
    static final int LE_SET_SCAN_PARAMETERS = 0x200B;
    static final int LE_SET_SCAN_ENABLE = 0x200C;
    static final int LE_CREATE_CONNECTION = 0x200D;
    static final int LE_CREATE_CONNECTION_CANCEL = 0x200E;
    static final int LE_CONNECTION_UPDATE = 0x2013;
    static final int LE_START_ENCRYPTION = 0x2019;
    static final int LE_CONNECTION_PARAMETER_REPLY = 0x2020;

    static final int EVENT_INQUIRY_COMPLETE = 0x01;
    static final int EVENT_INQUIRY_RESULT = 0x02;
    static final int EVENT_CONNECTION_COMPLETE = 0x03;
    static final int EVENT_CONNECTION_REQUEST = 0x04;
    static final int EVENT_DISCONNECTION_COMPLETE = 0x05;
    static final int EVENT_AUTHENTICATION_COMPLETE = 0x06;
    static final int EVENT_REMOTE_NAME = 0x07;
    static final int EVENT_ENCRYPTION_CHANGE = 0x08;
    static final int EVENT_COMMAND_COMPLETE = 0x0E;
    static final int EVENT_COMMAND_STATUS = 0x0F;
    static final int EVENT_COMPLETED_PACKETS = 0x13;
    static final int EVENT_PIN_CODE_REQUEST = 0x16;
    static final int EVENT_LINK_KEY_REQUEST = 0x17;
    static final int EVENT_LINK_KEY_NOTIFICATION = 0x18;
    static final int EVENT_INQUIRY_RESULT_RSSI = 0x22;
    static final int EVENT_EXTENDED_INQUIRY_RESULT = 0x2F;
    static final int EVENT_ENCRYPTION_KEY_REFRESH = 0x30;
    static final int EVENT_IO_CAPABILITY_REQUEST = 0x31;
    static final int EVENT_USER_CONFIRMATION_REQUEST = 0x33;
    static final int EVENT_USER_PASSKEY_REQUEST = 0x34;
    static final int EVENT_REMOTE_OOB_REQUEST = 0x35;
    static final int EVENT_LE = 0x3E;

    private static final int COMMAND_TIMEOUT = 5000;
    private static final int CREDIT_TIMEOUT = 1000;
    private static final int SEND_TIMEOUT = 5000;

    private final HciTransport transport;
    /** Packets that arrived while a command was waiting for its answer */
    private final Vector deferred = new Vector();
    /** The connections, for the count of the packets that are on their way */
    final Vector links = new Vector();

    private boolean mayCommand = true;
    private int aclSize = 27;
    private int aclFree = 1;
    /** 0 if Low Energy uses the same buffers */
    private int leSize;
    private int leFree;

    Hci(HciTransport transport) {
        this.transport = transport;
    }

    int now() {
        return transport.now();
    }

    void setBuffers(int size, int count) {
        aclSize = Math.max(27, size);
        aclFree = Math.max(1, count);
    }

    void setLeBuffers(int size, int count) {
        leSize = size;
        leFree = count;
    }

    /** The next packet to handle, or null after this time */
    byte[] next(int millis) throws BluetoothException {
        if (deferred.size() > 0) {
            final byte[] p = (byte[]) deferred.elementAt(0);
            deferred.removeElementAt(0);
            return p;
        }
        return receive(millis);
    }

    private byte[] receive(int millis) throws BluetoothException {
        final byte[] p = transport.receive(millis);
        if (p == null || p[0] != HciTransport.EVENT) {
            return p;
        }
        final int code = p[1] & 0xff;
        if (code == EVENT_COMMAND_COMPLETE && p.length >= 4) {
            mayCommand = p[3] != 0;
        } else if (code == EVENT_COMMAND_STATUS && p.length >= 5) {
            mayCommand = p[4] != 0;
        } else if (code == EVENT_COMPLETED_PACKETS) {
            for (int i = 4; i + 4 <= p.length; i += 4) {
                final Link link = link(Packet.get16(p, i) & 0xfff);
                if (link != null) {
                    release(link, Packet.get16(p, i + 2));
                }
            }
        }
        return p;
    }

    Link link(int handle) {
        for (int i = 0; i < links.size(); i++) {
            final Link link = (Link) links.elementAt(i);
            if (link.handle == handle) {
                return link;
            }
        }
        return null;
    }

    private void release(Link link, int count) {
        final int n = Math.min(count, link.unsent);
        link.unsent -= n;
        if (link.le && leSize > 0) {
            leFree += n;
        } else {
            aclFree += n;
        }
    }

    /** The connection is over, and with it the packets that were on their way */
    void remove(Link link) {
        release(link, link.unsent);
        links.removeElement(link);
    }

    /**
     * Sends a command and waits for the answer.
     *
     * @return what the controller returns, first the status
     * @throws BluetoothException if there is no answer
     */
    byte[] command(int opcode, byte[] parameters) throws BluetoothException {
        final int waiting = now();
        while (!mayCommand && now() - waiting < CREDIT_TIMEOUT) {
            keep(receive(100));
        }
        transport.sendCommand(new Packet().add16(opcode).add8(parameters.length).add(parameters).toArray());
        final int start = now();
        while (true) {
            final int left = COMMAND_TIMEOUT - (now() - start);
            if (left <= 0) {
                throw new BluetoothException("the adapter does not answer (command " + Packet.hex(opcode, 4) + ")");
            }
            final byte[] p = receive(left);
            if (p != null && p[0] == HciTransport.EVENT) {
                if (p[1] == EVENT_COMMAND_COMPLETE && p.length >= 7 && Packet.get16(p, 4) == opcode) {
                    return Packet.tail(p, 6);
                }
                if (p[1] == EVENT_COMMAND_STATUS && p.length >= 7 && Packet.get16(p, 5) == opcode) {
                    return Packet.copy(p, 3, 1);
                }
            }
            keep(p);
        }
    }

    private void keep(byte[] p) {
        if (p != null) {
            deferred.addElement(p);
        }
    }

    /** The same, for a command that must succeed */
    byte[] require(int opcode, byte[] parameters) throws BluetoothException {
        final byte[] result = command(opcode, parameters);
        if (result[0] != 0) {
            throw new BluetoothException("command " + Packet.hex(opcode, 4) + " refused, error "
                + Packet.hex(result[0], 2));
        }
        return result;
    }

    /** Sends an L2CAP frame, in pieces if it is longer than the buffers of the controller */
    void send(Link link, int channel, byte[] payload) throws BluetoothException {
        final byte[] frame = new Packet().add16(payload.length).add16(channel).add(payload).toArray();
        final boolean separate = link.le && leSize > 0;
        final int size = separate ? leSize : aclSize;
        int flags = link.le ? 0 : 0x2000;
        for (int at = 0; at < frame.length; at += size) {
            final int start = now();
            while ((separate ? leFree : aclFree) <= 0) {
                if (now() - start > SEND_TIMEOUT) {
                    throw new BluetoothException("the adapter does not send");
                }
                keep(receive(100));
            }
            final int n = Math.min(size, frame.length - at);
            transport.sendAcl(new Packet().add16(link.handle | flags).add16(n).add(frame, at, n).toArray());
            flags = 0x1000;
            link.unsent++;
            if (separate) {
                leFree--;
            } else {
                aclFree--;
            }
        }
    }
}
