package jCPU.x86;

import static org.junit.Assert.*;

import java.io.File;
import java.util.Arrays;

import org.junit.Test;

/**
 * X86IdeHardDrive and X86FloppyDrive with disk images of 4 GiB and more,
 * whose size in bytes does not fit in an int.  The image files are sparse,
 * so they take almost no space on disk.
 */
public class X86IdeHardDriveTest
{
    /** 5 GiB in 512-byte sectors; 5 GiB taken modulo 2^32 is 1 GiB. */
    private static final int SECTORS_5_GIB = 10 * 1024 * 1024;

    private static File tempImage() throws Exception
    {
        File f = File.createTempFile("x86-disk", ".img");
        f.deleteOnExit();
        return f;
    }

    @Test
    public void testHardDriveImageOver4GiBKeepsItsSize() throws Exception
    {
        File img = tempImage();
        X86IdeHardDrive hd = new X86IdeHardDrive("HD", SECTORS_5_GIB, img.getPath());
        try {
            assertEquals(5L << 30, img.length());
        } finally {
            hd.close();
        }
    }

    @Test
    public void testHardDriveLastSectorOver4GiB() throws Exception
    {
        File img = tempImage();
        byte[] data = new byte[512];
        Arrays.fill(data, (byte) 0x5A);
        X86IdeHardDrive hd = new X86IdeHardDrive("HD", SECTORS_5_GIB, img.getPath());
        hd.writeSector(SECTORS_5_GIB - 1, data);
        hd.close();

        // Opening the image again must not cut it short.
        hd = new X86IdeHardDrive("HD", SECTORS_5_GIB, img.getPath());
        try {
            byte[] back = new byte[512];
            hd.readSector(SECTORS_5_GIB - 1, back);
            assertArrayEquals(data, back);
        } finally {
            hd.close();
        }
    }

    @Test
    public void testFloppyDriveImageOver4GiBKeepsItsSize() throws Exception
    {
        File img = tempImage();
        X86FloppyDrive fd = new X86FloppyDrive("FD", SECTORS_5_GIB, img.getPath());
        try {
            assertEquals(5L << 30, img.length());
        } finally {
            fd.close();
        }
    }
}
