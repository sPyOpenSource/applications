package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class X86DisassemblerTest
{
    private static final int START = 0x1000;

    private static CPU cpuWith(int... code) throws Exception
    {
        CPU cpu = new CPU();
        X86Core core = cpu.getCore();
        for (int i = 0; i < code.length; i++) {
            core.writeMem8(START + i, code[i]);
        }
        cpu.setPC(START);
        return cpu;
    }

    @Test
    public void testGetDecodeAtDoesNotThrowOnRealMemory() throws Exception
    {
        // 55 8B EC = push ebp; mov ebp, esp
        CPU cpu = cpuWith(0x55, 0x8B, 0xEC);
        String decode = cpu.getDecodeAt(START);
        assertNotNull("getDecodeAt must return a non-null string", decode);
        assertFalse("getDecodeAt must not return an empty string", decode.isEmpty());
        cpu.stopSimulation();
    }

    @Test
    public void testGetDecodeAtShowsOpcodeByte() throws Exception
    {
        // 90 = NOP
        CPU cpu = cpuWith(0x90);
        String decode = cpu.getDecodeAt(START);
        assertTrue("decode should contain the opcode 90", decode.contains("90"));
        cpu.stopSimulation();
    }

    @Test
    public void testGetLengthAtWorksWithRealMemory() throws Exception
    {
        CPU cpu = cpuWith(0x90, 0x90);
        int len = cpu.getLengthAt(START);
        assertEquals("NOP is one byte", 1, len);
        cpu.stopSimulation();
    }
}
