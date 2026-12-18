package jCPU.x86;

import java.io.File;
import java.io.RandomAccessFile;
import org.junit.Test;
import static org.junit.Assert.*;

public class X86IdeControllerTest
{
    /**
     * The built-in guest image reads CHS geometry from non-standard IDENTIFY
     * words.  A zero head/sector value made bioide divide by zero.  Every word
     * is now usable, so any compiled offset produces a valid geometry.
     */
    @Test
    public void testIdentifyProvidesUsableChsGeometry() throws Exception {
        X86IdeHardDrive drive = new X86IdeHardDrive("test disk", 1048576, null);
        X86IdeController ide = new X86IdeController();
        ide.setMaster(drive);
        try {
            ide.write(0x1F6, (byte) 0x00); // select master
            ide.write(0x1F7, (byte) 0xEC); // IDENTIFY DEVICE

            byte[] id = new byte[X86IdeDevice.SECTOR_SIZE];
            for (int i = 0; i < id.length; i++) {
                id[i] = ide.read(0x1F0);
            }

            for (int word = 0; word < 256; word++) {
                assertEquals("IDENTIFY word " + word + " must be usable",
                        16, word(id, word));
            }
        } finally {
            drive.close();
        }
    }

    /**
     * CHS sector numbers are 1-based.  Reading CHS 0/0/1 must return LBA 0,
     * not LBA 1, or the guest reads the wrong MBR and aborts partition setup.
     */
    @Test
    public void testChsSectorOneReadsLbaZero() throws Exception {
        File image = File.createTempFile("x86ide-chs", ".img");
        image.deleteOnExit();
        try (RandomAccessFile f = new RandomAccessFile(image, "rw")) {
            f.setLength(2 * X86IdeDevice.SECTOR_SIZE);
            f.seek(0);
            f.write(0xAA);
            f.seek(X86IdeDevice.SECTOR_SIZE);
            f.write(0xBB);
        }

        X86IdeHardDrive drive = new X86IdeHardDrive("test disk", 2, image.getPath());
        X86IdeController ide = new X86IdeController();
        ide.setMaster(drive);
        try {
            // Select master and issue IDENTIFY so the controller learns CHS
            // geometry from our IDENTIFY block.
            ide.write(0x1F6, (byte) 0x00);
            ide.write(0x1F7, (byte) 0xEC);
            for (int i = 0; i < X86IdeDevice.SECTOR_SIZE; i++) {
                ide.read(0x1F0);
            }

            ide.write(0x1F6, (byte) 0xA0); // CHS mode, head 0, master
            ide.write(0x1F2, (byte) 1);    // one sector
            ide.write(0x1F3, (byte) 1);    // sector 1 (1-based)
            ide.write(0x1F4, (byte) 0);    // cylinder low
            ide.write(0x1F5, (byte) 0);    // cylinder high
            ide.write(0x1F7, (byte) 0x20); // READ SECTORS

            assertEquals(0xAA, ide.read(0x1F0) & 0xFF);
        } finally {
            drive.close();
        }
    }

    private static int word(byte[] id, int index) {
        int offset = index * 2;
        return (id[offset] & 0xFF) | ((id[offset + 1] & 0xFF) << 8);
    }
}
