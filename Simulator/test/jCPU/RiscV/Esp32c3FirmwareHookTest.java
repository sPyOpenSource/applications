package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

/** Firmware function hooks, per-build hook selection, and illegal-instruction traps. */
public class Esp32c3FirmwareHookTest {
    private static final int BASE = Esp32c3MemoryMap.SRAM_BASE;

    private static CPU load(int... words) throws Exception {
        byte[] image = new byte[words.length * 4];
        for (int i = 0; i < words.length; i++)
            for (int k = 0; k < 4; k++) image[4 * i + k] = (byte) (words[i] >> (8 * k));
        CPU cpu = Esp32c3Loader.loadImage(image);
        cpu.pc = BASE;
        return cpu;
    }

    @Test
    public void hookedFunctionReturnsTheGivenValue() throws Exception {
        // jal ra, +8; j .; (func:) li a0, 1; ret
        CPU cpu = load(0x008000ef, 0x0000006f, 0x00100513, 0x00008067);
        cpu.rom.hookReturn(BASE + 8, "func", 42);
        for (int i = 0; i < 5; i++) cpu.step();
        assertEquals(42, cpu.reg[10]);       // the function body (li a0, 1) never ran
        assertEquals(BASE + 4, cpu.pc());
    }

    @Test
    public void unhookedFunctionRunsNormally() throws Exception {
        CPU cpu = load(0x008000ef, 0x0000006f, 0x00100513, 0x00008067);
        for (int i = 0; i < 5; i++) cpu.step();
        assertEquals(1, cpu.reg[10]);
    }

    /** A one-segment app image whose segment starts with an esp_app_desc_t. */
    private static byte[] appWithElfSha(byte firstShaByte) {
        byte[] f = new byte[24 + 8 + 0x100];
        f[0] = (byte) 0xE9;                 // magic
        f[1] = 1;                           // one segment
        put32(f, 4, 0x42000020);            // entry
        f[12] = 5;                          // ESP32-C3
        put32(f, 24, 0x3C000020);           // segment load address
        put32(f, 28, 0x100);                // segment length
        put32(f, 32, Esp32c3Loader.APP_DESC_MAGIC);
        for (int i = 0; i < 32; i++) f[32 + Esp32c3Loader.APP_DESC_ELF_SHA256 + i] = (byte) (firstShaByte + i);
        return f;
    }

    private static void put32(byte[] b, int i, int v) {
        for (int k = 0; k < 4; k++) b[i + k] = (byte) (v >> (8 * k));
    }

    @Test
    public void readsTheElfShaFromTheAppDescription() {
        byte[] f = appWithElfSha((byte) 0x10);
        String sha = Esp32c3Loader.appElfSha256(f, Esp32c3Loader.parseImage(f, 0));
        assertEquals(64, sha.length());
        assertTrue(sha, sha.startsWith("101112"));
    }

    @Test
    public void imageWithoutAppDescriptionHasNoSha() {
        byte[] f = appWithElfSha((byte) 0);
        put32(f, 32, 0);                    // no magic
        assertEquals("", Esp32c3Loader.appElfSha256(f, Esp32c3Loader.parseImage(f, 0)));
    }

    @Test
    public void wifiHooksOnlyForTheKnownFlintJvmBuild() throws Exception {
        CPU other = load(0);
        Esp32c3Loader.applyFirmwareHooks(other, "00".repeat(32));
        assertFalse(other.rom.handles(Esp32c3Loader.FLINTJVM_0_8_1_C3_ESP_WIFI_INIT));
        assertFalse(other.rom.handles(Esp32c3Loader.FLINTJVM_0_8_1_C3_WIFI_IS_INIT));
        assertFalse(other.rom.handles(Esp32c3Loader.FLINTJVM_0_8_1_C3_WIFI_API_REQUEST));
    }

    private static final int OSI_TABLE = BASE + 0x200, CONFIG = BASE + 0x400, FREED = 0x3fc82000;

    /** A firmware "_free" at BASE + 0x40 that records its argument at FREED, and an OS adapter table pointing to it. */
    private static CPU flintJvm() throws Exception {
        int[] words = new int[0x50 / 4];
        words[0x40 / 4] = 0x3fc822b7;     // lui t0, 0x3fc82
        words[0x44 / 4] = 0x00a2a023;     // sw a0, 0(t0)
        words[0x48 / 4] = 0x00008067;     // ret
        CPU cpu = load(words);
        cpu.memoryMap.write32(OSI_TABLE + Esp32c3Loader.OSI_FREE, BASE + 0x40);
        cpu.memoryMap.write32(CONFIG, OSI_TABLE);   // wifi_init_config_t.osi_funcs
        Esp32c3Loader.applyFirmwareHooks(cpu, Esp32c3Loader.FLINTJVM_0_8_1_C3);
        return cpu;
    }

