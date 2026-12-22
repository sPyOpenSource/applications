package jx.bluetooth;

/** A classic mouse: secure simple pairing or a PIN, a service record, and the two HID channels. */
final class FakeClassicMouse extends FakeMouse {

    /** Before Bluetooth 2.1 */
    boolean pin;
    /** Empty: only the boot protocol can be used */
    byte[] descriptor = BluetoothTest.COMPOSITE;
    byte[] linkKey;
    boolean opensChannels;
    int deviceClass = 0x002580;

    private int authenticating;
    private int nextLocal = 0x70;
    private final int[] local = new int[3];
    private final int[] remote = new int[3];
    private final int[] psms = {1, 0x11, 0x13};
    private final boolean[] configured = new boolean[3];
    boolean boot;
    boolean pendingSeen;
    boolean unprotected;

    FakeClassicMouse(FakeController c, byte[] address, boolean pin) {
        super(c, false, 0, address);
        this.pin = pin;
    }

    @Override
    void inquired() {
        if (!asleep && pairingMode) {
            if (pin) {
                controller.event(0x02, new Packet().add8(1).add(address).add8(1).add16(0).add8(deviceClass)
                    .add16(deviceClass >> 8).add16(0x1234).toArray());
            } else {
                controller.event(0x2F, new Packet().add8(1).add(address).add8(1).add8(0).add8(deviceClass)
                    .add16(deviceClass >> 8).add16(0x1234).add8(-50)
                    .add(new byte[]{5, 9, 'B', 'T', ' ', '1'}).addZeros(234).toArray());
            }
        }
    }

    /** Wakes up and calls the computer */
    void call() {
        if (controller.pageScan) {
            controller.event(0x04, new Packet().add(address).add8(deviceClass).add16(deviceClass >> 8).add8(1).toArray());
        }
    }

    @Override
    void connected() {
        boot = false;
        for (int i = 0; i < 3; i++) {
            local[i] = 0;
            configured[i] = false;
        }
        if (opensChannels) {
            open(1);
        }
    }

    private void open(int i) {
        local[i] = nextLocal;
        nextLocal++;
        signal(2, 0x30 + i, new Packet().add16(psms[i]).add16(local[i]).toArray());
    }

    @Override
    void command(int opcode, byte[] d) {
        switch (opcode) {
            case Hci.AUTHENTICATION_REQUESTED:
                controller.event(0x17, address);
                return;
            case Hci.LINK_KEY_REPLY:
                authenticated(linkKey != null && Packet.equal(linkKey, Packet.tail(d, 6)) ? 0 : 6);
                return;
            case Hci.LINK_KEY_NEGATIVE_REPLY:
                controller.event(pin ? 0x16 : 0x31, address);
                return;
            case Hci.PIN_CODE_REPLY:
                newKey(d[6] == 4 && d[7] == '0' && d[10] == '0' && d[11] == 0);
                return;
            case Hci.IO_CAPABILITY_REPLY:
                if (d[6] != 3 || d[7] != 0) {
                    controller.violated("IO capability");
                }
                controller.event(0x33, new Packet().add(address).add16(4711).add16(0).toArray());
                return;
            case Hci.USER_CONFIRMATION_REPLY:
                newKey(true);
                return;
            case Hci.SET_CONNECTION_ENCRYPTION:
                encryption(0);
                return;
            case Hci.REMOTE_NAME_REQUEST:
                controller.event(0x07, new Packet().add8(0).add(address).add(new byte[]{'O', 'l', 'd'}).addZeros(245)
                    .toArray());
                return;
            case Hci.PIN_CODE_NEGATIVE_REPLY:
            case Hci.IO_CAPABILITY_NEGATIVE_REPLY:
            case Hci.USER_CONFIRMATION_NEGATIVE_REPLY:
                authenticated(0x18);
                return;
            default:
                return;
        }
    }

    private void newKey(boolean ok) {
        if (ok) {
            linkKey = BluetoothTest.hex("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf");
            controller.event(0x18, new Packet().add(address).add(linkKey).add8(pin ? 0 : 4).toArray());
        }
        authenticated(ok ? 0 : 5);
    }

    private void authenticated(int status) {
        controller.event(0x06, new Packet().add8(status).add16(handle).toArray());
    }

    // ---------------------------------------------------------------- L2CAP

