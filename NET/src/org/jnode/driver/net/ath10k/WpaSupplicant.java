package org.jnode.driver.net.ath10k;

import jx.net.tls.Entropy;

/**
 * This computer's side of the key exchange of WPA2 with a password (IEEE 802.11-2016, 12.7): the
 * four messages after the association, and new group keys later. Messages come as EAPOL frames;
 * after each one the caller sends the reply and then installs the new keys.
 */
class WpaSupplicant {

    /** What this computer wants: AES-CCMP for all, and a password */
    static final byte[] RSN_ELEMENT = {
        0x30, 20, 1, 0,
        0x00, 0x0F, (byte) 0xAC, 4,
        1, 0, 0x00, 0x0F, (byte) 0xAC, 4,
        1, 0, 0x00, 0x0F, (byte) 0xAC, 2,
        0, 0,
    };

    private static final int EAPOL_KEY = 3;
    private static final int DESCRIPTOR_RSN = 2;
    /** HMAC-SHA-1 and AES key wrap */
    private static final int VERSION_AES = 2;

    // Positions in the frame
    private static final int INFO = 5;
    private static final int REPLAY = 9;
    private static final int NONCE = 17;
    private static final int MIC = 81;
    private static final int DATA_LENGTH = 97;
    private static final int DATA = 99;

    private static final int INFO_VERSION = 0x0007;
    private static final int INFO_PAIRWISE = 0x0008;
    private static final int INFO_INDEX = 0x0030;
    private static final int INFO_INSTALL = 0x0040;
    private static final int INFO_ACK = 0x0080;
    private static final int INFO_MIC = 0x0100;
    private static final int INFO_SECURE = 0x0200;
    private static final int INFO_ERROR = 0x0400;
    private static final int INFO_REQUEST = 0x0800;
    private static final int INFO_ENCRYPTED = 0x1000;

    private final byte[] pmk;
    private final byte[] bssid;
    private final byte[] address;
    /** The security element from the beacon, which message 3 must repeat */
    private final byte[] beaconElement;

    private byte[] anonce;
    private byte[] snonce;
    /** The keys that belong to the nonces, and those that message 3 has confirmed */
    private byte[] newPtk;
    private byte[] ptk;
    private byte[] replay;
    private final byte[][] groupKeys = new byte[4][];

    // The result of receive()
    private byte[] reply;
    private byte[] pairwiseKey;
    private byte[] groupKey;
    private int groupIndex;
    private String problem;
    /** Not to be repaired by waiting for another message */
    private boolean failed;

    WpaSupplicant(byte[] pmk, byte[] bssid, byte[] address, byte[] beaconElement) {
        this.pmk = pmk;
        this.bssid = bssid;
        this.address = address;
        this.beaconElement = beaconElement;
    }

    byte[] createNonce() {
        return Entropy.next();
    }

    /** The frame to send now, null for none */
    byte[] getReply() {
        return reply;
    }

    /** The new key for frames to and from the access point, null if it stays */
    byte[] getPairwiseKey() {
        return pairwiseKey;
    }

    /** The new key for frames to all, null if it stays */
    byte[] getGroupKey() {
        return groupKey;
    }

    int getGroupIndex() {
        return groupIndex;
    }

    /** Why the last message was ignored, null if it was good */
    String getProblem() {
        return problem;
    }

    boolean hasFailed() {
        return failed;
    }

    boolean isDone() {
        return ptk != null;
    }

    /** Did the access point answer after message 2? If not, the password is wrong most likely. */
    boolean isWaitingForConfirmation() {
        return newPtk != null && ptk == null;
    }

    void receive(byte[] frame) {
        reply = null;
        pairwiseKey = null;
        groupKey = null;
        problem = null;
        if (frame.length < 4 || (frame[1] & 0xFF) != EAPOL_KEY) {
            problem = "not a key message";
            return;
        }
        final int length = 4 + get16(frame, 2);
        if (length > frame.length || length < DATA || (frame[4] & 0xFF) != DESCRIPTOR_RSN
            || DATA + get16(frame, DATA_LENGTH) > length) {
            problem = "damaged key message";
            return;
        }
        final int info = get16(frame, INFO);
        if ((info & INFO_VERSION) != VERSION_AES) {
            problem = "unknown kind of key message " + (info & INFO_VERSION);
            return;
        }
        if ((info & INFO_ACK) == 0 || (info & (INFO_ERROR | INFO_REQUEST)) != 0) {
            problem = "not for this side";
            return;
        }
        final byte[] counter = Le.copy(frame, REPLAY, 8);
        if (replay != null && !WpaCrypto.isLess(replay, counter)) {
            problem = "old key message";
            return;
        }
        if ((info & INFO_PAIRWISE) == 0) {
            receiveGroup(frame, length, info, counter);
        } else if ((info & INFO_MIC) == 0) {
            receiveFirst(frame, info);
        } else {
            receiveThird(frame, length, info, counter);
        }
    }

    private void receiveFirst(byte[] frame, int info) {
        final byte[] nonce = Le.copy(frame, NONCE, 32);
        if (anonce == null || !Le.equal(anonce, 0, nonce, 0, 32)) {
            anonce = nonce;
            snonce = createNonce();
            newPtk = WpaCrypto.derivePtk(pmk, bssid, address, anonce, snonce);
        }
        reply = createReply(frame, info & INFO_VERSION | INFO_PAIRWISE | INFO_MIC, snonce, RSN_ELEMENT, newPtk);
    }

