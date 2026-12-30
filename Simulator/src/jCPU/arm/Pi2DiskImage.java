package jCPU.arm;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads a raw Raspberry Pi SD card image and extracts {@code kernel7.img} from
 * the FAT boot partition.
 *
 * <p>Supports unpartitioned (superfloppy) FAT images, MBR-partitioned images
 * with a FAT partition, and GPT images with a FAT partition. The kernel file
 * is looked for in the root directory and in {@code /boot}.</p>
 */
public final class Pi2DiskImage implements AutoCloseable {
    public static final int SECTOR_SIZE = 512;
    public static final String KERNEL7_NAME = "kernel7.img";

    private final FatFileSystem.SectorReader reader;
    private final long length;
    private final RandomAccessFile file;

    /** Opens a disk image file for sector-level reading (without loading it all into memory). */
    public Pi2DiskImage(String path) throws IOException {
        RandomAccessFile f = new RandomAccessFile(path, "r");
        this.file = f;
        this.length = f.length();
        this.reader = lba -> {
            long offset = (long) lba * SECTOR_SIZE;
            if (lba < 0 || offset >= length) return null;
            byte[] out = new byte[SECTOR_SIZE];
            int available = (int) Math.min(SECTOR_SIZE, length - offset);
            try {
                f.seek(offset);
                int read = 0;
                while (read < available) {
                    int n = f.read(out, read, available - read);
                    if (n < 0) break;
                    read += n;
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            return out;
        };
    }

    /** Wraps in-memory disk image bytes. */
    public Pi2DiskImage(byte[] diskImage) {
        if (diskImage == null) throw new IllegalArgumentException("diskImage");
        this.file = null;
        final byte[] data = diskImage;
        this.length = data.length;
        this.reader = lba -> {
            if (lba < 0) return null;
            long offset = (long) lba * SECTOR_SIZE;
            if (offset >= data.length) return null;
            byte[] out = new byte[SECTOR_SIZE];
            int available = (int) Math.min(SECTOR_SIZE, data.length - offset);
            System.arraycopy(data, (int) offset, out, 0, available);
            return out;
        };
    }

    /**
     * Extracts {@code kernel7.img} from this disk image.
     *
     * @return the kernel bytes, or null if no FAT partition with kernel7.img was found
     */
    public byte[] findKernel7Image() {
        if (length < SECTOR_SIZE) return null;

        /* Unpartitioned image: the FAT boot sector is at LBA 0. */
        byte[] kernel = findKernelInFat(0);
        if (kernel != null) return kernel;

        for (int lba : candidatePartitionLbas()) {
            kernel = findKernelInFat(lba);
            if (kernel != null) return kernel;
        }
        return null;
    }

    /** Like {@link #findKernel7Image()}, but throws if kernel7.img is absent. */
    public byte[] readKernel7Image() throws IOException {
        byte[] kernel = findKernel7Image();
        if (kernel == null) {
            throw new IOException("kernel7.img not found in disk image");
        }
        return kernel;
    }

    /** True if the image is partitioned or FAT-formatted (even if it has no kernel). */
    public boolean isDiskImage() {
        if (length < SECTOR_SIZE) return false;
        if (looksLikeFatBootSector(0)) return true;
        if (looksLikeMbr()) return true;
        return looksLikeGpt();
    }

    @Override
    public void close() throws IOException {
        if (file != null) file.close();
    }

    /** Static convenience: extracts kernel7.img from raw disk image bytes, or returns null. */
    public static byte[] findKernel7Image(byte[] diskImage) {
        if (diskImage == null) return null;
        try (Pi2DiskImage image = new Pi2DiskImage(diskImage)) {
            return image.findKernel7Image();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Static convenience: extracts kernel7.img from raw disk image bytes. */
    public static byte[] readKernel7Image(byte[] diskImage) throws IOException {
        byte[] kernel = findKernel7Image(diskImage);
        if (kernel == null) {
            throw new IOException("kernel7.img not found in disk image");
        }
        return kernel;
    }

    /** Static convenience: extracts kernel7.img from a disk image file. */
    public static byte[] readKernel7Image(String path) throws IOException {
        try (Pi2DiskImage image = new Pi2DiskImage(path)) {
            return image.readKernel7Image();
        }
    }

    /** Returns true if the path points to a disk image containing kernel7.img. */
    public static boolean containsKernel7(String path) throws IOException {
        try (Pi2DiskImage image = new Pi2DiskImage(path)) {
            return image.findKernel7Image() != null;
        }
    }

    /** True if the bytes look like a partitioned or FAT-formatted disk image. */
    public static boolean isDiskImage(byte[] diskImage) {
        if (diskImage == null) return false;
        try (Pi2DiskImage image = new Pi2DiskImage(diskImage)) {
            return image.isDiskImage();
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private byte[] findKernelInFat(int lba) {
        FatFileSystem fat = new FatFileSystem(reader);
        if (!fat.mount(lba)) return null;

        FatFileSystem.FileEntry entry = fat.findFile(KERNEL7_NAME);
        if (entry == null) entry = fat.findFile("boot/" + KERNEL7_NAME);
        if (entry == null) entry = fat.findFile("boot/firmware/" + KERNEL7_NAME);
        if (entry == null || entry.directory || entry.size <= 0) return null;
        return fat.readFile(entry);
    }

    private List<Integer> candidatePartitionLbas() {
        Set<Integer> result = new LinkedHashSet<>();

        /* GPT: primary header at LBA 1. Try its partition entries first. */
        if (looksLikeGpt()) {
            addGptPartitions(result);
        }

        /* MBR partition table (also present as a protective MBR on GPT disks). */
        if (length >= SECTOR_SIZE) {
            byte[] mbr = reader.readSector(0);
            if (mbr != null) {
                int entries = 446;
                List<Integer> active = new ArrayList<>();
                List<Integer> fat = new ArrayList<>();
                List<Integer> other = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    int off = entries + i * 16;
                    int status = mbr[off] & 0xFF;
                    int type = mbr[off + 4] & 0xFF;
                    int start = u32(mbr, off + 8);
                    if (type == 0 || start <= 0) continue;
                    if (type == 0xEE) continue; // protective MBR, real entries are in GPT
                    if (status == 0x80) {
                        active.add(start);
                    } else if (isFatPartitionType(type)) {
                        fat.add(start);
                    } else {
                        other.add(start);
                    }
                }
                result.addAll(active);
                result.addAll(fat);
                result.addAll(other);
            }
        }

        /* As a last resort, some tools create an image with a boot sector at
         * LBA 63 or another small offset without filling in the partition table. */
        for (int lba = 1; lba <= 64; lba++) {
            if (looksLikeFatBootSector(lba)) result.add(lba);
        }
        return new ArrayList<>(result);
    }

    private void addGptPartitions(Set<Integer> result) {
        byte[] header = sector(1);
        if (header == null) return;
        long entryLba = u64(header, 72);
        int entryCount = u32(header, 80);
        int entrySize = u32(header, 84);
        if (entryLba < 0 || entryLba > Integer.MAX_VALUE || entryCount <= 0 || entrySize < 128 || entrySize > 4096) {
            return;
        }
        int sectorsNeeded = (int) (((long) entryCount * entrySize + SECTOR_SIZE - 1) / SECTOR_SIZE);
        for (int s = 0; s < sectorsNeeded && s < 1024; s++) {
            byte[] sector = sector((int) entryLba + s);
            if (sector == null) break;
            for (int off = 0; off + entrySize <= SECTOR_SIZE; off += entrySize) {
                boolean empty = true;
                for (int i = 0; i < 16; i++) {
                    if (sector[off + i] != 0) { empty = false; break; }
                }
                if (empty) continue;
                long firstLba = u64(sector, off + 32);
                if (firstLba > 0 && firstLba <= Integer.MAX_VALUE) {
                    result.add((int) firstLba);
                }
            }
        }
    }

    private static boolean isFatPartitionType(int type) {
        return type == 0x01 || type == 0x04 || type == 0x06
                || type == 0x0B || type == 0x0C || type == 0x0E
                || type == 0xEF;
    }

    private boolean looksLikeMbr() {
        byte[] mbr = sector(0);
        if (mbr == null) return false;
        if ((mbr[510] & 0xFF) != 0x55 || (mbr[511] & 0xFF) != 0xAA) return false;
        for (int i = 0; i < 4; i++) {
            int off = 446 + i * 16;
            int type = mbr[off + 4] & 0xFF;
            int start = u32(mbr, off + 8);
            if (type != 0 && start > 0) return true;
        }
        return false;
    }

    private boolean looksLikeGpt() {
        byte[] header = sector(1);
        return header != null
                && header[0] == 'E' && header[1] == 'F' && header[2] == 'I' && header[3] == ' '
                && header[4] == 'P' && header[5] == 'A' && header[6] == 'R' && header[7] == 'T';
    }

    private boolean looksLikeFatBootSector(int lba) {
        FatFileSystem fat = new FatFileSystem(reader);
        return fat.mount(lba);
    }

    private byte[] sector(int lba) {
        if (lba < 0) return null;
        long offset = (long) lba * SECTOR_SIZE;
        if (offset + SECTOR_SIZE > length) return null;
        return reader.readSector(lba);
    }

    private static int u32(byte[] buf, int off) {
        return (buf[off] & 0xFF)
                | ((buf[off + 1] & 0xFF) << 8)
                | ((buf[off + 2] & 0xFF) << 16)
                | ((buf[off + 3] & 0xFF) << 24);
    }

    private static long u64(byte[] buf, int off) {
        return (u32(buf, off) & 0xFFFFFFFFL)
                | ((long) (u32(buf, off + 4) & 0xFFFFFFFFL) << 32);
    }

}
