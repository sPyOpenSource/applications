package org.jnode.driver.net.ath10k;

/** The key functions of IEEE 802.11i: from the password to the keys, and AES key wrap (RFC 3394) */
final class WpaCrypto {

    static final int PMK_LENGTH = 32;
    private static final int ITERATIONS = 4096;

    private WpaCrypto() {
    }

    /**
     * PBKDF2 with HMAC-SHA-1. This takes a while.
     *
     * @param platform to let the other threads run, or null
     */
    static byte[] derivePmk(byte[] password, byte[] ssid, Platform platform) {
        final Sha1 hmac = new Sha1(password, 0, password.length);
        final byte[] pmk = new byte[PMK_LENGTH];
        for (int block = 1; block <= 2; block++) {
            byte[] u = hmac.update(ssid, 0, ssid.length).update(0).update(0).update(0).update(block).digest();
            final byte[] t = Le.copy(u, 0, u.length);
            for (int i = 1; i < ITERATIONS; i++) {
                u = hmac.update(u, 0, u.length).digest();
                for (int k = 0; k < t.length; k++) {
                    t[k] ^= u[k];
                }
                if (platform != null && i % 64 == 0) {
                    platform.pause();
                }
            }
            final int offset = (block - 1) * Sha1.LENGTH;
            System.arraycopy(t, 0, pmk, offset, Math.min(Sha1.LENGTH, PMK_LENGTH - offset));
        }
        return pmk;
    }

    /** The pseudo random function of 802.11i */
    static byte[] prf(byte[] key, String label, byte[] data, int length) {
        final Sha1 hmac = new Sha1(key, 0, key.length);
        final byte[] result = new byte[length];
        for (int offset = 0, i = 0; offset < length; offset += Sha1.LENGTH, i++) {
            for (int k = 0; k < label.length(); k++) {
                hmac.update(label.charAt(k));
            }
            final byte[] part = hmac.update(0).update(data, 0, data.length).update(i).digest();
            System.arraycopy(part, 0, result, offset, Math.min(part.length, length - offset));
        }
        return result;
    }

    /** @return the key for checksums, the one for other keys and the one for data, 16 bytes each */
    static byte[] derivePtk(byte[] pmk, byte[] address1, byte[] address2, byte[] nonce1, byte[] nonce2) {
        final byte[] data = new byte[2 * 6 + 2 * 32];
        final boolean first = isLess(address1, address2);
        System.arraycopy(first ? address1 : address2, 0, data, 0, 6);
        System.arraycopy(first ? address2 : address1, 0, data, 6, 6);
        final boolean firstNonce = isLess(nonce1, nonce2);
        System.arraycopy(firstNonce ? nonce1 : nonce2, 0, data, 12, 32);
        System.arraycopy(firstNonce ? nonce2 : nonce1, 0, data, 44, 32);
        return prf(pmk, "Pairwise key expansion", data, 48);
    }

    static boolean isLess(byte[] a, byte[] b) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return (a[i] & 0xFF) < (b[i] & 0xFF);
            }
        }
        return false;
    }

    /** @return the unwrapped data, null if the check fails */
    static byte[] unwrap(byte[] key, byte[] data, int offset, int length) {
        if (length < 24 || length % 8 != 0) {
            return null;
        }
        final Aes aes = new Aes(key);
        final int n = length / 8 - 1;
        final byte[] result = Le.copy(data, offset + 8, 8 * n);
        final byte[] block = new byte[16];
        System.arraycopy(data, offset, block, 0, 8);
        for (int j = 5; j >= 0; j--) {
            for (int i = n; i >= 1; i--) {
                final int t = n * j + i;
                block[7] ^= (byte) t;
                block[6] ^= (byte) (t >> 8);
                System.arraycopy(result, 8 * i - 8, block, 8, 8);
                aes.decrypt(block);
                System.arraycopy(block, 8, result, 8 * i - 8, 8);
            }
        }
        int different = 0;
        for (int i = 0; i < 8; i++) {
            different |= block[i] & 0xFF ^ 0xA6;
        }
        return different == 0 ? result : null;
    }
}
