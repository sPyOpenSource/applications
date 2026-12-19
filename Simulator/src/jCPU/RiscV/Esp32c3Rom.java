package jCPU.RiscV;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

/**
 * Java stand-ins for the ESP32-C3 mask ROM (0x40000000-0x4005FFFF).
 *
 * <p>Firmware reaches ROM code through fixed entry points (see
 * {@code esp32c3.rom.symbols}, taken from ESP-IDF's ROM linker scripts). When
 * the PC lands on one that has a stub here, {@link #call(CPU)} runs the stub
 * with the RISC-V ilp32 calling convention (arguments in a0-a7 then on the
 * stack, results in a0/a1) and returns to {@code ra}. Calling an entry point
 * without a stub raises a {@link BusErrorException} naming the function.
 *
 * <p>Stubbed: the newlib string/number functions and libgcc integer and
 * soft-float helpers the ROM provides (exact), ets_printf (to UART0), and the
 * boot-time system calls, which are no-ops or return fixed values
 * (cache control, interrupt matrix, GPIO matrix). ets_delay_us advances
 * simulated time; analog I2C registers keep what is written, and the
 * I2C_ULP calibration-done flags always read as set.
 * qsort and strdup call back into firmware ({@link #callFirmware}): the
 * comparator, and malloc through newlib's syscall table.
 * Not stubbed: the Wi-Fi/PHY internals.
 */
public final class Esp32c3Rom {
    public static final int ROM_END = Esp32c3MemoryMap.ROM_BASE + 0x60000;

    @FunctionalInterface
    interface Stub {
        void run(CPU cpu) throws BusErrorException;
    }

    private static final Map<Integer, String> SYMBOLS = loadSymbols();
    private final Map<Integer, Stub> stubs = new HashMap<>();
    private final Esp32c3MemoryMap mem;
    private final UartPeripheral uart;
    private final Map<Integer, MessageDigest> md5 = new HashMap<>();
    private int cpuFrequencyMhz = 160;
    private int intrLockMie;
    // Analog registers behind the internal I2C bus, keyed by block << 8 | reg.
    private final Map<Integer, Integer> analog = new HashMap<>();
    public static final int I2C_ULP = 0x61;
    // I2C_ULP reg 3: O_DONE_FLAG (bit 0) and BG_O_DONE_FLAG (bit 3), calibration done
    private static final int I2C_ULP_DONE_FLAGS = 0x09;
    /** When true, each ROM call is logged to stderr. */
    public boolean trace = false;

    public Esp32c3Rom(Esp32c3MemoryMap mem, UartPeripheral uart) {
        this.mem = mem;
        this.uart = uart;
        registerSystem();
        registerLibc();
        registerLibgcc();
    }

    /** Start of the ROM's own .bss/.data in DRAM (ESP-IDF reserves it from the heap). */
    public static final int ROM_DRAM_BASE = 0x3FCDE710;
    /** Bottom of the 8 KiB ROM stack, which ends at ROM_DRAM_BASE. */
    public static final int ROM_STACK_BOTTOM = ROM_DRAM_BASE - 0x2000;
    /** Where this model puts the ets_rom_layout_t (in ROM data, 0x3FF00000-0x3FF1FFFF). */
    public static final int ROM_LAYOUT = Esp32c3MemoryMap.ROM_DATA_BASE;
    /** ets_rom_layout_t on ESP32-C3 (BT and Wi-Fi support, no USB OTG): 40 pointers. */
    static final int ROM_LAYOUT_WORDS = 40;
    /** A NUL-terminated version string in ROM data, returned by the *_rom_version_get stubs. */
    public static final int VERSION_STRINGS = ROM_LAYOUT + 4 * ROM_LAYOUT_WORDS;
    public static final String ROM_VERSION = "simulated";
    /** Where this model keeps the legacy SPI-flash data that rom_spiflash_legacy_data points to. */
    public static final int LEGACY_FLASH_DATA = ROM_DRAM_BASE;

    /**
     * Sets up the ROM variables firmware reads but the real ROM would have
     * initialised at power-on: {@code rom_spiflash_legacy_data} points to an
     * {@code esp_rom_spiflash_legacy_data_t} describing the flash chip
     * (chip_size from the image header, 64 KiB blocks, 4 KiB sectors,
     * 256-byte pages, no extra dummy cycles), {@code g_uart_print} is on, and
     * {@code ets_rom_layout_p} points to an {@code ets_rom_layout_t} (ESP-IDF
     * {@code esp32c3/rom/rom_layout.h}) saying ROM keeps DRAM from
     * {@link #ROM_DRAM_BASE} up and its stack below that; the BT, Wi-Fi and
     * USB ROM data ranges are empty.
     * @param flashSizeBytes
     * @throws jCPU.RiscV.BusErrorException
     */
    public void initData(int flashSizeBytes) throws BusErrorException {
        int p = LEGACY_FLASH_DATA;
        mem.write32(p, 0);                   // chip.deviceId
        mem.write32(p + 4, flashSizeBytes);  // chip.chip_size
        mem.write32(p + 8, 0x10000);         // chip.block_size
        mem.write32(p + 12, 0x1000);         // chip.sector_size
        mem.write32(p + 16, 0x100);          // chip.page_size
        mem.write32(p + 20, 0xFFFF);         // chip.status_mask
        mem.write32(p + 24, 0);              // dummy_len_plus[3], sig_matrix
        mem.write32(address("rom_spiflash_legacy_data"), p);
        mem.writeByte(address("g_uart_print"), (byte) 1);

        int layout = ROM_LAYOUT;
        int[] fields = new int[ROM_LAYOUT_WORDS];          // all other ranges empty (0)
        fields[0] = ROM_STACK_BOTTOM;                       // dram0_stack_shared_mem_start
        fields[1] = ROM_DRAM_BASE;                          // dram0_rtos_reserved_start
        fields[2] = ROM_STACK_BOTTOM;                       // stack_sentry
        fields[3] = ROM_DRAM_BASE;                          // stack
        fields[4] = ROM_STACK_BOTTOM;                       // stack_sentry_app
        fields[5] = ROM_DRAM_BASE;                          // stack_app
        for (int i = 0; i < fields.length; i++) {
            mem.setRomData32(layout + 4 * i, fields[i]);
        }
        mem.setRomData32(address("ets_rom_layout_p"), layout);

        // version strings returned by the Wi-Fi/coexistence ROM version getters
        int str = VERSION_STRINGS;
        for (String v : new String[] {ROM_VERSION}) {
            byte[] b = v.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            for (int i = 0; i <= b.length; i += 4) {
                int w = 0;
                for (int k = 0; k < 4 && i + k < b.length; k++) w |= (b[i + k] & 0xFF) << (8 * k);
                mem.setRomData32(str + i, w);
            }
        }
    }