    private static int call(CPU cpu, int func, int a0) throws Exception {
        cpu.reg[2] = BASE + 0x8000;
        cpu.reg[10] = a0;
        cpu.reg[1] = BASE + 0x4c;
        cpu.pc = func;
        cpu.step();
        assertEquals("returns to the caller", BASE + 0x4c, cpu.pc());
        return cpu.reg[10];
    }

    @Test
    public void fakeEspWifiInitInstallsTheOsAdapterTable() throws Exception {
        CPU cpu = flintJvm();
        int gOsi = Esp32c3Rom.address("g_osi_funcs_p");
        assertEquals(Esp32c3Loader.ESP_ERR_INVALID_ARG, call(cpu, Esp32c3Loader.FLINTJVM_0_8_1_C3_ESP_WIFI_INIT, 0));
        assertEquals(0, cpu.memoryMap.read32(gOsi));
        assertEquals(Esp32c3Loader.ESP_OK, call(cpu, Esp32c3Loader.FLINTJVM_0_8_1_C3_ESP_WIFI_INIT, CONFIG));
        assertEquals(OSI_TABLE, cpu.memoryMap.read32(gOsi));
        assertEquals(1, call(cpu, Esp32c3Loader.FLINTJVM_0_8_1_C3_WIFI_IS_INIT, 0));
    }

    @Test
    public void wifiRequestsSucceedAndAreFreedThroughTheAdapter() throws Exception {
        CPU cpu = flintJvm();
        call(cpu, Esp32c3Loader.FLINTJVM_0_8_1_C3_ESP_WIFI_INIT, CONFIG);
        int msg = BASE + 0x600;
        assertEquals(Esp32c3Loader.ESP_OK, call(cpu, Esp32c3Loader.FLINTJVM_0_8_1_C3_WIFI_API_REQUEST, msg));
        assertEquals("message freed with the firmware's _free", msg, cpu.memoryMap.read32(FREED));
    }

    @Test
    public void circuitPythonBluetoothStartReturnsAtOnce() throws Exception {
        CPU cpu = load(0);
        Esp32c3Loader.applyFirmwareHooks(cpu, Esp32c3Loader.CIRCUITPYTHON_10_3_2_XIAO_C3);
        assertEquals(0x55, call(cpu, Esp32c3Loader.CIRCUITPYTHON_10_3_2_XIAO_C3_START_BLUETOOTH, 0x55));
        assertFalse(cpu.rom.handles(Esp32c3Loader.FLINTJVM_0_8_1_C3_ESP_WIFI_INIT));
        CPU other = load(0);
        Esp32c3Loader.applyFirmwareHooks(other, Esp32c3Loader.FLINTJVM_0_8_1_C3);
        assertFalse(other.rom.handles(Esp32c3Loader.CIRCUITPYTHON_10_3_2_XIAO_C3_START_BLUETOOTH));
    }

    @Test
    public void hooksCanBeTurnedOff() throws Exception {
        CPU flint = load(0);
        System.setProperty("esp32c3.hooks", "false");
        try {
            Esp32c3Loader.applyFirmwareHooks(flint, Esp32c3Loader.FLINTJVM_0_8_1_C3);
        } finally {
            System.clearProperty("esp32c3.hooks");
        }
        assertFalse(flint.rom.handles(Esp32c3Loader.FLINTJVM_0_8_1_C3_ESP_WIFI_INIT));
    }

    @Test
    public void unimpTrapsAsIllegalInstructionInFirmwareMode() throws Exception {
        CPU cpu = load(0x00010000);          // c.unimp (0x0000), then c.nop
        cpu.setTrapHandling(true);
        cpu.csrWrite(CPU.MTVEC, (BASE + 0x100) | 1);
        cpu.step();
        assertEquals(BASE + 0x100, cpu.pc());
        assertEquals(CPU.CAUSE_ILLEGAL_INSTRUCTION, cpu.csrRead(CPU.MCAUSE));
        assertEquals(BASE, cpu.csrRead(CPU.MEPC));
        assertEquals(0, cpu.csrRead(CPU.MTVAL));
    }

    @Test
    public void unknownOpcodeTrapsWithTheInstructionInMtval() throws Exception {
        CPU cpu = load(0x1234567f);          // opcode 0x7F: not RV32IMC
        cpu.setTrapHandling(true);
        cpu.csrWrite(CPU.MTVEC, BASE + 0x100);
        cpu.step();
        assertEquals(BASE + 0x100, cpu.pc());
        assertEquals(CPU.CAUSE_ILLEGAL_INSTRUCTION, cpu.csrRead(CPU.MCAUSE));
        assertEquals(0x1234567f, cpu.csrRead(CPU.MTVAL));
    }

    @Test
    public void illegalInstructionIsSkippedOutsideFirmwareMode() throws Exception {
        CPU cpu = load(0x00010000);
        cpu.step();
        assertEquals(BASE + 2, cpu.pc());
    }
}