    private void signal(int code, int id, byte[] d) {
        controller.send(this, 1, new Packet().add8(code).add8(id).add16(d.length).add(d).toArray());
    }

    private int index(int cid) {
        for (int i = 0; i < 3; i++) {
            if (local[i] != 0 && local[i] == cid) {
                return i;
            }
        }
        return -1;
    }

    @Override
    void frame(int channel, byte[] d) {
        if (channel == 1) {
            signalled(d[0], d[1], Packet.tail(d, 4));
            return;
        }
        final int i = index(channel);
        if (i < 0 || !configured[i]) {
            controller.violated("data on a closed channel");
        } else if (i == 0) {
            controller.send(this, remote[0], discovery(d));
        } else if (i == 1 && d[0] == 0x70) {
            boot = true;
            controller.send(this, remote[1], new byte[]{0});
        }
    }

    private void signalled(int code, int id, byte[] d) {
        switch (code) {
            case 2: {
                final int psm = Packet.get16(d, 0);
                final int i = psm == 1 ? 0 : psm == 0x11 ? 1 : 2;
                if (!encrypted && i > 0) {
                    unprotected = true;
                }
                local[i] = nextLocal;
                nextLocal++;
                remote[i] = Packet.get16(d, 2);
                // First "wait", then "yes"
                signal(3, id, new Packet().add16(local[i]).add16(remote[i]).add16(1).add16(2).toArray());
                signal(3, id, new Packet().add16(local[i]).add16(remote[i]).add16(0).add16(0).toArray());
                configure(i);
                return;
            }
            case 3: {
                final int i = index(Packet.get16(d, 2));
                final int result = Packet.get16(d, 4);
                if (result == 0) {
                    if (!encrypted) {
                        unprotected = true;
                    }
                    remote[i] = Packet.get16(d, 0);
                    configure(i);
                } else if (result == 1) {
                    pendingSeen = true;
                }
                return;
            }
            case 4: {
                final int i = index(Packet.get16(d, 0));
                signal(5, id, new Packet().add16(remote[i]).add16(0).add16(0).toArray());
                return;
            }
            case 5: {
                final int i = index(Packet.get16(d, 0));
                if (i < 0 || Packet.get16(d, 4) != 0) {
                    controller.violated("configuration refused");
                    return;
                }
                configured[i] = true;
                if (i == 1 && opensChannels) {
                    open(2);
                }
                return;
            }
            case 6: {
                final int i = index(Packet.get16(d, 0));
                signal(7, id, d);
                if (i >= 0) {
                    local[i] = 0;
                    configured[i] = false;
                }
                return;
            }
            default:
                return;
        }
    }

    private void configure(int i) {
        signal(4, 0x40 + i, new Packet().add16(remote[i]).add16(0).add8(1).add8(2).add16(185).toArray());
    }

    /** The service record, in two parts to test the continuation */
    private byte[] discovery(byte[] d) {
        final byte[] all = record(descriptor);
        final int half = all.length / 2;
        final int from = d[d.length - 2] == 1 ? half : 0;
        final int n = from == 0 ? half : all.length - half;
        final Packet body = new Packet().add16BigEndian(n).add(all, from, n);
        if (from == 0) {
            body.add8(1).add8(half);
        } else {
            body.add8(0);
        }
        final byte[] b = body.toArray();
        return new Packet().add8(7).add8(d[1]).add8(d[2]).add16BigEndian(b.length).add(b).toArray();
    }

    static byte[] record(byte[] descriptor) {
        final byte[] inner = new Packet().add8(0x08).add8(0x22).add8(0x26).add16BigEndian(descriptor.length)
            .add(descriptor).toArray();
        final byte[] one = new Packet().add8(0x36).add16BigEndian(inner.length).add(inner).toArray();
        final byte[] list = new Packet().add8(0x36).add16BigEndian(one.length).add(one).toArray();
        final byte[] attributes = new Packet().add8(0x09).add16BigEndian(0x0206).add(list).toArray();
        final byte[] record = new Packet().add8(0x36).add16BigEndian(attributes.length).add(attributes).toArray();
        return new Packet().add8(0x36).add16BigEndian(record.length).add(record).toArray();
    }

    @Override
    void report(byte[] report) {
        if (connected && configured[2]) {
            controller.send(this, remote[2], new Packet().add8(0xA1).add8(2).add(report).toArray());
        }
    }
}
