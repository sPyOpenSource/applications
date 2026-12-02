package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class CPUStateTest
{
    @Test
    public void testPcReflectsCoreProgramCounter() throws Exception
    {
        CPU cpu = new CPU();
        try {
            cpu.setPC(0x7C00);
            assertEquals(0x7C00, cpu.pc());

            cpu.pc(0x1234);
            assertEquals(0x1234, cpu.pc());
            assertEquals(0x1234, cpu.getCore().getPC());
        } finally {
            cpu.stopSimulation();
        }
    }

    @Test
    public void testResetClearsCoreState() throws Exception
    {
        CPU cpu = new CPU();
        try {
            cpu.getCore().setReg(X86Core.REG_EAX, 0x12345678);
            cpu.setPC(0x7C00);

            cpu.reset();

            assertEquals(0, cpu.pc());
            assertEquals(0, cpu.getCore().getReg(X86Core.REG_EAX));
            assertEquals(cpu.getCore().getMemSize(), cpu.getCore().getReg(X86Core.REG_ESP));
        } finally {
            cpu.stopSimulation();
        }
    }
}
