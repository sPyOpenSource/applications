package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

/** Traps, mret, CSRs, and the ESP32-C3 interrupt matrix/controller. */
public class Esp32c3InterruptTest {
    private static final int BASE = Esp32c3MemoryMap.SRAM_BASE;
    private static final int INTC = Esp32c3MemoryMap.INTERRUPT_BASE;

    /**
     * Assembled with llvm-mc (no RVC). Sets mtvec (vectored) to a table at
     * +0x100, routes FROM_CPU_INTR0 (source 50) to CPU interrupt 4 at priority
     * 1, threshold 1, enables MIE and raises the source. The handler at +0x11C
     * lowers the source, sets s0 = 0x123, saves mcause/mepc/mstatus in s2-s4
     * and returns with mret to "addi s1, s1, 1" at +0x44, then "j ." at +0x48.
     */
    private static final int[] IRQ_PROGRAM = {
        0x00000297, 0x10028293, 0x0012e293, 0x30529073, 0x600c2337, 0x00400393, 0x0c732423, 0x00100393,
        0x12732223, 0x01000393, 0x10732223, 0x00100393, 0x18732a23, 0x30046073, 0x600c0e37, 0x00100393,
        0x027e2423, 0x00148493, 0x0000006f, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013,
        0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013,
        0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013,
        0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013,
        0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013,
        0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013, 0x00000013,
        0x0140006f, 0x0100006f, 0x00c0006f, 0x0080006f, 0x00c0006f, 0xfff00413, 0xffdff06f, 0x020e2423,
        0x12300413, 0x34202973, 0x341029f3, 0x30002a73, 0x30200073,
    };
    private static final int AFTER_RAISE = BASE + 0x44, LOOP = BASE + 0x48, VECTORS = BASE + 0x100;

    private static CPU load(int[] words) throws Exception {
        byte[] image = new byte[words.length * 4];
        for (int i = 0; i < words.length; i++)
            for (int k = 0; k < 4; k++) image[4 * i + k] = (byte) (words[i] >> (8 * k));
        CPU cpu = Esp32c3Loader.loadImage(image);
        cpu.pc = BASE;
        return cpu;
    }

    private static void run(CPU cpu, int steps) throws Exception {
        for (int i = 0; i < steps; i++) cpu.step();
    }

    @Test
    public void softwareInterruptRunsVectoredHandlerAndReturns() throws Exception {
        CPU cpu = load(IRQ_PROGRAM);
        run(cpu, 200);
        assertEquals(0x123, cpu.reg[8]);                                   // handler ran
        assertEquals(CPU.CAUSE_INTERRUPT | 4, cpu.reg[18]);                // mcause
        assertEquals(AFTER_RAISE, cpu.reg[19]);                            // mepc: next instruction
        assertEquals(0, cpu.reg[20] & CPU.MSTATUS_MIE);                    // MIE off in the handler
        assertNotEquals(0, cpu.reg[20] & CPU.MSTATUS_MPIE);                // previous MIE saved
        assertEquals(1, cpu.reg[9]);                                       // resumed once, not re-entered
        assertEquals(LOOP, cpu.pc());
        assertNotEquals(0, cpu.csrRead(CPU.MSTATUS) & CPU.MSTATUS_MIE);    // mret restored MIE
    }

    @Test
    public void noInterruptWhileMieIsClear() throws Exception {
        int[] program = IRQ_PROGRAM.clone();
        program[13] = 0x00000013; // replace "csrsi mstatus, 8" with nop
        CPU cpu = load(program);
        run(cpu, 200);
        assertEquals(0, cpu.reg[8]);
        assertEquals(1, cpu.reg[9]);
    }

    @Test
    public void thresholdMasksLowerPriorities() throws Exception {
        CPU cpu = load(IRQ_PROGRAM);
        run(cpu, 13);                              // up to the threshold write
        cpu.memoryMap.write32(INTC + Esp32c3Intc.CPU_INT_THRESH, 2); // priority 1 < 2: masked
        cpu.pc = BASE + 0x34;                      // continue after the threshold write
        run(cpu, 100);
        assertEquals(0, cpu.reg[8]);
        cpu.memoryMap.write32(INTC + Esp32c3Intc.CPU_INT_THRESH, 1); // priority >= threshold: taken
        run(cpu, 50);
        assertEquals(0x123, cpu.reg[8]);
    }

