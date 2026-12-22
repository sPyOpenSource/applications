package jx.bluetooth;

/**
 * The Logical Link Control and Adaptation Protocol: puts the frames together, and opens and accepts
 * the channels of classic Bluetooth (basic mode only). Low Energy uses fixed channels.
 */
final class L2cap {

    static final int CID_SIGNALLING = 1;
    static final int CID_ATTRIBUTES = 4;
    static final int CID_LE_SIGNALLING = 5;
    static final int CID_PAIRING = 6;

    static final int PSM_SDP = 0x01;
    static final int PSM_HID_CONTROL = 0x11;
    static final int PSM_HID_INTERRUPT = 0x13;

    private static final int REJECT = 0x01;
    private static final int CONNECTION_REQUEST = 0x02;
    private static final int CONNECTION_RESPONSE = 0x03;
    private static final int CONFIGURE_REQUEST = 0x04;
    private static final int CONFIGURE_RESPONSE = 0x05;
    private static final int DISCONNECTION_REQUEST = 0x06;
    private static final int DISCONNECTION_RESPONSE = 0x07;
    private static final int ECHO_REQUEST = 0x08;
    private static final int ECHO_RESPONSE = 0x09;
    private static final int INFORMATION_REQUEST = 0x0A;
    private static final int INFORMATION_RESPONSE = 0x0B;
    private static final int PARAMETER_UPDATE_REQUEST = 0x12;
    private static final int PARAMETER_UPDATE_RESPONSE = 0x13;

    private static final int RESULT_SUCCESS = 0;
    private static final int RESULT_PENDING = 1;
    private static final int RESULT_NO_SERVICE = 2;
    private static final int RESULT_SECURITY = 3;

    private static final int OPTION_MTU = 1;
    private static final int OPTION_FLUSH_TIMEOUT = 2;
    private static final int OPTION_QOS = 3;
    private static final int OPTION_MODE = 4;

    private static final int MAX_FRAME = 4096;
    private static final int OPEN_TIMEOUT = 10000;

    private final Hci hci;
    private final BluetoothHost host;

    L2cap(Hci hci, BluetoothHost host) {
        this.hci = hci;
        this.host = host;
    }

    /** A data packet from the controller, with its type in the first byte */
    void packet(byte[] p) throws BluetoothException {
        if (p.length < 5) {
            return;
        }
        final int head = Packet.get16(p, 1);
        final Link link = hci.link(head & 0xfff);
        if (link == null) {
            return;
        }
        final int n = p.length - 5;
        if (((head >> 12) & 3) != 1) { // the start of a frame
            link.frame = null;
            if (n < 4) {
                return;
            }
            final int size = 4 + Packet.get16(p, 5);
            if (size > MAX_FRAME || n > size) {
                return;
            }
            link.frame = new byte[size];
            link.frameLength = 0;
        }
        if (link.frame == null || link.frameLength + n > link.frame.length) {
            link.frame = null;
            return;
        }
        System.arraycopy(p, 5, link.frame, link.frameLength, n);
        link.frameLength += n;
        if (link.frameLength == link.frame.length) {
            final byte[] frame = link.frame;
            link.frame = null;
            frame(link, Packet.get16(frame, 2), Packet.tail(frame, 4));
        }
    }

    private void frame(Link link, int cid, byte[] data) throws BluetoothException {
        if (link.le) {
            if (cid == CID_ATTRIBUTES) {
                host.gatt.received(link, data);
            } else if (cid == CID_PAIRING) {
                link.pairingPackets.addElement(data);
            } else if (cid == CID_LE_SIGNALLING) {
                signals(link, cid, data);
            }
            return;
        }
        if (cid == CID_SIGNALLING) {
            signals(link, cid, data);
            return;
        }
        final Link.Channel c = link.channel(cid);
        if (c != null) {
            if (c.psm == PSM_SDP) {
                c.received.addElement(data);
            } else {
                host.classicInput(link, c, data);
            }
        }
    }

    // ---------------------------------------------------------------- signalling

    private void signal(Link link, int code, int identifier, byte[] data) throws BluetoothException {
        hci.send(link, link.le ? CID_LE_SIGNALLING : CID_SIGNALLING,
            new Packet().add8(code).add8(identifier).add16(data.length).add(data).toArray());
    }

    /** A frame can have several commands */
    private void signals(Link link, int cid, byte[] d) throws BluetoothException {
        int at = 0;
        while (at + 4 <= d.length) {
            final int length = Packet.get16(d, at + 2);
            if (at + 4 + length > d.length) {
                return;
            }
            signalled(link, d[at] & 0xff, d[at + 1] & 0xff, Packet.copy(d, at + 4, length));
            at += 4 + length;
        }
    }

