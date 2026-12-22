package jx.bluetooth;

import jx.net.tls.P256;

/** A Low Energy mouse: pairing as the peripheral, and an attribute server with the HID service. */
final class FakeLeMouse extends FakeMouse {

    private static final byte[] ZERO = new byte[16];
    private static final int MTU = 23;

    boolean secureConnections;
    /** Shows a wrong confirm value */
    boolean cheats;
    /** Sends a public key that is no point on the curve */
    boolean invalidKey;
    byte[] reportMap = BluetoothTest.COMPOSITE;
    int appearance = 0x03C2;
    /** What the host must have learned */
    byte[] longTermKey;
    final byte[] identityKey = BluetoothTest.hex("112233445566778899aabbccddeeff00");
    final byte[] identity;
    final int identityType;
    private final byte[] diversifier = {0x34, 0x12};
    private final byte[] keyRandom = {1, 2, 3, 4, 5, 6, 7, 8};
    private byte[] shortTermKey;
    private boolean distribute;

    private byte[] request;
    private byte[] response;
    private byte[] theirConfirm;
    private final byte[] random = BluetoothTest.hex("0f1e2d3c4b5a69788796a5b4c3d2e1f0");
    private byte[] theirRandom;
    private byte[] privateKey;
    private byte[] publicKey;
    private byte[] theirKey;

    /** Is the notification of this report switched on? */
    private boolean notify;
    boolean updateAnswered;

    FakeLeMouse(FakeController c, byte[] address, boolean secureConnections) {
        super(c, true, 1, address);
        this.secureConnections = secureConnections;
        this.identity = address;
        this.identityType = 1;
    }

    /** Uses a new private address, which only the identity key explains */
    void newPrivateAddress(int seed) {
        final byte[] r = {(byte) (0x40 | (seed & 0x3f)), (byte) (seed * 7), (byte) (seed * 13)};
        final byte[] h = PairingCrypto.ah(Packet.reversed(identityKey), r);
        address = new byte[]{h[2], h[1], h[0], r[2], r[1], r[0]};
    }

    @Override
    void advertise() {
        if (asleep || connected || !controller.isScanning()) {
            return;
        }
        final byte[] flags = {2, 1, (byte) (pairingMode ? 5 : 4)};
        final byte[] ad = new Packet().add(flags).add(new byte[]{3, 3, 0x12, 0x18}).add8(3).add8(0x19)
            .add16(appearance).toArray();
        final byte[] name = {8, 9, 'B', 'L', 'E', ' ', 'O', 'n', 'e'};
        controller.event(0x3E, new Packet().add8(2).add8(1).add8(0).add8(addressType).add(address).add8(ad.length)
            .add(ad).add8(-60).toArray());
        controller.event(0x3E, new Packet().add8(2).add8(1).add8(4).add8(addressType).add(address).add8(name.length)
            .add(name).add8(-60).toArray());
    }

    @Override
    void connected() {
        notify = false;
        request = null;
        pairing(new byte[]{0x0B, 1}); // a security request, which the host may ignore
        // Another connection interval, please
        controller.send(this, 5, new Packet().add8(0x12).add8(7).add16(8).add16(24).add16(40).add16(20).add16(300)
            .toArray());
    }

    private void pairing(byte[] p) {
        controller.send(this, 6, p);
    }

    private void pairing(int code, byte[] value) {
        pairing(new Packet().add8(code).add(Packet.reversed(value)).toArray());
    }

    @Override
    void command(int opcode, byte[] d) {
        if (opcode != Hci.LE_START_ENCRYPTION) {
            return;
        }
        final byte[] key = Packet.copy(d, 12, 16);
        final byte[] identification = Packet.copy(d, 2, 10);
        byte[] expected = longTermKey;
        byte[] expectedId = secureConnections ? new byte[10]
            : new Packet().add(keyRandom).add(diversifier).toArray();
        if (shortTermKey != null) {
            expected = shortTermKey;
            expectedId = new byte[10];
        }
        if (expected == null || !Packet.equal(identification, expectedId)
            || !Packet.equal(Packet.reversed(key), expected)) {
            encryption(6);
            return;
        }
        shortTermKey = null;
        encryption(0);
        if (distribute) {
            distribute = false;
            if (!secureConnections) {
                longTermKey = BluetoothTest.hex("00112233445566778899aabbccddeeff");
                pairing(6, longTermKey);
                pairing(new Packet().add8(7).add(diversifier).add(keyRandom).toArray());
            }
            pairing(new Packet().add8(8).add(identityKey).toArray());
            pairing(new Packet().add8(9).add8(identityType).add(identity).toArray());
        }
    }

