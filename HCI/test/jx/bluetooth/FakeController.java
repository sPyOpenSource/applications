package jx.bluetooth;

import java.util.Vector;

/**
 * A Bluetooth controller with the devices around it, without hardware. The time only goes on when
 * the host waits, so a test takes no time and always runs in the same way.
 */
final class FakeController implements HciTransport {

    static final int LE_PACKETS = 3;
    static final int ACL_PACKETS = 4;

    /** Something that happens at a certain time */
    abstract static class Action {
        int time;

        abstract void run() throws BluetoothException;
    }

    private final Vector received = new Vector();
    private final PacketAssembler events = new PacketAssembler(EVENT, received);
    private final PacketAssembler data = new PacketAssembler(ACL, received);
    private final Vector actions = new Vector();
    final Vector mice = new Vector();
    private int time;
    private int nextHandle = 0x40;
    private boolean scanning;
    private boolean inquiring;
    boolean pageScan;
    boolean legacyOnly;
    /** The host has done something that a controller would not accept */
    String violation;
    int commands;
    boolean gone;

    FakeController(int startTime) {
        time = startTime;
    }

    void at(int delay, Action a) {
        a.time = time + delay;
        actions.addElement(a);
    }

    void violated(String what) {
        if (violation == null) {
            violation = what;
        }
    }

    // ---------------------------------------------------------------- the side of the host

    @Override
    public int now() {
        return time;
    }

    @Override
    public void wake() {
    }

    @Override
    public byte[] receive(int millis) throws BluetoothException {
        final int end = time + millis;
        while (true) {
            if (gone) {
                throw new BluetoothException("the adapter is gone");
            }
            if (received.size() > 0) {
                final byte[] p = (byte[]) received.elementAt(0);
                received.removeElementAt(0);
                return p;
            }
            Action next = null;
            for (int i = 0; i < actions.size(); i++) {
                final Action a = (Action) actions.elementAt(i);
                if (next == null || a.time - next.time < 0) {
                    next = a;
                }
            }
            if (next == null || next.time - end > 0) {
                time = end;
                return null;
            }
            actions.removeElement(next);
            if (next.time - time > 0) {
                time = next.time;
            }
            next.run();
        }
    }

    /** An event, in pieces of 16 bytes as from USB */
    void event(int code, byte[] d) {
        final byte[] p = new Packet().add8(code).add8(d.length).add(d).toArray();
        for (int at = 0; at < p.length; at += 16) {
            events.add(p, at, Math.min(16, p.length - at));
        }
    }

    private void complete(int opcode, byte[] result) {
        event(0x0E, new Packet().add8(1).add16(opcode).add(result).toArray());
    }

    private void status(int opcode, int status) {
        event(0x0F, new Packet().add8(status).add8(1).add16(opcode).toArray());
    }

    void raw(int type, byte[] p) {
        received.addElement(new Packet().add8(type).add(p).toArray());
    }

    FakeMouse mouse(byte[] address) {
        for (int i = 0; i < mice.size(); i++) {
            final FakeMouse m = (FakeMouse) mice.elementAt(i);
            if (Packet.equal(m.address, address)) {
                return m;
            }
        }
        return null;
    }

    private FakeMouse mouse(int handle) {
        for (int i = 0; i < mice.size(); i++) {
            final FakeMouse m = (FakeMouse) mice.elementAt(i);
            if (m.handle == handle && m.connected) {
                return m;
            }
        }
        return null;
    }

