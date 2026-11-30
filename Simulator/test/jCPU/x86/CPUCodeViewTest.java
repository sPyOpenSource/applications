package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class CPUCodeViewTest
{
    @Test
    public void testCodeReadsLiveSimulatedMemory() throws Exception
    {
        CPU cpu = new CPU();
        try {
            int address = 0x01120000;
            cpu.getCore().writeMem8(address, 0x5A);

            assertEquals(0x5A, cpu.code(address));
            assertEquals(cpu.getCore().getMemSize(), cpu.getCodeSize());
            assertEquals(0, cpu.code(-1));
            assertEquals(0, cpu.code(cpu.getCodeSize()));
        } finally {
            cpu.stopSimulation();
        }
    }
}
