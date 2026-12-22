package jx.bluetooth;

import java.util.Vector;

import jx.net.tls.Sha256;

/**
 * The paired devices, and their form in the storage: a mark, the number of devices, the devices,
 * and the start of a SHA-256 hash that finds damaged files.
 */
final class Bonds {

    private static final byte[] MARK = {'J', 'X', 'B', 'T', 1};
    private static final int CHECK = 8;
    private static final int MAX = 16;

    private final BluetoothPlatform platform;
    private Vector bonds = new Vector();
    private boolean loaded;
    /** The user has removed all devices before the storage was there */
    private boolean cleared;

    Bonds(BluetoothPlatform platform) {
        this.platform = platform;
    }

    int size() {
        return bonds.size();
    }

    Bond get(int i) {
        return (Bond) bonds.elementAt(i);
    }

    Bond find(boolean le, int type, byte[] address) {
        for (int i = 0; i < bonds.size(); i++) {
            if (get(i).is(le, type, address) || get(i).madeAddress(le ? type : -1, address)) {
                return get(i);
            }
        }
        return null;
    }

    /** Reads the storage once, as soon as it is there. @return is it read now? */
    boolean load() {
        if (loaded) {
            return false;
        }
        final byte[] data = platform.loadBonds();
        if (data == null) {
            return false;
        }
        loaded = true;
        if (cleared) {
            save();
            return true;
        }
        Vector stored = decode(data);
        if (stored == null) {
            if (data.length > 0) {
                platform.log("the saved pairings are damaged, pair the mouse again");
            }
            stored = new Vector();
        }
        final Vector newer = bonds;
        bonds = stored;
        for (int i = 0; i < newer.size(); i++) {
            replace((Bond) newer.elementAt(i));
        }
        if (newer.size() > 0) {
            save();
        }
        return true;
    }

    /** @return is it stored? If not, it is lost with the next restart */
    boolean put(Bond bond) {
        load();
        replace(bond);
        return save();
    }

    private void replace(Bond bond) {
        for (int i = bonds.size() - 1; i >= 0; i--) {
            if (get(i).is(bond.le, bond.addressType, bond.address)) {
                bonds.removeElementAt(i);
            }
        }
        if (bonds.size() >= MAX) {
            bonds.removeElementAt(0);
        }
        bonds.addElement(bond);
    }

    void remove(Bond bond) {
        load();
        bonds.removeElement(bond);
        save();
    }

    boolean clear() {
        load();
        bonds = new Vector();
        cleared = !loaded;
        return save();
    }

    private boolean save() {
        return loaded && platform.saveBonds(encode(bonds));
    }

    // ---------------------------------------------------------------- the file

    static byte[] encode(Vector bonds) {
        final Packet p = new Packet().add(MARK).add8(bonds.size());
        for (int i = 0; i < bonds.size(); i++) {
            final Bond b = (Bond) bonds.elementAt(i);
            p.add8(b.le ? 1 : 0).add8(b.addressType).add(b.address).add(b.key);
            p.add(b.diversifier).add(b.random).add(b.identityKey);
            p.add8(b.name.length());
            for (int j = 0; j < b.name.length(); j++) {
                p.add8(b.name.charAt(j));
            }
            p.add16(b.descriptor.length).add(b.descriptor);
        }
        final byte[] body = p.toArray();
        return p.add(Sha256.hash(body), 0, CHECK).toArray();
    }

    /** @return null if this is no valid file */
    static Vector decode(byte[] d) {
        final int end = d.length - CHECK;
        if (end < MARK.length + 1) {
            return null;
        }
        if (!Packet.equal(Packet.copy(Sha256.hash(d, 0, end), 0, CHECK), Packet.tail(d, end))
            || !Packet.equal(Packet.copy(d, 0, MARK.length), MARK)) {
            return null;
        }
        final Vector result = new Vector();
        final int count = d[MARK.length] & 0xff;
        int at = MARK.length + 1;
        for (int i = 0; i < count; i++) {
            if (at + 51 > end) {
                return null;
            }
            final Bond b = new Bond();
            b.le = d[at] == 1;
            b.addressType = d[at + 1] & 0xff;
            b.address = Packet.copy(d, at + 2, 6);
            b.key = Packet.copy(d, at + 8, 16);
            b.diversifier = Packet.copy(d, at + 24, 2);
            b.random = Packet.copy(d, at + 26, 8);
            b.identityKey = Packet.copy(d, at + 34, 16);
            final int nameLength = d[at + 50] & 0xff;
            at += 51;
            if (at + nameLength + 2 > end) {
                return null;
            }
            b.name = Packet.text(d, at, nameLength);
            at += nameLength;
            final int length = Packet.get16(d, at);
            at += 2;
            if (at + length > end) {
                return null;
            }
            b.descriptor = Packet.copy(d, at, length);
            at += length;
            result.addElement(b);
        }
        return at == end ? result : null;
    }
}