    /** True if {@code pc} is in the ROM address range.
     * @param pc
     * @return  */
    public boolean handles(int pc) {
        if (pc >= Esp32c3MemoryMap.ROM_BASE && pc < ROM_END) {
            return true;
        }
        for (int h : hookAddresses) {   // usually empty or one entry
            if (h == pc) {
                return true;
            }
        }
        return false;
    }

    private int[] hookAddresses = new int[0];
    private final Map<Integer, String> hookNames = new HashMap<>();

    /**
     * Replaces the firmware function at {@code addr} (its first instruction)
     * with a Java stub: when the PC reaches it, the stub runs and the function
     * returns to ra, as a ROM stub does. For one specific build only, since
     * the address is that build's.
     */
    public void hook(int addr, String name, Stub s) {
        stubs.put(addr, s);
        hookNames.put(addr, name);
        hookAddresses = java.util.Arrays.copyOf(hookAddresses, hookAddresses.length + 1);
        hookAddresses[hookAddresses.length - 1] = addr;
    }

    /** Hooks {@code addr} to return {@code value} at once. */
    public void hookReturn(int addr, String name, int value) {
        hook(addr, name, cpu -> ret(cpu, value));
    }

    /** Name of the ROM entry point at {@code addr}, or null.
     * @param addr
     * @return  */
    public static String symbol(int addr) {
        return SYMBOLS.get(addr);
    }

    /**
     * Return address used when a stub calls firmware code: a ROM address with
     * no entry point. {@link #callFirmware} runs the CPU until the PC gets here.
     */
    public static final int RETURN_TRAP = ROM_END - 4;
    /** A firmware call that runs longer than this many steps is treated as hung. */
    public static final long CALLBACK_STEP_LIMIT = 100_000_000L;

    /**
     * Calls firmware function {@code func} with up to eight word arguments,
     * the way ROM code calls a callback, and returns its a0. It runs on the
     * current stack; all registers and the PC are restored afterwards. ROM
     * calls made by the function are handled as usual, so calls can nest.
     */
    public int callFirmware(CPU cpu, int func, int... args) throws BusErrorException {
        if (args.length > 8) {
            throw new IllegalArgumentException("at most 8 arguments");
        }
        int[] saved = cpu.reg.clone();
        int savedPc = cpu.pc();
        cpu.interruptsBlocked++; // the Java caller cannot be interrupted or switched away from
        try {
            System.arraycopy(args, 0, cpu.reg, 10, args.length);
            cpu.reg[1] = RETURN_TRAP;
            cpu.pc = func;
            long steps = 0;
            while (cpu.pc() != RETURN_TRAP) {
                if (cpu.haltReason() != null) {
                    throw new BusErrorException(func, "firmware callback halted: " + cpu.haltReason());
                }
                if (++steps > CALLBACK_STEP_LIMIT) {
                    throw new BusErrorException(func, "firmware callback did not return");
                }
                cpu.step();
            }
        } finally {
            cpu.interruptsBlocked--;
        }
        int result = cpu.reg[10];
        System.arraycopy(saved, 0, cpu.reg, 0, saved.length);
        cpu.pc = savedPc;
        return result;
    }

    /** Carries a BusErrorException out of a java.util.Comparator. */
    private static final class FirmwareFault extends RuntimeException {
        final BusErrorException cause;
        FirmwareFault(BusErrorException cause) { super(cause); this.cause = cause; }
    }

    /** Address of the ROM entry point {@code name}, or -1. */
    public static int address(String name) {
        for (Map.Entry<Integer, String> e : SYMBOLS.entrySet()) {
            if (e.getValue().equals(name)) {
                return e.getKey();
            }
        }
        return -1;
    }

    /** Runs the stub for the entry point at the CPU's PC and returns to ra. */
    public void call(CPU cpu) throws BusErrorException {
        int pc = cpu.pc();
        Stub s = stubs.get(pc);
        String name = hookNames.getOrDefault(pc, SYMBOLS.getOrDefault(pc, "?"));
        if (s == null) {
            throw new BusErrorException(pc, "call to unimplemented ROM function " + name
                    + " from 0x" + Integer.toHexString(cpu.reg[1]));
        }
        if (trace) {
            System.err.printf("[rom] %s(0x%x, 0x%x, 0x%x) from 0x%x%n", name, a(cpu, 0), a(cpu, 1), a(cpu, 2), cpu.reg[1]);
        }
        s.run(cpu);
        cpu.pc = cpu.reg[1];
    }


    /* ------------------------------------------------------------------ */

    private void stub(String name, Stub s) {
        int addr = address(name);
        if (addr == -1) {
            throw new IllegalStateException("no ROM symbol " + name);
        }
        stubs.put(addr, s);
    }

    private static final Stub NOP = cpu -> { };

    /** s0..s11 are x8, x9, x18..x27. */
    private static int savedRegister(int i) {
        return i < 2 ? 8 + i : 16 + i;
    }

