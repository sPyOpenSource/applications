package jCPU.x86;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * x87 escape instructions emitted by the jx compiler for Java float and
 * double arithmetic.  The kernel reaches these as soon as a function key
 * starts the graphics demos, so an unimplemented opcode stops the boot long
 * after the shell is up.
 */
public class X86X87Test
{
    private static final int CODE = 0x10000;

    private static X86Core core(int... code)
    {
        X86Core core = new X86Core(1024 * 1024);
        core.setLongMode(true);
        core.setActiveExecutor(new X86Amd64());
        for (int i = 0; i < code.length; i++) {
            core.writeMem8(CODE + i, code[i]);
        }
        core.setPC64(CODE);
        core.setReg64(X86Core.REG_RSP, 0x80000);
        return core;
    }

    private static void steps(X86Core core, int n) throws Exception
    {
        for (int i = 0; i < n; i++) {
            core.step();
        }
    }

    /** The exact failing sequence: push an int, FILD DWORD [RSP], discard it. */
    @Test
    public void testFildDword() throws Exception
    {
        X86Core core = core(
            0x6A, 0x38,                               // push 0x38
            0xDB, 0x04, 0x24,                         // fild dword [rsp]
            0x58,                                     // pop rax
            0x48, 0xB8, 0x00, 0x00, 0x02, 0x00, 0x00, 0x00, 0x00, 0x00, // mov rax, 0x20000
            0xDD, 0x18);                              // fstp qword [rax]
        steps(core, 5);
        assertEquals(0x80000, core.getReg64(X86Core.REG_RSP));
        assertEquals(56.0, Double.longBitsToDouble(core.readMem64(0x20000)), 0.0);
    }

    /** FISTTP truncates toward zero regardless of the rounding control. */
    @Test
    public void testFisttpDword() throws Exception
    {
        X86Core core = core(0xDB, 0x0C, 0x24);        // fisttp dword [rsp]
        core.setX87Control(0x0B7F);                   // rounding control = up
        core.pushX87(-3.9);
        core.setReg64(X86Core.REG_RSP, 0x20000);
        steps(core, 1);
        assertEquals(-3, (int) core.readMem32(0x20000));
        assertEquals(0.0, core.getX87(0), 0.0);       // the slot was popped
    }

    /** DE /0, /1, /5, /7: FADDP/FMULP/FSUBP/FDIVP ST(1), ST(0), then pop. */
    @Test
    public void testPairOperations() throws Exception
    {
        for (int[] op : new int[][] {
                {0xDE, 0xC1, 9},                      // faddp: 6 + 3
                {0xDE, 0xC9, 18},                     // fmulp: 6 * 3
                {0xDE, 0xE9, 3},                      // fsubp: 6 - 3
                {0xDE, 0xF9, 2},                      // fdivp: 6 / 3
        }) {
            X86Core core = core(op[0], op[1]);
            core.pushX87(6.0);
            core.pushX87(3.0);
            steps(core, 1);
            assertEquals("op " + Integer.toHexString(op[1]), op[2], core.getX87(0), 0.0);
            assertEquals(0x10002, core.getPC64());
        }
    }

    /** FCOMIP compares ST(0) with ST(i), writes EFLAGS, and pops. */
    @Test
    public void testFcomip() throws Exception
    {
        // ST(0)=3, ST(1)=5 -> CF=1, ZF=0 (below)
        X86Core core = core(0xDF, 0xF1);
        core.pushX87(5.0);
        core.pushX87(3.0);
        steps(core, 1);
        assertTrue(core.getFlag(X86Core.FLAG_CF));
        assertFalse(core.getFlag(X86Core.FLAG_ZF));
        assertEquals(5.0, core.getX87(0), 0.0);

        // equal -> ZF=1
        core = core(0xDF, 0xF1);
        core.pushX87(4.0);
        core.pushX87(4.0);
        steps(core, 1);
        assertTrue(core.getFlag(X86Core.FLAG_ZF));
        assertFalse(core.getFlag(X86Core.FLAG_CF));

        // unordered -> CF=ZF=PF=1
        core = core(0xDF, 0xF1);
        core.pushX87(1.0);
        core.pushX87(Double.NaN);
        steps(core, 1);
        assertTrue(core.getFlag(X86Core.FLAG_CF));
        assertTrue(core.getFlag(X86Core.FLAG_ZF));
        assertTrue(core.getFlag(X86Core.FLAG_PF));
    }

    /** The compiler's float comparison idiom: FXCH, FCOMIP, FFREE, FINCSTP. */
    @Test
    public void testFloatCompareIdiom() throws Exception
    {
        X86Core core = core(
            0xD9, 0xC9,                               // fxch st(1)
            0xDF, 0xF1,                               // fcomip st, st(1)
            0xDD, 0xC0,                               // ffree st(0)
            0xD9, 0xF7,                               // fincstp
            0x76, 0x04);                              // jbe +4
        core.pushX87(1.0);                            // first value: 1.0
        core.pushX87(2.0);                            // second value: 2.0, 1.0 <= 2.0 -> jbe taken
        steps(core, 5);
        assertTrue(core.getFlag(X86Core.FLAG_CF));
        assertEquals(0x1000A + 4, core.getPC64());
    }

    /** FSQRT, FLD1, FPTAN and FRNDINT with a non-default rounding control. */
    @Test
    public void testMathInstructions() throws Exception
    {
        X86Core core = core(
            0xD9, 0xFA,                               // fsqrt
            0xD9, 0xE8,                               // fld1
            0xD9, 0xF2,                               // fptan
            0xD9, 0xFC);                              // frndint
        core.pushX87(9.0);
        steps(core, 4);
        assertEquals(1.0, core.getX87(0), 1e-12);     // frndint(1.0)
        assertEquals(Math.tan(1.0), core.getX87(1), 1e-12);
        assertEquals(3.0, core.getX87(2), 0.0);       // sqrt(9)

        core = core(0xD9, 0xFC);                      // frndint
        core.setX87Control(0x0B7F);                   // round up
        core.pushX87(2.2);
        steps(core, 1);
        assertEquals(3.0, core.getX87(0), 0.0);
    }
}
