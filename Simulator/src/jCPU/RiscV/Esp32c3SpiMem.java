package jCPU.RiscV;

/**
 * ESP32-C3 SPI1 flash controller (SPI_MEM, 0x60002000) in front of a
 * {@link SpiFlashChip}. Register layout from ESP-IDF {@code soc/spi_mem_reg.h}.
 *
 * <p>Writing a command bit to SPI_MEM_CMD_REG runs the transaction at once
 * and clears the bit, so polling for it to clear finishes immediately.
 * <ul>
 *   <li>USR (bit 18), a user-defined transaction: command phase
 *       (USER.USR_COMMAND, opcode in USER2.USR_COMMAND_VALUE), address phase
 *       (USER.USR_ADDR, ADDR masked to USER1.USR_ADDR_BITLEN + 1 bits),
 *       data out (USER.USR_MOSI, MOSI_DLEN + 1 bits from W0-W15) and data in
 *       (USER.USR_MISO, MISO_DLEN + 1 bits into W0-W15). Dummy cycles are
 *       ignored.</li>
 *   <li>Built-in commands: FLASH_READ and FLASH_PP (address in ADDR bits
 *       23:0, byte count in bits 31:24, data in W0-W15), FLASH_WREN,
 *       FLASH_WRDI, FLASH_RDID (ID to W0), FLASH_RDSR (SR1 to RD_STATUS),
 *       FLASH_WRSR (RD_STATUS bits 15:0 to SR1/SR2), FLASH_SE, FLASH_BE,
 *       FLASH_PE (256-byte page erase), FLASH_CE; FLASH_DP, FLASH_RES and
 *       FLASH_HPM have no effect.</li>
 * </ul>
 * Other registers keep what is written; the state-machine and suspend status
 * registers read as idle.
 */
public final class Esp32c3SpiMem implements RegisterPeripheral {
    public static final int CMD = 0x000, ADDR = 0x004, USER = 0x018, USER1 = 0x01C, USER2 = 0x020;
    public static final int MOSI_DLEN = 0x024, MISO_DLEN = 0x028, RD_STATUS = 0x02C;
    public static final int FSM = 0x054, W0 = 0x058, SUS_STATUS = 0x0A4;

    public static final int FLASH_READ = 1 << 31, FLASH_WREN = 1 << 30, FLASH_WRDI = 1 << 29, FLASH_RDID = 1 << 28;
    public static final int FLASH_RDSR = 1 << 27, FLASH_WRSR = 1 << 26, FLASH_PP = 1 << 25, FLASH_SE = 1 << 24;
    public static final int FLASH_BE = 1 << 23, FLASH_CE = 1 << 22, FLASH_DP = 1 << 21, FLASH_RES = 1 << 20;
    public static final int FLASH_HPM = 1 << 19, USR = 1 << 18, FLASH_PE = 1 << 17;
    private static final int COMMAND_BITS = 0xFFFE0000; // bits 31:17
    private static final int STATE_BITS = 0xFF;         // MST_ST, SLV_ST: 0 = idle

    public static final int USR_COMMAND = 1 << 31, USR_ADDR = 1 << 30, USR_MISO = 1 << 28, USR_MOSI = 1 << 27;

    private final SpiFlashChip chip;
    private final int[] regs = new int[0x400 / 4];

    public Esp32c3SpiMem(SpiFlashChip chip) {
        this.chip = chip;
    }

    @Override
    public int readWord(int offset) {
        switch (offset) {
        case CMD:
            return regs[CMD / 4] & ~(COMMAND_BITS | STATE_BITS);
        case FSM: case SUS_STATUS:
            return 0;
        default:
            return offset >= 0 && offset < 0x400 ? regs[offset / 4] : 0;
        }
    }

    @Override
    public void writeWord(int offset, int value) {
        if (offset < 0 || offset >= 0x400) return;
        regs[offset / 4] = value;
        if (offset == CMD && (value & COMMAND_BITS) != 0) {
            execute(value);
            regs[CMD / 4] = value & ~COMMAND_BITS;
        }
    }

    private int reg(int offset) {
        return regs[offset / 4];
    }

    private byte[] buffer(int len) {
        byte[] b = new byte[Math.min(len, 64)];
        for (int i = 0; i < b.length; i++) b[i] = (byte) (regs[W0 / 4 + i / 4] >>> (8 * (i % 4)));
        return b;
    }

    private void setBuffer(byte[] b) {
        for (int i = 0; i < Math.min(b.length, 64); i++) {
            int w = W0 / 4 + i / 4, shift = 8 * (i % 4);
            regs[w] = (regs[w] & ~(0xFF << shift)) | ((b[i] & 0xFF) << shift);
        }
    }

    private void execute(int cmd) {
        int addr24 = reg(ADDR) & 0xFFFFFF;
        int count = Math.min(reg(ADDR) >>> 24, 64);
        if ((cmd & USR) != 0) {
            user();
        } else if ((cmd & FLASH_READ) != 0) {
            byte[] out = new byte[count];
            chip.read(addr24, out);
            setBuffer(out);
        } else if ((cmd & FLASH_WREN) != 0) {
            chip.writeEnable();
        } else if ((cmd & FLASH_WRDI) != 0) {
            chip.writeDisable();
        } else if ((cmd & FLASH_RDID) != 0) {
            setBuffer(chip.transfer(0x9F, 0, new byte[0], 3));
        } else if ((cmd & FLASH_RDSR) != 0) {
            regs[RD_STATUS / 4] = (reg(RD_STATUS) & ~0xFFFF) | (chip.status() & 0xFF);
        } else if ((cmd & FLASH_WRSR) != 0) {
            int s = reg(RD_STATUS);
            chip.transfer(0x01, 0, new byte[] {(byte) s, (byte) (s >> 8)}, 0);
        } else if ((cmd & FLASH_PP) != 0) {
            chip.program(addr24, buffer(count), count);
        } else if ((cmd & FLASH_SE) != 0) {
            chip.erase(addr24, 0x1000);
        } else if ((cmd & FLASH_BE) != 0) {
            chip.erase(addr24, 0x10000);
        } else if ((cmd & FLASH_PE) != 0) {
            chip.erase(addr24, 0x100);
        } else if ((cmd & FLASH_CE) != 0) {
            chip.eraseChip();
        }
        // FLASH_DP, FLASH_RES, FLASH_HPM: nothing to do
    }

    private void user() {
        int user = reg(USER);
        int opcode = -1;
        if ((user & USR_COMMAND) != 0) {
            int bits = (reg(USER2) >>> 28) + 1;
            opcode = reg(USER2) & ((1 << bits) - 1) & 0xFF;
        }
        long addr = 0;
        if ((user & USR_ADDR) != 0) {
            int bits = (reg(USER1) >>> 26) + 1;
            addr = (reg(ADDR) & 0xFFFFFFFFL) & (bits >= 32 ? 0xFFFFFFFFL : (1L << bits) - 1);
        }
        byte[] mosi = (user & USR_MOSI) != 0 ? buffer(((reg(MOSI_DLEN) & 0x3FF) + 1 + 7) / 8) : new byte[0];
        int misoLen = (user & USR_MISO) != 0 ? Math.min(((reg(MISO_DLEN) & 0x3FF) + 1 + 7) / 8, 64) : 0;
        if (opcode < 0) {
            return; // no command phase: nothing the chip would act on
        }
        byte[] miso = chip.transfer(opcode, addr, mosi, misoLen);
        if (misoLen > 0) {
            setBuffer(miso);
        }
    }
}
