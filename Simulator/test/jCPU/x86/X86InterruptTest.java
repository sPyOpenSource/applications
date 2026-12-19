package jCPU.x86;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * Hardware interrupts: the 8259 PIC pair, and their delivery by the x86-64
 * executor through the IVT (real mode), 32-bit gates (protected mode) and
 * 64-bit gates (long mode), with HLT, the STI shadow and the PIT on IRQ 0.
 */
public class X86InterruptTest
{
    private static final int GDT = 0x1000;
    private static final int IDT = 0x2000;
    private static final int CODE = 0x10000;
    private static final int HANDLER = 0x10100;

    /* inc ebx; mov al, 0x20; out 0x20, al (EOI) -- then iret. */
    private static final int[] HANDLER_BODY = { 0x43, 0xB0, 0x20, 0xE6, 0x20 };

    private static void load(X86Core core, int address, int... code)
    {
        for (int i = 0; i < code.length; i++) {
            core.writeMem8(address + i, code[i]);
        }
    }

    /** A PIC set up as jxcore does: vectors 0x20 and 0x28, everything masked but {@code unmasked}. */
    private static X86PicPeripheral pic(X86Core core, int unmasked)
    {
        X86PicPeripheral pic = new X86PicPeripheral(core);
        for (int port : new int[] { 0x20, 0x21, 0xA0, 0xA1 }) {
            core.registerPort(port, pic);
        }
        core.setInterruptController(pic);
        int[][] init = {
            { 0x20, 0x11 }, { 0xA0, 0x11 },     // ICW1: edge, cascade, ICW4 follows
            { 0x21, 0x20 }, { 0xA1, 0x28 },     // ICW2: vector bases
            { 0x21, 0x04 }, { 0xA1, 0x02 },     // ICW3: slave on IRQ 2
            { 0x21, 0x01 }, { 0xA1, 0x01 },     // ICW4: 8086 mode
            { 0x21, ~unmasked & 0xFF }, { 0xA1, ~(unmasked >> 8) & 0xFF },
        };
        for (int[] w : init) {
            core.writePort(w[0], (byte) w[1]);
        }
        return pic;
    }

    private static int isr(X86Core core, int port)
    {
        core.writePort(port, (byte) 0x0B);      // OCW3: read ISR
        return core.readPort(port) & 0xFF;
    }

    /* ---------------- the PIC ---------------- */

    @Test
    public void testAcknowledgeGivesVectorAndEoiEndsIt()
    {
        X86Core core = new X86Core(64 * 1024);
        X86PicPeripheral pic = pic(core, 0xFFFF);
        assertFalse(core.isInterruptPending());
        pic.setIrq(1, true);
        assertTrue(core.isInterruptPending());
        assertEquals(0x21, pic.acknowledge());
        assertEquals("in service", 0x02, isr(core, 0x20));
        assertFalse("the line is still high, but that was one request", core.isInterruptPending());
        core.writePort(0x20, (byte) 0x20);      // EOI
        assertEquals(0, isr(core, 0x20));
    }

    @Test
    public void testMaskedLineWaitsUntilUnmasked()
    {
        X86Core core = new X86Core(64 * 1024);
        X86PicPeripheral pic = pic(core, 0);
        pic.pulseIrq(0);
        assertFalse(core.isInterruptPending());
        core.writePort(0x21, (byte) 0xFE);
        assertTrue(core.isInterruptPending());
        assertEquals(0x20, pic.acknowledge());
    }

    @Test
    public void testPrioritiesAndNesting()
    {
        X86Core core = new X86Core(64 * 1024);
        X86PicPeripheral pic = pic(core, 0xFFFF);
        pic.pulseIrq(4);
        pic.pulseIrq(1);
        assertEquals("IRQ 1 first", 0x21, pic.acknowledge());
        assertFalse("IRQ 4 waits while IRQ 1 is in service", core.isInterruptPending());
        pic.pulseIrq(0);
        assertEquals("IRQ 0 may interrupt IRQ 1", 0x20, pic.acknowledge());
        core.writePort(0x20, (byte) 0x20);      // ends IRQ 0
        core.writePort(0x20, (byte) 0x20);      // ends IRQ 1
        assertEquals(0x24, pic.acknowledge());
    }

    @Test
    public void testSlaveInterruptsThroughIrq2()
    {
        X86Core core = new X86Core(64 * 1024);
        X86PicPeripheral pic = pic(core, 0xFFFF);
        pic.setIrq(12, true);
        assertTrue(core.isInterruptPending());
        assertEquals(0x2C, pic.acknowledge());
        assertEquals(0x10, isr(core, 0xA0));
        assertEquals(0x04, isr(core, 0x20));
        core.writePort(0xA0, (byte) 0x20);
        core.writePort(0x20, (byte) 0x20);
        assertEquals(0, isr(core, 0xA0));
        assertEquals(0, isr(core, 0x20));
    }

