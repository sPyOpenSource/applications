package jCPU.x86;

import static org.junit.Assert.*;

import java.util.Arrays;

import org.junit.Test;

/**
 * X86FatFileSystem on a small FAT12 volume built in memory: a boot sector,
 * one FAT sector, one root directory sector (16 entries) and data sectors.
 */
public class X86FatFileSystemTest
{
    private static final int SECTORS = 64;
    private static final int ROOT_DIR = 2;

    private static byte[][] volume(byte[]... rootEntries)
    {
        byte[][] sectors = new byte[SECTORS][512];
        byte[] bs = sectors[0];
        bs[12] = 2;                     // 512 bytes per sector
        bs[13] = 1;                     // sectors per cluster
        bs[14] = 1;                     // reserved sectors
        bs[16] = 1;                     // FATs
        bs[17] = 16;                    // root directory entries
        bs[19] = SECTORS;               // total sectors
        bs[21] = (byte) 0xF8;           // media descriptor
        bs[22] = 1;                     // sectors per FAT
        for (int i = 0; i < rootEntries.length; i++) {
            System.arraycopy(rootEntries[i], 0, sectors[ROOT_DIR], 32 * i, 32);
        }
        return sectors;
    }

    /** A directory entry for a file; name83 is the padded 8.3 name, e.g. "HELLO   TXT". */
    private static byte[] entry(String name83, int size)
    {
        byte[] e = new byte[32];
        for (int i = 0; i < 11; i++) {
            e[i] = (byte) name83.charAt(i);
        }
        e[11] = 0x20;                   // archive
        e[26] = 2;                      // first cluster
        e[28] = (byte) size;
        return e;
    }

    private static X86FatFileSystem mount(byte[][] sectors)
    {
        X86FatFileSystem fs = new X86FatFileSystem(lba -> sectors[lba]);
        assertTrue(fs.mount(0));
        assertEquals(12, fs.getFatType());
        return fs;
    }

    @Test
    public void testListRootSkipsDeletedEntries()
    {
        byte[] deleted = entry("XOLD    TXT", 5);
        deleted[0] = (byte) 0xE5;       // first byte 0xE5 marks a deleted entry
        X86FatFileSystem fs = mount(volume(deleted, entry("HELLO   TXT", 12)));

        assertEquals(Arrays.asList("HELLO.TXT 12"), fs.listRoot());
    }

    @Test
    public void testFindFileAfterDeletedEntry()
    {
        byte[] deleted = entry("XELLO   TXT", 5);
        deleted[0] = (byte) 0xE5;
        X86FatFileSystem fs = mount(volume(deleted, entry("HELLO   TXT", 12)));

        X86FatFileSystem.FileEntry file = fs.findFile("HELLO.TXT");
        assertNotNull(file);
        assertEquals(12, file.size);
    }
}
