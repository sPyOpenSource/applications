package jCPU.RiscV;

import java.util.Arrays;

/**
 * A generic SPI NOR flash chip (GigaDevice-style command set) holding the
 * flash contents. Operations complete at once, so the busy bit (WIP) never
 * reads as set.
 *
 * <p>Status register: bits 7:0 are SR1 (WIP bit 0, WEL bit 1, block protect
 * bits kept but not enforced), bits 15:8 are SR2 (QE is bit 9), bits 23:16
 * are SR3. Program and erase need WEL, as on a real chip, and clear it.
 */
public final class SpiFlashChip {
    public static final int WIP = 1, WEL = 1 << 1;

    private final byte[] data;
    private final byte[] jedecId;
    private int status;
    private ChangeListener listener = (offset, length) -> { };

    /** Told which bytes changed after each program or erase, e.g. so decoded instructions can be dropped. */
    public interface ChangeListener {
        void changed(int offset, int length);
    }
    private final byte[] uniqueId = {0x45, 0x53, 0x50, 0x2d, 0x53, 0x49, 0x4d, 0x31}; // "ESP-SIM1"

    /**
     * @param data   flash contents; its length is the chip size (a power of two)
     * @param jedecId manufacturer, memory type and capacity bytes returned by 0x9F
     */
    public SpiFlashChip(byte[] data, byte[] jedecId) {
        this.data = data;
        this.jedecId = jedecId.clone();
    }

    /** A chip of {@code size} bytes, erased (0xFF), with {@code image} copied to offset 0. */
    public static SpiFlashChip withImage(byte[] image, int size) {
        byte[] d = new byte[Math.max(size, image.length)];
        Arrays.fill(d, (byte) 0xFF);
        System.arraycopy(image, 0, d, 0, image.length);
        int capacity = 31 - Integer.numberOfLeadingZeros(d.length); // log2(size)
        return new SpiFlashChip(d, new byte[] {(byte) 0xC8, 0x40, (byte) capacity});
    }

    public byte[] data() { return data; }
    public void setChangeListener(ChangeListener l) { listener = l; }
    public int size() { return data.length; }
    public int status() { return status; }
    public void setStatus(int s) { status = s & ~WIP; }
    public byte[] jedecId() { return jedecId.clone(); }

    private int wrap(long addr) {
        return (int) Long.remainderUnsigned(addr, data.length);
    }

    public void read(long addr, byte[] out) {
        for (int i = 0; i < out.length; i++) out[i] = data[wrap(addr + i)];
    }

    /** Page program: bits can only go from 1 to 0; the address wraps within the 256-byte page. */
    public void program(long addr, byte[] in, int len) {
        if ((status & WEL) == 0) return;
        int page = wrap(addr) & ~0xFF;
        for (int i = 0; i < len; i++) {
            int a = page | ((int) (addr + i) & 0xFF);
            data[a] &= in[i];
        }
        status &= ~WEL;
        listener.changed(page, 0x100);
    }

    public void erase(long addr, int blockSize) {
        if ((status & WEL) == 0) return;
        int start = wrap(addr) & ~(blockSize - 1);
        Arrays.fill(data, start, Math.min(start + blockSize, data.length), (byte) 0xFF);
        status &= ~WEL;
        listener.changed(start, blockSize);
    }

    public void eraseChip() {
        if ((status & WEL) == 0) return;
        Arrays.fill(data, (byte) 0xFF);
        status &= ~WEL;
        listener.changed(0, data.length);
    }

    public void writeEnable() { status |= WEL; }
    public void writeDisable() { status &= ~WEL; }

    /**
     * One SPI transaction: command, optional address, data out (MOSI), and
     * {@code misoLen} bytes in (MISO), returned.
     */
    public byte[] transfer(int cmd, long addr, byte[] mosi, int misoLen) {
        byte[] miso = new byte[misoLen];
        switch (cmd & 0xFF) {
        case 0x9F: // RDID
            for (int i = 0; i < misoLen; i++) miso[i] = i < 3 ? jedecId[i] : 0;
            break;
        case 0x05: fill(miso, status); break;          // RDSR (SR1)
        case 0x35: fill(miso, status >> 8); break;     // RDSR2
        case 0x15: fill(miso, status >> 16); break;    // RDSR3
        case 0x01: // WRSR: SR1, optional SR2
            if (mosi.length > 0 && (status & WEL) != 0) {
                int v = (status & ~0xFFFF) | (mosi[0] & 0xFF);
                v |= mosi.length > 1 ? (mosi[1] & 0xFF) << 8 : status & 0xFF00;
                status = v & ~(WEL | WIP);
            }
            break;
        case 0x31: // WRSR2
            if (mosi.length > 0 && (status & WEL) != 0) {
                status = ((status & ~0xFF00) | ((mosi[0] & 0xFF) << 8)) & ~(WEL | WIP);
            }
            break;
        case 0x11: // WRSR3
            if (mosi.length > 0 && (status & WEL) != 0) {
                status = ((status & ~0xFF0000) | ((mosi[0] & 0xFF) << 16)) & ~(WEL | WIP);
            }
            break;
        case 0x06: writeEnable(); break;
        case 0x50: break;                              // volatile SR write enable
        case 0x04: writeDisable(); break;
        case 0x03: case 0x0B: case 0x3B: case 0x6B: case 0xBB: case 0xEB: case 0x13: case 0x0C:
            read(addr, miso);                          // read, fast read, dual/quad variants
            break;
        case 0x02: case 0x32: case 0x12:               // page program (single/quad, 4-byte)
            program(addr, mosi, mosi.length);
            break;
        case 0x20: case 0x21: erase(addr, 0x1000); break;   // 4 KiB sector
        case 0x52: erase(addr, 0x8000); break;              // 32 KiB block
        case 0xD8: case 0xDC: erase(addr, 0x10000); break;  // 64 KiB block
        case 0x60: case 0xC7: eraseChip(); break;
        case 0x4B: // read unique ID (after 4 dummy bytes, which the controller handles)
            for (int i = 0; i < misoLen; i++) miso[i] = i < uniqueId.length ? uniqueId[i] : 0;
            break;
        case 0xAB: fill(miso, jedecId[2] - 1); break;  // release power-down / device ID
        case 0x5A: Arrays.fill(miso, (byte) 0xFF); break; // SFDP: not provided
        default: // reset, power-down, suspend/resume, burst wrap, ...: no effect
            Arrays.fill(miso, (byte) 0xFF);
            break;
        }
        return miso;
    }

    private static void fill(byte[] out, int value) {
        Arrays.fill(out, (byte) value);
    }
}
