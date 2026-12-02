package jCPU.x86;

import jCPU.iCPU;
import org.junit.Test;
import static org.junit.Assert.*;

public class StepOverSupportTest
{
    @Test
    public void testX86ReportsNoStepOverSupport() throws Exception
    {
        CPU cpu = new CPU();
        try {
            assertFalse(cpu.supportsStepOver());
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
