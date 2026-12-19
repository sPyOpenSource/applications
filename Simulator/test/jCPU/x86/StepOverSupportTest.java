package jCPU.x86;

import jCPU.iCPU;
import org.junit.Test;
import static org.junit.Assert.*;

public class StepOverSupportTest
{
    @Test
    public void testX86SupportsStepOver() throws Exception
    {
        CPU cpu = new CPU();
        try {
            assertTrue(cpu.supportsStepOver());
        } finally {
            cpu.stopSimulation();
        }
    }

    @Test
    public void testCpuDefaultsToStepOverSupport()
    {
        assertTrue(new DefaultCpu().supportsStepOver());
    }

    private static final class DefaultCpu implements iCPU
    {
        @Override
        public int step()
        {
            return 0;
        }

        @Override
        public void go(int address)
        {
        }

        @Override
        public String getDecodeAt(int address)
        {
            return "";
        }
    }
}
