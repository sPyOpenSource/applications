package org.jnode.driver.bluetooth;

import jx.bluetooth.BluetoothException;

/**
 * Qualcomm QCA61x4 ("Rome"), such as the QCNFA344A card: the chip needs two files after each power
 * on, a patch and its settings. They are not part of this system. The user puts them on the USB
 * stick, with the names that they have in linux-firmware. Other adapters do not use this class.
 */
final class QualcommFirmware {

    /** The makers that sell cards with these chips */
    private static final int[] VENDORS = {0x0CF3, 0x0489, 0x04CA, 0x13D3};
    /** The versions of the chip, and where its patch has the header and the version */
    private static final int[] ROMS = {0x100, 0x101, 0x200, 0x201, 0x300, 0x302};
    private static final int FIRST_WITH_LONG_HEADER = 0x200;

    private static final int DOWNLOAD = 0x01;
    private static final int GET_STATUS = 0x05;
    private static final int GET_VERSION = 0x09;
    private static final int VERSION_SIZE = 22;
    private static final int HAS_SETTINGS = 0x40;
    private static final int HAS_PATCH = 0x80;
    private static final int SETTINGS_HEADER = 4;
    private static final int TRANSFER = 4096;

    /** Where the files come from */
    interface Files {
        /** @return null if there is no such file */
        byte[] firmware(String name);
    }

    /** The requests to the chip */
    interface Chip {
        byte[] vendorIn(int request, int length) throws BluetoothException;

        void vendorOut(int request, byte[] data) throws BluetoothException;

        void bulkOut(byte[] data, int offset, int size) throws BluetoothException;

        void delay(int ms);
    }

    private QualcommFirmware() {
    }

    static boolean isPossible(int vendor) {
        for (int i = 0; i < VENDORS.length; i++) {
            if (VENDORS[i] == (vendor & 0xFFFF)) {
                return true;
            }
        }
        return false;
    }

    /** @return the version of the chip, or 0 if it is no chip that needs these files */
    static int version(Chip chip) {
        try {
            final byte[] v = chip.vendorIn(GET_VERSION, VERSION_SIZE);
            if (v.length >= 8) {
                final int rom = get32(v, 0);
                for (int i = 0; i < ROMS.length; i++) {
                    if (ROMS[i] == rom) {
                        return rom;
                    }
                }
            }
        } catch (BluetoothException e) {
            // Another chip: it does not know the request
        }
        return 0;
    }

    static String patchName(int rom) {
        return "rampatch_usb_" + hex8(rom) + ".bin";
    }

    static String settingsName(int rom) {
        return "nvm_usb_" + hex8(rom) + ".bin";
    }

    /** Loads what the chip does not have yet: it keeps the files over a restart without power off */
    static void load(Chip chip, int rom, Files files) throws BluetoothException {
        final byte[] status = chip.vendorIn(GET_STATUS, 1);
        if (status.length < 1) {
            throw new BluetoothException("the chip does not tell its state");
        }
        if ((status[0] & HAS_PATCH) == 0) {
            final byte[] patch = need(files, patchName(rom));
            final boolean large = rom >= FIRST_WITH_LONG_HEADER;
            final int header = large ? 28 : 20;
            final int at = large ? 16 : 8;
            final byte[] v = chip.vendorIn(GET_VERSION, VERSION_SIZE);
            if (patch.length <= header || v.length < 8 || get16(patch, at + 2) != rom
                || get16(patch, at + 4) <= get32(v, 4)) {
                throw new BluetoothException("the file " + patchName(rom) + " does not fit this chip");
            }
            download(chip, patch, header);
        }
        if ((status[0] & HAS_SETTINGS) == 0) {
            final byte[] settings = need(files, settingsName(rom));
            if (settings.length <= SETTINGS_HEADER) {
                throw new BluetoothException("the file " + settingsName(rom) + " is damaged");
            }
            download(chip, settings, SETTINGS_HEADER);
        }
    }

    private static byte[] need(Files files, String name) throws BluetoothException {
        final byte[] data = files.firmware(name);
        if (data == null) {
            throw new BluetoothException("the adapter needs the file qca/" + name + " on the USB stick");
        }
        return data;
    }

    /** The header goes through the control pipe, the rest through the bulk pipe */
    private static void download(Chip chip, byte[] file, int header) throws BluetoothException {
        final byte[] first = new byte[header];
        System.arraycopy(file, 0, first, 0, header);
        chip.vendorOut(DOWNLOAD, first);
        chip.delay(20); // the bulk endpoint changes its function
        chip.bulkOut(file, header, TRANSFER);
    }

    private static int get16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    private static int get32(byte[] b, int at) {
        return get16(b, at) | get16(b, at + 2) << 16;
    }

    private static String hex8(int value) {
        final StringBuffer s = new StringBuffer();
        for (int i = 28; i >= 0; i -= 4) {
            s.append("0123456789abcdef".charAt((value >> i) & 15));
        }
        return s.toString();
    }
}
