package jCPU.x86;

import static org.junit.Assert.*;

import java.io.File;
import java.util.Arrays;

import org.junit.Test;

/**
 * Sector access of the image-backed devices: hard drive, floppy and CDROM,
 * with and without a backing image.
 */
public class X86IdeDeviceTest
{
    private static final int SECTORS = 16;

    private static File tempImage() throws Exception
    {
        File f = File.createTempFile("x86-device", ".img");
        f.deleteOnExit();
        return f;
    }

    private static byte[] sector(int value)
    {
        byte[] b = new byte[X86IdeDevice.SECTOR_SIZE];
        Arrays.fill(b, (byte) value);
        return b;
    }

    private static void assertRoundTrip(X86IdeDevice dev) throws Exception
    {
        try {
            dev.writeSector(3, sector(0x33));
            dev.writeSector(SECTORS - 1, sector(0x77));
            byte[] back = sector(0x11);
            dev.readSector(3, back);
            assertArrayEquals(sector(0x33), back);
            dev.readSector(SECTORS - 1, back);
            assertArrayEquals(sector(0x77), back);
            dev.readSector(0, back);
            assertArrayEquals("unwritten sector", sector(0), back);
        } finally {
            dev.close();
        }
    }

    @Test
    public void testHardDriveWritesAndReadsSectors() throws Exception
    {
        assertRoundTrip(new X86IdeHardDrive("HD", SECTORS, tempImage().getPath()));
    }

    @Test
    public void testFloppyDriveWritesAndReadsSectors() throws Exception
    {
        assertRoundTrip(new X86FloppyDrive("FD", SECTORS, tempImage().getPath()));
    }

    @Test
    public void testImageIsSizedToTheSectorCount() throws Exception
    {
        File img = tempImage();
        new X86IdeHardDrive("HD", SECTORS, img.getPath()).close();
        assertEquals(SECTORS * X86IdeDevice.SECTOR_SIZE, img.length());
    }

    @Test
    public void testCdromIsReadOnly() throws Exception
    {
        File img = tempImage();
        X86IdeHardDrive hd = new X86IdeHardDrive("HD", SECTORS, img.getPath());
        hd.writeSector(2, sector(0x22));
        hd.close();

        X86IdeCdrom cd = new X86IdeCdrom("CD", SECTORS, img.getPath());
        try {
            assertTrue(cd.isAtapi());
            cd.writeSector(2, sector(0x55));
            byte[] back = new byte[X86IdeDevice.SECTOR_SIZE];
            cd.readSector(2, back);
            assertArrayEquals(sector(0x22), back);
        } finally {
            cd.close();
        }
    }

    @Test
    public void testReadBeyondTheImageGivesZeros() throws Exception
    {
        X86IdeCdrom cd = new X86IdeCdrom("CD", SECTORS, tempImage().getPath());
        try {
            byte[] back = sector(0x11);
            cd.readSector(100, back);
            assertArrayEquals(sector(0), back);
        } finally {
            cd.close();
        }
    }

    @Test
    public void testWithoutImageReadsZerosAndDiscardsWrites() throws Exception
    {
        X86IdeDevice[] devices = {
            new X86IdeHardDrive("HD", SECTORS, null),
            new X86FloppyDrive("FD", SECTORS, null),
            new X86IdeCdrom("CD", SECTORS, null),
        };
        for (X86IdeDevice dev : devices) {
            dev.writeSector(1, sector(0x44));
            byte[] back = sector(0x11);
            dev.readSector(1, back);
            assertArrayEquals(dev.getModel(), sector(0), back);
            dev.close();
        }
    }
}