    @Test
    public void ecallTrapsToMtvecBaseWhenTrapHandlingIsOn() throws Exception {
        CPU cpu = load(new int[] {0x00000073}); // ecall
        cpu.setTrapHandling(true);
        cpu.csrWrite(CPU.MTVEC, VECTORS | 1);
        cpu.csrWrite(CPU.MSTATUS, CPU.MSTATUS_MIE);
        cpu.step();
        assertEquals(VECTORS, cpu.pc());          // exceptions use the base even in vectored mode
        assertEquals(CPU.CAUSE_ECALL_M, cpu.csrRead(CPU.MCAUSE));
        assertEquals(BASE, cpu.csrRead(CPU.MEPC));
        assertEquals(CPU.MSTATUS_MPIE | CPU.MSTATUS_MPP, cpu.csrRead(CPU.MSTATUS));
    }

    @Test
    public void mretRestoresPcAndMie() throws Exception {
        CPU cpu = load(new int[] {0x30200073}); // mret
        cpu.csrWrite(CPU.MEPC, BASE + 0x40);
        cpu.csrWrite(CPU.MSTATUS, CPU.MSTATUS_MPIE);
        cpu.step();
        assertEquals(BASE + 0x40, cpu.pc());
        assertEquals(CPU.MSTATUS_MIE | CPU.MSTATUS_MPIE, cpu.csrRead(CPU.MSTATUS));
    }

    @Test
    public void csrSwapWithSameSourceAndDestination() throws Exception {
        CPU cpu = load(new int[] {0x34051573}); // csrrw a0, mscratch, a0
        cpu.csrWrite(0x340, 111);
        cpu.reg[10] = 222;
        cpu.step();
        assertEquals(111, cpu.reg[10]);
        assertEquals(222, cpu.csrRead(0x340));
    }

    @Test
    public void cycleCounterCsrCountsInstructions() throws Exception {
        CPU cpu = load(new int[] {0x00000013, 0x00000013, 0x7e202573}); // nop, nop, csrr a0, 0x7e2
        cpu.csrWrite(CPU.MPCCR, 1000);
        run(cpu, 3);
        assertEquals(1002, cpu.reg[10]);
    }

    @Test
    public void interruptsAreBlockedDuringFirmwareCallbacks() throws Exception {
        CPU cpu = load(IRQ_PROGRAM);
        run(cpu, 15);                // MIE on, interrupt routed, not yet raised
        cpu.memoryMap.write32(Esp32c3MemoryMap.SYSTEM_BASE + Esp32c3System.CPU_INTR_FROM_CPU_0, 1);
        cpu.interruptsBlocked++;
        run(cpu, 10);
        assertEquals(0, cpu.reg[8]);
        cpu.interruptsBlocked--;
        run(cpu, 20);
        assertEquals(0x123, cpu.reg[8]);
    }

    /* ---------------------- controller registers ---------------------- */

    @Test
    public void edgeInterruptLatchesUntilCleared() {
        Esp32c3Intc intc = new Esp32c3Intc();
        boolean[] line = {false};
        intc.connect(37, () -> line[0]);
        intc.writeWord(4 * 37, 5);
        intc.writeWord(Esp32c3Intc.CPU_INT_PRI_0 + 4 * 5, 3);
        intc.writeWord(Esp32c3Intc.CPU_INT_TYPE, 1 << 5);
        intc.writeWord(Esp32c3Intc.CPU_INT_ENABLE, 1 << 5);
        assertEquals(0, intc.nextInterrupt());
        line[0] = true;
        assertEquals(5, intc.nextInterrupt());
        line[0] = false;
        assertEquals("latched after the line drops", 5, intc.nextInterrupt());
        assertEquals(1 << 5, intc.readWord(Esp32c3Intc.CPU_INT_EIP_STATUS));
        intc.writeWord(Esp32c3Intc.CPU_INT_CLEAR, 1 << 5);
        assertEquals(0, intc.nextInterrupt());
    }