    @Override
    public void sendCommand(byte[] p) throws BluetoothException {
        commands++;
        final int opcode = Packet.get16(p, 0);
        if ((p[2] & 0xff) != p.length - 3) {
            violated("length of command " + Packet.hex(opcode, 4));
        }
        final byte[] d = Packet.tail(p, 3);
        final byte[] ok = {0};
        switch (opcode) {
            case Hci.READ_ADDRESS:
                complete(opcode, new Packet().add8(0).add(BluetoothTest.HOST).toArray());
                return;
            case Hci.READ_LOCAL_VERSION:
                complete(opcode, new byte[]{0, 6, 0, 0, 6, 10, 0, 0, 0});
                return;
            case Hci.READ_LOCAL_FEATURES:
                complete(opcode, new byte[]{0, -1, -1, -1, -1, (byte) (legacyOnly ? 0x9B : 0xDB), -1,
                    (byte) (legacyOnly ? 0 : 0x7B), -1});
                return;
            case Hci.READ_BUFFER_SIZE:
                complete(opcode, new Packet().add8(0).add16(48).add8(64).add16(ACL_PACKETS).add16(8).toArray());
                return;
            case Hci.LE_READ_BUFFER_SIZE:
                complete(opcode, new byte[]{0, 27, 0, LE_PACKETS});
                return;
            case Hci.READ_ENCRYPTION_KEY_SIZE:
                complete(opcode, new byte[]{0, d[0], d[1], 16});
                return;
            case Hci.WRITE_SCAN_ENABLE:
                pageScan = d[0] == 2;
                complete(opcode, ok);
                return;
            case Hci.LE_SET_SCAN_ENABLE:
                if (scanning == (d[0] != 0)) {
                    violated("scan switched twice");
                }
                scanning = d[0] != 0;
                complete(opcode, ok);
                if (scanning) {
                    for (int i = 0; i < mice.size(); i++) {
                        ((FakeMouse) mice.elementAt(i)).advertise();
                    }
                }
                return;
            case Hci.INQUIRY:
                status(opcode, 0);
                inquiring = true;
                for (int i = 0; i < mice.size(); i++) {
                    ((FakeMouse) mice.elementAt(i)).inquired();
                }
                at(5120, new Action() {
                    @Override
                    void run() {
                        if (inquiring) {
                            inquiring = false;
                            event(0x01, new byte[]{0});
                        }
                    }
                });
                return;
            case Hci.INQUIRY_CANCEL:
                if (!inquiring) {
                    violated("no inquiry to cancel");
                }
                inquiring = false;
                complete(opcode, ok);
                return;
            case Hci.CREATE_CONNECTION: {
                status(opcode, 0);
                final FakeMouse m = mouse(Packet.copy(d, 0, 6));
                if (m == null || m.le || m.asleep) {
                    event(0x03, new Packet().add8(4).add16(0).add(d, 0, 6).add8(1).add8(0).toArray());
                } else {
                    connect(m);
                }
                return;
            }
            case Hci.LE_CREATE_CONNECTION: {
                if (scanning) {
                    violated("connection during a scan");
                }
                final FakeMouse m = mouse(Packet.copy(d, 6, 6));
                status(opcode, 0);
                if (m != null && m.le && !m.asleep && m.addressType == d[5]) {
                    connect(m);
                }
                return;
            }
            case Hci.LE_CREATE_CONNECTION_CANCEL:
                complete(opcode, ok);
                event(0x3E, new Packet().add8(1).add8(2).addZeros(17).toArray());
                return;
            case Hci.ACCEPT_CONNECTION:
                status(opcode, 0);
                connect(mouse(Packet.copy(d, 0, 6)));
                return;
            case Hci.REJECT_CONNECTION:
                status(opcode, 0);
                if (mouse(Packet.copy(d, 0, 6)) != null) {
                    mouse(Packet.copy(d, 0, 6)).rejected = true;
                }
                return;
            case Hci.DISCONNECT: {
                status(opcode, 0);
                final FakeMouse m = mouse(Packet.get16(d, 0));
                if (m == null) {
                    violated("disconnect without a connection");
                } else {
                    disconnect(m, 0x16);
                }
                return;
            }
            case Hci.LE_START_ENCRYPTION:
            case Hci.AUTHENTICATION_REQUESTED:
            case Hci.SET_CONNECTION_ENCRYPTION:
            case Hci.REMOTE_NAME_REQUEST:
            case Hci.LE_CONNECTION_UPDATE:
                status(opcode, 0);
                break;
            case Hci.LINK_KEY_REPLY:
            case Hci.LINK_KEY_NEGATIVE_REPLY:
            case Hci.PIN_CODE_REPLY:
            case Hci.PIN_CODE_NEGATIVE_REPLY:
            case Hci.IO_CAPABILITY_REPLY:
            case Hci.IO_CAPABILITY_NEGATIVE_REPLY:
            case Hci.USER_CONFIRMATION_REPLY:
            case Hci.USER_CONFIRMATION_NEGATIVE_REPLY:
                complete(opcode, new Packet().add8(0).add(d, 0, 6).toArray());
                break;
            default:
                complete(opcode, ok);
                return;
        }
        // For the device
        final FakeMouse m = opcode == Hci.LE_START_ENCRYPTION || opcode == Hci.AUTHENTICATION_REQUESTED
            || opcode == Hci.SET_CONNECTION_ENCRYPTION || opcode == Hci.LE_CONNECTION_UPDATE
            ? mouse(Packet.get16(d, 0)) : mouse(Packet.copy(d, 0, 6));
        if (m != null) {
            m.command(opcode, d);
        }
    }

