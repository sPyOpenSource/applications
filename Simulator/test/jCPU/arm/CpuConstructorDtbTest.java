package jCPU.arm;

import org.junit.Test;
import static org.junit.Assert.*;

public class CpuConstructorDtbTest
{
    @Test
    public void testConstructorDoesNotThrow() throws Exception
    {
        // new CPU() maps 1 GiB of RAM so Pi2BootParams.install() (called by
        // Pi2Loader.loadImage) can write the DTB at 0x02000000 without a
        // BusErrorException.
        CPU cpu = new CPU();
        cpu.stopSimulation();
    }

    @Test
    public void testLoadImageWritesDtb() throws Exception
    {
        CPU cpu = Pi2Loader.loadImage(new byte[4]);
        VirtualMemorySpace vm = cpu.getVirtualMemorySpace();
        assertEquals("DTB magic must be written at DTB_ADDRESS",
                0xD00DFEED, vm.readInt(Pi2BootParams.DTB_ADDRESS, false, true));
        assertEquals(Pi2BootParams.DTB_ADDRESS, cpu.readRegister(2));
        cpu.stopSimulation();
    }
}