    @Test
    public void testLineDroppedBeforeAcknowledgeIsNoRequest()
    {
        X86Core core = new X86Core(64 * 1024);
        X86PicPeripheral pic = pic(core, 0xFFFF);
        pic.setIrq(1, true);
        pic.setIrq(1, false);
        assertFalse(core.isInterruptPending());
        assertEquals(-1, pic.acknowledge());
    }

    /* ---------------- 32-bit protected mode ---------------- */

    private static X86Core core32(int... code)
    {
        X86Core core = new X86Core(1024 * 1024);
        core.enterProtectedMode32();
        core.setActiveExecutor(new X86Amd64());
        core.writeMem64(GDT + 8, 0x00CF9A000000FFFFL);     // flat 32-bit code
        core.writeMem64(GDT + 16, 0x00CF92000000FFFFL);    // flat data
        core.setGdt(GDT, 23);
        core.setSegSelector(X86Core.SEG_CS, 0x08);
        core.setSegSelector(X86Core.SEG_SS, 0x10);
        load(core, CODE, code);
        core.setPC64(CODE);
        core.setReg64(X86Core.REG_RSP, 0x8000);
        // Vector 0x20: a 32-bit interrupt gate to HANDLER.
        core.setIdt(IDT, 0x30 * 8 - 1);
        core.writeMem64(IDT + 0x20 * 8, (HANDLER & 0xFFFFL) | (0x08L << 16) | (0x8EL << 40)
                | (((HANDLER >>> 16) & 0xFFFFL) << 48));
        load(core, HANDLER, HANDLER_BODY);
        core.writeMem8(HANDLER + HANDLER_BODY.length, 0xCF);   // iretd
        return core;
    }

    @Test
    public void testInterruptIn32BitCodeAfterStiShadow() throws Exception
    {
        // sti; inc ecx; jmp -3 (back to inc ecx)
        X86Core core = core32(0xFB, 0x41, 0xEB, 0xFD);
        X86PicPeripheral pic = pic(core, 0x0001);
        pic.pulseIrq(0);
        core.step();                                        // sti
        assertEquals(CODE + 1, core.getPC64());
        core.step();                                        // inc ecx: STI holds the interrupt off
        assertEquals(1, core.getReg64(X86Core.REG_RCX));
        core.step();                                        // the interrupt
        assertEquals(HANDLER, core.getPC64());
        assertEquals("IF cleared by the interrupt gate", 0, core.getRflags64() & (1L << 9));
        assertEquals("EIP pushed", CODE + 2, core.readMem32(0x8000 - 12));
        assertEquals("CS pushed", 0x08, core.readMem32(0x8000 - 8));
        for (int i = 0; i < 4; i++) {
            core.step();                                    // inc ebx, mov, out (EOI), iretd
        }
        assertEquals(CODE + 2, core.getPC64());
        assertEquals(1, core.getReg64(X86Core.REG_RBX));
        assertEquals(0x8000, core.getReg64(X86Core.REG_RSP));
        assertEquals("IF back on", 1L << 9, core.getRflags64() & (1L << 9));
        assertEquals("EOI sent", 0, isr(core, 0x20));
        assertFalse(core.isInterruptPending());
    }

    @Test
    public void testNoInterruptWhileIfIsClear() throws Exception
    {
        X86Core core = core32(0x41, 0xEB, 0xFD);            // inc ecx; jmp -3
        X86PicPeripheral pic = pic(core, 0x0001);
        pic.pulseIrq(0);
        for (int i = 0; i < 10; i++) {
            core.step();
        }
        assertEquals(5, core.getReg64(X86Core.REG_RCX));
        assertEquals(0, core.getReg64(X86Core.REG_RBX));
        assertTrue("still waiting", core.isInterruptPending());
    }

    @Test
    public void testHltWaitsForTheTimer() throws Exception
    {
        // sti; hlt; inc ecx; jmp $
        X86Core core = core32(0xFB, 0xF4, 0x41, 0xEB, 0xFE);
        X86PicPeripheral pic = pic(core, 0x0001);
        X86PitPeripheral pit = new X86PitPeripheral(core);
        pit.connectIrq(pic);
        pit.write(0x43, (byte) 0x34);                       // channel 0, mode 2, LSB then MSB
        pit.write(0x40, (byte) 0xE8);                       // 1000 ticks: about 838 us
        pit.write(0x40, (byte) 0x03);
        core.step();                                        // sti
        core.step();                                        // hlt
        assertTrue(core.isHalted());
        int steps = 0;
        while (core.getReg64(X86Core.REG_RCX) == 0 && steps++ < 100) {
            core.step();
        }
        assertTrue("woke up within a few steps, not " + steps, steps < 20);
        assertEquals("the handler ran", 1, core.getReg64(X86Core.REG_RBX));
        assertFalse(core.isHalted());
        long tsc = core.getTimestampCounter();
        assertTrue("time skipped ahead to the timer: " + tsc, tsc >= 1000 * X86Core.TSC_HZ / X86PitPeripheral.PIT_HZ);
    }

