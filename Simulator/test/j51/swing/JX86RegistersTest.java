package j51.swing;

import jCPU.x86.CPU;
import jCPU.x86.X86Core;
import org.junit.Test;
import static org.junit.Assert.*;

public class JX86RegistersTest
{
    @Test
    public void testShows32BitRegistersFromCore() throws Exception
    {
        CPU cpu = new CPU();
        try {
            cpu.getCore().setReg(X86Core.REG_EAX, 0x12345678);
            cpu.getCore().setReg(X86Core.REG_EBX, 0x00007C00);
            cpu.setPC(0x01123456);
            cpu.getCore().setRflags64(0x202L);

            JX86Registers panel = new JX86Registers();
            panel.setCpu(cpu);
            panel.update(true);

            assertEquals("12345678", panel.registerText("EAX"));
            assertEquals("00007C00", panel.registerText("EBX"));
            assertEquals("01123456", panel.registerText("EIP"));
            assertEquals("00000202", panel.registerText("EFLAGS"));
        } finally {
            cpu.stopSimulation();
        }
    }

    @Test
    public void testShows64BitRegistersInLongMode() throws Exception
    {
        CPU cpu = new CPU();
        try {
            cpu.setLongMode(true);
            X86Core core = cpu.getCore();
            core.setReg64(X86Core.REG_RAX, 0x01123456789ABCDEL);
            core.setReg64(X86Core.REG_R15, 0xFEDCBA9876543210L);
            cpu.setPC64(0x0000000001123456L);
            core.setRflags64(0x202L);

            JX86Registers panel = new JX86Registers();
            panel.setCpu(cpu);
            panel.update(true);

            assertEquals("01123456789ABCDE", panel.registerText("RAX"));
            assertEquals("FEDCBA9876543210", panel.registerText("R15"));
            assertEquals("0000000001123456", panel.registerText("RIP"));
            assertEquals("0000000000000202", panel.registerText("RFLAGS"));
            assertNull(panel.registerText("EAX"));
        } finally {
            cpu.stopSimulation();
        }
    }
}
