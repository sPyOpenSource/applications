package jCPU.x86;

import jCPU.Peripheral;

/**
 * PCI configuration space port emulation.
 *
 * Provides the CONFIG_ADDRESS (0xCF8) and CONFIG_DATA (0xCFC) ports used by
 * guest software to enumerate the PCI bus.  Multi-byte (32-bit) port access
 * is decomposed into consecutive byte reads/writes by the executors, so this
 * peripheral only needs byte-level read/write.
 *
 * CONFIG_ADDRESS is a read/write 32-bit register stored at ports 0xCF8-0xCFB
 * (little-endian).  Bits 1:0 are forced to 0 on read (real PCI hardware
 * requires 4-byte-aligned config cycles).
 *
 * CONFIG_DATA reads are decoded from CONFIG_ADDRESS.  When bit 31 (enable)
 * is set and the address selects bus 0 / device 0 / function 0, a minimal
 * header is returned so guest enumeration can discover the device: vendor
 * 0x11AB / device 0x4353, class 0x020000 (Ethernet), header type 0, and no
 * capability list.  All other addresses return 0xFFFFFFFF ("no device").
 * Unimplemented registers (including the BARs) stay 0xFFFFFFFF so no guest
 * driver tries to claim the fake device.
 */
public class X86PciConfigPeripheral implements Peripheral
{
    public static final int PORT_CONFIG_ADDRESS = 0xCF8; // 0xCF8-0xCFB
    public static final int PORT_CONFIG_DATA    = 0xCFC; // 0xCFC-0xCFF

    public static final int FAKE_VENDOR_ID  = 0x11AB;
    public static final int FAKE_DEVICE_ID  = 0x4353;
    public static final int FAKE_DEVVEND    = (FAKE_DEVICE_ID << 16) | FAKE_VENDOR_ID; // 0x435311AB

    private static final boolean DEBUG       = Boolean.getBoolean("x86.pci.debug");
    private static final int CONFIG_ENABLE   = 0x80000000;
    private static final int NO_DEVICE       = 0xFFFFFFFF;
    private static final int FAKE_CLASS_CODE = 0x02000000; // class 0x02, subclass 0, prog-if 0
    private final byte[] configAddress = new byte[4];

    public X86PciConfigPeripheral() {
    }

    @Override
    public byte read(int port) {
        byte result = 0;
        int offset = port - PORT_CONFIG_ADDRESS;
        if (offset >= 0 && offset < 4) {
            result = offset == 0
                    ? (byte) (configAddress[0] & 0xFC) // bits 1:0 hardwired to 0
                    : configAddress[offset];
        } else {
            offset = port - PORT_CONFIG_DATA;
            if (offset >= 0 && offset < 4) {
                result = (byte) (readConfigData() >>> (offset * 8));
            }
        }
        if (DEBUG) {
            System.err.printf("PCI read  %04X -> %02X (addr=%08X)%n", port, result & 0xFF, getConfigAddress());
        }
        return result;
    }

    @Override
    public void write(int port, byte value) {
        int offset = port - PORT_CONFIG_ADDRESS;
        if (offset >= 0 && offset < 4) {
            configAddress[offset] = value;
            if (DEBUG) {
                System.err.printf("PCI write %04X <- %02X (addr=%08X)%n", port, value & 0xFF, getConfigAddress());
            }
            return;
        }
        if (DEBUG) {
            System.err.printf("PCI write %04X <- %02X (data ignored)%n", port, value & 0xFF);
        }
        // CONFIG_DATA writes are ignored (no writable devices).
    }

    /** @return the assembled 32-bit CONFIG_ADDRESS value, with bits 1:0 masked to 0. */
    public int getConfigAddress() {
        return (configAddress[0] & 0xFC)
             | ((configAddress[1] & 0xFF) << 8)
             | ((configAddress[2] & 0xFF) << 16)
             | ((configAddress[3] & 0xFF) << 24);
    }

    private int readConfigData() {
        int address = getConfigAddress();
        if ((address & CONFIG_ENABLE) == 0) {
            return NO_DEVICE;
        }
        int bus      = (address >>> 16) & 0xFF;
        int device   = (address >>> 11) & 0x1F;
        int function = (address >>> 8)  & 0x07;
        int register = address & 0xFC;
        if (bus == 0 && device == 0 && function == 0) {
            switch (register) {
                case 0x00: return FAKE_DEVVEND;
                case 0x04: return 0;                // command/status: no capability list (bit 4 clear)
                case 0x08: return FAKE_CLASS_CODE; // BARs remain 0xFFFFFFFF
                case 0x0C: return 0;                // header type 0
                case 0x34: return 0;                // capability pointer: no capabilities
                default:   return NO_DEVICE;
            }
        }
        return NO_DEVICE;
    }
}