    private void signalled(Link link, int code, int id, byte[] d) throws BluetoothException {
        if (link.le) {
            if (code == PARAMETER_UPDATE_REQUEST && d.length >= 8) {
                final boolean ok = validParameters(d, 0);
                signal(link, PARAMETER_UPDATE_RESPONSE, id, new Packet().add16(ok ? 0 : 1).toArray());
                if (ok) {
                    hci.command(Hci.LE_CONNECTION_UPDATE,
                        new Packet().add16(link.handle).add(d, 0, 8).add16(0).add16(0).toArray());
                }
            } else if (code != REJECT && code != PARAMETER_UPDATE_RESPONSE) {
                reject(link, id);
            }
            return;
        }
        switch (code) {
            case CONNECTION_REQUEST:
                if (d.length >= 4) {
                    connectionRequest(link, id, Packet.get16(d, 0), Packet.get16(d, 2));
                }
                break;
            case CONNECTION_RESPONSE:
                if (d.length >= 8) {
                    connectionResponse(link, Packet.get16(d, 0), Packet.get16(d, 2), Packet.get16(d, 4));
                }
                break;
            case CONFIGURE_REQUEST:
                if (d.length >= 4) {
                    configureRequest(link, id, d);
                }
                break;
            case CONFIGURE_RESPONSE:
                if (d.length >= 6) {
                    final Link.Channel c = link.channel(Packet.get16(d, 0));
                    if (c != null) {
                        if (Packet.get16(d, 4) == RESULT_SUCCESS) {
                            c.configuredLocal = true;
                        } else if (Packet.get16(d, 4) != 4) { // 4: the answer comes later
                            c.failed = true;
                        }
                    }
                }
                break;
            case DISCONNECTION_REQUEST:
                if (d.length >= 4) {
                    final Link.Channel c = link.channel(Packet.get16(d, 0));
                    if (c != null && c.remote == Packet.get16(d, 2)) {
                        c.failed = true;
                        link.channels.removeElement(c);
                        signal(link, DISCONNECTION_RESPONSE, id, d);
                    } else {
                        reject(link, id);
                    }
                }
                break;
            case ECHO_REQUEST:
                signal(link, ECHO_RESPONSE, id, d);
                break;
            case INFORMATION_REQUEST:
                if (d.length >= 2) {
                    information(link, id, Packet.get16(d, 0));
                }
                break;
            case REJECT:
                rejected(link, id);
                break;
            case DISCONNECTION_RESPONSE:
            case ECHO_RESPONSE:
            case INFORMATION_RESPONSE:
                break;
            default:
                reject(link, id);
                break;
        }
    }

    /** Are these connection intervals, latency and timeout allowed (Core Specification, vol. 3, part A, 4.20)? */
    static boolean validParameters(byte[] d, int at) {
        final int min = Packet.get16(d, at);
        final int max = Packet.get16(d, at + 2);
        final int latency = Packet.get16(d, at + 4);
        final int timeout = Packet.get16(d, at + 6);
        return min >= 6 && max <= 3200 && min <= max && latency <= 499 && timeout >= 10 && timeout <= 3200
            && timeout * 4 > (1 + latency) * max;
    }

    private void reject(Link link, int id) throws BluetoothException {
        signal(link, REJECT, id, new Packet().add16(0).toArray());
    }

    /** Our request with this identifier was not understood */
    private void rejected(Link link, int id) {
        for (int i = 0; i < link.channels.size(); i++) {
            final Link.Channel c = (Link.Channel) link.channels.elementAt(i);
            if (c.identifier == id && !c.isOpen()) {
                c.failed = true;
            }
        }
    }

    private void information(Link link, int id, int type) throws BluetoothException {
        final Packet p = new Packet().add16(type);
        if (type == 2) { // extended features: only the fixed channels can be asked for
            p.add16(0).add16(0x0080).add16(0);
        } else if (type == 3) { // the fixed channels: signalling
            p.add16(0).add8(1 << CID_SIGNALLING).addZeros(7);
        } else {
            p.add16(1); // not supported
        }
        signal(link, INFORMATION_RESPONSE, id, p.toArray());
    }

    // ---------------------------------------------------------------- channels

    /** A paired mouse opens its channels itself when it comes back */
    private void connectionRequest(Link link, int id, int psm, int remote) throws BluetoothException {
        if (psm != PSM_HID_CONTROL && psm != PSM_HID_INTERRUPT) {
            answer(link, id, 0, remote, RESULT_NO_SERVICE);
            return;
        }
        if (link.bond == null && !link.secure && !host.isPairing(link.address)) {
            answer(link, id, 0, remote, RESULT_SECURITY);
            return;
        }
        final Link.Channel c = create(link, psm);
        c.remote = remote;
        c.identifier = id;
        if (link.secure) {
            accept(link, c);
        } else {
            c.waitsForSecurity = true;
            answer(link, id, c.local, remote, RESULT_PENDING);
        }
    }

