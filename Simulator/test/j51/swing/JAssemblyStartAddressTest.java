package j51.swing;

import jCPU.iCPU;
import org.junit.Test;
import static org.junit.Assert.*;

public class JAssemblyStartAddressTest
{
    @Test
    public void testDisassemblyStartsAtSuppliedAddress()
    {
        StubCpu cpu = new StubCpu(0x01120000);
        JAssembly assembly = new JAssembly();
        assembly.setCpu(cpu);
        assembly.setStartAddress(0x01120000);

        assertEquals("01120000", assembly.getFirstAddressText());
    }

    private static final class StubCpu implements iCPU
    {
        private final int pc;

        StubCpu(int pc)
        {
            this.pc = pc;
        }

        @Override
        public int pc()
        {
            return pc;
        }

        @Override
        public int getCodeSize()
        {
            return 0x01120010;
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
