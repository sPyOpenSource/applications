package jCPU.x86;

import java.io.*;

/**
 * IDE/ATA hard disk device backed by a raw sector image file.
 *
 * <p>The image is a flat file of {@code sectorCount * 512} bytes.  If the
 * file does not exist it is created and zero-filled on first access.  If no
 * image path is given the device is purely virtual (all reads return zero,
 * writes are silently discarded).</p>
 */
public final class X86IdeHardDrive extends X86IdeDevice
{
    public X86IdeHardDrive(String model, int sectorCount, String imagePath)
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
