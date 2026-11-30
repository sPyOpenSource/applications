package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class X86MmxTest
{
    @Test
    public void testMmxRegistersResetToZero() throws Exception
    {
        CPU cpu = new CPU();
        try {
            for (int i = 0; i < 8; i++) {
                assertEquals(0L, cpu.getCore().getMmReg(i));
            }
        } finally {
            cpu.stopSimulation();
        }
    }

    @Test
    public void testMmxRegisterReadWrite() throws Exception
    {
        CPU cpu = new CPU();
        try {
            X86Core core = cpu.getCore();
            core.setMmReg(3, 0x123456789ABCDEF0L);
            assertEquals(0x123456789ABCDEF0L, core.getMmReg(3));
            // other registers unaffected
            assertEquals(0L, core.getMmReg(0));
            assertEquals(0L, core.getMmReg(7));
        } finally {
            cpu.stopSimulation();
        }
    }
}