    private void receiveThird(byte[] frame, int length, int info, byte[] counter) {
        if (newPtk == null || !Le.equal(anonce, 0, frame, NONCE, 32)) {
            problem = "key message out of order";
            return;
        }
        if (!isAuthentic(frame, length, newPtk)) {
            problem = "key message with a wrong checksum";
            return;
        }
        final byte[] data = decrypt(frame, info, newPtk);
        if (data == null || (info & INFO_INSTALL) == 0) {
            problem = "key message without keys";
            return;
        }
        final int element = findRsnElement(data);
        if (element < 0 || !isBeaconElement(data, element)) {
            // Somebody has changed the beacons, to make this computer use a weaker method
            problem = "the access point has announced another kind of security before";
            failed = true;
            return;
        }
        final int key = findGroupKey(data);
        if (key < 0) {
            problem = "key message without a group key";
            return;
        }
        replay = counter;
        reply = createReply(frame, info & (INFO_VERSION | INFO_SECURE) | INFO_PAIRWISE | INFO_MIC,
            null, null, newPtk);
        // The same key must not be installed again: its packet numbers would start again (KRACK)
        if (ptk != newPtk) {
            ptk = newPtk;
            pairwiseKey = Le.copy(ptk, 32, 16);
        }
        takeGroupKey(data, key);
    }

    private void receiveGroup(byte[] frame, int length, int info, byte[] counter) {
        if (ptk == null || (info & INFO_MIC) == 0) {
            problem = "group key message out of order";
            return;
        }
        if (!isAuthentic(frame, length, ptk)) {
            problem = "group key message with a wrong checksum";
            return;
        }
        final byte[] data = decrypt(frame, info, ptk);
        final int key = data == null ? -1 : findGroupKey(data);
        if (key < 0) {
            problem = "group key message without a key";
            return;
        }
        replay = counter;
        reply = createReply(frame, info & (INFO_VERSION | INFO_INDEX) | INFO_MIC | INFO_SECURE,
            null, null, ptk);
        takeGroupKey(data, key);
    }

    // ---------------------------------------------------------------- parts of messages

    private static int get16(byte[] b, int offset) {
        return (b[offset] & 0xFF) << 8 | b[offset + 1] & 0xFF;
    }

    private static void put16(byte[] b, int offset, int value) {
        b[offset] = (byte) (value >> 8);
        b[offset + 1] = (byte) value;
    }

    private static byte[] createMic(byte[] frame, int length, byte[] keys) {
        return new Sha1(keys, 0, 16).update(frame, 0, length).digest();
    }

    private static boolean isAuthentic(byte[] frame, int length, byte[] keys) {
        final byte[] copy = Le.copy(frame, 0, length);
        for (int i = 0; i < 16; i++) {
            copy[MIC + i] = 0;
        }
        final byte[] mic = createMic(copy, length, keys);
        int different = 0;
        for (int i = 0; i < 16; i++) {
            different |= mic[i] ^ frame[MIC + i];
        }
        return different == 0;
    }

    private static byte[] decrypt(byte[] frame, int info, byte[] keys) {
        if ((info & INFO_ENCRYPTED) == 0) {
            return null;
        }
        return WpaCrypto.unwrap(Le.copy(keys, 16, 16), frame, DATA, get16(frame, DATA_LENGTH));
    }

    private static byte[] createReply(byte[] frame, int info, byte[] nonce, byte[] data, byte[] keys) {
        final int dataLength = data == null ? 0 : data.length;
        final byte[] reply = new byte[DATA + dataLength];
        reply[0] = 1;
        reply[1] = EAPOL_KEY;
        put16(reply, 2, reply.length - 4);
        reply[4] = DESCRIPTOR_RSN;
        put16(reply, INFO, info);
        System.arraycopy(frame, REPLAY, reply, REPLAY, 8);
        if (nonce != null) {
            System.arraycopy(nonce, 0, reply, NONCE, 32);
        }
        put16(reply, DATA_LENGTH, dataLength);
        if (data != null) {
            System.arraycopy(data, 0, reply, DATA, dataLength);
        }
        System.arraycopy(createMic(reply, reply.length, keys), 0, reply, MIC, 16);
        return reply;
    }

    private static int findRsnElement(byte[] data) {
        for (int i = 0; i + 2 <= data.length && i + 2 + (data[i + 1] & 0xFF) <= data.length;
             i += 2 + (data[i + 1] & 0xFF)) {
            if (data[i] == 0x30) {
                return i;
            }
        }
        return -1;
    }

    private boolean isBeaconElement(byte[] data, int offset) {
        return data[offset + 1] == beaconElement[1]
            && Le.equal(data, offset, beaconElement, 0, beaconElement.length);
    }

    /** @return where the element with the group key starts, -1 if there is none for AES-CCMP */
    private static int findGroupKey(byte[] data) {
        for (int i = 0; i + 2 <= data.length && i + 2 + (data[i + 1] & 0xFF) <= data.length;
             i += 2 + (data[i + 1] & 0xFF)) {
            if ((data[i] & 0xFF) == 0xDD && data[i + 1] == 22 && data[i + 2] == 0 && data[i + 3] == 0x0F
                && (data[i + 4] & 0xFF) == 0xAC && data[i + 5] == 1) {
                return i;
            }
        }
        return -1;
    }

    private void takeGroupKey(byte[] data, int offset) {
        final int index = data[offset + 6] & 3;
        final byte[] key = Le.copy(data, offset + 8, 16);
        if (groupKeys[index] == null || !Le.equal(groupKeys[index], 0, key, 0, 16)) {
            groupKeys[index] = key;
            groupIndex = index;
            groupKey = key;
        }
    }
}
