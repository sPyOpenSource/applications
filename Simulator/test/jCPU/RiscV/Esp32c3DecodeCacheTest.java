package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

/** The memory map's decoded-instruction cache sees every change to code bytes. */
public class Esp32c3DecodeCacheTest {
    private static final int PC = Esp32c3MemoryMap.SRAM_BASE + Esp32c3MemoryMap.I_D_OFFSET + 0x100; // IRAM with a DRAM alias
    private static final int ADDI_A0_1 = 0x00100513, ADDI_A0_2 = 0x00200513;
    private final Esp32c3MemoryMap mem = new Esp32c3MemoryMap();

    private int instr(int pc) throws Exception {
        return (int) mem.fetch(pc);
    }

    private boolean compressed(int pc) throws Exception {
        return (mem.fetch(pc) & Esp32c3MemoryMap.DECODED_COMPRESSED) != 0;
    }

    @Test
    public void wordWriteReplacesACachedInstruction() throws Exception {
        mem.write32(PC, ADDI_A0_1);
        assertEquals(ADDI_A0_1, instr(PC));
        assertFalse(compressed(PC));
        mem.write32(PC, ADDI_A0_2);
        assertEquals(ADDI_A0_2, instr(PC));
    }

    @Test
    public void byteWriteToTheUpperHalfOfAnInstructionIsSeen() throws Exception {
        mem.write32(PC, ADDI_A0_1);
        instr(PC);
        mem.writeByte(PC + 3, (byte) (ADDI_A0_2 >>> 24));
        mem.writeByte(PC + 2, (byte) (ADDI_A0_2 >>> 16));
        assertEquals(ADDI_A0_2, instr(PC));
    }

    @Test
    public void writeThroughTheDataAliasIsSeen() throws Exception {
        mem.write32(PC, ADDI_A0_1);
        instr(PC);
        mem.write32(PC - Esp32c3MemoryMap.I_D_OFFSET, ADDI_A0_2);   // the same bytes through DRAM
        assertEquals(ADDI_A0_2, instr(PC));
    }

    @Test
    public void compressedInstructionsAreExpanded() throws Exception {
        mem.writeByte(PC, (byte) 0x05);   // c.li a0, 1 = 0x4505
        mem.writeByte(PC + 1, (byte) 0x45);
        assertTrue(compressed(PC));
        assertEquals(ADDI_A0_1, instr(PC));
    }

    @Test
    public void flashProgramAndEraseDropCachedInstructions() throws Exception {
        SpiFlashChip chip = SpiFlashChip.withImage(new byte[0], 1 << 20);
        mem.setFlash(chip.data());
        chip.setChangeListener(mem::flashChanged);
        mem.mapFlash(Esp32c3MemoryMap.IROM_BASE, 0, 0x10000);
        int pc = Esp32c3MemoryMap.IROM_BASE + 0x40;
        assertEquals(-1, instr(pc));            // erased flash
        chip.writeEnable();
        chip.program(0x40, new byte[] {0x13, 0x05, 0x10, 0x00}, 4);
        assertEquals(ADDI_A0_1, instr(pc));
        chip.writeEnable();
        chip.erase(0, 0x1000);
        assertEquals(-1, instr(pc));
    }

    @Test
    public void instructionAcrossAFlashPageIsReadFromBothPages() throws Exception {
        byte[] flash = new byte[0x30000];
        // last halfword of physical page 2, then page 0 mapped after it
        flash[0x2FFFE] = 0x13; flash[0x2FFFF] = 0x05;
        flash[0] = 0x10; flash[1] = 0x00;
        mem.setFlash(flash);
        mem.mapFlash(Esp32c3MemoryMap.IROM_BASE, 0x20000, 0x10000);
        mem.mapFlash(Esp32c3MemoryMap.IROM_BASE + 0x10000, 0, 0x10000);
        assertEquals(ADDI_A0_1, instr(Esp32c3MemoryMap.IROM_BASE + 0xFFFE));
    }
}
