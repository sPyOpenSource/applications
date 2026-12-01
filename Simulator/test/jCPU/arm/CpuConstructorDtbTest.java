package jCPU.arm;

import org.junit.Test;
import static org.junit.Assert.*;

/** Verifies the constructor maps RAM before Pi2BootParams.install() writes
 *  the DTB to 0x02000000. Before the fix RAM was unmapped there and
 *  constructing a CPU threw BusErrorException. */
public class CpuConstructorDtbTest
{
    @Test
    public void testConstructorMapsDtbAddress() throws Exception
    {
        // new CPU() runs Pi2BootParams.install() which writes DTB to 0x02000000.
        // Before the fix, RAM was unmapped there and this threw BusErrorException.
        CPU cpu = new CPU();
        VirtualMemorySpace vm = cpu.getVirtualMemorySpace();
        assertEquals("DTB magic must be written at DTB_ADDRESS",
            0xD00DFEED, vm.readInt(Pi2BootParams.DTB_ADDRESS, false, true));
        assertEquals(Pi2BootParams.DTB_ADDRESS, cpu.readRegister(2));
    }
}
