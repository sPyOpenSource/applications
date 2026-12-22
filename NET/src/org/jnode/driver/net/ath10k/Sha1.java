package org.jnode.driver.net.ath10k;

import jx.net.tls.Bytes;

/** SHA-1 (FIPS 180-4) and HMAC with it (RFC 2104), for the keys of WPA2 */
final class Sha1 {

    static final int LENGTH = 20;
    private static final int BLOCK = 64;

    /** The state after the inner and the outer padding of the key */
    private final int[] inner = new int[5];
    private final int[] outer = new int[5];

    private final int[] h = new int[5];
    private final int[] w = new int[80];
    private final byte[] buffer = new byte[BLOCK];
    private int buffered;
    private int count;

    /** @param key at most 64 bytes, longer ones do not occur here */
    Sha1(byte[] key, int offset, int length) {
        final byte[] pad = new byte[BLOCK];
        for (int i = 0; i < BLOCK; i++) {
            pad[i] = (byte) ((i < length ? key[offset + i] : 0) ^ 0x36);
        }
        initialize(inner);
        compress(inner, pad);
        for (int i = 0; i < BLOCK; i++) {
            pad[i] = (byte) (pad[i] ^ 0x36 ^ 0x5C);
        }
        initialize(outer);
        compress(outer, pad);
        start();
    }

    private static void initialize(int[] state) {
        state[0] = 0x67452301;
        state[1] = 0xEFCDAB89;
        state[2] = 0x98BADCFE;
        state[3] = 0x10325476;
        state[4] = 0xC3D2E1F0;
    }

    private void start() {
        for (int i = 0; i < 5; i++) {
            h[i] = inner[i];
        }
        buffered = 0;
        count = BLOCK;
    }

    Sha1 update(byte[] data, int offset, int length) {
        for (int i = 0; i < length; i++) {
            buffer[buffered++] = data[offset + i];
            if (buffered == BLOCK) {
                compress(h, buffer);
                buffered = 0;
            }
        }
        count += length;
        return this;
    }

    Sha1 update(int value) {
        buffer[buffered++] = (byte) value;
        if (buffered == BLOCK) {
            compress(h, buffer);
            buffered = 0;
        }
        count++;
        return this;
    }

    private void pad() {
        buffer[buffered++] = (byte) 0x80;
        if (buffered > BLOCK - 8) {
            while (buffered < BLOCK) {
                buffer[buffered++] = 0;
            }
            compress(h, buffer);
            buffered = 0;
        }
        while (buffered < BLOCK - 4) {
            buffer[buffered++] = 0;
        }
        Bytes.put32(buffer, BLOCK - 4, count << 3);
        compress(h, buffer);
    }

    /** The HMAC of what came since the last one */
    byte[] digest() {
        pad();
        for (int i = 0; i < 5; i++) {
            Bytes.put32(buffer, 4 * i, h[i]);
            h[i] = outer[i];
        }
        buffered = LENGTH;
        count = BLOCK + LENGTH;
        pad();
        final byte[] result = new byte[LENGTH];
        for (int i = 0; i < 5; i++) {
            Bytes.put32(result, 4 * i, h[i]);
        }
        start();
        return result;
    }

    private void compress(int[] state, byte[] block) {
        for (int i = 0; i < 16; i++) {
            w[i] = Bytes.get32(block, i * 4);
        }
        for (int i = 16; i < 80; i++) {
            final int x = w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16];
            w[i] = x << 1 | x >>> 31;
        }
        int a = state[0];
        int b = state[1];
        int c = state[2];
        int d = state[3];
        int e = state[4];
        for (int i = 0; i < 80; i++) {
            int f;
            if (i < 20) {
                f = (b & c | ~b & d) + 0x5A827999;
            } else if (i < 40) {
                f = (b ^ c ^ d) + 0x6ED9EBA1;
            } else if (i < 60) {
                f = (b & c | b & d | c & d) + 0x8F1BBCDC;
            } else {
                f = (b ^ c ^ d) + 0xCA62C1D6;
            }
            final int t = (a << 5 | a >>> 27) + f + e + w[i];
            e = d;
            d = c;
            c = b << 30 | b >>> 2;
            b = a;
            a = t;
        }
        state[0] += a;
        state[1] += b;
        state[2] += c;
        state[3] += d;
        state[4] += e;
    }
}