    // ---------------------------------------------------------------- frames

    @Override
    void frame(int channel, byte[] d) {
        if (channel == 6) {
            security(d);
        } else if (channel == 4) {
            controller.send(this, 4, attribute(d));
        } else if (channel == 5) {
            updateAnswered = d[0] == 0x13 && d[1] == 7 && d[4] == 0;
        } else {
            controller.violated("channel " + channel);
        }
    }

    private static byte[] typed(int type, byte[] address) {
        return new Packet().add8(type).add(Packet.reversed(address)).toArray();
    }

    private void security(byte[] d) {
        final byte[] own = Packet.reversed(address);
        final byte[] host = Packet.reversed(BluetoothTest.HOST);
        final byte[] value = Packet.reversed(Packet.tail(d, 1));
        switch (d[0]) {
            case 1:
                if (!pairingMode) {
                    pairing(new byte[]{5, 5});
                    return;
                }
                request = d;
                response = new byte[]{2, 3, 0, (byte) (secureConnections ? 9 : 1), 16, 0, 3};
                distribute = true;
                pairing(response);
                return;
            case 0x0C:
                privateKey = P256.privateKey(BluetoothTest.hex(
                    "55188b3d32f6bb9a900afcfbeed4e72a59cb9ac2f19d7cfb6b4fdd49f47fc5fd"));
                publicKey = P256.publicKey(privateKey);
                theirKey = new Packet().add8(4).add(value, 32, 32).add(value, 0, 32).toArray();
                final byte[] y = Packet.copy(publicKey, 33, 32);
                if (invalidKey) {
                    y[31] ^= 1;
                }
                pairing(new Packet().add8(0x0C).add(Packet.reversed(Packet.copy(publicKey, 1, 32)))
                    .add(Packet.reversed(y)).toArray());
                pairing(3, PairingCrypto.f4(Packet.copy(publicKey, 1, 32), Packet.copy(theirKey, 1, 32), random, 0));
                return;
            case 3:
                theirConfirm = value;
                pairing(3, PairingCrypto.c1(ZERO, random, Packet.reversed(request), Packet.reversed(response), 0, host,
                    addressType, own));
                return;
            case 4:
                theirRandom = value;
                if (secureConnections) {
                    pairing(4, random);
                    return;
                }
                if (!Packet.equal(theirConfirm, PairingCrypto.c1(ZERO, value, Packet.reversed(request),
                    Packet.reversed(response), 0, host, addressType, own))) {
                    controller.violated("confirm value of the host");
                }
                final byte[] r = Packet.copy(random, 0, 16);
                if (cheats) {
                    r[3] ^= 4;
                }
                shortTermKey = PairingCrypto.s1(ZERO, random, theirRandom);
                pairing(4, r);
                return;
            case 0x0D:
                final byte[] a = typed(0, BluetoothTest.HOST);
                final byte[] b = typed(addressType, address);
                final byte[] keys = PairingCrypto.f5(P256.sharedSecret(privateKey, theirKey), theirRandom, random, a, b);
                final byte[] mac = Packet.copy(keys, 0, 16);
                if (!Packet.equal(value, PairingCrypto.f6(mac, theirRandom, random, ZERO,
                    new byte[]{request[3], request[2], request[1]}, a, b))) {
                    controller.violated("check value of the host");
                }
                longTermKey = Packet.copy(keys, 16, 16);
                pairing(0x0D, PairingCrypto.f6(mac, random, theirRandom, ZERO,
                    new byte[]{response[3], response[2], response[1]}, b, a));
                return;
            default:
                return;
        }
    }

