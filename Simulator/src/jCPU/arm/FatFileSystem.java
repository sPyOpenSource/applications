package jCPU.arm;

import java.util.ArrayList;
import java.util.List;

/**
 * Read-only FAT12 / FAT16 / FAT32 filesystem reader used to boot an ARM board
 * from a disk image (for example a Raspberry Pi SD card image containing
 * {@code kernel7.img}).
 *
 * <p>Sectors are supplied by a {@link SectorReader}; the filesystem therefore
 * does not depend on a host file and can sit on a partition at an arbitrary
 * LBA offset inside a raw disk image.</p>
 */
public final class FatFileSystem {
    /** Supplies one 512-byte sector by absolute LBA, or null past end of disk. */
    public interface SectorReader {
        byte[] readSector(int lba);
    }

    public static final int SECTOR_SIZE = 512;

    private final SectorReader reader;

    private int bytesPerSector;
    private int sectorsPerCluster;
    private int reservedSectors;
    private int fatCount;
    private int rootEntryCount;
    private int totalSectors16;
    private int fatSize16;
    private int totalSectors32;
    private int fatSize32;

    private int fatType;          // 12, 16, or 32
    private int fatOffset;        // LBA of first FAT
    private int rootDirOffset;    // LBA of root directory (FAT12/16)
    private int rootDirCluster;   // cluster of root directory (FAT32)
    private int dataRegionOffset; // LBA of data region
    private int totalSectors;
    private int maxCluster;

    private boolean mounted;

    public FatFileSystem(SectorReader reader) {
        this.reader = reader;
    }

    /** Mount the filesystem whose boot sector is at {@code lba}. */
    public boolean mount(int lba) {
        mounted = false;
        if (lba < 0) return false;
        byte[] bs = reader.readSector(lba);
        if (bs == null || bs.length < SECTOR_SIZE) return false;

        bytesPerSector = u16(bs, 11);
        sectorsPerCluster = bs[13] & 0xFF;
        reservedSectors = u16(bs, 14);
        fatCount = bs[16] & 0xFF;
        rootEntryCount = u16(bs, 17);
        totalSectors16 = u16(bs, 19);
        fatSize16 = u16(bs, 22);
        totalSectors32 = u32(bs, 32);
        fatSize32 = u32(bs, 36);
        rootDirCluster = u32(bs, 44);

        if (bytesPerSector != SECTOR_SIZE) return false;
        if (sectorsPerCluster == 0 || (sectorsPerCluster & (sectorsPerCluster - 1)) != 0) return false;
        if (reservedSectors == 0 || fatCount == 0) return false;

        int fatSize = fatSize16 != 0 ? fatSize16 : fatSize32;
        if (fatSize <= 0) return false;
        totalSectors = totalSectors16 != 0 ? totalSectors16 : totalSectors32;
        if (totalSectors <= 0) return false;

        fatOffset = lba + reservedSectors;
        int rootDirSectors = ((rootEntryCount * 32) + (SECTOR_SIZE - 1)) / SECTOR_SIZE;
        rootDirOffset = fatOffset + fatCount * fatSize;
        if (fatOffset < lba || rootDirOffset < fatOffset) return false;

        int dataRegionStart = rootDirOffset + rootDirSectors;
        int dataSectors = totalSectors - (reservedSectors + fatCount * fatSize + rootDirSectors);
        if (dataSectors <= 0) return false;

        int clusters = dataSectors / sectorsPerCluster;
        if (clusters <= 0) return false;
        /* FAT32 is identified by fatSize16 == 0 / rootEntryCount == 0.
         * Otherwise the FAT12/FAT16 split comes from the cluster count.
         * Checking the BPB fields first also accepts small test images
         * formatted as FAT32 even though they have fewer than 65525 clusters. */
        if (fatSize16 == 0 || rootEntryCount == 0) {
            fatType = 32;
        } else if (clusters < 4085) {
            fatType = 12;
        } else if (clusters < 65525) {
            fatType = 16;
        } else {
            fatType = 32;
        }
        maxCluster = clusters + 2;

        if (fatType == 32 && (rootDirCluster < 2 || rootDirCluster >= maxCluster)) {
            return false;
        }

        dataRegionOffset = dataRegionStart;
        mounted = true;
        return true;
    }

    public boolean isMounted() {
        return mounted;
    }

    public int getFatType() {
        return fatType;
    }

