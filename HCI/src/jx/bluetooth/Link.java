package jx.bluetooth;

import java.util.ArrayList;

/** A connection to a device. */
final class Link {

    static final int UNKNOWN = -1;

    /** What the main loop has to do for this connection */
    static final int IDLE = 0;
    static final int RECONNECTED = 1;

    final int handle;
    final boolean le;
    final byte[] address;
    final int addressType;
    /** null while the device is being paired */
    Bond bond;
    int task;

    boolean closed;
    int closeReason;
    /** The results of the last authentication and encryption: UNKNOWN until the event arrives */
    int authenticationStatus;
    int encryptionStatus;
    boolean encrypted;
    /** The identity of the device is checked and the connection is encrypted: input is welcome */
    boolean secure;
    /** The identity is checked. Old devices switch the encryption off for a moment to change the roles. */
    boolean identified;

    /** Packets that the controller has not reported as sent */
    int unsent;
    /** A frame that is not complete yet */
    byte[] frame;
    int frameLength;

    // Classic: L2CAP
    final ArrayList channels = new ArrayList();
    int nextChannel = 0x40;
    int nextIdentifier = 1;
    /** The answer to the last HID request on the control channel, UNKNOWN until it arrives */
    int handshake;

    // Low Energy
    final ArrayList pairingPackets = new ArrayList();
    byte[] attributeResponse;
    int attributeMtu = 23;
    /** The attribute handles of the reports, and what is in them */
    int[] reportHandles = new int[0];
    MouseReport[] handleReports = new MouseReport[0];

    /** The reports of the mouse, or null before the mouse is ready */
    MouseReport[] reports;
    int buttons;

    Link(int handle, boolean le, int addressType, byte[] address) {
        this.handle = handle;
        this.le = le;
        this.addressType = addressType;
        this.address = address;
    }

    int identifier() {
        final int id = nextIdentifier;
        nextIdentifier = id == 255 ? 1 : id + 1;
        return id;
    }

    /** The channel with this number on our side, or null */
    Channel channel(int cid) {
        for (int i = 0; i < channels.size(); i++) {
            final Channel c = (Channel) channels.get(i);
            if (c.local == cid) {
                return c;
            }
        }
        return null;
    }

    /** The open channel for this service, or null */
    Channel open(int psm) {
        for (int i = 0; i < channels.size(); i++) {
            final Channel c = (Channel) channels.get(i);
            if (c.psm == psm && c.isOpen()) {
                return c;
            }
        }
        return null;
    }

    /** A channel of classic Bluetooth */
    static final class Channel {

        final int psm;
        final int local;
        int remote;
        /** The identifier of our connection request, or of the request that waits for our answer */
        int identifier;
        boolean waitsForSecurity;
        boolean connected;
        boolean configuredLocal;
        boolean configuredRemote;
        boolean failed;
        /** SDP: the answers */
        final ArrayList received = new ArrayList();

        Channel(int psm, int local) {
            this.psm = psm;
            this.local = local;
        }

        boolean isOpen() {
            return connected && configuredLocal && configuredRemote && !failed;
        }
    }
}