    @Test
    public void highestPriorityWinsAndDisabledOrUnroutedNeverFire() {
        Esp32c3Intc intc = new Esp32c3Intc();
        intc.connect(50, () -> true);
        intc.connect(51, () -> true);
        intc.connect(52, () -> true);
        intc.writeWord(4 * 50, 4);
        intc.writeWord(4 * 51, 9);
        intc.writeWord(Esp32c3Intc.CPU_INT_PRI_0 + 4 * 4, 1);
        intc.writeWord(Esp32c3Intc.CPU_INT_PRI_0 + 4 * 9, 7);
        intc.writeWord(Esp32c3Intc.CPU_INT_ENABLE, (1 << 4) | (1 << 9));
        assertEquals(9, intc.nextInterrupt());
        intc.writeWord(Esp32c3Intc.CPU_INT_ENABLE, 1 << 4);
        assertEquals(4, intc.nextInterrupt());
        assertEquals(0x7 << 18, intc.readWord(Esp32c3Intc.INTR_STATUS_1)); // sources 50-52 raw
        intc.writeWord(Esp32c3Intc.CPU_INT_PRI_0 + 4 * 4, 0);              // priority 0 never fires
        assertEquals(0, intc.nextInterrupt());
    }

    @Test
    public void romInterruptFunctionsProgramTheController() throws Exception {
        CPU cpu = load(new int[] {0});
        callRom(cpu, "intr_matrix_set", 0, 37, 5);
        callRom(cpu, "esprv_intc_int_set_priority", 5, 3);
        callRom(cpu, "esprv_intc_int_set_type", 5, 1);
        callRom(cpu, "esprv_intc_int_set_threshold", 2);
        callRom(cpu, "esprv_intc_int_enable", (1 << 5) | (1 << 6));
        callRom(cpu, "esprv_intc_int_disable", 1 << 6);
        assertEquals(5, cpu.memoryMap.read32(INTC + 4 * 37));
        assertEquals(3, cpu.memoryMap.read32(INTC + Esp32c3Intc.CPU_INT_PRI_0 + 4 * 5));
        assertEquals(1 << 5, cpu.memoryMap.read32(INTC + Esp32c3Intc.CPU_INT_TYPE));
        assertEquals(2, cpu.memoryMap.read32(INTC + Esp32c3Intc.CPU_INT_THRESH));
        assertEquals(1 << 5, cpu.memoryMap.read32(INTC + Esp32c3Intc.CPU_INT_ENABLE));

        cpu.csrWrite(CPU.MSTATUS, CPU.MSTATUS_MIE);
        callRom(cpu, "ets_intr_lock");
        assertEquals(0, cpu.csrRead(CPU.MSTATUS) & CPU.MSTATUS_MIE);
        callRom(cpu, "ets_intr_unlock");
        assertEquals(CPU.MSTATUS_MIE, cpu.csrRead(CPU.MSTATUS) & CPU.MSTATUS_MIE);
    }

    @Test
    public void systimerAlarmRaisesItsSource() throws Exception {
        CPU cpu = load(new int[] {0});
        int st = Esp32c3MemoryMap.SYSTIMER_BASE;
        cpu.memoryMap.write32(st + Esp32c3Systimer.TARGET0_HI, 0);
        cpu.memoryMap.write32(st + Esp32c3Systimer.TARGET0_HI + 4, 16);     // 1 us at 16 MHz
        cpu.memoryMap.write32(st + Esp32c3Systimer.COMP0_LOAD, 1);
        cpu.memoryMap.write32(st + Esp32c3Systimer.CONF, cpu.memoryMap.read32(st + Esp32c3Systimer.CONF) | (1 << 24));
        cpu.memoryMap.write32(st + Esp32c3Systimer.INT_ENA, 1);
        int raw = INTC + Esp32c3Intc.INTR_STATUS_1;
        assertEquals(0, cpu.memoryMap.read32(raw) & (1 << (37 - 32)));
        cpu.advanceClock(1000);
        assertNotEquals(0, cpu.memoryMap.read32(raw) & (1 << (37 - 32)));
    }

    private static void callRom(CPU cpu, String name, int... args) throws Exception {
        for (int i = 0; i < args.length; i++) cpu.reg[10 + i] = args[i];
        cpu.reg[1] = BASE;
        cpu.pc = Esp32c3Rom.address(name);
        cpu.step();
    }
}
