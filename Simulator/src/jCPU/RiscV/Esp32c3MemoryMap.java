package jCPU.RiscV;

import jCPU.Code;
import jCPU.MemoryReadListener;
import jCPU.MemoryWriteListener;
import jCPU.Peripheral;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ESP32-C3 address space (see the ESP32-C3 Technical Reference Manual, "System and Memory").
 *
 * <ul>
 *   <li>Internal SRAM: one 400 KiB block seen on two buses. The instruction bus
 *       sees it at {@code 0x4037C000-0x403DFFFF} (the first 16 KiB, SRAM0, is
 *       instruction-only); the data bus sees SRAM1 at {@code 0x3FC80000-0x3FCDFFFF}.
 *       A DRAM address plus {@link #I_D_OFFSET} is the same byte on the IRAM side.</li>
 *   <li>RTC fast memory: 8 KiB at {@code 0x50000000}.</li>
 *   <li>External flash through the cache MMU: code at {@code 0x42000000} (IROM) and
 *       read-only data at {@code 0x3C000000} (DROM), mapped in 64 KiB pages.</li>
 *   <li>Mask ROM code at {@code 0x40000000} (calls run Java stubs, see {@link Esp32c3Rom});
 *       ROM data at {@code 0x3FF00000-0x3FF1FFFF}, read-only, filled in by the ROM model.</li>
 *   <li>Peripherals at {@code 0x60000000-0x600D0FFF}. Registered peripherals get
 *       offsets relative to their own base; every other register in that range
 *       reads back the last value written, so start-up code that configures
 *       clocks and pins does not fault.</li>
 * </ul>
 */
public final class Esp32c3MemoryMap implements Code {
    // Internal SRAM
    public static final int IRAM_BASE = 0x4037C000;
    public static final int IRAM_END = 0x403E0000;
    public static final int SRAM_BASE = 0x3FC80000;          // data-bus view of SRAM1
    public static final int SRAM_SIZE = 0x60000;             // 384 KiB
    public static final int I_D_OFFSET = 0x700000;           // IRAM address - DRAM address
    private static final int SRAM1_IN_ARRAY = (SRAM_BASE + I_D_OFFSET) - IRAM_BASE; // 0x4000

    // RTC fast memory
    public static final int RTC_FAST_BASE = 0x50000000;
    public static final int RTC_FAST_SIZE = 0x2000;

    // Flash windows (cache MMU)
    public static final int IROM_BASE = 0x42000000;
    public static final int DROM_BASE = 0x3C000000;
    public static final int FLASH_WINDOW_SIZE = 0x800000;    // 8 MiB each
    public static final int MMU_PAGE_SIZE = 0x10000;         // 64 KiB

    // ROM
    public static final int ROM_DATA_BASE = 0x3FF00000;      // data-bus view of ROM1 (read-only)
    public static final int ROM_DATA_SIZE = 0x20000;
    public static final int ROM_BASE = 0x40000000;
    public static final int RESET_VECTOR = 0x40000000;

    // Peripherals
    public static final int PERIPHERAL_BASE = 0x60000000;
    public static final int PERIPHERAL_END = 0x600D1000;     // exclusive
    public static final int UART_BASE = 0x60000000;          // UART0
    public static final int GPIO_BASE = 0x60004000;
    public static final int IO_MUX_BASE = 0x60009000;
    public static final int SPI1_BASE = 0x60002000;          // flash controller used by software
    public static final int TIMG0_BASE = 0x6001F000;
    public static final int TIMG1_BASE = 0x60020000;
    public static final int SYSTIMER_BASE = 0x60023000;
    public static final int TIMER_BASE = SYSTIMER_BASE;
    public static final int APB_SARADC_BASE = 0x60040000;
    public static final int USB_SERIAL_JTAG_BASE = 0x60043000;
    public static final int SYSTEM_BASE = 0x600C0000;
    public static final int INTERRUPT_BASE = 0x600C2000;      // INTERRUPT_CORE0: matrix + CPU interrupt controller
    /** Cache MMU table: entry n maps flash page (bits 7:0) at IROM and DROM page n; bit 8 marks it invalid. */
    public static final int MMU_TABLE_BASE = 0x600C5000;
    public static final int MMU_ENTRIES = FLASH_WINDOW_SIZE / MMU_PAGE_SIZE; // 128
    public static final int MMU_INVALID = 1 << 8;

    private final byte[] sram = new byte[IRAM_END - IRAM_BASE];
    private final byte[] rtcFast = new byte[RTC_FAST_SIZE];
    private final byte[] romData = new byte[ROM_DATA_SIZE];

    private byte[] flash = new byte[0];

    /*
     * Decoded-instruction cache, one entry per halfword of SRAM or flash
     * (indexed by array position, so the IRAM/DRAM alias and MMU remapping
     * need no care): the instruction with RVC already expanded, plus
     * DECODED_COMPRESSED and DECODED_VALID; 0 = not decoded yet. Writes to
     * SRAM and flash program/erase (flashChanged) drop the entries they touch.
     */
    public static final long DECODED_COMPRESSED = 1L << 32;
    private static final long DECODED_VALID = 1L << 33;
    private final long[] sramDecoded = new long[sram.length / 2];
    private long[] flashDecoded = new long[0];
    // For each 64 KiB page of a flash window: the flash offset of the page's
    // first byte, or Integer.MIN_VALUE when the page is not mapped.
    private final int[] iromPages = new int[FLASH_WINDOW_SIZE / MMU_PAGE_SIZE];
    private final int[] dromPages = new int[FLASH_WINDOW_SIZE / MMU_PAGE_SIZE];

    /*
     * jCPU.Code / iMemory, used by the CPU's code view and the GUI. They work
     * on the board's memory without side effects where they can, and keep the
     * old sparse code Memory for addresses the ESP32-C3 has no memory at (such
     * as a program the GUI loads at address 0): codeSpace holds those bytes,
     * readByte and writeByte fall back to it before raising a bus error (a
     * write only to a byte already loaded there), and getSize() is
     * its extent, the range the GUI's code panels show. Firmware never writes
     * there, so with it empty the bus behaves as before.
     */
    private final Map<Integer, Byte> codeSpace = new HashMap<>();
    private int codeSpaceEnd;

    /** True if {@code addr} is RAM the bus can write. */
    private static boolean isRam(int addr) {
        return inRange(addr, SRAM_BASE, SRAM_BASE + SRAM_SIZE) || inRange(addr, IRAM_BASE, IRAM_END)
                || inRange(addr, RTC_FAST_BASE, RTC_FAST_BASE + RTC_FAST_SIZE);
    }

    /** True if {@code addr} is board memory that can be read without side effects (not a peripheral). */
    private boolean isMemory(int addr) {
        return isRam(addr) || inRange(addr, ROM_DATA_BASE, ROM_DATA_BASE + ROM_DATA_SIZE)
                || (isFlashWindow(addr) && flashIndex(addr) >= 0);
    }

    @Override
    public void setCodeSize(int size) {
        // the board's layout is fixed
    }

    @Override
    public int getCodeSize() {
        return getSize();
    }

    @Override
    public void setCode(int addr, int value) {
        writeDirect(addr, value);
    }

    @Override
    public int getCode(int addr, boolean move) {
        return readDirect(addr);
    }

    @Override
    public int getCode16(int addr, boolean move) {
        return (readDirect(addr + 1) << 8) | readDirect(addr);
    }

    @Override
    public boolean getWriteListener() {
        return false;
    }

    @Override
    public void setWriteListener(boolean mode) {
        // no memory listeners on this board
    }

    @Override
    public boolean isPresent(int address) {
        return containsKey(address);
    }

    @Override
    public void setPresent(int from, int to) {
        // what is present follows the board and the flash mapping
    }

    /** The extent of the code space outside the board's memory: 0 up to the highest address the GUI or a test wrote there.
     * @return  */
    @Override
    public int getSize() {
        return codeSpaceEnd;
    }

    @Override
    public String getName() {
        return "ESP32-C3";
    }

    @Override
    public void setSize(int size) {
        // the board's layout is fixed
    }

    /** A byte as the bus reads it (peripherals included); 0 where nothing answers.
     * @param addr
     * @return  */
    @Override
    public int read(int addr) {
        try {
            return readByte(addr) & 0xFF;
        } catch (BusErrorException e) {
            return 0;
        }
    }

    /** A byte of memory or code space, without touching peripherals; 0 elsewhere.
     * @param addr
     * @return  */
    @Override
    public int readDirect(int addr) {
        if (isMemory(addr)) {
            try {
                return readByte(addr) & 0xFF;
            } catch (BusErrorException e) {
                return 0;
            }
        }
        Byte b = codeSpace.get(addr);
        return b == null ? 0 : b & 0xFF;
    }

    /** Writes a byte as the bus does, or into the code space where the board has nothing. Flash and ROM stay read-only.
     * @param addr
     * @param value */
    @Override
    public void write(int addr, int value) {
        if (inRange(addr, PERIPHERAL_BASE, PERIPHERAL_END)) {
            try {
                writeByte(addr, (byte) value);
            } catch (BusErrorException e) {
                throw new IllegalStateException(e);
            }
            return;
        }
        writeDirect(addr, value);
    }

    /** Like {@link #write} but never touches peripherals.
     * @param addr
     * @param value */
    @Override
    public void writeDirect(int addr, int value) {
        if (isRam(addr)) {
            try {
                writeByte(addr, (byte) value);
            } catch (BusErrorException e) {
                throw new IllegalStateException(e);   // RAM always accepts writes
            }
        } else if (!isMemory(addr) && !inRange(addr, PERIPHERAL_BASE, PERIPHERAL_END)
                && !isFlashWindow(addr)) {
            codeSpace.put(addr, (byte) value);
            if (addr >= 0 && addr >= codeSpaceEnd) {
                codeSpaceEnd = addr + 1;
            }
        }
    }

    @Override
    public void addMemoryReadListener(int address, MemoryReadListener l) {
        throw new UnsupportedOperationException("the ESP32-C3 memory map has no memory listeners");
    }

    @Override
    public void addMemoryWriteListener(int address, MemoryWriteListener l) {
        throw new UnsupportedOperationException("the ESP32-C3 memory map has no memory listeners");
    }

    @Override
    public void write16(int addr, short value) {
        write(addr, value & 0xFF);
        write(addr + 1, (value >> 8) & 0xFF);
    }

    /** True if there is memory or code-space data at {@code addr} (peripheral registers do not count).
     * @param addr
     * @return  */
    @Override
    public boolean containsKey(int addr) {
        return isMemory(addr) || codeSpace.containsKey(addr);
    }

    private static final class Mapping {
        final int base, end;
        final Peripheral peripheral;
        Mapping(int base, int size, Peripheral p) { this.base = base; this.end = base + size; this.peripheral = p; }
    }
    
    private final List<Mapping> peripherals = new ArrayList<>();
    private final Map<Integer, Byte> peripheralRegisters = new HashMap<>();
    /** Counts peripheral reads and writes, so the CPU knows when interrupt lines may have changed. */
    public long peripheralAccesses;

    Esp32c3MemoryMap() {
        Arrays.fill(iromPages, Integer.MIN_VALUE);
        Arrays.fill(dromPages, Integer.MIN_VALUE);
        registerPeripheral(MMU_TABLE_BASE, MMU_ENTRIES * 4, new RegisterPeripheral() {
            @Override
            public int readWord(int offset) {
                int n = offset >> 2;
                int page = iromPages[n] != Integer.MIN_VALUE ? iromPages[n] : dromPages[n];
                return page == Integer.MIN_VALUE ? MMU_INVALID : (page / MMU_PAGE_SIZE) & 0xFF;
            }

            @Override
            public void writeWord(int offset, int value) {
                int n = offset >> 2;
                int page = (value & MMU_INVALID) != 0 ? Integer.MIN_VALUE : (value & 0xFF) * MMU_PAGE_SIZE;
                iromPages[n] = page;   // the C3's MMU is shared by both windows
                dromPages[n] = page;
            }
        });
    }

    public void registerPeripheral(int base, int size, Peripheral p) {
        peripherals.add(new Mapping(base, size, p));
    }

    /** The first registered peripheral of {@code type}, or null. */
    public <T> T peripheral(Class<T> type) {
        for (Mapping m : peripherals) {
            if (type.isInstance(m.peripheral)) {
                return type.cast(m.peripheral);
            }
        }
        return null;
    }

    /** Sets the flash contents that the IROM/DROM windows read from. */
    public void setFlash(byte[] flash) {
        this.flash = flash;
        this.flashDecoded = new long[flash.length / 2];
    }

    /** Drops decoded instructions overlapping flash bytes [offset, offset + length). */
    public void flashChanged(int offset, int length) {
        int from = Math.max(0, offset / 2 - 1), to = Math.min(flashDecoded.length, (offset + length + 1) / 2);
        if (from < to) {
            Arrays.fill(flashDecoded, from, to, 0L);
        }
    }

    /** Drops decoded instructions overlapping sram bytes [i, i + length). */
    private void sramChanged(int i, int length) {
        int from = Math.max(0, i / 2 - 1), to = Math.min(sramDecoded.length, (i + length + 1) / 2);
        for (int h = from; h < to; h++) {
            sramDecoded[h] = 0;
        }
    }

    private static long decode(int lo, int hi) {
        if (Rvc.isCompressed(lo)) {
            return (Rvc.expand(lo) & 0xFFFFFFFFL) | DECODED_COMPRESSED | DECODED_VALID;
        }
        return ((hi << 16 | lo) & 0xFFFFFFFFL) | DECODED_VALID;
    }

    /**
     * The instruction at {@code pc}, RVC expanded, in the low 32 bits, with
     * {@link #DECODED_COMPRESSED} set for a 2-byte one. Cached for SRAM and
     * flash; elsewhere, or for one that crosses a flash page, decoded each time.
     * @param pc
     * @return 
     * @throws jCPU.RiscV.BusErrorException 
     */
    public long fetch(int pc) throws BusErrorException {
        if ((pc & 1) == 0) {
            int i = sramIndex(pc);
            if (i >= 0 && i + 4 <= sram.length) {
                long d = sramDecoded[i >> 1];
                if (d == 0) {
                    d = decode((short) LE16.get(sram, i) & 0xFFFF, (short) LE16.get(sram, i + 2) & 0xFFFF);
                    sramDecoded[i >> 1] = d;
                }
                return d;
            }
            if ((pc & (MMU_PAGE_SIZE - 1)) != MMU_PAGE_SIZE - 2) {
                i = flashIndex(pc, 4);
                if (i >= 0) {
                    long d = flashDecoded[i >> 1];
                    if (d == 0) {
                        d = decode((short) LE16.get(flash, i) & 0xFFFF, (short) LE16.get(flash, i + 2) & 0xFFFF);
                        flashDecoded[i >> 1] = d;
                    }
                    return d;
                }
            }
        }
        int lo = read16(pc);
        return decode(lo, Rvc.isCompressed(lo) ? 0 : read16(pc + 2));
    }

    /**
     * Maps {@code length} bytes of flash starting at {@code flashOffset} so that
     * they appear at {@code vaddr} in the IROM or DROM window. Whole 64 KiB pages
     * are mapped, as the cache MMU does.
     */
    public void mapFlash(int vaddr, int flashOffset, int length) {
        int[] pages;
        int windowBase;
        if (inRange(vaddr, IROM_BASE, IROM_BASE + FLASH_WINDOW_SIZE)) {
            pages = iromPages; windowBase = IROM_BASE;
        } else if (inRange(vaddr, DROM_BASE, DROM_BASE + FLASH_WINDOW_SIZE)) {
            pages = dromPages; windowBase = DROM_BASE;
        } else {
            throw new IllegalArgumentException("not a flash window address: 0x" + Integer.toHexString(vaddr));
        }
        int first = (vaddr - windowBase) / MMU_PAGE_SIZE;
        int last = (vaddr + Math.max(length, 1) - 1 - windowBase) / MMU_PAGE_SIZE;
        if (last >= pages.length) {
            throw new IllegalArgumentException("flash mapping runs past the window: 0x" + Integer.toHexString(vaddr));
        }
        int pageZeroOffset = flashOffset - ((vaddr - windowBase) % MMU_PAGE_SIZE);
        for (int p = first; p <= last; p++) {
            pages[p] = pageZeroOffset + (p - first) * MMU_PAGE_SIZE;
        }
    }

    /** True if {@code addr} is internal SRAM, RTC fast memory or a flash window. */
    public static boolean isLoadable(int addr) {
        return inRange(addr, IRAM_BASE, IRAM_END) || inRange(addr, SRAM_BASE, SRAM_BASE + SRAM_SIZE)
                || inRange(addr, RTC_FAST_BASE, RTC_FAST_BASE + RTC_FAST_SIZE) || isFlashWindow(addr);
    }

    public static boolean isFlashWindow(int addr) {
        return inRange(addr, IROM_BASE, IROM_BASE + FLASH_WINDOW_SIZE)
                || inRange(addr, DROM_BASE, DROM_BASE + FLASH_WINDOW_SIZE);
    }

    private static boolean inRange(int addr, int base, int end) {
        return addr >= base && addr < end;
    }

    private int flashIndex(int addr) {
        int[] pages;
        int rel;
        if (inRange(addr, IROM_BASE, IROM_BASE + FLASH_WINDOW_SIZE)) {
            pages = iromPages; rel = addr - IROM_BASE;
        } else {
            pages = dromPages; rel = addr - DROM_BASE;
        }
        int page = pages[rel / MMU_PAGE_SIZE];
        if (page == Integer.MIN_VALUE) {
            return -1;
        }
        int idx = page + (rel % MMU_PAGE_SIZE);
        return idx >= 0 && idx < flash.length ? idx : -1;
    }

    public byte readByte(int addr) throws BusErrorException {
        if (inRange(addr, SRAM_BASE, SRAM_BASE + SRAM_SIZE)) {
            return sram[addr - SRAM_BASE + SRAM1_IN_ARRAY];
        }
        if (inRange(addr, IRAM_BASE, IRAM_END)) {
            return sram[addr - IRAM_BASE];
        }
        if (isFlashWindow(addr)) {
            int idx = flashIndex(addr);
            if (idx < 0) {
                throw new BusErrorException(addr, "read (unmapped flash page)");
            }
            return flash[idx];
        }
        if (inRange(addr, PERIPHERAL_BASE, PERIPHERAL_END)) {
            peripheralAccesses++;
            for (Mapping m : peripherals) {
                if (addr >= m.base && addr < m.end) {
                    return m.peripheral.read(addr - m.base);
                }
            }
            return peripheralRegisters.getOrDefault(addr, (byte) 0);
        }
        if (inRange(addr, RTC_FAST_BASE, RTC_FAST_BASE + RTC_FAST_SIZE)) {
            return rtcFast[addr - RTC_FAST_BASE];
        }
        if (inRange(addr, ROM_DATA_BASE, ROM_DATA_BASE + ROM_DATA_SIZE)) {
            return romData[addr - ROM_DATA_BASE];
        }
        Byte b = codeSpace.get(addr);
        if (b != null) {
            return b;
        }
        throw new BusErrorException(addr, "read");
    }

    public void writeByte(int addr, byte value) throws BusErrorException {
        if (inRange(addr, SRAM_BASE, SRAM_BASE + SRAM_SIZE)) {
            sram[addr - SRAM_BASE + SRAM1_IN_ARRAY] = value;
            sramChanged(addr - SRAM_BASE + SRAM1_IN_ARRAY, 1);
            return;
        }
        if (inRange(addr, IRAM_BASE, IRAM_END)) {
            sram[addr - IRAM_BASE] = value;
            sramChanged(addr - IRAM_BASE, 1);
            return;
        }
        if (inRange(addr, PERIPHERAL_BASE, PERIPHERAL_END)) {
            peripheralAccesses++;
            for (Mapping m : peripherals) {
                if (addr >= m.base && addr < m.end) {
                    m.peripheral.write(addr - m.base, value);
                    return;
                }
            }
            peripheralRegisters.put(addr, value);
            return;
        }
        if (inRange(addr, RTC_FAST_BASE, RTC_FAST_BASE + RTC_FAST_SIZE)) {
            rtcFast[addr - RTC_FAST_BASE] = value;
            return;
        }
        // A program loaded into the code space may change its own data there.
        if (codeSpace.containsKey(addr)) {
            codeSpace.put(addr, value);
            return;
        }
        // Flash windows are read-only; ROM and everything else is unmapped.
        throw new BusErrorException(addr, "write");
    }

    private Mapping wordPeripheral(int addr) {
        if ((addr & 3) != 0 || !inRange(addr, PERIPHERAL_BASE, PERIPHERAL_END)) {
            return null;
        }
        peripheralAccesses++;
        for (Mapping m : peripherals) {
            if (addr >= m.base && addr < m.end) {
                return m.peripheral instanceof RegisterPeripheral ? m : null;
            }
        }
        return null;
    }

    /** Sets a word of the read-only ROM data area (for the ROM model, not the bus). */
    void setRomData32(int addr, int value) {
        int i = addr - ROM_DATA_BASE;
        if (i < 0 || i + 4 > ROM_DATA_SIZE) {
            throw new IllegalArgumentException("not ROM data: 0x" + Integer.toHexString(addr));
        }
        for (int k = 0; k < 4; k++) romData[i + k] = (byte) (value >> (8 * k));
    }

    private static final java.lang.invoke.VarHandle LE32 =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle LE16 =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(short[].class, java.nio.ByteOrder.LITTLE_ENDIAN);

    /**
     * Index into {@code sram} of an access of {@code size} bytes at an
     * address aligned to {@code size}, or -1 if it is not internal SRAM.
     */
    private static int sramIndex(int addr) {
        if (inRange(addr, SRAM_BASE, SRAM_BASE + SRAM_SIZE)) {
            return addr - SRAM_BASE + SRAM1_IN_ARRAY;
        }
        if (inRange(addr, IRAM_BASE, IRAM_END)) {
            return addr - IRAM_BASE;
        }
        return -1;
    }

    /** Index into {@code flash} of an aligned access of {@code size} bytes, or -1. */
    private int flashIndex(int addr, int size) {
        if (!isFlashWindow(addr)) {
            return -1;
        }
        int idx = flashIndex(addr);
        return idx >= 0 && idx + size <= flash.length ? idx : -1;
    }

    /** A little-endian halfword, zero-extended; the fast path for instruction fetch.
     * @param addr
     * @return  */
    @Override
    public short read16(int addr) {
        try {
            if ((addr & 1) == 0) {
                int i = sramIndex(addr);
                if (i >= 0) {
                    return (short)((short) LE16.get(sram, i) & 0xFFFF);
                }
                i = flashIndex(addr, 2);
                if (i >= 0) {
                    return (short)((short) LE16.get(flash, i) & 0xFFFF);
                }
            }
            return (short)(((readByte(addr + 1) & 0xFF) << 8) | (readByte(addr) & 0xFF));
        } catch (BusErrorException ex) {
            System.getLogger(Esp32c3MemoryMap.class.getName()).log(System.Logger.Level.ERROR, (String) null, ex);
        }
        return 0;
    }

    @Override
    public int read32(int addr) {
        try {
            if ((addr & 3) == 0) {
                int i = sramIndex(addr);
                if (i >= 0) {
                    return (int) LE32.get(sram, i);
                }
                i = flashIndex(addr, 4);
                if (i >= 0) {
                    return (int) LE32.get(flash, i);
                }
            }
            Mapping m = wordPeripheral(addr);
            if (m != null) {
                return ((RegisterPeripheral) m.peripheral).readWord(addr - m.base);
            }
            return ((readByte(addr + 3) & 0xFF) << 24) |
                    ((readByte(addr + 2) & 0xFF) << 16) |
                    ((readByte(addr + 1) & 0xFF) << 8) |
                    (readByte(addr) & 0xFF);
        } catch (BusErrorException ex) {
            System.getLogger(Esp32c3MemoryMap.class.getName()).log(System.Logger.Level.ERROR, (String) null, ex);
        }
        return 0;
    }

    @Override
    public void write32(int addr, int value) {
        try {
            if ((addr & 3) == 0) {
                int i = sramIndex(addr);
                if (i >= 0) {
                    LE32.set(sram, i, value);
                    sramChanged(i, 4);
                    return;
                }
            }
            Mapping m = wordPeripheral(addr);
            if (m != null) {
                ((RegisterPeripheral) m.peripheral).writeWord(addr - m.base, value);
                return;
            }
            writeByte(addr, (byte) value);
            writeByte(addr + 1, (byte) (value >> 8));
            writeByte(addr + 2, (byte) (value >> 16));
            writeByte(addr + 3, (byte) (value >> 24));
        } catch (BusErrorException ex) {
            System.getLogger(Esp32c3MemoryMap.class.getName()).log(System.Logger.Level.ERROR, (String) null, ex);
        }
    }
}
