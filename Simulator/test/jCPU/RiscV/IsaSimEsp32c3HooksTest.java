package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

public class IsaSimEsp32c3HooksTest {

    // ADDI x1, x0, 1  (opcode 0x13 OP_IMM, funct3 0, imm = 1)
    private static final int ADDI_X1_X0_1 = 0x00100093;

    private static void writeCode(CPU sim, int addr, int word) {
        sim.code.write(addr, (byte) word);
        sim.code.write(addr + 1, (byte) (word >>> 8));
        sim.code.write(addr + 2, (byte) (word >>> 16));
        sim.code.write(addr + 3, (byte) (word >>> 24));
    }

    @Test
    public void testSetMemoryMapStoresReference() {
        CPU sim = new CPU();
        Esp32c3MemoryMap map = new Esp32c3MemoryMap();
        sim.setMemoryMap(map);
        assertSame(map, sim.memoryMap);
    }

    @Test
    public void testResetSetsPcToResetVector() {
        CPU sim = new CPU();
        sim.setFetchFromMemoryMap(true);   // firmware mode
        sim.pc = 0x12345678; // perturb
        sim.reset();
        assertEquals(Esp32c3MemoryMap.RESET_VECTOR, sim.pc());
    }

    @Test
    public void testResetStartsAPlainProgramAtInitialPc() {
        CPU sim = new CPU();   // no firmware: a program such as one the GUI loads at 0
        sim.pc = 0x12345678;
        sim.reset();
        assertEquals(CPU.INITIAL_PC, sim.pc());
    }

    @Test
    public void testResetClearsRegisters() {
        CPU sim = new CPU();
        sim.reg[1] = 42;
        sim.reg[5] = -7;
        sim.reg[31] = Integer.MAX_VALUE;
        sim.reset();
        for (int i = 0; i < 32; i++) {
            assertEquals("x" + i, i == 2 ? CPU.PLAIN_STACK_TOP : 0, sim.reg[i]);   // sp: the plain program's stack
        }
    }

    @Test
    public void plainProgramUsesItsStackAndChangesItsOwnData() throws Exception {
        CPU sim = new CPU();
        int[] prog = { // encodings from llvm-mc
            0xff010113, // addi sp, sp, -16
            0x00500293, // li   t0, 5
            0x00512623, // sw   t0, 12(sp)
            0x00c12503, // lw   a0, 12(sp)
            0x02a02023, // sw   a0, 32(x0)   data word loaded with the program
            0x02002583, // lw   a1, 32(x0)
        };
        for (int i = 0; i < prog.length; i++) writeCode(sim, 4 * i, prog[i]);
        writeCode(sim, 32, 0);   // the program's data word
        sim.reset();
        for (int i = 0; i < prog.length; i++) sim.step();
        assertEquals(5, sim.reg[10]);
        assertEquals(5, sim.reg[11]);
        assertEquals(CPU.PLAIN_STACK_TOP - 16, sim.reg[2]);
    }

    @Test
    public void testResetClearsClock() {
        CPU sim = new CPU();
        sim.cc = 123; // perturb
        sim.reset();
        assertEquals(0, sim.getClock());
    }

    @Test
    public void testPcGetter() {
        CPU sim = new CPU();
        sim.pc = Esp32c3MemoryMap.RESET_VECTOR;
        assertEquals(Esp32c3MemoryMap.RESET_VECTOR, sim.pc());
    }

    @Test
    public void testClockIncrementsPerStep() throws Exception {
        CPU sim = new CPU();
        sim.reset();
        // the reset vector is mask ROM, whose functions run as Java stubs: run from SRAM
        int base = Esp32c3MemoryMap.SRAM_BASE;
        sim.pc = base;
        writeCode(sim, base, ADDI_X1_X0_1);
        writeCode(sim, base + 4, ADDI_X1_X0_1);

        assertEquals(0, sim.getClock());
        assertEquals(base, sim.pc());

        sim.step();
        assertEquals(1, sim.getClock());
        assertEquals(base + 4, sim.pc());
    }
}