    private void registerSystem() {
        stub("rtc_get_reset_reason", cpu -> ret(cpu, 1)); // POWERON_RESET
        stub("ets_printf", cpu -> {
            String s = format(cpu, a(cpu, 0), 1);
            for (byte b : s.getBytes(StandardCharsets.ISO_8859_1)) {
                uart.transmit(b);
            }
            ret(cpu, s.length());
        });
        stub("ets_delay_us", cpu -> cpu.advanceClock((a(cpu, 0) & 0xFFFFFFFFL) * cpuFrequencyMhz));
        stub("ets_apb_backup_init_lock_func", NOP);
        stub("esp_rom_newlib_init_common_mutexes", NOP);
        stub("uart_tx_wait_idle", NOP);
        stub("software_reset", cpu -> cpu.halt("software_reset"));
        stub("software_reset_cpu", cpu -> cpu.halt("software_reset_cpu"));

        stub("Cache_Get_ICache_Line_Size", cpu -> ret(cpu, 32));
        for (String n : new String[] {"Cache_Invalidate_Addr", "Cache_Disable_ICache", "Cache_Enable_ICache",
                "Cache_Suspend_ICache", "Cache_Resume_ICache", "Cache_Freeze_ICache_Enable",
                "Cache_Freeze_ICache_Disable", "Cache_Set_IDROM_MMU_Size"}) {
            stub(n, cpu -> ret(cpu, 0));
        }

        for (String n : new String[] {"esp_pp_rom_version_get", "esp_net80211_rom_version_get", "esp_coex_rom_version_get"}) {
            stub(n, cpu -> ret(cpu, VERSION_STRINGS));
        }
        stub("ets_get_cpu_frequency", cpu -> ret(cpu, cpuFrequencyMhz));
        stub("ets_update_cpu_frequency", cpu -> cpuFrequencyMhz = a(cpu, 0));

        stub("gpio_matrix_in", NOP);
        stub("gpio_matrix_out", NOP);
        // Interrupts: the ROM functions program the INTERRUPT_CORE0 registers
        final int intc = Esp32c3MemoryMap.INTERRUPT_BASE;
        stub("intr_matrix_set", cpu -> mem.write32(intc + 4 * a(cpu, 1), a(cpu, 2))); // (cpu_no, source, intr)
        stub("esprv_intc_int_enable", cpu -> setBits(intc + Esp32c3Intc.CPU_INT_ENABLE, a(cpu, 0), true));
        stub("esprv_intc_int_disable", cpu -> setBits(intc + Esp32c3Intc.CPU_INT_ENABLE, a(cpu, 0), false));
        stub("ets_isr_unmask", cpu -> setBits(intc + Esp32c3Intc.CPU_INT_ENABLE, a(cpu, 0), true));
        stub("ets_isr_mask", cpu -> setBits(intc + Esp32c3Intc.CPU_INT_ENABLE, a(cpu, 0), false));
        stub("esprv_intc_int_set_type", cpu ->                                        // (intr, 0 level / 1 edge)
                setBits(intc + Esp32c3Intc.CPU_INT_TYPE, 1 << a(cpu, 0), a(cpu, 1) != 0));
        stub("esprv_intc_int_set_priority", cpu -> mem.write32(intc + Esp32c3Intc.CPU_INT_PRI_0 + 4 * a(cpu, 0), a(cpu, 1)));
        stub("esprv_intc_int_set_threshold", cpu -> mem.write32(intc + Esp32c3Intc.CPU_INT_THRESH, a(cpu, 0)));
        stub("ets_isr_attach", NOP); // handlers in the ROM's own table are never called here

        // newlib's RISC-V jmp_buf (ilp32, no FPU): ra, s0..s11, sp
        stub("setjmp", cpu -> {
            int buf = cpu.reg[10];
            cpu.code.write32(buf, cpu.reg[1]);
            for (int i = 0; i < 12; i++) {
                cpu.code.write32(buf + 4 * (i + 1), cpu.reg[savedRegister(i)]);
            }
            cpu.code.write32(buf + 52, cpu.reg[2]);
            cpu.reg[10] = 0;
        });
        stub("longjmp", cpu -> {
            int buf = cpu.reg[10], value = cpu.reg[11];
            cpu.reg[1] = cpu.code.read32(buf);   // the stub returns to ra: setjmp's caller
            for (int i = 0; i < 12; i++) {
                cpu.reg[savedRegister(i)] = cpu.code.read32(buf + 4 * (i + 1));
            }
            cpu.reg[2] = cpu.code.read32(buf + 52);
            cpu.reg[10] = value == 0 ? 1 : value;
        });
        stub("ets_intr_lock", cpu -> {   // disable interrupts, remembering MIE
            intrLockMie = cpu.csrRead(CPU.MSTATUS) & CPU.MSTATUS_MIE;
            cpu.csrWrite(CPU.MSTATUS, cpu.csrRead(CPU.MSTATUS) & ~CPU.MSTATUS_MIE);
        });
        stub("ets_intr_unlock", cpu -> cpu.csrWrite(CPU.MSTATUS, cpu.csrRead(CPU.MSTATUS) | intrLockMie));
        // Analog (regi2c) registers: block, host_id, reg, [msb, lsb,] [data]
        stub("rom_i2c_readReg", cpu -> ret(cpu, analogRead(a(cpu, 0), a(cpu, 2))));
        stub("rom_i2c_writeReg", cpu -> analogWrite(a(cpu, 0), a(cpu, 2), a(cpu, 3)));
        stub("rom_i2c_readReg_Mask", cpu -> {
            int msb = a(cpu, 3) & 7, lsb = a(cpu, 4) & 7;
            ret(cpu, (analogRead(a(cpu, 0), a(cpu, 2)) >> lsb) & ((1 << (msb - lsb + 1)) - 1));
        });
        stub("rom_i2c_writeReg_Mask", cpu -> {
            int block = a(cpu, 0), reg = a(cpu, 2), msb = a(cpu, 3) & 7, lsb = a(cpu, 4) & 7;
            int mask = ((1 << (msb - lsb + 1)) - 1) << lsb;
            analogWrite(block, reg, (analogRead(block, reg) & ~mask) | ((a(cpu, 5) << lsb) & mask));
        });
        stub("ets_efuse_get_spiconfig", cpu -> ret(cpu, 0));
        stub("ets_efuse_get_wp_pad", cpu -> ret(cpu, 0));

        stub("crc32_le", cpu -> {
            int crc = ~a(cpu, 0);
            int buf = a(cpu, 1), len = a(cpu, 2);
            for (int i = 0; i < len; i++) {
                crc ^= rb(buf + i);
                for (int k = 0; k < 8; k++) {
                    crc = (crc >>> 1) ^ (0xEDB88320 & -(crc & 1));
                }
            }
            ret(cpu, ~crc);
        });
        stub("MD5Init", cpu -> md5.put(a(cpu, 0), newMd5()));
        stub("MD5Update", cpu -> {
            MessageDigest d = md5.computeIfAbsent(a(cpu, 0), k -> newMd5());
            d.update(readBytes(a(cpu, 1), a(cpu, 2)));
        });
        stub("MD5Final", cpu -> { // MD5Final(digest, context)
            MessageDigest d = md5.remove(a(cpu, 1));
            byte[] out = (d == null ? newMd5() : d).digest();
            for (int i = 0; i < out.length; i++) {
                wb(a(cpu, 0) + i, out[i]);
            }
        });
    }

