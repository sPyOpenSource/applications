package j51.swing;

import jCPU.iCPU;
import org.junit.Test;
import static org.junit.Assert.*;

public class JCodeHighlightTest
{
    @Test
    public void testHighlightsCurrentInstructionBytes() throws Exception
    {
        StubCpu cpu = new StubCpu();
        cpu.pc = 0x1010;
        cpu.length = 3;

        JCode code = new JCode();
        code.setCpu(cpu);
        code.setAddress(0x1000);
        code.update(false);

        assertTrue(code.isHighlighted(0x1010));
        assertTrue(code.isHighlighted(0x1011));
        assertTrue(code.isHighlighted(0x1012));
        assertFalse(code.isHighlighted(0x1013));
        assertFalse(code.isHighlighted(0x100F));
    }

    @Test
    public void testHighlightMovesWithPc() throws Exception
    {
        StubCpu cpu = new StubCpu();
        cpu.pc = 0x1010;
        cpu.length = 2;

        JCode code = new JCode();
        code.setCpu(cpu);
        code.setAddress(0x1000);
        code.update(false);

        cpu.pc = 0x1020;
        code.update(false);

        assertFalse(code.isHighlighted(0x1010));
        assertTrue(code.isHighlighted(0x1020));
        assertTrue(code.isHighlighted(0x1021));
        assertFalse(code.isHighlighted(0x1022));
    }

    @Test
    public void testFollowsPcWhenItLeavesVisibleWindow() throws Exception
    {
        StubCpu cpu = new StubCpu();
        cpu.pc = 0x1000;
        cpu.length = 1;

        JCode code = new JCode();
        code.setCpu(cpu);
        code.setAddress(0x1000);
        code.update(false);

        cpu.pc = 0x2000;
        code.update(false);

        assertEquals("2000", code.getAddressLabelText(0));
        assertTrue(code.isHighlighted(0x2000));
    }

    private static final class StubCpu implements iCPU
    {
        int pc;
        int length = 1;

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
            return length;
        }

        @Override
        public int code(int address)
        {
            return 0x90;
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
