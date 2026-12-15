package jCPU.x86;

import java.io.*;

/**
 * PC floppy disk drive backed by a raw sector image file.
 *
 * <p>The image is a flat file of {@code sectorCount * 512} bytes, read and
 * written one sector at a time.  A 1.44 MB floppy uses 2880 sectors.  This is
 * the device the BIOS reads the boot sector from when booting from floppy
 * (drive {@code 0x00}).</p>
 */
public final class X86FloppyDrive extends X86IdeDevice
{
    public X86FloppyDrive(String model, int sectorCount, String imagePath)
            throws IOException
    {
        super(model, sectorCount, false, imagePath);

        // Pre-create / zero-fill the image file so the size is stable.
        if (image != null)
        {
            image.setLength((long) sectorCount * SECTOR_SIZE);
        }
    }
}
