package jx.bluetooth;

/** A paired device. The keys must never be printed. */
final class Bond {

    /** Bluetooth Low Energy or classic Bluetooth */
    boolean le;
    /** The identity of the device, lowest byte first; the type is 0 for a public address, 1 for a random one */
    byte[] address;
    int addressType;
    /** The link key or the long term key, in the order of the HCI commands */
    byte[] key;
    /** Low Energy: what the device needs to find its key again; zero with LE Secure Connections */
    byte[] diversifier = new byte[2];
    byte[] random = new byte[8];
    /** Low Energy: resolves the changing addresses of the device, or all zero. Lowest byte first. */
    byte[] identityKey = new byte[16];
    String name = "";
    /** Classic: the HID report descriptor, empty for the boot protocol */
    byte[] descriptor = new byte[0];

    /** After a connection that has failed the device has to wait. Not stored. */
    boolean paused;
    int pausedAt;

    boolean is(boolean le, int type, byte[] address) {
        return this.le == le && (!le || addressType == type) && Packet.equal(this.address, address);
    }

    /** Has the device made this address with its identity key? */
    boolean madeAddress(int type, byte[] a) {
        if (!le || type != 1 || (a[5] & 0xc0) != 0x40 || Packet.isZero(identityKey)) {
            return false;
        }
        final byte[] random = {a[5], a[4], a[3]};
        final byte[] hash = {a[2], a[1], a[0]};
        return Packet.equal(PairingCrypto.ah(Packet.reversed(identityKey), random), hash);
    }

    String label() {
        return name.length() > 0 ? name : "Mouse " + Packet.address(address);
    }

    @Override
    public String toString() {
        return label();
    }
}
