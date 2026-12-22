package jx.bluetooth;

import jx.net.tls.P256;

/**
 * Pairing for Bluetooth Low Energy, as the central device: LE Secure Connections if the mouse knows
 * it, else the older "legacy" pairing. A mouse has no display and no keys, so there is nothing to
 * compare ("Just Works"): somebody who is in the room during the pairing could pretend to be the
 * mouse. That is the same on every system.
 */
final class LePairing {

    private static final int PAIRING_REQUEST = 0x01;
    private static final int PAIRING_RESPONSE = 0x02;
    private static final int PAIRING_CONFIRM = 0x03;
    private static final int PAIRING_RANDOM = 0x04;
    private static final int PAIRING_FAILED = 0x05;
    private static final int ENCRYPTION_INFORMATION = 0x06;
    private static final int CENTRAL_IDENTIFICATION = 0x07;
    private static final int IDENTITY_INFORMATION = 0x08;
    private static final int IDENTITY_ADDRESS = 0x09;
    private static final int PAIRING_PUBLIC_KEY = 0x0C;
    private static final int PAIRING_CHECK = 0x0D;

    private static final int NO_INPUT_NO_OUTPUT = 3;
    private static final int BONDING = 0x01;
    private static final int SECURE_CONNECTIONS = 0x08;
    private static final int KEY_ENCRYPTION = 1;
    private static final int KEY_IDENTITY = 2;

    private static final int CONFIRM_FAILED = 0x04;
    private static final int KEY_SIZE = 0x06;
    private static final int CHECK_FAILED = 0x0B;
    private static final int MIN_KEY_SIZE = 7;
    private static final int TIMEOUT = 30000;

    private final BluetoothHost host;
    private final BluetoothPlatform platform;
    /** For LE Secure Connections; made before the connection, because it takes some time */
    private byte[] privateKey;
    private byte[] publicKey;

    LePairing(BluetoothHost host, BluetoothPlatform platform) {
        this.host = host;
        this.platform = platform;
    }

    void prepare() {
        privateKey = null;
        while (privateKey == null) {
            privateKey = P256.privateKey(platform.random());
        }
        publicKey = P256.publicKey(privateKey);
    }

    private void send(Link link, int code, byte[] data) throws BluetoothException {
        host.hci.send(link, L2cap.CID_PAIRING, new Packet().add8(code).add(data).toArray());
    }

    /** Waits for this packet. @return without its code */
    private byte[] receive(Link link, int code, int length) throws BluetoothException {
        final int deadline = host.hci.now() + TIMEOUT;
        while (true) {
            while (link.pairingPackets.size() == 0) {
                host.pump(link, deadline);
            }
            final byte[] p = (byte[]) link.pairingPackets.elementAt(0);
            link.pairingPackets.removeElementAt(0);
            if (p.length == 1 + length && p[0] == code) {
                return Packet.tail(p, 1);
            }
            if (p.length >= 2 && p[0] == PAIRING_FAILED) {
                throw new BluetoothException("the mouse refuses the pairing, reason " + p[1]);
            }
            // Others are not expected here, such as the request of the device to start the pairing
        }
    }

    private BluetoothException fail(Link link, int reason, String message) throws BluetoothException {
        send(link, PAIRING_FAILED, new byte[]{(byte) reason});
        return new BluetoothException(message);
    }

    private byte[] random16() {
        return Packet.copy(platform.random(), 0, 16);
    }

    /** Type and address with the highest byte first */
    private static byte[] typeAndAddress(int type, byte[] address) {
        return new Packet().add8(type).add(Packet.reversed(address)).toArray();
    }

    /**
     * Pairs and encrypts the connection.
     *
     * @param ownAddress the public address of the adapter
     * @return the keys, with the identity address of the device
     */
    Bond pair(Link link, byte[] ownAddress) throws BluetoothException {
        link.pairingPackets.removeAllElements();
        final byte[] request = {PAIRING_REQUEST, NO_INPUT_NO_OUTPUT, 0, BONDING | SECURE_CONNECTIONS, 16, 0,
            KEY_ENCRYPTION | KEY_IDENTITY};
        send(link, PAIRING_REQUEST, Packet.tail(request, 1));
        final byte[] answer = receive(link, PAIRING_RESPONSE, 6);
        final byte[] response = new Packet().add8(PAIRING_RESPONSE).add(answer).toArray();
        final int keySize = Math.min(16, response[4] & 0xff);
        if (keySize < MIN_KEY_SIZE) {
            throw fail(link, KEY_SIZE, "the keys of the mouse are too short");
        }
        final Bond bond = new Bond();
        bond.le = true;
        bond.addressType = link.addressType;
        bond.address = link.address;
        final byte[] own = Packet.reversed(ownAddress);
        final byte[] peer = Packet.reversed(link.address);
        final int keys = response[6] & request[6];
        if ((response[3] & SECURE_CONNECTIONS) != 0) {
            final byte[] longTermKey = secureConnections(link, request, response,
                typeAndAddress(0, ownAddress), typeAndAddress(link.addressType, link.address));
            bond.key = shorten(Packet.reversed(longTermKey), keySize);
            host.encryptLe(link, bond.key, bond.diversifier, bond.random);
        } else {
            if ((keys & KEY_ENCRYPTION) == 0) {
                throw new BluetoothException("the mouse does not remember pairings");
            }
            final byte[] shortTermKey = legacy(link, request, response, own, peer);
            host.encryptLe(link, shorten(Packet.reversed(shortTermKey), keySize), bond.diversifier, bond.random);
            bond.key = receive(link, ENCRYPTION_INFORMATION, 16);
            final byte[] identification = receive(link, CENTRAL_IDENTIFICATION, 10);
            bond.diversifier = Packet.copy(identification, 0, 2);
            bond.random = Packet.copy(identification, 2, 8);
        }
        if ((keys & KEY_IDENTITY) != 0) {
            bond.identityKey = receive(link, IDENTITY_INFORMATION, 16);
            final byte[] identity = receive(link, IDENTITY_ADDRESS, 7);
            if (!Packet.isZero(Packet.tail(identity, 1))) {
                bond.addressType = identity[0] & 1;
                bond.address = Packet.tail(identity, 1);
            }
        }
        return bond;
    }

