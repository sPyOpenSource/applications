package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

/** Width and sign handling of RV32I loads and stores through the ESP32-C3 memory map. */
public class LoadStoreTest {
    @Test
    public void loadsAndStoresUseTheRightWidthAndSign() throws Exception {
        int[] prog = { // encodings from llvm-mc
            0x3fc812b7, // lui  t0, 0x3fc81
            0x00a2a023, // sw   a0, 0(t0)
            0x0002a583, // lw   a1, 0(t0)
            0x00028603, // lb   a2, 0(t0)
            0x0002c683, // lbu  a3, 0(t0)
            0x00229703, // lh   a4, 2(t0)
            0x0022d783, // lhu  a5, 2(t0)
            0x00a28223, // sb   a0, 4(t0)
            0x00a29423, // sh   a0, 8(t0)
            0x0042a803, // lw   a6, 4(t0)
            0x0082a883, // lw   a7, 8(t0)
            0x00000013, // nop
        };
        byte[] image = new byte[prog.length * 4];
        for (int i = 0; i < prog.length; i++)
            for (int k = 0; k < 4; k++) image[i * 4 + k] = (byte) (prog[i] >> (8 * k));
        CPU sim = Esp32c3Loader.loadImage(image);
        sim.pc = Esp32c3MemoryMap.SRAM_BASE;
        sim.reg[10] = 0x876543F0;
        for (int i = 0; i < prog.length - 1; i++) sim.step();

        assertEquals(0x876543F0, sim.reg[11]);   // lw: all 32 bits
        assertEquals(-16, sim.reg[12]);          // lb 0xF0: sign-extended
        assertEquals(0xF0, sim.reg[13]);         // lbu 0xF0: zero-extended
        assertEquals(0xFFFF8765, sim.reg[14]);   // lh 0x8765: sign-extended
        assertEquals(0x8765, sim.reg[15]);       // lhu 0x8765: zero-extended
        assertEquals(0xF0, sim.reg[16]);         // sb stored one byte
        assertEquals(0x43F0, sim.reg[17]);       // sh stored two bytes
    }
}
