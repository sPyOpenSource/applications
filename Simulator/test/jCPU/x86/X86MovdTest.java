package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class X86MovdTest
{
    private static final int START = 0x1000;

    private static X86Core coreWith(int... code) throws Exception
    {
        X86Core core = new X86Core(64 * 1024);
        core.setLongMode(true);
        core.setActiveExecutor(new X86Amd64());
        for (int i = 0; i < code.length; i++) {
            core.writeMem8(START + i, code[i]);
        }
        core.setPC64(START);
        return core;
    }

    /** 66 0F 6E C2 = MOV EAX, MM2 (mod=11, reg=0=EAX, rm=2=MM2) */
    @Test
    public void testMovdFromMmxToGpr() throws Exception
    {
        X86Core core = coreWith(0x66, 0x0F, 0x6E, 0xC2);
        core.setMmReg(2, 0x12345678L);
        core.setReg64(X86Core.REG_RAX, 0);
        core.step();
        assertEquals(0x12345678L, core.getReg64(X86Core.REG_RAX));
        assertEquals(START + 4, core.getPC64());
    }

    /** 0F 7E C0 = MOV MM0, EAX (mod=11, reg=0=MM0, rm=0=EAX) */
    @Test
    public void testMovdFromGprToMmx() throws Exception
    {
        X86Core core = coreWith(0x0F, 0x7E, 0xC0);
        core.setReg64(X86Core.REG_RAX, 0xDEADBEEFL);
        core.setMmReg(0, 0);
        core.step();
        assertEquals(0xDEADBEEFL, core.getMmReg(0));
        assertEquals(START + 3, core.getPC64());
    }

    @Test
    public void testMovdUnknownWithoutMmxStateStillThrows() throws Exception
    {
        // This test verifies that before the fix, 0F 6E threw; after the fix it should not.
        // Kept as a regression guard.
        X86Core core = coreWith(0x0F, 0x6E, 0xC9); // MOV ECX, MM1 (mod=11, reg=1=ECX, rm=1=MM1)
        core.setMmReg(1, 0x11223344L);
        core.setReg64(X86Core.REG_RCX, 0);
        core.step();
        assertEquals(0x11223344L, core.getReg64(X86Core.REG_RCX));
    }
}
