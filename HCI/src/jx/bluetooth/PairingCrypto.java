package jx.bluetooth;

import jx.net.tls.AesGcm;

/**
 * The functions of the Security Manager for Bluetooth Low Energy (Core Specification, volume 3,
 * part H, 2.2). All numbers have their highest byte first, as in the specification; in the packets
 * it is the other way round.
 */
final class PairingCrypto {

    private static final byte[] F5_SALT = {
        0x6C, (byte) 0x88, (byte) 0x83, (byte) 0x91, (byte) 0xAA, (byte) 0xF5, (byte) 0xA5, 0x38,
        0x60, 0x37, 0x0B, (byte) 0xDB, 0x5A, 0x60, (byte) 0x83, (byte) 0xBE
    };
    /** "btle" */
    private static final byte[] F5_KEY_ID = {0x62, 0x74, 0x6C, 0x65};

    private PairingCrypto() {
    }

    static byte[] encrypt(byte[] key, byte[] block) {
        final byte[] out = new byte[16];
        new AesGcm(key).encryptBlock(block, out);
        return out;
    }

    private static byte[] xor(byte[] a, byte[] b) {
        final byte[] r = new byte[16];
        for (int i = 0; i < 16; i++) {
            r[i] = (byte) (a[i] ^ b[i]);
        }
        return r;
    }

    // ---------------------------------------------------------------- legacy pairing

    /**
     * The confirm value c1.
     *
     * @param request the 7 bytes of the pairing request, response those of the pairing response
     * @param initiatorType 0 for a public address, 1 for a random one
     */
    static byte[] c1(byte[] key, byte[] random, byte[] request, byte[] response, int initiatorType,
                     byte[] initiator, int responderType, byte[] responder) {
        final byte[] p1 = new Packet().add(response).add(request).add8(responderType).add8(initiatorType).toArray();
        final byte[] p2 = new Packet().addZeros(4).add(initiator).add(responder).toArray();
        return encrypt(key, xor(encrypt(key, xor(random, p1)), p2));
    }

    /** The short term key s1 from the random numbers of the responder and of the initiator */
    static byte[] s1(byte[] key, byte[] responderRandom, byte[] initiatorRandom) {
        return encrypt(key, new Packet().add(responderRandom, 8, 8).add(initiatorRandom, 8, 8).toArray());
    }

    /** The hash ah of a resolvable private address: 3 bytes from its 3 random bytes */
    static byte[] ah(byte[] identityKey, byte[] random) {
        return Packet.copy(encrypt(identityKey, new Packet().addZeros(13).add(random).toArray()), 13, 3);
    }

    // ---------------------------------------------------------------- LE Secure Connections

    /** AES-CMAC (RFC 4493) */
    static byte[] cmac(byte[] key, byte[] message) {
        final AesGcm aes = new AesGcm(key);
        final byte[] sub = new byte[16];
        aes.encryptBlock(sub, sub);
        shift(sub);
        final int blocks = message.length == 0 ? 1 : (message.length + 15) / 16;
        final int rest = message.length - 16 * (blocks - 1);
        final byte[] last = new byte[16];
        System.arraycopy(message, 16 * (blocks - 1), last, 0, rest);
        if (rest < 16) {
            last[rest] = (byte) 0x80;
            shift(sub);
        }
        byte[] x = new byte[16];
        for (int i = 0; i < blocks - 1; i++) {
            x = xor(x, Packet.copy(message, 16 * i, 16));
            aes.encryptBlock(x, x);
        }
        x = xor(xor(x, last), sub);
        aes.encryptBlock(x, x);
        return x;
    }

    /** Doubles a number in GF(2^128) */
    private static void shift(byte[] b) {
        final int high = b[0] & 0x80;
        for (int i = 0; i < 15; i++) {
            b[i] = (byte) ((b[i] << 1) | ((b[i + 1] >> 7) & 1));
        }
        b[15] = (byte) ((b[15] << 1) ^ (high != 0 ? 0x87 : 0));
    }

    /** The confirm value f4; u and v are x coordinates of the public keys */
    static byte[] f4(byte[] u, byte[] v, byte[] x, int z) {
        return cmac(x, new Packet().add(u).add(v).add8(z).toArray());
    }

    /**
     * The key generation f5; a1 and a2 are the type (0 or 1) and the address of the devices.
     *
     * @return the key for the checks (16 bytes) and the long term key (16 bytes)
     */
    static byte[] f5(byte[] secret, byte[] n1, byte[] n2, byte[] a1, byte[] a2) {
        final byte[] t = cmac(F5_SALT, secret);
        final Packet both = new Packet();
        for (int counter = 0; counter < 2; counter++) {
            both.add(cmac(t, new Packet().add8(counter).add(F5_KEY_ID).add(n1).add(n2).add(a1).add(a2)
                .add16BigEndian(256).toArray()));
        }
        return both.toArray();
    }

    /** The check value f6 */
    static byte[] f6(byte[] key, byte[] n1, byte[] n2, byte[] r, byte[] ioCapabilities, byte[] a1, byte[] a2) {
        return cmac(key, new Packet().add(n1).add(n2).add(r).add(ioCapabilities).add(a1).add(a2).toArray());
    }
}