    private void registerLibc() {
        stub("memset", cpu -> {
            int s = a(cpu, 0);
            for (int i = 0; i < a(cpu, 2); i++) {
                wb(s + i, a(cpu, 1));
            }
            ret(cpu, s);
        });
        stub("strlen", cpu -> ret(cpu, strlen(a(cpu, 0), Integer.MAX_VALUE)));
        stub("strnlen", cpu -> ret(cpu, strlen(a(cpu, 0), a(cpu, 1))));
        stub("memchr", cpu -> {
            int s = a(cpu, 0), c = a(cpu, 1) & 0xFF;
            for (int i = 0; i < a(cpu, 2); i++) {
                if (rb(s + i) == c) {
                    ret(cpu, s + i);
                    return;
                }
            }
            ret(cpu, 0);
        });
        stub("strchr", cpu -> {
            int s = a(cpu, 0), c = a(cpu, 1) & 0xFF;
            for (;; s++) {
                int ch = rb(s);
                if (ch == c) { ret(cpu, s); return; }
                if (ch == 0) { ret(cpu, 0); return; }
            }
        });
        stub("strrchr", cpu -> {
            int s = a(cpu, 0), c = a(cpu, 1) & 0xFF, found = 0;
            for (;; s++) {
                int ch = rb(s);
                if (ch == c) found = s;
                if (ch == 0) break;
            }
            ret(cpu, found);
        });
        stub("strstr", cpu -> {
            int h = a(cpu, 0), n = a(cpu, 1);
            int nl = strlen(n, Integer.MAX_VALUE);
            for (int p = h;; p++) {
                int i = 0;
                while (i < nl && rb(p + i) == rb(n + i)) i++;
                if (i == nl) { ret(cpu, p); return; }
                if (rb(p) == 0) { ret(cpu, 0); return; }
            }
        });
        stub("strcat", cpu -> {
            int d = a(cpu, 0), s = a(cpu, 1);
            int p = d + strlen(d, Integer.MAX_VALUE);
            int ch;
            do { ch = rb(s++); wb(p++, ch); } while (ch != 0);
            ret(cpu, d);
        });
        stub("strlcpy", cpu -> {
            int d = a(cpu, 0), s = a(cpu, 1), size = a(cpu, 2);
            int len = strlen(s, Integer.MAX_VALUE);
            if (size != 0) {
                int n = Math.min(len, size - 1);
                for (int i = 0; i < n; i++) wb(d + i, rb(s + i));
                wb(d + n, 0);
            }
            ret(cpu, len);
        });
        stub("div", cpu -> { // div_t is returned in a0 (quot) and a1 (rem)
            int n = a(cpu, 0), d = a(cpu, 1);
            cpu.reg[10] = d == 0 ? 0 : n / d;
            cpu.reg[11] = d == 0 ? n : n % d;
        });
        stub("itoa", cpu -> { // newlib: signed only in base 10
            int value = a(cpu, 0), str = a(cpu, 1), base = a(cpu, 2);
            String s = base == 10 ? Integer.toString(value)
                    : Long.toString(value & 0xFFFFFFFFL, Math.max(2, Math.min(36, base)));
            writeString(str, s);
            ret(cpu, str);
        });
        stub("atoi", cpu -> ret(cpu, (int) strtol(a(cpu, 0), 10, 0)));
        stub("qsort", this::qsort);
        stub("strdup", cpu -> {
            int s = a(cpu, 0);
            int len = strlen(s, Integer.MAX_VALUE);
            int p = malloc(cpu, len + 1);
            if (p != 0) {
                for (int i = 0; i <= len; i++) wb(p + i, rb(s + i));
            }
            ret(cpu, p);
        });
        stub("strtoul", cpu -> ret(cpu, (int) strtol(a(cpu, 0), a(cpu, 2), a(cpu, 1))));
    }

