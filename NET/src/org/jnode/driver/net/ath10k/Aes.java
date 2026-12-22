package org.jnode.driver.net.ath10k;

/** AES-128 decryption of single blocks (FIPS 197), for the few keys that an access point sends */
final class Aes {

    private static final int ROUNDS = 10;

    private final byte[] sbox = new byte[256];
    private final byte[] inverse = new byte[256];
    private final byte[] keys = new byte[16 * (ROUNDS + 1)];

    Aes(byte[] key) {
        int p = 1;
        int q = 1;
        do {
            // p runs through all numbers but 0, q is always the inverse of p
            p = (p ^ p << 1 ^ ((p & 0x80) != 0 ? 0x11B : 0)) & 0xFF;
            q ^= q << 1;
            q ^= q << 2;
            q ^= q << 4;
            q &= 0xFF;
            if ((q & 0x80) != 0) {
                q ^= 0x09;
            }
            setSbox(p, (q ^ rotate(q, 1) ^ rotate(q, 2) ^ rotate(q, 3) ^ rotate(q, 4) ^ 0x63) & 0xFF);
        } while (p != 1);
        setSbox(0, 0x63);
        System.arraycopy(key, 0, keys, 0, 16);
        int rcon = 1;
        for (int i = 16; i < keys.length; i += 4) {
            int a = keys[i - 4];
            int b = keys[i - 3];
            int c = keys[i - 2];
            int d = keys[i - 1];
            if (i % 16 == 0) {
                final int first = a;
                a = sbox[b & 0xFF] ^ rcon;
                b = sbox[c & 0xFF];
                c = sbox[d & 0xFF];
                d = sbox[first & 0xFF];
                rcon = twice(rcon);
            }
            keys[i] = (byte) (keys[i - 16] ^ a);
            keys[i + 1] = (byte) (keys[i - 15] ^ b);
            keys[i + 2] = (byte) (keys[i - 14] ^ c);
            keys[i + 3] = (byte) (keys[i - 13] ^ d);
        }
    }

    private void setSbox(int from, int to) {
        sbox[from] = (byte) to;
        inverse[to] = (byte) from;
    }

    private static int rotate(int value, int bits) {
        return value << bits | value >> 8 - bits;
    }

    private static int twice(int value) {
        return (value << 1 ^ ((value & 0x80) != 0 ? 0x11B : 0)) & 0xFF;
    }

    void decrypt(byte[] block) {
        addKey(block, ROUNDS);
        for (int round = ROUNDS - 1; round >= 0; round--) {
            shiftRowsBack(block);
            for (int i = 0; i < 16; i++) {
                block[i] = inverse[block[i] & 0xFF];
            }
            addKey(block, round);
            if (round > 0) {
                mixColumnsBack(block);
            }
        }
    }

    private void addKey(byte[] block, int round) {
        for (int i = 0; i < 16; i++) {
            block[i] ^= keys[16 * round + i];
        }
    }

    private static void shiftRowsBack(byte[] s) {
        final byte t1 = s[13];
        s[13] = s[9];
        s[9] = s[5];
        s[5] = s[1];
        s[1] = t1;
        final byte t2 = s[2];
        s[2] = s[10];
        s[10] = t2;
        final byte t6 = s[6];
        s[6] = s[14];
        s[14] = t6;
        final byte t3 = s[3];
        s[3] = s[7];
        s[7] = s[11];
        s[11] = s[15];
        s[15] = t3;
    }

    private static void mixColumnsBack(byte[] s) {
        for (int i = 0; i < 16; i += 4) {
            final int a = s[i] & 0xFF;
            final int b = s[i + 1] & 0xFF;
            final int c = s[i + 2] & 0xFF;
            final int d = s[i + 3] & 0xFF;
            final int all = a ^ b ^ c ^ d;
            final int nine = twice(twice(twice(all))) ^ all;
            final int ac = twice(twice(a ^ c));
            final int bd = twice(twice(b ^ d));
            s[i] = (byte) (nine ^ ac ^ twice(a ^ b) ^ a);
            s[i + 1] = (byte) (nine ^ bd ^ twice(b ^ c) ^ b);
            s[i + 2] = (byte) (nine ^ ac ^ twice(c ^ d) ^ c);
            s[i + 3] = (byte) (nine ^ bd ^ twice(d ^ a) ^ d);
        }
    }
}
