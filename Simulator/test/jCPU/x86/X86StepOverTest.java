package jCPU.x86;

import static org.junit.Assert.*;

import org.junit.Test;

/** Step over ({@link X86Core#stepOver}) in 64-bit code. */
public class X86StepOverTest
{
    private static final int CODE = 0x1000;
    private static final int FUNC = 0x1100;
    private static final int INNER = 0x1200;

    private static X86Core core(int... code)
    {
        X86Core core = new X86Core(64 * 1024);
        core.setLongMode(true);
        core.setActiveExecutor(new X86Amd64());
        load(core, CODE, code);
        load(core, FUNC, 0x48, 0xFF, 0xC3, 0xE8, INNER - (FUNC + 8), 0x00, 0x00, 0x00, 0xC3);  // inc rbx; call INNER; ret
        load(core, INNER, 0x48, 0xFF, 0xC3, 0xC3);                                            // inc rbx; ret
        core.setPC64(CODE);
        core.setReg64(X86Core.REG_RSP, 0x8000);
        core.setRflags64(core.getRflags64() & ~(1L << 9));
        return core;
    }

    private static void load(X86Core core, int address, int... code)
    {
        for (int i = 0; i < code.length; i++) {
            core.writeMem8(address + i, code[i]);
        }
    }

    @Test
    public void testCallRunsTheWholeFunction() throws Exception
    {
        // call FUNC; inc rcx
        X86Core core = core(0xE8, FUNC - (CODE + 5), 0x00, 0x00, 0x00, 0x48, 0xFF, 0xC1);
        assertTrue(core.isCallAt(CODE));
        core.stepOver();
        assertEquals(CODE + 5, core.getPC64());
        assertEquals("both functions ran", 2, core.getReg64(X86Core.REG_RBX));
        assertEquals(0x8000, core.getReg64(X86Core.REG_RSP));
        core.stepOver();
        assertEquals(CODE + 8, core.getPC64());
        assertEquals(1, core.getReg64(X86Core.REG_RCX));
    }

    @Test
    public void testIndirectCallWithPrefixes() throws Exception
    {
        // mov rax, FUNC; call rax (REX + FF /2)
        X86Core core = core(0x48, 0xC7, 0xC0, FUNC & 0xFF, FUNC >> 8, 0, 0, 0x40, 0xFF, 0xD0);
        assertFalse(core.isCallAt(CODE));
        core.stepOver();
        assertTrue(core.isCallAt(CODE + 7));
        core.stepOver();
        assertEquals(CODE + 10, core.getPC64());
        assertEquals(2, core.getReg64(X86Core.REG_RBX));
    }

    @Test
    public void testPushIsOneStep() throws Exception
    {
        X86Core core = core(0x50, 0x48, 0xFF, 0xC1);    // push rax; inc rcx
        core.stepOver();
        assertEquals(CODE + 1, core.getPC64());
        assertEquals(0x8000 - 8, core.getReg64(X86Core.REG_RSP));
        assertEquals(0, core.getReg64(X86Core.REG_RCX));
    }

    @Test
    public void testPauseEndsAStepOverThatDoesNotReturn() throws Exception
    {
        X86Core core = core(0xE8, 0x1B, 0x00, 0x00, 0x00);  // call 0x1020
        load(core, 0x1020, 0xEB, 0xFE);                     // jmp $
        Thread stopper = new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                return;
            }
            core.stopSimulation();
        });
        stopper.start();
        core.stepOver();
        stopper.join();
        assertEquals(0x1020, core.getPC64());
    }

    @Test
    public void testInterruptDuringStepRunsHandlerThenTheInstruction() throws Exception
    {
        X86Core core = core(0x48, 0xFF, 0xC1, 0x48, 0xFF, 0xC1);    // inc rcx; inc rcx
        core.writeMem64(0x100 + 8, 0x00AF9A000000FFFFL);
        core.setGdt(0x100, 15);
        core.setSegSelector(X86Core.SEG_CS, 0x08);
        core.setCodeLong(true);
        int idt = 0x2000;
        core.setIdt(idt, 0x30 * 16 - 1);
        core.writeMem64(idt + 0x20 * 16, (INNER & 0xFFFFL) | (0x08L << 16) | (0x8EL << 40));
        load(core, INNER, 0x48, 0xFF, 0xC3, 0x48, 0xCF);           // inc rbx; iretq
        X86PicPeripheral pic = new X86PicPeripheral(core);
        for (int port : new int[] { 0x20, 0x21, 0xA0, 0xA1 }) {
            core.registerPort(port, pic);
        }
        core.setInterruptController(pic);
        int[][] init = { { 0x20, 0x11 }, { 0x21, 0x20 }, { 0x21, 0x04 }, { 0x21, 0x01 }, { 0x21, 0xFE } };
        for (int[] w : init) {
            core.writePort(w[0], (byte) w[1]);
        }
        core.setRflags64(core.getRflags64() | (1L << 9));
        pic.pulseIrq(0);
        core.stepOver();
        assertEquals("the handler ran", 1, core.getReg64(X86Core.REG_RBX));
        assertEquals("then the instruction", 1, core.getReg64(X86Core.REG_RCX));
        assertEquals(CODE + 3, core.getPC64());
        assertEquals(0x8000, core.getReg64(X86Core.REG_RSP));
    }
}