    private void registerLibgcc() {
        // double: a in a0:a1, b in a2:a3, result in a0:a1
        stub("__adddf3", cpu -> retD(cpu, d(cpu, 0) + d(cpu, 2)));
        stub("__subdf3", cpu -> retD(cpu, d(cpu, 0) - d(cpu, 2)));
        stub("__muldf3", cpu -> retD(cpu, d(cpu, 0) * d(cpu, 2)));
        stub("__divdf3", cpu -> retD(cpu, d(cpu, 0) / d(cpu, 2)));
        stub("__addsf3", cpu -> retF(cpu, f(cpu, 0) + f(cpu, 1)));
        stub("__subsf3", cpu -> retF(cpu, f(cpu, 0) - f(cpu, 1)));
        stub("__mulsf3", cpu -> retF(cpu, f(cpu, 0) * f(cpu, 1)));
        stub("__divsf3", cpu -> retF(cpu, f(cpu, 0) / f(cpu, 1)));

        // comparisons: libgcc's return conventions, including for NaN
        stub("__eqdf2", cpu -> ret(cpu, d(cpu, 0) == d(cpu, 2) ? 0 : 1));
        stub("__nedf2", cpu -> ret(cpu, d(cpu, 0) == d(cpu, 2) ? 0 : 1));
        stub("__nesf2", cpu -> ret(cpu, f(cpu, 0) == f(cpu, 1) ? 0 : 1));
        stub("__ltdf2", cpu -> ret(cpu, cmp(d(cpu, 0), d(cpu, 2), 1)));
        stub("__ledf2", cpu -> ret(cpu, cmp(d(cpu, 0), d(cpu, 2), 1)));
        stub("__gtdf2", cpu -> ret(cpu, cmp(d(cpu, 0), d(cpu, 2), -1)));
        stub("__gedf2", cpu -> ret(cpu, cmp(d(cpu, 0), d(cpu, 2), -1)));
        stub("__gtsf2", cpu -> ret(cpu, cmp(f(cpu, 0), f(cpu, 1), -1)));
        stub("__unorddf2", cpu -> ret(cpu, Double.isNaN(d(cpu, 0)) || Double.isNaN(d(cpu, 2)) ? 1 : 0));

        // conversions
        stub("__extendsfdf2", cpu -> retD(cpu, f(cpu, 0)));
        stub("__truncdfsf2", cpu -> retF(cpu, (float) d(cpu, 0)));
        stub("__fixdfsi", cpu -> ret(cpu, (int) d(cpu, 0)));
        stub("__fixdfdi", cpu -> ret64(cpu, (long) d(cpu, 0)));
        stub("__fixsfsi", cpu -> ret(cpu, (int) f(cpu, 0)));
        stub("__fixsfdi", cpu -> ret64(cpu, (long) f(cpu, 0)));
        stub("__floatsidf", cpu -> retD(cpu, a(cpu, 0)));
        stub("__floatsisf", cpu -> retF(cpu, a(cpu, 0)));
        stub("__floatunsidf", cpu -> retD(cpu, a(cpu, 0) & 0xFFFFFFFFL));
        stub("__floatunsisf", cpu -> retF(cpu, a(cpu, 0) & 0xFFFFFFFFL));
        stub("__floatdidf", cpu -> retD(cpu, l(cpu, 0)));
        stub("__floatdisf", cpu -> retF(cpu, l(cpu, 0)));
        stub("__floatundisf", cpu -> {
            long v = l(cpu, 0);
            retF(cpu, v >= 0 ? (float) v : ((float) ((v >>> 1) | (v & 1))) * 2f);
        });

        // 64-bit integer arithmetic: a in a0:a1, b in a2:a3
        stub("__divdi3", cpu -> ret64(cpu, l(cpu, 2) == 0 ? 0 : l(cpu, 0) / l(cpu, 2)));
        stub("__moddi3", cpu -> ret64(cpu, l(cpu, 2) == 0 ? l(cpu, 0) : l(cpu, 0) % l(cpu, 2)));
        stub("__udivdi3", cpu -> ret64(cpu, l(cpu, 2) == 0 ? 0 : Long.divideUnsigned(l(cpu, 0), l(cpu, 2))));
        stub("__umoddi3", cpu -> ret64(cpu, l(cpu, 2) == 0 ? l(cpu, 0) : Long.remainderUnsigned(l(cpu, 0), l(cpu, 2))));

        // bit operations
        stub("__bswapsi2", cpu -> ret(cpu, Integer.reverseBytes(a(cpu, 0))));
        stub("__bswapdi2", cpu -> ret64(cpu, Long.reverseBytes(l(cpu, 0))));
        stub("__clzsi2", cpu -> ret(cpu, Integer.numberOfLeadingZeros(a(cpu, 0))));
        stub("__clzdi2", cpu -> ret(cpu, Long.numberOfLeadingZeros(l(cpu, 0))));
        stub("__ctzsi2", cpu -> ret(cpu, Integer.numberOfTrailingZeros(a(cpu, 0))));
        stub("__ctzdi2", cpu -> ret(cpu, Long.numberOfTrailingZeros(l(cpu, 0))));
        stub("__ffssi2", cpu -> ret(cpu, a(cpu, 0) == 0 ? 0 : Integer.numberOfTrailingZeros(a(cpu, 0)) + 1));
        stub("__popcountsi2", cpu -> ret(cpu, Integer.bitCount(a(cpu, 0))));
        stub("__popcountdi2", cpu -> ret(cpu, Long.bitCount(l(cpu, 0))));
        stub("__paritysi2", cpu -> ret(cpu, Integer.bitCount(a(cpu, 0)) & 1));
        stub("__ffsdi2", cpu -> ret(cpu, l(cpu, 0) == 0 ? 0 : Long.numberOfTrailingZeros(l(cpu, 0)) + 1));
        // redundant sign bits: leading bits equal to the sign bit, minus one
        stub("__clrsbsi2", cpu -> ret(cpu, Integer.numberOfLeadingZeros(a(cpu, 0) ^ (a(cpu, 0) >> 31)) - 1));
        stub("__clrsbdi2", cpu -> ret(cpu, Long.numberOfLeadingZeros(l(cpu, 0) ^ (l(cpu, 0) >> 63)) - 1));

        // 64-bit shifts: value in a0:a1, count in a2
        stub("__ashldi3", cpu -> ret64(cpu, l(cpu, 0) << (a(cpu, 2) & 63)));
        stub("__ashrdi3", cpu -> ret64(cpu, l(cpu, 0) >> (a(cpu, 2) & 63)));
        stub("__lshrdi3", cpu -> ret64(cpu, l(cpu, 0) >>> (a(cpu, 2) & 63)));

        // 32-bit arithmetic (division by zero gives what RV32M's div/rem give)
        stub("__mulsi3", cpu -> ret(cpu, a(cpu, 0) * a(cpu, 1)));
        stub("__divsi3", cpu -> ret(cpu, a(cpu, 1) == 0 ? -1 : a(cpu, 0) / a(cpu, 1)));
        stub("__modsi3", cpu -> ret(cpu, a(cpu, 1) == 0 ? a(cpu, 0) : a(cpu, 0) % a(cpu, 1)));
        stub("__udivsi3", cpu -> ret(cpu, a(cpu, 1) == 0 ? -1 : Integer.divideUnsigned(a(cpu, 0), a(cpu, 1))));
        stub("__umodsi3", cpu -> ret(cpu, a(cpu, 1) == 0 ? a(cpu, 0) : Integer.remainderUnsigned(a(cpu, 0), a(cpu, 1))));

        // 64-bit arithmetic: a in a0:a1, b in a2:a3
        stub("__muldi3", cpu -> ret64(cpu, l(cpu, 0) * l(cpu, 2)));
        stub("__negdi2", cpu -> ret64(cpu, -l(cpu, 0)));
        stub("__cmpdi2", cpu -> ret(cpu, Long.compare(l(cpu, 0), l(cpu, 2)) + 1));            // 0 <, 1 ==, 2 >
        stub("__ucmpdi2", cpu -> ret(cpu, Long.signum(Long.compareUnsigned(l(cpu, 0), l(cpu, 2))) + 1));
        stub("__udivmoddi4", cpu -> { // quotient returned; remainder stored if rem != NULL (a4)
            long n = l(cpu, 0), d = l(cpu, 2);
            int remPtr = a(cpu, 4);
            long q = d == 0 ? 0 : Long.divideUnsigned(n, d), r = d == 0 ? n : Long.remainderUnsigned(n, d);
            if (remPtr != 0) {
                mem.write32(remPtr, (int) r);
                mem.write32(remPtr + 4, (int) (r >>> 32));
            }
            ret64(cpu, q);
        });
        stub("__udiv_w_sdiv", cpu -> { // (UWtype *rp, a1, a0, d): (a1:a0) / d, remainder to *rp
            long n = ((long) a(cpu, 1) << 32) | (a(cpu, 2) & 0xFFFFFFFFL);
            long d = a(cpu, 3) & 0xFFFFFFFFL;
            long q = d == 0 ? 0 : Long.divideUnsigned(n, d), r = d == 0 ? n : Long.remainderUnsigned(n, d);
            mem.write32(a(cpu, 0), (int) r);
            ret(cpu, (int) q);
        });

        // overflow-checking arithmetic: libgcc calls abort() on overflow, which halts here
        stub("__addvsi3", cpu -> ret(cpu, (int) checked(cpu, "__addvsi3", (long) a(cpu, 0) + a(cpu, 1))));
        stub("__subvsi3", cpu -> ret(cpu, (int) checked(cpu, "__subvsi3", (long) a(cpu, 0) - a(cpu, 1))));
        stub("__mulvsi3", cpu -> ret(cpu, (int) checked(cpu, "__mulvsi3", (long) a(cpu, 0) * a(cpu, 1))));
        stub("__negvsi2", cpu -> ret(cpu, (int) checked(cpu, "__negvsi2", -(long) a(cpu, 0))));
        stub("__absvsi2", cpu -> ret(cpu, (int) checked(cpu, "__absvsi2", Math.abs((long) a(cpu, 0)))));
        stub("__addvdi3", cpu -> ret64(cpu, exact(cpu, "__addvdi3", () -> Math.addExact(l(cpu, 0), l(cpu, 2)))));
        stub("__subvdi3", cpu -> ret64(cpu, exact(cpu, "__subvdi3", () -> Math.subtractExact(l(cpu, 0), l(cpu, 2)))));
        stub("__mulvdi3", cpu -> ret64(cpu, exact(cpu, "__mulvdi3", () -> Math.multiplyExact(l(cpu, 0), l(cpu, 2)))));
        stub("__negvdi2", cpu -> ret64(cpu, exact(cpu, "__negvdi2", () -> Math.negateExact(l(cpu, 0)))));
        stub("__absvdi2", cpu -> ret64(cpu, exact(cpu, "__absvdi2", () -> Math.absExact(l(cpu, 0)))));

        // more float: single-precision comparisons, negation, unsigned conversions, powi
        stub("__eqsf2", cpu -> ret(cpu, f(cpu, 0) == f(cpu, 1) ? 0 : 1));
        stub("__ltsf2", cpu -> ret(cpu, cmp(f(cpu, 0), f(cpu, 1), 1)));
        stub("__lesf2", cpu -> ret(cpu, cmp(f(cpu, 0), f(cpu, 1), 1)));
        stub("__gesf2", cpu -> ret(cpu, cmp(f(cpu, 0), f(cpu, 1), -1)));
        stub("__unordsf2", cpu -> ret(cpu, Float.isNaN(f(cpu, 0)) || Float.isNaN(f(cpu, 1)) ? 1 : 0));
        stub("__negdf2", cpu -> ret64(cpu, l(cpu, 0) ^ Long.MIN_VALUE));   // flips the sign bit only
        stub("__negsf2", cpu -> ret(cpu, a(cpu, 0) ^ Integer.MIN_VALUE));
        stub("__fixunsdfsi", cpu -> ret(cpu, (int) toUnsigned(d(cpu, 0))));
        stub("__fixunssfsi", cpu -> ret(cpu, (int) toUnsigned(f(cpu, 0))));
        stub("__fixunssfdi", cpu -> ret64(cpu, toUnsigned(f(cpu, 0))));
        stub("__floatundidf", cpu -> {
            long v = l(cpu, 0);
            retD(cpu, v >= 0 ? (double) v : ((double) ((v >>> 1) | (v & 1))) * 2.0);
        });
        stub("__powidf2", cpu -> { // libgcc's algorithm, so rounding matches
            double x = d(cpu, 0), y;
            int m = a(cpu, 2);
            long n = Math.abs((long) m);
            y = (n & 1) != 0 ? x : 1;
            while ((n >>>= 1) != 0) {
                x = x * x;
                if ((n & 1) != 0) y = y * x;
            }
            retD(cpu, m < 0 ? 1 / y : y);
        });
        stub("__powisf2", cpu -> {
            float x = f(cpu, 0), y;
            int m = a(cpu, 1);
            long n = Math.abs((long) m);
            y = (n & 1) != 0 ? x : 1;
            while ((n >>>= 1) != 0) {
                x = x * x;
                if ((n & 1) != 0) y = y * x;
            }
            retF(cpu, m < 0 ? 1 / y : y);
        });

        // complex: _Complex float (8 bytes) comes back in a0/a1; _Complex double
        // (16 bytes) is returned through a pointer in a0, so its four double
        // arguments start at a1 (not register-pair aligned: a7 + stack for the last).
        stub("__mulsc3", cpu -> retComplexF(cpu, complexMul(f(cpu, 0), f(cpu, 1), f(cpu, 2), f(cpu, 3))));
        stub("__divsc3", cpu -> retComplexF(cpu, complexDiv(f(cpu, 0), f(cpu, 1), f(cpu, 2), f(cpu, 3))));
        stub("__muldc3", cpu -> retComplexD(cpu, complexMul(d(cpu, 1), d(cpu, 3), d(cpu, 5), d(cpu, 7))));
        stub("__divdc3", cpu -> retComplexD(cpu, complexDiv(d(cpu, 1), d(cpu, 3), d(cpu, 5), d(cpu, 7))));

        stub("__gcc_bcmp", cpu -> { // 0 if equal, else the difference of the first differing bytes
            int p = a(cpu, 0), q = a(cpu, 1), n = a(cpu, 2);
            for (int i = 0; i < n; i++) {
                int x = rb(p + i), y = rb(q + i);
                if (x != y) { ret(cpu, x - y); return; }
            }
            ret(cpu, 0);
        });
        stub("__clear_cache", NOP); // no instruction cache to flush
    }

