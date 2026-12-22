package org.jnode.driver.net.ath10k;

/** What a beacon or a probe response tells about a network (IEEE 802.11-2016, 9.4) */
final class AccessPoint {

    private static final int FIXED = 24 + 12;
    static final int CAPABILITY_ESS = 0x0001;
    static final int CAPABILITY_PRIVACY = 0x0010;
    static final int CAPABILITY_SHORT_PREAMBLE = 0x0020;
    static final int CAPABILITY_SPECTRUM = 0x0100;
    static final int CAPABILITY_SHORT_SLOT = 0x0400;

    final byte[] bssid;
    final int beaconInterval;
    final int capabilities;
    int channel;
    final int signal;
    int dtim = 1;
    boolean protection;
    /** In units of 500 kbit/s */
    byte[] rates = new byte[0];
    byte[] rsn;
    byte[] ht;
    byte[] wmm;
    /** The access point is about to go to another channel */
    boolean leaving;
    private boolean otherSecurity;

    /** @param frame a beacon or probe response, checked by hasName() */
    AccessPoint(byte[] frame, int offset, int length, int channel, int signal) {
        this.bssid = Le.copy(frame, offset + 16, 6);
        this.beaconInterval = Le.get16(frame, offset + 32);
        this.capabilities = Le.get16(frame, offset + 34);
        this.channel = channel;
        this.signal = signal;
        final int end = offset + length;
        int position = offset + FIXED;
        while (end - position >= 2 && end - position - 2 >= (frame[position + 1] & 0xFF)) {
            read(frame, position, 2 + (frame[position + 1] & 0xFF));
            position += 2 + (frame[position + 1] & 0xFF);
        }
    }

    private void read(byte[] b, int start, int size) {
        final int value = start + 2;
        final int length = size - 2;
        switch (b[start] & 0xFF) {
            case 1:
            case 50:
                rates = append(rates, b, value, length);
                break;
            case 3:
                if (length >= 1) {
                    channel = b[value] & 0xFF;
                }
                break;
            case 5:
                if (length >= 2) {
                    dtim = Math.max(1, b[value + 1] & 0xFF);
                }
                break;
            case 37:
            case 60:
                leaving = true;
                break;
            case 42:
                protection = length >= 1 && (b[value] & 2) != 0;
                break;
            case 45:
                if (length >= 26) {
                    ht = Le.copy(b, value, 26);
                }
                break;
            case 48:
                rsn = Le.copy(b, start, size);
                break;
            case 61:
                if (length >= 1) {
                    channel = b[value] & 0xFF;
                }
                break;
            case 221:
                if (length >= 4 && b[value] == 0 && (b[value + 1] & 0xFF) == 0x50 && (b[value + 2] & 0xFF) == 0xF2) {
                    if (b[value + 3] == 1) {
                        otherSecurity = true;
                    } else if (b[value + 3] == 2 && length >= 24 && b[value + 4] == 1) {
                        wmm = Le.copy(b, value, 24);
                    }
                }
                break;
            default:
        }
    }

    private static byte[] append(byte[] a, byte[] b, int offset, int length) {
        final byte[] all = new byte[a.length + length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, offset, all, a.length, length);
        return all;
    }

    /** Is this a beacon or probe response of the network with this name? */
    static boolean hasName(byte[] frame, int offset, int length, byte[] ssid) {
        final byte[] name = getName(frame, offset, length);
        return name != null && name.length == ssid.length && Le.equal(name, 0, ssid, 0, ssid.length);
    }

    /** @return null if this is no beacon or probe response, or a damaged one */
    static byte[] getName(byte[] frame, int offset, int length) {
        final int type = frame[offset] & 0xFF;
        if (type != 0x80 && type != 0x50 || length < FIXED) {
            return null;
        }
        final int end = offset + length;
        int position = offset + FIXED;
        while (end - position >= 2) {
            final int size = frame[position + 1] & 0xFF;
            if (end - position - 2 < size) {
                return null;
            }
            if (frame[position] == 0) {
                return Le.copy(frame, position + 2, size);
            }
            position += 2 + size;
        }
        return null;
    }

    /** @return why this computer cannot join, null if it can */
    String getProblem() {
        if ((capabilities & CAPABILITY_ESS) == 0) {
            return "it is not an access point";
        }
        if (rsn == null) {
            return otherSecurity ? "it has only WPA, which is not safe; WPA2 is needed"
                : (capabilities & CAPABILITY_PRIVACY) != 0 ? "it has only WEP, which is not safe; WPA2 is needed"
                : "it is open; WPA2 is needed";
        }
        // Version, group cipher, count of pairwise ciphers
        if (rsn.length < 10 || Le.get16(rsn, 2) != 1) {
            return "unknown kind of security";
        }
        if (!isSuite(4, 4)) {
            return "it uses TKIP for messages to all; set it to WPA2 with AES (CCMP) only";
        }
        final int ciphers = Le.get16(rsn, 8);
        final int methods = 10 + 4 * ciphers;
        if (rsn.length < methods + 2 || rsn.length < methods + 2 + 4 * Le.get16(rsn, methods)) {
            return "damaged description of the security";
        }
        if (!hasSuite(10, ciphers, 4)) {
            return "it does not have AES (CCMP)";
        }
        final int end = methods + 2 + 4 * Le.get16(rsn, methods);
        if (!hasSuite(methods + 2, Le.get16(rsn, methods), 2)) {
            return "it does not have WPA2 with a password (perhaps WPA3 only)";
        }
        if (rsn.length >= end + 2 && (rsn[end] & 0x40) != 0) {
            return "it requires protected management frames (WPA3); allow WPA2 too";
        }
        return null;
    }

    private boolean isSuite(int offset, int type) {
        return rsn[offset] == 0 && rsn[offset + 1] == 0x0F && (rsn[offset + 2] & 0xFF) == 0xAC
            && rsn[offset + 3] == type;
    }

    private boolean hasSuite(int offset, int count, int type) {
        for (int i = 0; i < count; i++) {
            if (isSuite(offset + 4 * i, type)) {
                return true;
            }
        }
        return false;
    }

    boolean isLow() {
        return channel <= 14;
    }

    /** 802.11n works with WMM only */
    boolean hasHt() {
        return ht != null && wmm != null;
    }
}