    // ---------------------------------------------------------------- the attributes

    private static final int NAME = 3;
    private static final int MAP = 6;
    private static final int REPORT_1 = 8;
    private static final int CONFIGURATION_1 = 9;
    private static final int LAST = 14;

    private int type(int h) {
        final int[] types = {0, 0x2800, 0x2803, 0x2A00, 0x2800, 0x2803, 0x2A4B, 0x2803, 0x2A4D, 0x2902, 0x2908,
            0x2803, 0x2A4D, 0x2902, 0x2908};
        return types[h];
    }

    private byte[] value(int h) {
        switch (h) {
            case 1:
                return new byte[]{0x00, 0x18};
            case 2:
                return new byte[]{2, NAME, 0, 0x00, 0x2A};
            case NAME:
                return new byte[]{'B', 'L', 'E'};
            case 4:
                return new byte[]{0x12, 0x18};
            case 5:
                return new byte[]{2, MAP, 0, 0x4B, 0x2A};
            case MAP:
                return reportMap;
            case 7:
                return new byte[]{0x12, REPORT_1, 0, 0x4D, 0x2A};
            case 10:
                return new byte[]{2, 1};
            case 11:
                return new byte[]{0x12, 12, 0, 0x4D, 0x2A};
            case LAST:
                return new byte[]{1, 1}; // the keys of the composite device
            default:
                return new byte[2];
        }
    }

    private static byte[] error(byte[] d, int handle, int code) {
        return new Packet().add8(1).add8(d[0]).add16(handle).add8(code).toArray();
    }

    private byte[] attribute(byte[] d) {
        final int h = Packet.get16(d, 1);
        switch (d[0]) {
            case 0x02:
                return new Packet().add8(3).add16(MTU).toArray();
            case 0x06:
                return h <= 4 ? new Packet().add8(7).add16(4).add16(LAST).toArray() : error(d, h, 0x0A);
            case 0x08: {
                final int wanted = Packet.get16(d, 5);
                for (int i = h; i <= Math.min(LAST, Packet.get16(d, 3)); i++) {
                    if (type(i) == wanted) {
                        final byte[] v = value(i);
                        final Packet p = new Packet().add8(9).add8(2 + v.length).add16(i).add(v);
                        for (int j = i + 1; j <= LAST && wanted == 0x2803; j++) { // a second one in the same packet
                            if (type(j) == wanted && j <= Packet.get16(d, 3)) {
                                p.add16(j).add(value(j));
                                break;
                            }
                        }
                        return p.toArray();
                    }
                }
                return error(d, h, 0x0A);
            }
            case 0x04: {
                if (h > LAST) {
                    return error(d, h, 0x0A);
                }
                final Packet p = new Packet().add8(5).add8(1);
                for (int i = h; i <= Packet.get16(d, 3) && i <= LAST && i < h + 5; i++) {
                    p.add16(i).add16(type(i));
                }
                return p.toArray();
            }
            case 0x0A:
            case 0x0C: {
                if (h >= 4 && !encrypted) {
                    return error(d, h, 0x0F);
                }
                final byte[] v = value(h);
                final int offset = d[0] == 0x0C ? Packet.get16(d, 3) : 0;
                if (offset > v.length) {
                    return error(d, h, 0x07);
                }
                return new Packet().add8(d[0] + 1).add(v, offset, Math.min(MTU - 1, v.length - offset)).toArray();
            }
            case 0x12:
                if (!encrypted) {
                    return error(d, h, 0x0F);
                }
                if (h == CONFIGURATION_1) {
                    notify = d[3] == 1;
                }
                return new byte[]{0x13};
            default:
                return error(d, h, 6);
        }
    }

    @Override
    void report(byte[] report) {
        if (connected && notify) {
            controller.send(this, 4, new Packet().add8(0x1B).add16(REPORT_1).add(report).toArray());
        }
    }

    /** Sends a report without waiting until the host wants it */
    void intrude(byte[] report) {
        controller.send(this, 4, new Packet().add8(0x1B).add16(REPORT_1).add(report).toArray());
    }
}
