package org.jnode.driver.bluetooth;

import jx.bluetooth.BluetoothHost;
import jx.fs.FS;
import jx.fs.InodeImpl;
import jx.fs.Node;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;

import org.jnode.driver.block.usb.storage.scsi.USBStorageMount;

/** The files on the USB stick that Bluetooth uses: the paired mice with their keys, and firmware. */
final class StickFiles {

    /**
     * The directory with the keys. The web server refuses it, see TCPWebWorker.isPrivate. The name is
     * short, so that FAT has no second name for it.
     */
    private static final String KEYS = "btkeys";
    private static final String BONDS = "bonds.bin";
    /** Written after the first one, for a power failure in between */
    private static final String COPY = "bonds2.bin";
    /** The name that this directory has in linux-firmware */
    private static final String FIRMWARE = "qca";

    private static final int MODE = InodeImpl.S_IWUSR | InodeImpl.S_IRUSR;
    private static final int CHUNK = 4096;
    private static final int MAX_SIZE = 1 << 20;

    private final USBStorageMount storage;
    private final Memory buffer;

    StickFiles(USBStorageMount storage) {
        this.storage = storage;
        this.buffer = ((MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager")).alloc(CHUNK);
    }

    boolean isThere() {
        return storage.isMounted() && storage.getFileSystem() != null;
    }

    /** @return the paired mice, an empty array if there are none, or null without a stick */
    byte[] loadBonds() {
        if (!isThere()) {
            return null;
        }
        final byte[] first = read(KEYS, BONDS);
        if (first != null && BluetoothHost.isBondFile(first)) {
            return first;
        }
        final byte[] second = read(KEYS, COPY);
        if (second != null && BluetoothHost.isBondFile(second)) {
            return second;
        }
        if (!isThere()) {
            return null; // removed in the meantime
        }
        return first == null ? new byte[0] : first;
    }

    boolean saveBonds(byte[] data) {
        return isThere() && write(BONDS, data) && write(COPY, data);
    }

    /** @return the firmware file, or null */
    byte[] firmware(String name) {
        return isThere() ? read(FIRMWARE, name) : null;
    }

    private byte[] read(String directoryName, String name) {
        try {
            final FS fs = storage.getFileSystem();
            final Node directory = fs.getCwdNode().getNode(directoryName);
            final Node file = directory == null ? null : directory.getNode(name);
            if (file == null || file.getLength() > MAX_SIZE) {
                return null;
            }
            final byte[] data = new byte[file.getLength()];
            int position = 0;
            while (position < data.length) {
                final int n = file.read(buffer, position, Math.min(CHUNK, data.length - position));
                if (n <= 0) {
                    return null;
                }
                buffer.copyToByteArray(data, position, 0, n);
                position += n;
            }
            return data;
        } catch (Throwable t) { // an Error if the stick is gone
            return null;
        }
    }

    private boolean write(String name, byte[] data) {
        try {
            final FS fs = storage.getFileSystem();
            final Node root = fs.getCwdNode();
            Node directory = root.getNode(KEYS);
            if (directory == null) {
                directory = root.mkdir(KEYS, MODE);
            }
            final Node file = directory.create(name, MODE);
            for (int position = 0; position < data.length; position += CHUNK) {
                final int n = Math.min(CHUNK, data.length - position);
                buffer.copyFromByteArray(data, position, 0, n);
                if (file.write(buffer, position, n) != n) {
                    return false;
                }
            }
        } catch (Throwable t) { // an Error if the stick is gone
            Debug.out.println("Bluetooth: can not write " + KEYS + "/" + name + ": " + t);
            return false;
        }
        final byte[] now = read(KEYS, name);
        return now != null && now.length == data.length && BluetoothHost.isBondFile(now);
    }
}
