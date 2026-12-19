package jCPU.RiscV;

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Arrays;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class Esp32c3FirmwareLoaderTest {
    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream testOut;

    @Before public void setUp() { testOut = new ByteArrayOutputStream(); System.setOut(new PrintStream(testOut)); }
    @After public void tearDown() { System.setOut(originalOut); }

    private static final int ENTRY = 0x40380000;
    private static final int APP_OFFSET = 0x10000;

    // IRAM at ENTRY: print the byte at DROM 0x3C000000, then jump to IROM 0x42000000.
    private static final int[] IRAM_CODE = {
        0x600002b7, // lui  t0, 0x60000        t0 = UART0 FIFO
        0x3c000337, // lui  t1, 0x3c000        t1 = DROM base
        0x00034383, // lbu  t2, 0(t1)
        0x00728023, // sb   t2, 0(t0)
        0x42000e37, // lui  t3, 0x42000
        0x000e0067, // jalr x0, 0(t3)
    };
    // IROM at 0x42000000: print the byte at DRAM 0x3FCA0000.
    private static final int[] IROM_CODE = {
        0x3fca0337, // lui  t1, 0x3fca0
        0x00034383, // lbu  t2, 0(t1)
        0x00728023, // sb   t2, 0(t0)
        0x00000013, // nop
    };

    private static byte[] words(int[] w) {
        byte[] b = new byte[w.length * 4];
        for (int i = 0; i < w.length; i++) {
            for (int k = 0; k < 4; k++) b[i * 4 + k] = (byte) (w[i] >> (8 * k));
        }
        return b;
    }

    private static void put32(byte[] b, int i, int v) {
        for (int k = 0; k < 4; k++) b[i + k] = (byte) (v >> (8 * k));
    }

    /** Writes an ESP app image (header + segments) at {@code off}; returns the end offset. */
    private static int writeApp(byte[] flash, int off, int entry, int[] addrs, byte[][] data) {
        flash[off] = (byte) 0xE9;
        flash[off + 1] = (byte) addrs.length;
        flash[off + 2] = 2;
        flash[off + 3] = 0x20;
        put32(flash, off + 4, entry);
        Arrays.fill(flash, off + 8, off + 24, (byte) 0);
        flash[off + 12] = 5; // chip id ESP32-C3
        int p = off + 24;
        for (int i = 0; i < addrs.length; i++) {
            put32(flash, p, addrs[i]);
            put32(flash, p + 4, data[i].length);
            System.arraycopy(data[i], 0, flash, p + 8, data[i].length);
            p += 8 + data[i].length;
        }
        return p;
    }

    private static final int[] SEG_ADDRS = {0x3C000000, 0x3FCA0000, ENTRY, 0x42000000};
    private static final byte[][] SEG_DATA = {{'O', 'x'}, {'K', 'y', 'z', 'w'}, words(IRAM_CODE), words(IROM_CODE)};

    private static void putPartition(byte[] flash, int e, int type, int subtype, int offset, int size, String label) {
        flash[e] = (byte) 0xAA; flash[e + 1] = 0x50;
        flash[e + 2] = (byte) type; flash[e + 3] = (byte) subtype;
        put32(flash, e + 4, offset);
        put32(flash, e + 8, size);
        byte[] l = label.getBytes();
        System.arraycopy(l, 0, flash, e + 12, l.length);
    }

    /** Bootloader at 0, partition table at 0x8000 (nvs, factory app), app at 0x10000. */
    private static byte[] mergedImage() {
        byte[] flash = new byte[0x20000];
        Arrays.fill(flash, (byte) 0xFF);
        writeApp(flash, 0, 0x403CBF10, new int[] {0x3FCD5830}, new byte[][] {{1, 2, 3, 4}});
        putPartition(flash, 0x8000, 0x01, 0x02, 0x9000, 0x6000, "nvs");
        putPartition(flash, 0x8020, 0x00, 0x00, APP_OFFSET, 0x10000, "factory");
        writeApp(flash, APP_OFFSET, ENTRY, SEG_ADDRS, SEG_DATA);
        return flash;
    }

    @Test
    public void findsAppThroughPartitionTable() {
        assertEquals(APP_OFFSET, Esp32c3Loader.findAppOffset(mergedImage()));
    }

    @Test
    public void standaloneAppImageIsAtOffsetZero() {
        byte[] app = new byte[0x200];
        writeApp(app, 0, ENTRY, SEG_ADDRS, SEG_DATA);
        assertEquals(0, Esp32c3Loader.findAppOffset(app));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonEspFile() {
        Esp32c3Loader.findAppOffset(new byte[] {0x13, 0, 0, 0});
    }

    @Test
    public void parsesHeaderAndSegments() {
        Esp32c3Loader.AppImage app = Esp32c3Loader.parseImage(mergedImage(), APP_OFFSET);
        assertEquals(ENTRY, app.entry);
        assertEquals(5, app.chipId);
        assertEquals(4, app.segments.size());
        assertEquals(0x3C000000, app.segments.get(0).loadAddress);
        assertEquals(APP_OFFSET + 24 + 8, app.segments.get(0).fileOffset);
        assertEquals(2, app.segments.get(0).length);
    }

    @Test
    public void loadsSegmentsAndSetsEntry() throws Exception {
        CPU sim = Esp32c3Loader.loadFirmware(mergedImage());
        assertEquals(ENTRY, sim.pc());
        assertEquals(Esp32c3Loader.ROM_STACK_TOP, sim.reg[2]);
        // rom_spiflash_legacy_data points at chip info; header byte 3 = 0x20 means 4 MB
        int legacy = sim.memoryMap.read32(Esp32c3Rom.address("rom_spiflash_legacy_data"));
        assertEquals(Esp32c3Rom.LEGACY_FLASH_DATA, legacy);
        assertEquals(4 << 20, sim.memoryMap.read32(legacy + 4));
        assertEquals(0x1000, sim.memoryMap.read32(legacy + 12));
        assertEquals('O', sim.readByte(0x3C000000));
        assertEquals('K', sim.readByte(0x3FCA0000));
        assertEquals((byte) 0xb7, (byte) sim.readByte(ENTRY));
        assertEquals((byte) 0x37, (byte) sim.readByte(0x42000000));
    }

    @Test
    public void iramAndDramAreTheSameBytes() throws Exception {
        CPU sim = Esp32c3Loader.loadFirmware(mergedImage());
        // DRAM 0x3FC80000 is IRAM 0x40380000
        assertEquals(sim.readByte(0x3FC80000 + 0x100), sim.readByte(0x40380000 + 0x100));
        sim.memoryMap.writeByte(0x3FC80000, (byte) 0x5A);
        assertEquals(0x5A, sim.readByte(0x40380000));
    }

    @Test
    public void romLayoutDescribesRomOwnedDram() throws Exception {
        CPU sim = Esp32c3Loader.loadFirmware(mergedImage());
        int layout = sim.memoryMap.read32(Esp32c3Rom.address("ets_rom_layout_p"));
        assertEquals(Esp32c3Rom.ROM_LAYOUT, layout);
        assertEquals(Esp32c3Rom.ROM_DRAM_BASE, sim.memoryMap.read32(layout + 4)); // dram0_rtos_reserved_start
    }

    @Test(expected = BusErrorException.class)
    public void romDataIsReadOnly() throws Exception {
        Esp32c3Loader.loadFirmware(mergedImage()).memoryMap.writeByte(Esp32c3MemoryMap.ROM_DATA_BASE, (byte) 1);
    }

    @Test(expected = BusErrorException.class)
    public void unmappedFlashPageFaults() throws Exception {
        Esp32c3Loader.loadFirmware(mergedImage()).readByte(0x42010000);
    }

    @Test(expected = BusErrorException.class)
    public void flashIsReadOnly() throws Exception {
        Esp32c3Loader.loadFirmware(mergedImage()).memoryMap.writeByte(0x3C000000, (byte) 1);
    }

    @Test
    public void unknownPeripheralRegistersReadBack() throws Exception {
        CPU sim = Esp32c3Loader.loadFirmware(mergedImage());
        sim.memoryMap.write32(0x600C0000, 0x12345678); // SYSTEM registers
        assertEquals(0x12345678, sim.memoryMap.read32(0x600C0000));
    }

    @Test
    public void runsFromIramIntoIromAndPrintsOverUart() throws Exception {
        ByteArrayOutputStream uartOut = new ByteArrayOutputStream();
        UartPeripheral uart = new UartPeripheral(new java.io.ByteArrayInputStream(new byte[0]), new PrintStream(uartOut));
        CPU sim = Esp32c3Loader.loadFirmware(mergedImage(), uart);
        for (int i = 0; i < IRAM_CODE.length + 3; i++) {
            sim.step();
        }
        assertEquals(0x42000000 + 12, sim.pc());
        assertEquals("OK", uartOut.toString());
    }
}
