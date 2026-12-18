package jCPU.x86;

import java.io.*;

/**
 * IDE/ATAPI CDROM device.
 *
 * <p>An ATAPI (packet) device responds to IDENTIFY PACKET DEVICE
 * (0xA0) and accepts PACKET commands (also opcode 0xA0 with the
 * feature register set appropriately).  Sector reads are served from
 * the backing image file if one was provided (raw sector access, no
 * ISO9660/El Torito parsing yet).</p>
 */
public class X86IdeCdrom extends X86IdeDevice
{
    public X86IdeCdrom(String model, int sectorCount, String imagePath)
            throws IOException
    {
        super(model, sectorCount, true, imagePath);
    }

    @Override
    public void writeSector(int lba, byte[] buf)
    {
        // CDROM is read-only.
    }
}
