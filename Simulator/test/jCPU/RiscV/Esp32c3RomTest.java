package jCPU.RiscV;

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class Esp32c3RomTest {
    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream testOut;
    private CPU cpu;

    private static final int RET = Esp32c3MemoryMap.SRAM_BASE + 0x100;   // fake return address
    private static final int DATA = Esp32c3MemoryMap.SRAM_BASE + 0x1000;
    private static final int STACK = Esp32c3MemoryMap.SRAM_BASE + 0x8000;

    @Before
    public void setUp() throws Exception {
        testOut = new ByteArrayOutputStream();
        System.setOut(new PrintStream(testOut));
        cpu = Esp32c3Loader.loadImage(new byte[4]);
    }

    @After
    public void tearDown() {
        System.setOut(originalOut);
    }

    /** Calls ROM function {@code name} with the given argument slots; returns a0. */
    private int call(String name, int... args) throws Exception {
        int addr = Esp32c3Rom.address(name);
        assertTrue("no symbol " + name, addr >= 0);
        cpu.reg[2] = STACK;
        for (int i = 0; i < args.length; i++) {
            if (i < 8) cpu.reg[10 + i] = args[i];
            else cpu.memoryMap.write32(STACK + 4 * (i - 8), args[i]);
        }
        cpu.reg[1] = RET;
        cpu.pc = addr;
        cpu.step();
        assertEquals("returns to ra", RET, cpu.pc());
        return cpu.reg[10];
    }

    @Test
    public void longjmpReturnsFromSetjmpAgainWithSavedRegisters() throws Exception {
        int[] saved = {8, 9, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27};
        for (int r : saved) cpu.reg[r] = 0x1000 + r;
        assertEquals(0, call("setjmp", DATA));
        for (int r : saved) cpu.reg[r] = 0;
        cpu.reg[2] = STACK - 0x400;
        int other = RET + 0x40;
        cpu.reg[1] = other;
        cpu.reg[10] = DATA;
        cpu.reg[11] = 7;
        cpu.pc = Esp32c3Rom.address("longjmp");
        cpu.step();
        assertEquals("back at setjmp's return address", RET, cpu.pc());
        assertEquals("setjmp returns longjmp's value", 7, cpu.reg[10]);
        assertEquals(STACK, cpu.reg[2]);
        for (int r : saved) assertEquals("x" + r, 0x1000 + r, cpu.reg[r]);
    }

    @Test
    public void longjmpWithZeroMakesSetjmpReturnOne() throws Exception {
        call("setjmp", DATA);
        assertEquals(1, call("longjmp", DATA, 0));
    }

    private long result64() {
        return (cpu.reg[10] & 0xFFFFFFFFL) | ((long) cpu.reg[11] << 32);
    }

    private void putString(int addr, String s) throws Exception {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 0; i < b.length; i++) cpu.memoryMap.writeByte(addr + i, b[i]);
        cpu.memoryMap.writeByte(addr + b.length, (byte) 0);
    }

    private String getString(int addr) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte b; (b = cpu.memoryMap.readByte(addr)) != 0; addr++) sb.append((char) (b & 0xFF));
        return sb.toString();
    }

    private static int lo(double d) { return (int) Double.doubleToRawLongBits(d); }
    private static int hi(double d) { return (int) (Double.doubleToRawLongBits(d) >>> 32); }
    private static int lo(long v) { return (int) v; }
    private static int hi(long v) { return (int) (v >>> 32); }

    @Test
    public void symbolsComeFromEspIdf() {
        assertEquals(0x40000018, Esp32c3Rom.address("rtc_get_reset_reason"));
        assertEquals(0x40000040, Esp32c3Rom.address("ets_printf"));
        assertEquals("memset", Esp32c3Rom.symbol(0x40000354));
    }

    @Test
    public void stringFunctions() throws Exception {
        putString(DATA, "hello world");
        assertEquals(11, call("strlen", DATA));
        assertEquals(5, call("strnlen", DATA, 5));
        assertEquals(DATA + 4, call("strchr", DATA, 'o'));
        assertEquals(DATA + 7, call("strrchr", DATA, 'o'));
        assertEquals(DATA + 11, call("strchr", DATA, 0));
        assertEquals(0, call("strchr", DATA, 'z'));
        putString(DATA + 0x100, "wor");
        assertEquals(DATA + 6, call("strstr", DATA, DATA + 0x100));
        assertEquals(DATA + 2, call("memchr", DATA, 'l', 11));

        assertEquals(DATA, call("memset", DATA, 'x', 3));
        assertEquals("xxxlo world", getString(DATA));

        putString(DATA + 0x200, "ab");
        putString(DATA + 0x300, "cd");
        assertEquals(DATA + 0x200, call("strcat", DATA + 0x200, DATA + 0x300));
        assertEquals("abcd", getString(DATA + 0x200));

        assertEquals(11, call("strlcpy", DATA + 0x400, DATA, 4));
        assertEquals("xxx", getString(DATA + 0x400));
    }

    @Test
    public void numberFunctions() throws Exception {
        putString(DATA, "  -42xyz");
        assertEquals(-42, call("atoi", DATA));

        putString(DATA, "0x1fZ");
        int endptr = DATA + 0x100;
        assertEquals(0x1f, call("strtoul", DATA, endptr, 0));
        assertEquals(DATA + 4, cpu.memoryMap.read32(endptr));
        putString(DATA, "777");
        assertEquals(0777, call("strtoul", DATA, 0, 8));

        assertEquals(DATA, call("itoa", -123, DATA, 10));
        assertEquals("-123", getString(DATA));
        call("itoa", -1, DATA, 16);
        assertEquals("ffffffff", getString(DATA));

        call("div", -7, 2);
        assertEquals(-3, cpu.reg[10]);
        assertEquals(-1, cpu.reg[11]);
    }

    @Test
    public void softFloatDouble() throws Exception {
        call("__adddf3", lo(1.5), hi(1.5), lo(2.25), hi(2.25));
        assertEquals(3.75, Double.longBitsToDouble(result64()), 0);
        call("__muldf3", lo(0.1), hi(0.1), lo(3.0), hi(3.0));
        assertEquals(0.1 * 3.0, Double.longBitsToDouble(result64()), 0);
        call("__divdf3", lo(1.0), hi(1.0), lo(3.0), hi(3.0));
        assertEquals(1.0 / 3.0, Double.longBitsToDouble(result64()), 0);
        assertEquals(-7, call("__fixdfsi", lo(-7.9), hi(-7.9)));
        call("__floatsidf", -5);
        assertEquals(-5.0, Double.longBitsToDouble(result64()), 0);
        call("__floatunsidf", -1);
        assertEquals(4294967295.0, Double.longBitsToDouble(result64()), 0);
    }

    @Test
    public void softFloatComparisonsFollowLibgcc() throws Exception {
        double nan = Double.NaN;
        assertTrue(call("__ltdf2", lo(1.0), hi(1.0), lo(2.0), hi(2.0)) < 0);
        assertFalse(call("__ltdf2", lo(nan), hi(nan), lo(2.0), hi(2.0)) < 0);
        assertFalse(call("__gtdf2", lo(nan), hi(nan), lo(2.0), hi(2.0)) > 0);
        assertFalse(call("__ledf2", lo(nan), hi(nan), lo(2.0), hi(2.0)) <= 0);
        assertFalse(call("__gedf2", lo(nan), hi(nan), lo(2.0), hi(2.0)) >= 0);
        assertEquals(0, call("__eqdf2", lo(2.0), hi(2.0), lo(2.0), hi(2.0)));
        assertNotEquals(0, call("__eqdf2", lo(nan), hi(nan), lo(nan), hi(nan)));
        assertNotEquals(0, call("__unorddf2", lo(nan), hi(nan), lo(1.0), hi(1.0)));
    }

    @Test
    public void softFloatSingle() throws Exception {
        int a = Float.floatToRawIntBits(1.25f), b = Float.floatToRawIntBits(0.5f);
        assertEquals(1.75f, Float.intBitsToFloat(call("__addsf3", a, b)), 0);
        call("__extendsfdf2", a);
        assertEquals(1.25, Double.longBitsToDouble(result64()), 0);
        assertEquals(1.25f, Float.intBitsToFloat(call("__truncdfsf2", lo(1.25), hi(1.25))), 0);
    }

    @Test
    public void int64Helpers() throws Exception {
        long a = 10_000_000_000L, b = -3;
        call("__divdi3", lo(a), hi(a), lo(b), hi(b));
        assertEquals(a / b, result64());
        call("__moddi3", lo(a), hi(a), lo(b), hi(b));
        assertEquals(a % b, result64());
        long u = 0xFFFF_FFFF_FFFF_FFF0L;
        call("__udivdi3", lo(u), hi(u), 16, 0);
        assertEquals(Long.divideUnsigned(u, 16), result64());
        call("__umoddi3", lo(u), hi(u), 7, 0);
        assertEquals(Long.remainderUnsigned(u, 7), result64());
        assertEquals(0x78563412, call("__bswapsi2", 0x12345678));
        assertEquals(3, call("__clzsi2", 0x10000000));
        assertEquals(4, call("__ctzsi2", 0x10));
        assertEquals(5, call("__ffssi2", 0x10));
        assertEquals(0, call("__ffssi2", 0));
    }

    @Test
    public void everyRomLibgccFunctionHasAStub() throws Exception {
        // a call to a function without a stub raises a BusErrorException naming it
        String[] all = {"__absvdi2", "__absvsi2", "__adddf3", "__addsf3", "__addvdi3", "__addvsi3", "__ashldi3",
            "__ashrdi3", "__bswapdi2", "__bswapsi2", "__clear_cache", "__clrsbdi2", "__clrsbsi2", "__clzdi2",
            "__clzsi2", "__cmpdi2", "__ctzdi2", "__ctzsi2", "__divdi3", "__divsi3", "__divsf3", "__divdf3",
            "__eqdf2", "__eqsf2", "__extendsfdf2", "__ffsdi2", "__ffssi2", "__fixdfdi", "__fixdfsi", "__fixsfdi",
            "__fixsfsi", "__fixunsdfsi", "__fixunssfdi", "__fixunssfsi", "__floatdidf", "__floatdisf",
            "__floatsidf", "__floatsisf", "__floatundidf", "__floatundisf", "__floatunsidf", "__floatunsisf",
            "__gcc_bcmp", "__gedf2", "__gesf2", "__gtdf2", "__gtsf2", "__ledf2", "__lesf2", "__lshrdi3",
            "__ltdf2", "__ltsf2", "__moddi3", "__modsi3", "__muldf3", "__muldi3", "__mulsf3", "__mulsi3",
            "__mulvdi3", "__mulvsi3", "__nedf2", "__negdf2", "__negdi2", "__negsf2", "__negvdi2", "__negvsi2",
            "__nesf2", "__paritysi2", "__popcountdi2", "__popcountsi2", "__powidf2", "__powisf2", "__subdf3",
            "__subsf3", "__subvdi3", "__subvsi3", "__truncdfsf2", "__ucmpdi2", "__udiv_w_sdiv", "__udivdi3",
            "__udivmoddi4", "__udivsi3", "__umoddi3", "__umodsi3", "__unorddf2", "__unordsf2"};
        for (String name : all) {
            setUp();
            // arguments are arbitrary, so a stub may fault on them; it must not be missing
            try {
                call(name, DATA, 1, DATA + 8, 1, DATA + 16, 1, 1, 1);
            } catch (BusErrorException e) {
                assertFalse(name + ": " + e.getMessage(), e.getMessage().contains("unimplemented"));
            }
        }
    }

    @Test
    public void int64ShiftsAndCompares() throws Exception {
        long v = 0x8000_0000_0000_0001L;
        call("__ashldi3", lo(v), hi(v), 4);
        assertEquals(v << 4, result64());
        call("__ashrdi3", lo(v), hi(v), 36);
        assertEquals(v >> 36, result64());
        call("__lshrdi3", lo(v), hi(v), 36);
        assertEquals(v >>> 36, result64());
        call("__muldi3", lo(123456789L), hi(123456789L), lo(-1000L), hi(-1000L));
        assertEquals(-123456789000L, result64());
        assertEquals(0, call("__cmpdi2", lo(-1L), hi(-1L), 0, 0));   // -1 < 0
        assertEquals(2, call("__ucmpdi2", lo(-1L), hi(-1L), 0, 0));  // 0xFFFF... > 0 unsigned
        assertEquals(1, call("__cmpdi2", 5, 0, 5, 0));
    }

    @Test
    public void int32Helpers() throws Exception {
        assertEquals(-3, call("__divsi3", -7, 2));
        assertEquals(-1, call("__modsi3", -7, 2));
        assertEquals(Integer.divideUnsigned(-7, 2), call("__udivsi3", -7, 2));
        assertEquals(Integer.remainderUnsigned(-7, 2), call("__umodsi3", -7, 2));
        assertEquals(-14, call("__mulsi3", -7, 2));
        assertEquals(1, call("__paritysi2", 0b1011));
        assertEquals(30, call("__clrsbsi2", 1));
        assertEquals(31, call("__clrsbsi2", -1));
    }

    @Test
    public void udivmoddi4StoresTheRemainder() throws Exception {
        long n = 1_000_000_000_007L;
        call("__udivmoddi4", lo(n), hi(n), 1000, 0, DATA);
        assertEquals(n / 1000, result64());
        assertEquals(7, cpu.memoryMap.read32(DATA));
        assertEquals(0, cpu.memoryMap.read32(DATA + 4));
    }

    @Test
    public void overflowCheckingHelpersAbortOnOverflow() throws Exception {
        assertEquals(5, call("__addvsi3", 2, 3));
        assertNull(cpu.haltReason());
        call("__addvsi3", Integer.MAX_VALUE, 1);
        assertTrue(cpu.haltReason(), cpu.haltReason().contains("__addvsi3"));
        setUp();
        call("__mulvdi3", lo(Long.MAX_VALUE), hi(Long.MAX_VALUE), 2, 0);
        assertTrue(cpu.haltReason(), cpu.haltReason().contains("__mulvdi3"));
    }

    @Test
    public void moreFloatHelpers() throws Exception {
        call("__negdf2", lo(2.5), hi(2.5));
        assertEquals(-2.5, Double.longBitsToDouble(result64()), 0);
        assertEquals(-1.5f, Float.intBitsToFloat(call("__negsf2", Float.floatToRawIntBits(1.5f))), 0);
        assertEquals((int) 3_000_000_000L, call("__fixunsdfsi", lo(3e9), hi(3e9)));
        call("__floatundidf", -1, -1);
        assertEquals(18446744073709551615.0, Double.longBitsToDouble(result64()), 0);
        call("__powidf2", lo(2.0), hi(2.0), 10);
        assertEquals(1024.0, Double.longBitsToDouble(result64()), 0);
        call("__powidf2", lo(2.0), hi(2.0), -2);
        assertEquals(0.25, Double.longBitsToDouble(result64()), 0);
        assertTrue(call("__ltsf2", Float.floatToRawIntBits(1f), Float.floatToRawIntBits(2f)) < 0);
        assertNotEquals(0, call("__unordsf2", Float.floatToRawIntBits(Float.NaN), 0));
    }

    @Test
    public void complexMultiplyAndDivide() throws Exception {
        // (1 + 2i)(3 + 4i) = -5 + 10i, as _Complex float in a0/a1
        call("__mulsc3", Float.floatToRawIntBits(1f), Float.floatToRawIntBits(2f),
                Float.floatToRawIntBits(3f), Float.floatToRawIntBits(4f));
        assertEquals(-5f, Float.intBitsToFloat(cpu.reg[10]), 0);
        assertEquals(10f, Float.intBitsToFloat(cpu.reg[11]), 0);
        // (-5 + 10i) / (3 + 4i) = 1 + 2i, as _Complex double through the pointer in a0;
        // the four doubles take a1:a2, a3:a4, a5:a6 and a7 + one stack word
        call("__divdc3", DATA, lo(-5.0), hi(-5.0), lo(10.0), hi(10.0), lo(3.0), hi(3.0), lo(4.0), hi(4.0));
        long re = (cpu.memoryMap.read32(DATA) & 0xFFFFFFFFL) | ((long) cpu.memoryMap.read32(DATA + 4) << 32);
        long im = (cpu.memoryMap.read32(DATA + 8) & 0xFFFFFFFFL) | ((long) cpu.memoryMap.read32(DATA + 12) << 32);
        assertEquals(1.0, Double.longBitsToDouble(re), 1e-15);
        assertEquals(2.0, Double.longBitsToDouble(im), 1e-15);
    }

    @Test
    public void gccBcmp() throws Exception {
        putString(DATA, "abcd");
        putString(DATA + 0x10, "abXd");
        assertEquals(0, call("__gcc_bcmp", DATA, DATA + 0x10, 2));
        assertNotEquals(0, call("__gcc_bcmp", DATA, DATA + 0x10, 4));
    }

    @Test
    public void crcAndMd5() throws Exception {
        putString(DATA, "123456789");
        assertEquals(0xCBF43926, call("crc32_le", 0, DATA, 9));

        int ctx = DATA + 0x100, digest = DATA + 0x200;
        putString(DATA, "abc");
        call("MD5Init", ctx);
        call("MD5Update", ctx, DATA, 3);
        call("MD5Final", digest, ctx);
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 16; i++) hex.append(String.format("%02x", cpu.memoryMap.readByte(digest + i) & 0xFF));
        assertEquals("900150983cd24fb0d6963f7d28e17f72", hex.toString());
    }

    @Test
    public void etsPrintfWritesToUart() throws Exception {
        putString(DATA, "%d|%5s|%-4x|%08X|%c|%lld|%u|%%|%p");
        putString(DATA + 0x100, "ab");
        long big = -1234567890123L;
        // a0 fmt, a1 int, a2 str, a3 int, a4 int, a5 char, a6:a7 long long, then the stack
        int n = call("ets_printf", DATA, -5, DATA + 0x100, 0xab, 0xbeef, 'Z', lo(big), hi(big), -1, 0x3fc80000);
        String expected = "-5|   ab|ab  |0000BEEF|Z|" + big + "|4294967295|%|0x3fc80000";
        assertEquals(expected, testOut.toString());
        assertEquals(expected.length(), n);
    }

    @Test
    public void etsPrintfAlignsLongLongToEvenRegister() throws Exception {
        putString(DATA, "%llu");
        long v = 0x1_0000_0002L;
        // slot 1 (a1) is odd, so the 64-bit argument is in a2:a3 and a1 is skipped
        call("ets_printf", DATA, 0xdead, lo(v), hi(v));
        assertEquals(Long.toString(v), testOut.toString());
    }

    @Test
    public void unimplementedRomFunctionIsNamed() throws Exception {
        try {
            call("ppTxPkt", DATA); // Wi-Fi internals are not stubbed
            fail("expected a bus error");
        } catch (BusErrorException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ppTxPkt"));
        }
    }

    @Test
    public void softwareResetHalts() throws Exception {
        call("software_reset");
        assertEquals("software_reset", cpu.haltReason());
    }

    @Test
    public void analogI2cRegistersKeepWritesAndReportCalibrationDone() throws Exception {
        call("rom_i2c_writeReg", 0x66, 0, 4, 0xA5);
        assertEquals(0xA5, call("rom_i2c_readReg", 0x66, 0, 4));
        call("rom_i2c_writeReg_Mask", 0x66, 0, 4, 3, 2, 0); // clear bits 3:2
        assertEquals(0xA1, call("rom_i2c_readReg", 0x66, 0, 4));
        assertEquals(0x5, call("rom_i2c_readReg_Mask", 0x66, 0, 4, 7, 5));
        assertEquals(1, call("rom_i2c_readReg_Mask", 0x61, 0, 3, 0, 0)); // I2C_ULP_O_DONE_FLAG
        assertEquals(1, call("rom_i2c_readReg_Mask", 0x61, 0, 3, 3, 3)); // I2C_ULP_BG_O_DONE_FLAG
    }

    @Test
    public void systemQueries() throws Exception {
        assertEquals(1, call("rtc_get_reset_reason", 0));
        call("ets_update_cpu_frequency", 80);
        assertEquals(80, call("ets_get_cpu_frequency"));
        assertEquals(32, call("Cache_Get_ICache_Line_Size"));
    }
}
