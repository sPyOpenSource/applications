package j51.swing;

import jCPU.iCPU;
import org.junit.Test;
import static org.junit.Assert.*;

public class JAssemblyFollowTest
{
    @Test
    public void testPcJumpOutsideDecodedWindowRebases() throws Exception
    {
        StubCpu cpu = new StubCpu();
        cpu.pc = 0x1000;

        JAssembly assembly = new JAssembly();
        assembly.setCpu(cpu);
        assembly.setStartAddress(0x1000);
        assembly.update(false);
        assertEquals("00001000", assembly.getFirstAddressText());

        cpu.pc = 0x2000;
        assembly.update(false);

        assertEquals("00002000", assembly.getFirstAddressText());
    }

    @Test
    public void testBreakpointsSurviveRebase() throws Exception
    {
        StubCpu cpu = new StubCpu();
        cpu.pc = 0x1000;

        JAssembly assembly = new JAssembly();
        assembly.setCpu(cpu);
        assembly.setStartAddress(0x1000);
        assembly.update(false);

        assembly.setBreakPointAt(0, true);
        assertTrue(assembly.isBreakPointAt(0));

        cpu.pc = 0x2000;
        assembly.update(false);
        assertFalse(assembly.isBreakPointAt(0));

        cpu.pc = 0x1000;
        assembly.update(false);
        assertEquals("00001000", assembly.getFirstAddressText());
        assertTrue(assembly.isBreakPointAt(0));
    }

    private static final class StubCpu implements iCPU
    {
        int pc;

        @Override
        public int pc()
        {
            return pc;
        }

        @Override
        public int getCodeSize()
        {
            return 0x10000;
        }

        @Override
        public int getLengthAt(int address)
        {
            return 1;
        }

        @Override
        public String getDecodeAt(int address)
        {
            return "     NOP";
        }

        @Override
        public int step()
        {
            return 0;
        }

        @Override
        public void go(int address)
        {
        }
    }
}