    private Link.Channel create(Link link, int psm) {
        final Link.Channel c = new Link.Channel(psm, link.nextChannel);
        link.nextChannel++;
        link.channels.addElement(c);
        return c;
    }

    private void answer(Link link, int id, int local, int remote, int result) throws BluetoothException {
        // The last number: the authentication is not finished
        signal(link, CONNECTION_RESPONSE, id, new Packet().add16(local).add16(remote).add16(result)
            .add16(result == RESULT_PENDING ? 1 : 0).toArray());
    }

    private void accept(Link link, Link.Channel c) throws BluetoothException {
        c.waitsForSecurity = false;
        c.connected = true;
        answer(link, c.identifier, c.local, c.remote, RESULT_SUCCESS);
        configure(link, c);
    }

    /** The connection is secure now: the channels that had to wait can be opened */
    void secured(Link link) throws BluetoothException {
        for (int i = 0; i < link.channels.size(); i++) {
            final Link.Channel c = (Link.Channel) link.channels.elementAt(i);
            if (c.waitsForSecurity) {
                accept(link, c);
            }
        }
    }

    private void configure(Link link, Link.Channel c) throws BluetoothException {
        c.identifier = link.identifier();
        // No options: the standard frame size of 672 bytes
        signal(link, CONFIGURE_REQUEST, c.identifier, new Packet().add16(c.remote).add16(0).toArray());
    }

    private void connectionResponse(Link link, int remote, int local, int result) throws BluetoothException {
        final Link.Channel c = link.channel(local);
        if (c == null || c.connected) {
            return;
        }
        if (result == RESULT_SUCCESS) {
            c.remote = remote;
            c.connected = true;
            configure(link, c);
        } else if (result != RESULT_PENDING) {
            c.failed = true;
        }
    }

    private void configureRequest(Link link, int id, byte[] d) throws BluetoothException {
        final Link.Channel c = link.channel(Packet.get16(d, 0));
        if (c == null) {
            reject(link, id);
            return;
        }
        final int more = Packet.get16(d, 2) & 1;
        final Packet refused = new Packet();
        int result = RESULT_SUCCESS;
        int at = 4;
        while (at + 2 <= d.length && result != 3) {
            final int type = d[at] & 0x7f;
            final boolean hint = (d[at] & 0x80) != 0;
            final int length = d[at + 1] & 0xff;
            if (at + 2 + length > d.length) {
                break;
            }
            if (type == OPTION_MODE && length >= 1 && d[at + 2] != 0) {
                result = 1; // not acceptable: basic mode, please
                refused.add8(OPTION_MODE).add8(9).addZeros(9);
            } else if (type != OPTION_MTU && type != OPTION_FLUSH_TIMEOUT && type != OPTION_QOS
                && type != OPTION_MODE && !hint) {
                result = 3; // unknown option
                refused.add8(type).add8(0);
            }
            at += 2 + length;
        }
        signal(link, CONFIGURE_RESPONSE, id, new Packet().add16(c.remote).add16(more).add16(result)
            .add(refused.toArray()).toArray());
        if (result == RESULT_SUCCESS && more == 0) {
            c.configuredRemote = true;
        }
    }

    /** Opens a channel to a service of the device. Only for the main loop. */
    Link.Channel open(Link link, int psm) throws BluetoothException {
        final Link.Channel c = create(link, psm);
        c.identifier = link.identifier();
        signal(link, CONNECTION_REQUEST, c.identifier, new Packet().add16(psm).add16(c.local).toArray());
        final int deadline = hci.now() + OPEN_TIMEOUT;
        while (!c.isOpen()) {
            if (c.failed) {
                link.channels.removeElement(c);
                throw new BluetoothException("the device refuses service " + Packet.hex(psm, 2));
            }
            host.pump(link, deadline);
        }
        return c;
    }

    /** Opens a channel, or waits for it if the device is opening it right now */
    Link.Channel ensure(Link link, int psm) throws BluetoothException {
        final int deadline = hci.now() + OPEN_TIMEOUT / 2;
        for (int i = 0; i < link.channels.size(); i++) {
            final Link.Channel c = (Link.Channel) link.channels.elementAt(i);
            if (c.psm == psm) {
                while (!c.isOpen() && !c.failed && deadline - hci.now() > 100) {
                    host.pump(link, deadline);
                }
                if (c.isOpen()) {
                    return c;
                }
            }
        }
        return open(link, psm);
    }

    void close(Link link, Link.Channel c) throws BluetoothException {
        link.channels.removeElement(c);
        signal(link, DISCONNECTION_REQUEST, link.identifier(), new Packet().add16(c.remote).add16(c.local).toArray());
    }
}