    /**
     * Look up a file by path, e.g. {@code "KERNEL7.IMG"} or
     * {@code "BOOT/KERNEL7.IMG"}. The lookup is case-insensitive and works on
     * the 8.3 short name stored in the directory entry.
     *
     * @return the matching entry, or null if not found
     */
    public FileEntry findFile(String name) {
        if (!mounted || name == null) return null;

        String normalized = name.replace('/', '\\');
        String[] parts = normalized.split("\\\\");
        int cluster = fatType == 32 ? rootDirCluster : -1;
        boolean atRoot = true;

        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;

            byte[] target = toShortName(part);
            if (target == null) return null;

            List<byte[]> dirSectors = (atRoot && fatType != 32)
                    ? readRootDirectorySectors()
                    : readDirectorySectors(cluster);
            FileEntry found = searchDirectory(dirSectors, target);
            if (found == null) return null;

            /* Consume trailing empty path components so a path ending in a
             * separator still resolves to the file itself. */
            boolean last = true;
            for (int j = i + 1; j < parts.length; j++) {
                if (!parts[j].trim().isEmpty()) { last = false; break; }
            }
            if (last) return found;

            if (!found.directory) return null;
            cluster = found.startCluster;
            atRoot = false;
        }
        return null;
    }

    /** Read the entire contents of a file into a new byte array. */
    public byte[] readFile(FileEntry entry) {
        if (!mounted || entry == null || entry.directory || entry.size < 0) return null;
        if (entry.size == 0) return new byte[0];

        byte[] out = new byte[entry.size];
        int copied = 0;
        int cluster = entry.startCluster;
        int guard = 0;
        while (copied < entry.size && isValidCluster(cluster) && guard++ < maxCluster) {
            int sectorLba = clusterToSector(cluster);
            for (int s = 0; s < sectorsPerCluster && copied < entry.size; s++) {
                byte[] sector = reader.readSector(sectorLba + s);
                if (sector == null) break;
                int count = Math.min(SECTOR_SIZE, entry.size - copied);
                System.arraycopy(sector, 0, out, copied, count);
                copied += count;
            }
            cluster = nextCluster(cluster);
        }
        if (copied == out.length) return out;
        /* Truncated cluster chain: do not return a silently partial file. */
        return null;
    }

    /** List entries in the root directory as "NAME.EXT SIZE" descriptions. */
    public List<String> listRoot() {
        List<String> entries = new ArrayList<>();
        if (!mounted) return entries;
        List<byte[]> dirSectors = fatType == 32
                ? readDirectorySectors(rootDirCluster)
                : readRootDirectorySectors();
        for (byte[] sector : dirSectors) {
            if (sector == null) continue;
            for (int off = 0; off + 32 <= sector.length; off += 32) {
                if (sector[off] == 0x00) return entries;
                if ((sector[off] & 0xFF) == 0xE5) continue;
                int attr = sector[off + 11] & 0xFF;
                if ((attr & 0x08) != 0 || (attr & 0x0F) == 0x0F) continue;
                String base = shortField(sector, off, 8);
                String ext = shortField(sector, off + 8, 3);
                String name = ext.isEmpty() ? base : base + "." + ext;
                entries.add(name + " " + u32(sector, off + 28));
            }
        }
        return entries;
    }

    private static String shortField(byte[] buf, int off, int len) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            int c = buf[off + i] & 0xFF;
            if (c == ' ' || c == 0) break;
            sb.append((char) c);
        }
        return sb.toString();
    }

    private static byte[] toShortName(String component) {
        String s = component.trim();
        /* Ignore a trailing dot as Windows/DOS does. */
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty() || s.equals(".") || s.equals("..")) return null;
        int dot = s.lastIndexOf('.');
        java.util.Locale locale = java.util.Locale.ROOT;
        String base = (dot >= 0 ? s.substring(0, dot) : s).toUpperCase(locale);
        String ext = dot >= 0 ? s.substring(dot + 1).toUpperCase(locale) : "";
        if (base.length() > 8 || ext.length() > 3) return null;
        byte[] out = new byte[11];
        java.util.Arrays.fill(out, (byte) ' ');
        for (int i = 0; i < base.length(); i++) out[i] = (byte) base.charAt(i);
        for (int i = 0; i < ext.length(); i++) out[8 + i] = (byte) ext.charAt(i);
        return out;
    }

    private FileEntry searchDirectory(List<byte[]> dirSectors, byte[] target) {
        for (byte[] sector : dirSectors) {
            if (sector == null) continue;
            for (int off = 0; off + 32 <= sector.length; off += 32) {
                if (sector[off] == 0x00) return null;
                if ((sector[off] & 0xFF) == 0xE5) continue;
                int attr = sector[off + 11] & 0xFF;
                if ((attr & 0x08) != 0 || (attr & 0x0F) == 0x0F) continue;
                boolean match = true;
                for (int i = 0; i < 11; i++) {
                    if (!sameShortNameByte(sector[off + i], target[i])) {
                        match = false;
                        break;
                    }
                }
                if (!match) continue;
                int size = u32(sector, off + 28);
                int startCluster;
                if (fatType == 32) {
                    startCluster = u16(sector, off + 26) | (u16(sector, off + 20) << 16);
                } else {
                    startCluster = u16(sector, off + 26);
                }
                return new FileEntry(startCluster, size, (attr & 0x10) != 0);
            }
        }
        return null;
    }

    private static boolean sameShortNameByte(byte a, byte b) {
        int x = a & 0xFF;
        int y = b & 0xFF;
        if (x == y) return true;
        if (x >= 'a' && x <= 'z') x -= ('a' - 'A');
        if (y >= 'a' && y <= 'z') y -= ('a' - 'A');
        return x == y;
    }

    private List<byte[]> readDirectorySectors(int startCluster) {
        List<byte[]> sectors = new ArrayList<>();
        int cluster = startCluster;
        int guard = 0;
        while (isValidCluster(cluster) && guard++ < maxCluster) {
            int sectorLba = clusterToSector(cluster);
            for (int i = 0; i < sectorsPerCluster; i++) {
                byte[] sector = reader.readSector(sectorLba + i);
                if (sector == null) return sectors;
                sectors.add(sector);
            }
            cluster = nextCluster(cluster);
        }
        return sectors;
    }

    private List<byte[]> readRootDirectorySectors() {
        List<byte[]> sectors = new ArrayList<>();
        if (fatType != 32) {
            int rootDirSectors = ((rootEntryCount * 32) + (SECTOR_SIZE - 1)) / SECTOR_SIZE;
            for (int s = 0; s < rootDirSectors; s++) {
                byte[] sector = reader.readSector(rootDirOffset + s);
                if (sector != null) sectors.add(sector);
            }
        } else {
            return readDirectorySectors(rootDirCluster);
        }
        return sectors;
    }

    private boolean isValidCluster(int cluster) {
        return cluster >= 2 && cluster < maxCluster;
    }

    private int clusterToSector(int cluster) {
        return dataRegionOffset + (cluster - 2) * sectorsPerCluster;
    }

    private int nextCluster(int cluster) {
        if (fatType == 12) {
            int byteOffset = cluster + (cluster / 2);
            int lba = fatOffset + byteOffset / SECTOR_SIZE;
            int off = byteOffset % SECTOR_SIZE;
            byte[] fat = reader.readSector(lba);
            if (fat == null) return 0xFFF8;
            int lo, hi;
            if (off + 2 <= SECTOR_SIZE) {
                lo = fat[off] & 0xFF;
                hi = fat[off + 1] & 0xFF;
            } else {
                byte[] fat2 = reader.readSector(lba + 1);
                if (fat2 == null) return 0xFFF8;
                lo = fat[off] & 0xFF;
                hi = fat2[0] & 0xFF;
            }
            int value = (cluster & 1) == 0 ? (lo | (hi << 8)) : ((lo >> 4) | (hi << 4));
            return value & 0xFFF;
        }
        if (fatType == 16) {
            int byteOffset = cluster * 2;
            int lba = fatOffset + byteOffset / SECTOR_SIZE;
            int off = byteOffset % SECTOR_SIZE;
            byte[] fat = reader.readSector(lba);
            if (fat == null) return 0xFFF8;
            if (off + 2 <= SECTOR_SIZE) {
                return u16(fat, off);
            }
            byte[] fat2 = reader.readSector(lba + 1);
            if (fat2 == null) return 0xFFF8;
            return (fat[off] & 0xFF) | ((fat2[0] & 0xFF) << 8);
        }
        int byteOffset = cluster * 4;
        int lba = fatOffset + byteOffset / SECTOR_SIZE;
        int off = byteOffset % SECTOR_SIZE;
        byte[] fat = reader.readSector(lba);
        if (fat == null) return 0x0FFFFFF8;
        if (off + 4 <= SECTOR_SIZE) {
            return u32(fat, off) & 0x0FFFFFFF;
        }
        byte[] fat2 = reader.readSector(lba + 1);
        if (fat2 == null) return 0x0FFFFFF8;
        int value = (fat[off] & 0xFF)
                | ((fat[off + 1] & 0xFF) << 8)
                | ((fat2[0] & 0xFF) << 16)
                | ((fat2[1] & 0xFF) << 24);
        return value & 0x0FFFFFFF;
    }

    private static int u16(byte[] buf, int off) {
        return (buf[off] & 0xFF) | ((buf[off + 1] & 0xFF) << 8);
    }

    private static int u32(byte[] buf, int off) {
        return (buf[off] & 0xFF)
                | ((buf[off + 1] & 0xFF) << 8)
                | ((buf[off + 2] & 0xFF) << 16)
                | ((buf[off + 3] & 0xFF) << 24);
    }

    /** A directory entry returned by {@link #findFile(String)}. */
    public static final class FileEntry {
        public final int startCluster;
        public final int size;
        public final boolean directory;

        public FileEntry(int startCluster, int size) {
            this(startCluster, size, false);
        }

        public FileEntry(int startCluster, int size, boolean directory) {
            this.startCluster = startCluster;
            this.size = size;
            this.directory = directory;
        }
    }
}
