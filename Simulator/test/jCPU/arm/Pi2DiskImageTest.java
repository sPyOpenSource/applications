package jCPU.arm;

import static org.junit.Assert.*;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class Pi2DiskImageTest {
    private static final int KERNEL_SIZE = 600;

    @Test
    public void testExtractsKernelFromUnpartitionedFat12Image() throws Exception {
        byte[] disk = buildFat12Volume(0);
        byte[] kernel = Pi2DiskImage.findKernel7Image(disk);
        assertNotNull(kernel);
        assertArrayEquals(buildKernel(), kernel);

        Path tmp = Files.createTempFile("pi2-disk-", ".img");
        try {
            Files.write(tmp, disk);
            CPU cpu = Pi2.loadDiskImage(tmp.toString());
            assertKernelLoaded(cpu);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Test
    public void testLoadImageAcceptsDiskImage() throws Exception {
        byte[] disk = buildFat12Volume(0);
        CPU cpu = Pi2.loadImage(disk);
        assertKernelLoaded(cpu);
    }

    @Test
    public void testExtractsKernelFromMbrPartitionedImage() throws Exception {
        // FAT volume starts at LBA 2048, like a real Raspberry Pi SD image.
        byte[] disk = buildFat12Volume(2048);
        writeMbr(disk, 2048, 100);
        byte[] kernel = Pi2DiskImage.findKernel7Image(disk);
        assertNotNull(kernel);
        assertArrayEquals(buildKernel(), kernel);
    }

    @Test
    public void testExtractsKernelFromGptPartitionedImage() throws Exception {
        byte[] disk = buildFat12Volume(2048);
        writeGpt(disk, 2048);
        byte[] kernel = Pi2DiskImage.findKernel7Image(disk);
        assertNotNull(kernel);
        assertArrayEquals(buildKernel(), kernel);
    }

    @Test
    public void testExtractsKernelFromFat32Image() throws Exception {
        byte[] disk = buildFat32Disk();
        byte[] kernel = Pi2DiskImage.findKernel7Image(disk);
        assertNotNull(kernel);
        assertArrayEquals(buildKernel(), kernel);
    }

    @Test
    public void testMissingKernelReportsError() throws Exception {
        byte[] disk = buildFat12Volume(0);
        // Wipe the directory entry name so KERNEL7.IMG no longer matches.
        int rootSector = 2 * 512;
        disk[rootSector] = 'X';
        assertNull(Pi2DiskImage.findKernel7Image(disk));
        try {
            Pi2DiskImage.readKernel7Image(disk);
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("kernel7.img"));
        }
    }

    private static void assertKernelLoaded(CPU cpu) {
        VirtualMemorySpace vm = cpu.getVirtualMemorySpace();
        byte[] expected = buildKernel();
        for (int i = 0; i < expected.length; i++) {
            assertEquals("byte at " + i, expected[i], vm.read(Pi2MemoryMap.RAM_BASE + i));
        }
    }

    private static byte[] buildKernel() {
        byte[] kernel = new byte[KERNEL_SIZE];
        for (int i = 0; i < kernel.length; i++) kernel[i] = (byte) (i * 7 + 3);
        return kernel;
    }

    /** Builds a minimal FAT12 image with a two-cluster KERNEL7.IMG file. */
    private static byte[] buildFat12Volume(int fatLba) {
        int totalSectors = 100;
        byte[] image = new byte[(fatLba + totalSectors) * 512];
        int off = fatLba * 512;

        image[off + 0] = (byte) 0xEB;
        image[off + 1] = 0x3C;
        image[off + 2] = (byte) 0x90;
        put16(image, off + 11, 512);   // bytes per sector
        image[off + 13] = 1;           // sectors per cluster
        put16(image, off + 14, 1);     // reserved sectors
        image[off + 16] = 1;           // FAT count
        put16(image, off + 17, 16);    // root entries
        put16(image, off + 19, totalSectors);
        image[off + 21] = (byte) 0xF8; // media descriptor
        put16(image, off + 22, 1);     // sectors per FAT
        image[off + 510] = 0x55;
        image[off + 511] = (byte) 0xAA;

        // FAT: cluster 0/1 reserved markers, then 2 -> 3 -> EOC.
        int fat = off + 512;
        image[fat + 0] = (byte) 0xF8;
        image[fat + 1] = (byte) 0xFF;
        image[fat + 2] = (byte) 0xFF;
        image[fat + 3] = 0x03;
        image[fat + 4] = (byte) 0xF0;
        image[fat + 5] = (byte) 0xFF;

        int root = off + 1024;
        byte[] name = "KERNEL7 IMG".getBytes();
        System.arraycopy(name, 0, image, root, 11);
        image[root + 11] = 0x20;      // archive
        put16(image, root + 26, 2);   // start cluster
        put32(image, root + 28, KERNEL_SIZE);

        byte[] kernel = buildKernel();
        System.arraycopy(kernel, 0, image, off + 3 * 512, 512);
        System.arraycopy(kernel, 512, image, off + 4 * 512, KERNEL_SIZE - 512);
        return image;
    }

    /** Builds a minimal FAT32 volume with root directory in cluster 2. */
    private static byte[] buildFat32Disk() {
        int totalSectors = 100;
        byte[] image = new byte[totalSectors * 512];

        put16(image, 11, 512);
        image[13] = 1;                // sectors per cluster
        put16(image, 14, 32);         // reserved sectors
        image[16] = 1;                // FAT count
        put16(image, 17, 0);          // root entries
        put16(image, 19, 0);          // total sectors 16
        image[21] = (byte) 0xF8;
        put16(image, 22, 0);          // sectors per FAT 16
        put32(image, 32, totalSectors);
        put32(image, 36, 8);          // sectors per FAT 32
        put32(image, 44, 2);          // root directory cluster
        image[510] = 0x55;
        image[511] = (byte) 0xAA;

        int fat = 32 * 512;
        put32(image, fat + 0, 0x0FFFFFF8);
        put32(image, fat + 4, 0x0FFFFFFF);
        put32(image, fat + 8, 0x0FFFFFFF); // cluster 2: end of root directory
        put32(image, fat + 12, 4);         // cluster 3 -> 4
        put32(image, fat + 16, 0x0FFFFFFF); // cluster 4: end of file

        int root = 40 * 512; // cluster 2 (data starts at sector 40)
        byte[] name = "KERNEL7 IMG".getBytes();
        System.arraycopy(name, 0, image, root, 11);
        image[root + 11] = 0x20;
        put16(image, root + 20, 0);    // high word of first cluster
        put16(image, root + 26, 3);    // low word of first cluster
        put32(image, root + 28, KERNEL_SIZE);

        byte[] kernel = buildKernel();
        System.arraycopy(kernel, 0, image, 41 * 512, 512); // cluster 3
        System.arraycopy(kernel, 512, image, 42 * 512, KERNEL_SIZE - 512); // cluster 4
        return image;
    }

    private static void writeMbr(byte[] image, int startLba, int sectorCount) {
        int m = 446;
        image[m] = (byte) 0x80;
        image[m + 4] = 0x0C;
        put32(image, m + 8, startLba);
        put32(image, m + 12, sectorCount);
        image[510] = 0x55;
        image[511] = (byte) 0xAA;
    }

    private static void writeGpt(byte[] image, int startLba) {
        int totalSectors = image.length / 512;
        // Protective MBR entry with type 0xEE.
        int m = 446;
        image[m + 4] = (byte) 0xEE;
        put32(image, m + 8, 1);
        put32(image, m + 12, totalSectors - 1);
        image[510] = 0x55;
        image[511] = (byte) 0xAA;

        int header = 512;
        byte[] signature = "EFI PART".getBytes();
        System.arraycopy(signature, 0, image, header, 8);
        put32(image, header + 72, 2);   // partition entry LBA
        put32(image, header + 80, 4);   // entry count
        put32(image, header + 84, 128); // entry size

        int entry = 2 * 512;
        image[entry] = 0x01; // non-empty partition type
        put32(image, entry + 32, startLba);
    }

    private static void put16(byte[] buf, int off, int value) {
        buf[off] = (byte) value;
        buf[off + 1] = (byte) (value >> 8);
    }

    private static void put32(byte[] buf, int off, int value) {
        buf[off] = (byte) value;
        buf[off + 1] = (byte) (value >> 8);
        buf[off + 2] = (byte) (value >> 16);
        buf[off + 3] = (byte) (value >> 24);
    }
}