    private int analogRead(int block, int reg) {
        int v = analog.getOrDefault(((block & 0xFF) << 8) | (reg & 0xFF), 0);
        if ((block & 0xFF) == I2C_ULP && (reg & 0xFF) == 3) {
            v |= I2C_ULP_DONE_FLAGS; // calibrations finish at once
        }
        return v & 0xFF;
    }

    private void analogWrite(int block, int reg, int value) {
        analog.put(((block & 0xFF) << 8) | (reg & 0xFF), value & 0xFF);
    }

    /**
     * qsort(base, nmemb, size, compar). Sorts an index list with the firmware's
     * comparator (called with pointers to the elements, which stay in place
     * while sorting), then moves the elements once into the sorted order.
     */
    private void qsort(CPU cpu) throws BusErrorException {
        int base = a(cpu, 0), n = a(cpu, 1), size = a(cpu, 2), compar = a(cpu, 3);
        if (n < 2 || size <= 0) {
            return;
        }
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        java.util.Comparator<Integer> cmp = (x, y) -> {
            try {
                return callFirmware(cpu, compar, base + x * size, base + y * size);
            } catch (BusErrorException e) {
                throw new FirmwareFault(e);
            }
        };
        try {
            try {
                java.util.Arrays.sort(order, cmp);
            } catch (IllegalArgumentException inconsistentComparator) {
                for (int i = 0; i < n; i++) order[i] = i; // fall back to insertion sort
                for (int i = 1; i < n; i++) {
                    for (int j = i; j > 0 && cmp.compare(order[j - 1], order[j]) > 0; j--) {
                        Integer t = order[j]; order[j] = order[j - 1]; order[j - 1] = t;
                    }
                }
            }
        } catch (FirmwareFault f) {
            throw f.cause;
        }
        byte[] all = readBytes(base, n * size);
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < size; k++) wb(base + i * size + k, all[order[i] * size + k]);
        }
    }

    /** malloc through newlib's syscall table, as the ROM's newlib does: _malloc_r(__getreent(), size). */
    private int malloc(CPU cpu, int size) throws BusErrorException {
        int table = mem.read32(address("syscall_table_ptr"));
        if (table == 0) {
            throw new BusErrorException(cpu.pc(), "malloc from ROM before syscall_table_ptr is set");
        }
        int getreent = mem.read32(table);      // __getreent
        int mallocR = mem.read32(table + 4);   // _malloc_r
        int reent = callFirmware(cpu, getreent);
        return callFirmware(cpu, mallocR, reent, size);
    }

    /* ---------------------------- arguments ---------------------------- */

    /** Argument slot {@code i}: a0-a7, then 4-byte stack words from sp. */
    private int a(CPU cpu, int i) throws BusErrorException {
        if (i < 8) {
            return cpu.reg[10 + i];
        }
        return mem.read32(cpu.reg[2] + 4 * (i - 8));
    }

    private long l(CPU cpu, int i) throws BusErrorException {
        return (a(cpu, i) & 0xFFFFFFFFL) | ((long) a(cpu, i + 1) << 32);
    }

    private double d(CPU cpu, int i) throws BusErrorException {
        return Double.longBitsToDouble(l(cpu, i));
    }

    private float f(CPU cpu, int i) throws BusErrorException {
        return Float.intBitsToFloat(a(cpu, i));
    }

    /** Sets or clears {@code mask} in the register at {@code addr}. */
    private void setBits(int addr, int mask, boolean set) throws BusErrorException {
        int v = mem.read32(addr);
        mem.write32(addr, set ? v | mask : v & ~mask);
    }

    private static void ret(CPU cpu, int v) {
        cpu.reg[10] = v;
    }

    private static void ret64(CPU cpu, long v) {
        cpu.reg[10] = (int) v;
        cpu.reg[11] = (int) (v >>> 32);
    }

    private static void retD(CPU cpu, double v) {
        ret64(cpu, Double.doubleToRawLongBits(v));
    }

    private static void retF(CPU cpu, float v) {
        ret(cpu, Float.floatToRawIntBits(v));
    }

    @FunctionalInterface
    private interface LongOp {
        long get() throws BusErrorException;
    }

    /** Result of an overflow-checking helper; on overflow libgcc aborts, so the CPU halts. */
    private static long checked(CPU cpu, String name, long v) {
        if (v != (int) v) {
            cpu.halt("abort() in " + name + ": integer overflow");
        }
        return v;
    }

    private static long exact(CPU cpu, String name, LongOp op) throws BusErrorException {
        try {
            return op.get();
        } catch (ArithmeticException overflow) {
            cpu.halt("abort() in " + name + ": integer overflow");
            return 0;
        }
    }

    /** Float to unsigned 64-bit, truncating; negative and NaN give 0 (out of range is undefined in C). */
    private static long toUnsigned(double v) {
        if (!(v > 0)) return 0;
        if (v >= 0x1p63) return (long) (v - 0x1p63) ^ Long.MIN_VALUE;
        return (long) v;
    }

    /** (a + ib)(c + id), with C99 Annex G recovery of infinities from NaN results (as libgcc). */
    private static double[] complexMul(double a, double b, double c, double d) {
        double ac = a * c, bd = b * d, ad = a * d, bc = b * c;
        double x = ac - bd, y = ad + bc;
        if (Double.isNaN(x) && Double.isNaN(y)) {
            boolean recalc = false;
            if (Double.isInfinite(a) || Double.isInfinite(b)) {
                a = Math.copySign(Double.isInfinite(a) ? 1 : 0, a);
                b = Math.copySign(Double.isInfinite(b) ? 1 : 0, b);
                if (Double.isNaN(c)) c = Math.copySign(0, c);
                if (Double.isNaN(d)) d = Math.copySign(0, d);
                recalc = true;
            }
            if (Double.isInfinite(c) || Double.isInfinite(d)) {
                c = Math.copySign(Double.isInfinite(c) ? 1 : 0, c);
                d = Math.copySign(Double.isInfinite(d) ? 1 : 0, d);
                if (Double.isNaN(a)) a = Math.copySign(0, a);
                if (Double.isNaN(b)) b = Math.copySign(0, b);
                recalc = true;
            }
            if (!recalc && (Double.isInfinite(ac) || Double.isInfinite(bd)
                    || Double.isInfinite(ad) || Double.isInfinite(bc))) {
                if (Double.isNaN(a)) a = Math.copySign(0, a);
                if (Double.isNaN(b)) b = Math.copySign(0, b);
                if (Double.isNaN(c)) c = Math.copySign(0, c);
                if (Double.isNaN(d)) d = Math.copySign(0, d);
                recalc = true;
            }
            if (recalc) {
                x = Double.POSITIVE_INFINITY * (a * c - b * d);
                y = Double.POSITIVE_INFINITY * (a * d + b * c);
            }
        }
        return new double[] {x, y};
    }

    /** (a + ib) / (c + id) by Smith's method, with C99 Annex G handling of zeros and infinities. */
    private static double[] complexDiv(double a, double b, double c, double d) {
        double x, y;
        if (Math.abs(c) < Math.abs(d)) {
            double ratio = c / d, denom = c * ratio + d;
            x = (a * ratio + b) / denom;
            y = (b * ratio - a) / denom;
        } else {
            double ratio = d / c, denom = d * ratio + c;
            x = (b * ratio + a) / denom;
            y = (b - a * ratio) / denom;
        }
        if (Double.isNaN(x) && Double.isNaN(y)) {
            if (c == 0 && d == 0 && (!Double.isNaN(a) || !Double.isNaN(b))) {
                x = Math.copySign(Double.POSITIVE_INFINITY, c) * a;
                y = Math.copySign(Double.POSITIVE_INFINITY, c) * b;
            } else if ((Double.isInfinite(a) || Double.isInfinite(b)) && Double.isFinite(c) && Double.isFinite(d)) {
                a = Math.copySign(Double.isInfinite(a) ? 1 : 0, a);
                b = Math.copySign(Double.isInfinite(b) ? 1 : 0, b);
                x = Double.POSITIVE_INFINITY * (a * c + b * d);
                y = Double.POSITIVE_INFINITY * (b * c - a * d);
            } else if ((Double.isInfinite(c) || Double.isInfinite(d)) && Double.isFinite(a) && Double.isFinite(b)) {
                c = Math.copySign(Double.isInfinite(c) ? 1 : 0, c);
                d = Math.copySign(Double.isInfinite(d) ? 1 : 0, d);
                x = 0.0 * (a * c + b * d);
                y = 0.0 * (b * c - a * d);
            }
        }
        return new double[] {x, y};
    }

    private static void retComplexF(CPU cpu, double[] z) {
        cpu.reg[10] = Float.floatToRawIntBits((float) z[0]);
        cpu.reg[11] = Float.floatToRawIntBits((float) z[1]);
    }

    /** _Complex double is returned through the pointer the caller passed in a0. */
    private void retComplexD(CPU cpu, double[] z) throws BusErrorException {
        int p = cpu.reg[10];
        long re = Double.doubleToRawLongBits(z[0]), im = Double.doubleToRawLongBits(z[1]);
        mem.write32(p, (int) re);
        mem.write32(p + 4, (int) (re >>> 32));
        mem.write32(p + 8, (int) im);
        mem.write32(p + 12, (int) (im >>> 32));
    }

    /** -1/0/1 ordering, or {@code unordered} when either value is NaN. */
    private static int cmp(double x, double y, int unordered) {
        if (Double.isNaN(x) || Double.isNaN(y)) return unordered;
        return x < y ? -1 : x > y ? 1 : 0;
    }

    /* ----------------------------- memory ------------------------------ */

    private int rb(int addr) throws BusErrorException {
        return mem.readByte(addr) & 0xFF;
    }

    private void wb(int addr, int v) throws BusErrorException {
        mem.writeByte(addr, (byte) v);
    }

    private int strlen(int s, int max) throws BusErrorException {
        int n = 0;
        while (n < max && rb(s + n) != 0) n++;
        return n;
    }

    private String readString(int s) throws BusErrorException {
        StringBuilder sb = new StringBuilder();
        for (int ch; (ch = rb(s)) != 0; s++) sb.append((char) ch);
        return sb.toString();
    }

    private byte[] readBytes(int addr, int len) throws BusErrorException {
        byte[] b = new byte[len];
        for (int i = 0; i < len; i++) b[i] = (byte) rb(addr + i);
        return b;
    }

    private void writeString(int addr, String s) throws BusErrorException {
        for (int i = 0; i < s.length(); i++) wb(addr + i, s.charAt(i));
        wb(addr + s.length(), 0);
    }

    /** strtol/strtoul: returns the value; stores the end pointer if {@code endptr} != 0. */
    private long strtol(int s, int base, int endptr) throws BusErrorException {
        int p = s;
        while (rb(p) == ' ' || (rb(p) >= '\t' && rb(p) <= '\r')) p++;
        boolean neg = false;
        if (rb(p) == '-' || rb(p) == '+') neg = rb(p++) == '-';
        if ((base == 0 || base == 16) && rb(p) == '0' && (rb(p + 1) | 0x20) == 'x' && digit(rb(p + 2)) < 16) {
            p += 2;
            base = 16;
        } else if (base == 0) {
            base = rb(p) == '0' ? 8 : 10;
        }
        long v = 0;
        int start = p;
        boolean overflow = false;
        for (int dgt; (dgt = digit(rb(p))) < base; p++) {
            v = v * base + dgt;
            if (v > 0xFFFFFFFFL) overflow = true;
        }
        if (endptr != 0) mem.write32(endptr, p == start ? s : p);
        if (overflow) return 0xFFFFFFFFL;
        return neg ? -v : v;
    }

    private static int digit(int ch) {
        if (ch >= '0' && ch <= '9') return ch - '0';
        ch |= 0x20;
        if (ch >= 'a' && ch <= 'z') return ch - 'a' + 10;
        return 99;
    }

    private static MessageDigest newMd5() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /* ----------------------------- printf ------------------------------ */

    /**
     * printf formatting with the arguments starting at slot {@code slot}.
     * Supports flags (-, 0, +, space, #), width and precision (also *),
     * length modifiers (hh, h, l, ll, z) and d i u x X o c s p %.
     * 64-bit arguments use an even (aligned) slot, as the ilp32 ABI passes
     * variadic doubleword arguments.
     */
    String format(CPU cpu, int fmt, int slot) throws BusErrorException {
        String f = readString(fmt);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < f.length(); i++) {
            char c = f.charAt(i);
            if (c != '%') { out.append(c); continue; }
            if (++i >= f.length()) break;
            boolean left = false, zero = false, plus = false, space = false, alt = false;
            for (;; i++) {
                c = f.charAt(i);
                if (c == '-') left = true;
                else if (c == '0') zero = true;
                else if (c == '+') plus = true;
                else if (c == ' ') space = true;
                else if (c == '#') alt = true;
                else break;
            }
            int width = 0, prec = -1;
            if (i < f.length() && f.charAt(i) == '*') { width = a(cpu, slot++); i++; if (width < 0) { left = true; width = -width; } }
            while (i < f.length() && Character.isDigit(f.charAt(i))) width = width * 10 + f.charAt(i++) - '0';
            if (i < f.length() && f.charAt(i) == '.') {
                i++;
                prec = 0;
                if (i < f.length() && f.charAt(i) == '*') { prec = a(cpu, slot++); i++; }
                while (i < f.length() && Character.isDigit(f.charAt(i))) prec = prec * 10 + f.charAt(i++) - '0';
            }
            int longs = 0;
            while (i < f.length() && "hlzjt".indexOf(f.charAt(i)) >= 0) {
                if (f.charAt(i) == 'l') longs++;
                i++;
            }
            if (i >= f.length()) break;
            char conv = f.charAt(i);
            String body;
            String sign = "";
            switch (conv) {
            case 'd': case 'i': case 'u': case 'x': case 'X': case 'o': {
                long v;
                if (longs >= 2) {
                    if ((slot & 1) != 0) slot++;
                    v = l(cpu, slot);
                    slot += 2;
                } else {
                    int w = a(cpu, slot++);
                    v = (conv == 'd' || conv == 'i') ? w : (w & 0xFFFFFFFFL);
                }
                if (conv == 'd' || conv == 'i') {
                    if (v < 0) sign = "-"; else if (plus) sign = "+"; else if (space) sign = " ";
                    body = Long.toUnsignedString(Math.abs(v));
                    if (v == Long.MIN_VALUE) body = "9223372036854775808";
                } else {
                    int radix = conv == 'o' ? 8 : conv == 'u' ? 10 : 16;
                    body = Long.toUnsignedString(v, radix);
                    if (conv == 'X') body = body.toUpperCase();
                    if (alt && v != 0 && radix == 16) sign = conv == 'X' ? "0X" : "0x";
                    if (alt && radix == 8) body = "0" + body;
                }
                if (prec >= 0) {
                    zero = false;
                    while (body.length() < prec) body = "0" + body;
                    if (prec == 0 && v == 0) body = "";
                }
                break;
            }
            case 'p':
                sign = "0x";
                body = Integer.toHexString(a(cpu, slot++));
                break;
            case 'c':
                body = String.valueOf((char) (a(cpu, slot++) & 0xFF));
                zero = false;
                break;
            case 's': {
                int sp = a(cpu, slot++);
                body = sp == 0 ? "(null)" : readString(sp);
                if (prec >= 0 && body.length() > prec) body = body.substring(0, prec);
                zero = false;
                break;
            }
            case '%':
                out.append('%');
                continue;
            default:
                out.append('%').append(conv);
                continue;
            }
            int pad = width - sign.length() - body.length();
            if (pad <= 0) {
                out.append(sign).append(body);
            } else if (left) {
                out.append(sign).append(body).append(" ".repeat(pad));
            } else if (zero) {
                out.append(sign).append("0".repeat(pad)).append(body);
            } else {
                out.append(" ".repeat(pad)).append(sign).append(body);
            }
        }
        return out.toString();
    }

    /* ----------------------------- symbols ----------------------------- */

    private static Map<Integer, String> loadSymbols() {
        Map<Integer, String> m = new HashMap<>();
        try (InputStream in = Esp32c3Rom.class.getResourceAsStream("esp32c3.rom.symbols")) {
            if (in == null) {
                throw new IllegalStateException("esp32c3.rom.symbols resource missing");
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split(" ");
                m.put((int) Long.parseLong(p[0], 16), p[1]);
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return m;
    }
}