    /** A shorter key has zeros in its highest bytes */
    private static byte[] shorten(byte[] key, int size) {
        for (int i = size; i < 16; i++) {
            key[i] = 0;
        }
        return key;
    }

    /** @return the short term key */
    private byte[] legacy(Link link, byte[] request, byte[] response, byte[] own, byte[] peer)
        throws BluetoothException {
        final byte[] zero = new byte[16];
        final byte[] req = Packet.reversed(request);
        final byte[] res = Packet.reversed(response);
        final byte[] ours = random16();
        send(link, PAIRING_CONFIRM, Packet.reversed(
            PairingCrypto.c1(zero, ours, req, res, 0, own, link.addressType, peer)));
        final byte[] confirm = Packet.reversed(receive(link, PAIRING_CONFIRM, 16));
        send(link, PAIRING_RANDOM, Packet.reversed(ours));
        final byte[] theirs = Packet.reversed(receive(link, PAIRING_RANDOM, 16));
        if (Packet.equal(theirs, ours)
            || !Packet.equal(confirm, PairingCrypto.c1(zero, theirs, req, res, 0, own, link.addressType, peer))) {
            throw fail(link, CONFIRM_FAILED, "the check of the pairing has failed");
        }
        return PairingCrypto.s1(zero, theirs, ours);
    }

    /** @return the long term key */
    private byte[] secureConnections(Link link, byte[] request, byte[] response, byte[] own, byte[] peer)
        throws BluetoothException {
        if (privateKey == null) {
            prepare();
        }
        final byte[] ourX = Packet.copy(publicKey, 1, 32);
        send(link, PAIRING_PUBLIC_KEY, new Packet().add(Packet.reversed(ourX))
            .add(Packet.reversed(Packet.copy(publicKey, 33, 32))).toArray());
        final byte[] key = receive(link, PAIRING_PUBLIC_KEY, 64);
        final byte[] theirX = Packet.reversed(Packet.copy(key, 0, 32));
        // The first check: a key that is no point of the curve would give our private key away
        final byte[] secret = Packet.equal(theirX, ourX) ? null : P256.sharedSecret(privateKey,
            new Packet().add8(4).add(theirX).add(Packet.reversed(Packet.copy(key, 32, 32))).toArray());
        privateKey = null; // each key is for one pairing
        if (secret == null) {
            throw fail(link, CHECK_FAILED, "the mouse has sent an invalid key");
        }
        final byte[] confirm = Packet.reversed(receive(link, PAIRING_CONFIRM, 16));
        final byte[] ours = random16();
        send(link, PAIRING_RANDOM, Packet.reversed(ours));
        final byte[] theirs = Packet.reversed(receive(link, PAIRING_RANDOM, 16));
        if (!Packet.equal(confirm, PairingCrypto.f4(theirX, ourX, theirs, 0))) {
            throw fail(link, CONFIRM_FAILED, "the check of the pairing has failed");
        }
        final byte[] keys = PairingCrypto.f5(secret, ours, theirs, own, peer);
        final byte[] checkKey = Packet.copy(keys, 0, 16);
        final byte[] zero = new byte[16];
        send(link, PAIRING_CHECK, Packet.reversed(
            PairingCrypto.f6(checkKey, ours, theirs, zero, capabilities(request), own, peer)));
        final byte[] check = Packet.reversed(receive(link, PAIRING_CHECK, 16));
        if (!Packet.equal(check, PairingCrypto.f6(checkKey, theirs, ours, zero, capabilities(response), peer, own))) {
            throw fail(link, CHECK_FAILED, "the check of the pairing has failed");
        }
        return Packet.copy(keys, 16, 16);
    }

    /** From a pairing request or response: the authentication requirements, OOB flag, IO capability */
    private static byte[] capabilities(byte[] p) {
        return new byte[]{p[3], p[2], p[1]};
    }
}