    @Override
    public void sendAcl(byte[] p) throws BluetoothException {
        final int head = Packet.get16(p, 0);
        final FakeMouse m = mouse(head & 0xfff);
        if (m == null) {
            return; // it is gone
        }
        if (Packet.get16(p, 2) != p.length - 4 || p.length - 4 > (m.le ? 27 : 48)) {
            violated("size of a data packet");
        }
        m.waiting++;
        if (m.waiting > (m.le ? LE_PACKETS : ACL_PACKETS)) {
            violated("more packets than buffers");
        }
        if (((head >> 12) & 3) != 1) {
            m.frame = new byte[0];
        }
        m.frame = new Packet().add(m.frame).add(p, 4, p.length - 4).toArray();
        final boolean complete = m.frame.length >= 4 && m.frame.length == 4 + Packet.get16(m.frame, 0);
        final byte[] frame = m.frame;
        at(3, new Action() {
            @Override
            void run() throws BluetoothException {
                if (!m.connected) {
                    return;
                }
                m.waiting--;
                event(0x13, new Packet().add8(1).add16(m.handle).add16(1).toArray());
                if (complete) {
                    m.frame(Packet.get16(frame, 2), Packet.tail(frame, 4));
                }
            }
        });
    }

    // ---------------------------------------------------------------- the side of the mice

    boolean isScanning() {
        return scanning;
    }

    void connect(FakeMouse m) {
        m.connected = true;
        m.waiting = 0;
        m.handle = nextHandle;
        nextHandle++;
        if (m.le) {
            event(0x3E, new Packet().add8(1).add8(0).add16(m.handle).add8(0).add8(m.addressType).add(m.address)
                .add16(12).add16(0).add16(300).add8(0).toArray());
        } else {
            event(0x03, new Packet().add8(0).add16(m.handle).add(m.address).add8(1).add8(0).toArray());
        }
        m.connected();
    }

    void disconnect(FakeMouse m, int reason) {
        if (m.connected) {
            m.connected = false;
            m.encrypted = false;
            event(0x05, new Packet().add8(0).add16(m.handle).add8(reason).toArray());
        }
    }

    /** A frame from a mouse, in packets as the controller delivers them */
    void send(FakeMouse m, int channel, byte[] payload) {
        if (!m.connected) {
            return;
        }
        final byte[] frame = new Packet().add16(payload.length).add16(channel).add(payload).toArray();
        for (int at = 0; at < frame.length; at += 27) {
            final int n = Math.min(27, frame.length - at);
            final byte[] p = new Packet().add16(m.handle | (at == 0 ? 0x2000 : 0x1000)).add16(n).add(frame, at, n)
                .toArray();
            data.add(p, 0, p.length);
        }
    }
}