    @Test
    public void testTimerKeepsInterrupting() throws Exception
    {
        // sti; inc ecx; jmp -3
        X86Core core = core32(0xFB, 0x41, 0xEB, 0xFD);
        X86PicPeripheral pic = pic(core, 0x0001);
        X86PitPeripheral pit = new X86PitPeripheral(core);
        pit.connectIrq(pic);
        pit.write(0x43, (byte) 0x34);
        pit.write(0x40, (byte) 100);                        // 100 ticks: about 8400 instructions
        pit.write(0x40, (byte) 0);
        for (int i = 0; i < 100_000; i++) {
            core.step();
        }
        long ticks = core.getReg64(X86Core.REG_RBX);
        assertTrue("about 12 timer interrupts, got " + ticks, ticks >= 10 && ticks <= 13);
    }

    /* ---------------- real mode ---------------- */

    @Test
    public void testInterruptInRealModeThroughTheIvt() throws Exception
    {
        X86Core core = new X86Core(1024 * 1024);
        core.setActiveExecutor(new X86Amd64());
        int code = 0x7C00;
        int handler = 0x0500;
        load(core, code, 0xFB, 0x41, 0xEB, 0xFD);           // sti; inc cx; jmp -3
        load(core, handler, HANDLER_BODY);
        core.writeMem8(handler + HANDLER_BODY.length, 0xCF);   // iret
        X86PicPeripheral pic = pic(core, 0x0001);
        core.writeMem16(0x20 * 4, handler);                 // IVT entry 0x20: 0000:0500
        core.writeMem16(0x20 * 4 + 2, 0);
        core.setPC64(code);
        core.setReg64(X86Core.REG_RSP, 0x7000);
        pic.pulseIrq(0);
        for (int i = 0; i < 3; i++) {
            core.step();                                    // sti, inc cx, the interrupt
        }
        assertEquals(handler, core.getPC64());
        assertEquals("IP pushed", code + 2, core.readMem16(0x7000 - 6));
        for (int i = 0; i < 4; i++) {
            core.step();
        }
        assertEquals(code + 2, core.getPC64());
        assertEquals(1, core.getReg64(X86Core.REG_RBX) & 0xFFFF);
        assertEquals(0x7000, core.getReg64(X86Core.REG_RSP) & 0xFFFF);
        assertEquals(1L << 9, core.getRflags64() & (1L << 9));
    }

    /* ---------------- long mode ---------------- */

    @Test
    public void testInterruptIn64BitCodeAndIretq() throws Exception
    {
        X86Core core = new X86Core(1024 * 1024);
        core.setLongMode(true);
        core.setActiveExecutor(new X86Amd64());
        core.writeMem64(GDT + 8, 0x00AF9A000000FFFFL);     // 64-bit code
        core.setGdt(GDT, 15);
        core.setSegSelector(X86Core.SEG_CS, 0x08);
        core.setCodeLong(true);
        long handler = 0x30000;
        core.setIdt(IDT, 0x30 * 16 - 1);
        long lo = (handler & 0xFFFFL) | (0x08L << 16) | (0x8EL << 40) | (((handler >>> 16) & 0xFFFFL) << 48);
        core.writeMem64(IDT + 0x20 * 16, lo);
        core.writeMem64(IDT + 0x20 * 16 + 8, handler >>> 32);
        // 0x43 is a REX prefix in 64-bit code: inc rbx; mov al, 0x20; out 0x20, al; iretq
        load(core, (int) handler, 0x48, 0xFF, 0xC3, 0xB0, 0x20, 0xE6, 0x20, 0x48, 0xCF);
        load(core, CODE, 0xFB, 0x48, 0xFF, 0xC1, 0xEB, 0xFB);         // sti; inc rcx; jmp -5
        core.setPC64(CODE);
        core.setRflags64(core.getRflags64() & ~(1L << 9));  // UEFI leaves IF set; STI must set it
        core.setReg64(X86Core.REG_RSP, 0x8008);             // not 16-byte aligned
        X86PicPeripheral pic = pic(core, 0x0001);
        pic.pulseIrq(0);
        for (int i = 0; i < 3; i++) {
            core.step();
        }
        assertEquals(handler, core.getPC64());
        assertEquals("RSP aligned, then 5 qwords", 0x8000 - 40, core.getReg64(X86Core.REG_RSP));
        assertEquals("RIP pushed", CODE + 4, core.readMem64(0x8000 - 40));
        assertEquals("old RSP pushed", 0x8008, core.readMem64(0x8000 - 16));
        for (int i = 0; i < 4; i++) {
            core.step();
        }
        assertEquals(CODE + 4, core.getPC64());
        assertEquals(0x8008, core.getReg64(X86Core.REG_RSP));
        assertEquals(1, core.getReg64(X86Core.REG_RBX));
        assertEquals(1L << 9, core.getRflags64() & (1L << 9));
    }
}
