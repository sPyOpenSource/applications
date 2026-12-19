package jCPU.RiscV;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import org.junit.Before;
import org.junit.Test;

/** ROM stubs that call back into firmware: qsort (comparator) and strdup (malloc). */
public class Esp32c3RomCallbackTest {
    private static final int BASE = Esp32c3MemoryMap.SRAM_BASE;
    private static final int CMP_INT = BASE, CMP_LEN = BASE + 0x10, GETREENT = BASE + 0x58, MALLOC_R = BASE + 0x60;
    private static final int DATA = BASE + 0x1000, RET = BASE + 0x800, STACK = BASE + 0x8000;

    // Firmware-side helpers, assembled with llvm-mc (see the comments for the source).
    private static final int[] CODE = {
        // cmp_int: int cmp(const int *a, const int *b) { return *a - *b; }
        0x00052503, 0x0005a583, 0x40b50533, 0x00008067,
        // cmp_len: int cmp(char **a, char **b) { return strlen(*a) - strlen(*b); }, strlen in ROM
        0xff010113, 0x00112623, 0x00812423, 0x00912223, 0x0005a483, 0x00052503,
        0x400002b7, 0x374280e7, 0x00050413, 0x00048513, 0x400002b7, 0x374280e7,
        0x40a40533, 0x00c12083, 0x00812403, 0x00412483, 0x01010113, 0x00008067,
        // getreent: return (struct _reent *) 0x12345000
        0x12345537, 0x00008067,
        // malloc_r: *(int *)0x3fc82000 = reent; *(int *)0x3fc82004 = size; return 0x3fc83000
        0x3fc822b7, 0x00a2a023, 0x00b2a223, 0x3fc83537, 0x00008067,
    };

    private CPU cpu;

    @Before
    public void setUp() throws Exception {
        byte[] image = new byte[CODE.length * 4];
        for (int i = 0; i < CODE.length; i++)
            for (int k = 0; k < 4; k++) image[i * 4 + k] = (byte) (CODE[i] >> (8 * k));
        cpu = Esp32c3Loader.loadImage(image);
    }

    private int call(String name, int... args) throws Exception {
        cpu.reg[2] = STACK;
        for (int i = 0; i < args.length; i++) cpu.reg[10 + i] = args[i];
        cpu.reg[1] = RET;
        cpu.pc = Esp32c3Rom.address(name);
        cpu.reg[9] = 0x5A5A5A5A; // s1, clobbered inside cmp_len, must survive
        cpu.step();
        assertEquals("returns to ra", RET, cpu.pc());
        assertEquals("registers restored", 0x5A5A5A5A, cpu.reg[9]);
        return cpu.reg[10];
    }

    private void putString(int addr, String s) throws Exception {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 0; i < b.length; i++) cpu.memoryMap.writeByte(addr + i, b[i]);
        cpu.memoryMap.writeByte(addr + b.length, (byte) 0);
    }

    @Test
    public void callFirmwareRunsAFunctionAndRestoresState() throws Exception {
        cpu.memoryMap.write32(DATA, 50);
        cpu.memoryMap.write32(DATA + 4, 8);
        cpu.pc = 0x40000123;
        cpu.reg[1] = 0x1111;
        cpu.reg[2] = STACK;
        Esp32c3Rom rom = cpu.rom;
        assertEquals(42, rom.callFirmware(cpu, CMP_INT, DATA, DATA + 4));
        assertEquals(0x40000123, cpu.pc());
        assertEquals(0x1111, cpu.reg[1]);
    }

    @Test
    public void qsortIntegersWithFirmwareComparator() throws Exception {
        int[] values = {5, -3, 99, 0, 7, -3, 42};
        for (int i = 0; i < values.length; i++) cpu.memoryMap.write32(DATA + 4 * i, values[i]);
        call("qsort", DATA, values.length, 4, CMP_INT);
        int[] expected = {-3, -3, 0, 5, 7, 42, 99};
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], cpu.memoryMap.read32(DATA + 4 * i));
    }

    @Test
    public void qsortComparatorCanCallRom() throws Exception {
        String[] words = {"ccc", "a", "dddd", "bb"};
        for (int i = 0; i < words.length; i++) {
            putString(DATA + 0x100 + 0x10 * i, words[i]);
            cpu.memoryMap.write32(DATA + 4 * i, DATA + 0x100 + 0x10 * i);
        }
        call("qsort", DATA, words.length, 4, CMP_LEN);
        String[] expected = {"a", "bb", "ccc", "dddd"};
        for (int i = 0; i < expected.length; i++) {
            int p = cpu.memoryMap.read32(DATA + 4 * i);
            assertEquals(DATA + 0x100 + 0x10 * java.util.Arrays.asList(words).indexOf(expected[i]), p);
        }
    }

    @Test
    public void qsortOfFewerThanTwoElementsDoesNothing() throws Exception {
        cpu.memoryMap.write32(DATA, 7);
        call("qsort", DATA, 1, 4, CMP_INT);
        assertEquals(7, cpu.memoryMap.read32(DATA));
    }

    @Test
    public void strdupMallocsThroughTheSyscallTable() throws Exception {
        int table = DATA + 0x300;
        cpu.memoryMap.write32(table, GETREENT);
        cpu.memoryMap.write32(table + 4, MALLOC_R);
        cpu.memoryMap.write32(Esp32c3Rom.address("syscall_table_ptr"), table);
        putString(DATA, "hello");

        assertEquals(0x3fc83000, call("strdup", DATA));
        assertEquals(0x12345000, cpu.memoryMap.read32(0x3fc82000)); // reent from __getreent
        assertEquals(6, cpu.memoryMap.read32(0x3fc82004));          // strlen + 1
        StringBuilder sb = new StringBuilder();
        for (int p = 0x3fc83000; cpu.memoryMap.readByte(p) != 0; p++) sb.append((char) cpu.memoryMap.readByte(p));
        assertEquals("hello", sb.toString());
    }

    @Test
    public void strdupBeforeNewlibInitIsAnError() throws Exception {
        putString(DATA, "x");
        try {
            call("strdup", DATA);
            fail("expected a bus error");
        } catch (BusErrorException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("syscall_table_ptr"));
        }
    }
}
