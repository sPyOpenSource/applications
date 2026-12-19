package jCPU.RiscV;

import static jCPU.RiscV.Esp32c3MemoryMap.GPIO_BASE;
import static jCPU.RiscV.Esp32c3MemoryMap.SRAM_BASE;
import static jCPU.RiscV.Esp32c3MemoryMap.SRAM_SIZE;
import static jCPU.RiscV.Esp32c3MemoryMap.UART_BASE;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Loads ESP32-C3 firmware into the simulator.
 *
 * <p>{@link #loadFirmware(byte[])} accepts what esptool and ESP-IDF produce:
 * <ul>
 *   <li>a merged flash image (second-stage bootloader at 0x0, partition table
 *       at 0x8000, app at the offset the partition table gives, usually 0x10000);</li>
 *   <li>a single app image ({@code app.bin}), which starts with the image header.</li>
 * </ul>
 * The bootloader is skipped: its job (copying RAM segments and setting up the
 * cache MMU for the flash segments) is done here, and execution starts at the
 * app's entry point.
 *
 * <p>{@link #loadImage(byte[])} keeps the old behaviour for hand-made test
 * programs: raw bytes copied to {@link Esp32c3MemoryMap#SRAM_BASE}.
 */
public final class Esp32c3Loader {
    private Esp32c3Loader() {}

    public static final int IMAGE_MAGIC = 0xE9;
    public static final int IMAGE_HEADER_SIZE = 24;
    public static final int CHIP_ID_ESP32C3 = 5;
    public static final int PARTITION_TABLE_OFFSET = 0x8000;
    public static final int PARTITION_MAGIC = 0x50AA;
    public static final int PARTITION_ENTRY_SIZE = 32;
    public static final int PARTITION_TYPE_APP = 0x00;
    public static final int PARTITION_SUBTYPE_FACTORY = 0x00;
    /** SOC_ROM_STACK_START in ESP-IDF's esp32c3 soc.h: sp at app entry. */
    public static final int ROM_STACK_TOP = 0x3FCDE710;

    /** One segment of an ESP image: where it loads and where its bytes are in the file. */
    public static final class Segment {
        public final int loadAddress;
        public final int fileOffset;
        public final int length;
        Segment(int loadAddress, int fileOffset, int length) {
            this.loadAddress = loadAddress; this.fileOffset = fileOffset; this.length = length;
        }
        @Override public String toString() {
            return String.format("0x%08x len 0x%06x (file 0x%06x) %s", loadAddress, length, fileOffset, region(loadAddress));
        }
    }

    /** A parsed ESP image header and its segment table. */
    public static final class AppImage {
        public final int offset;
        public final int entry;
        public final int chipId;
        public final List<Segment> segments;
        AppImage(int offset, int entry, int chipId, List<Segment> segments) {
            this.offset = offset; this.entry = entry; this.chipId = chipId;
            this.segments = Collections.unmodifiableList(segments);
        }
    }

    public static Esp32c3MemoryMap newBoard(CPU sim, UartPeripheral uart) {
        Esp32c3MemoryMap mem = new Esp32c3MemoryMap();
        mem.registerPeripheral(UART_BASE, 0x1000, uart);
        sim.setRom(new Esp32c3Rom(mem, uart));
        Esp32c3Gpio gpio = new Esp32c3Gpio();
        mem.registerPeripheral(GPIO_BASE, 0x1000, gpio);
        mem.registerPeripheral(Esp32c3MemoryMap.IO_MUX_BASE, 0x1000, gpio.ioMux());
        
        Esp32c3Clock clock = new Esp32c3Clock(sim::getClock);
        Esp32c3Timg timg0 = new Esp32c3Timg(clock), timg1 = new Esp32c3Timg(clock);
        Esp32c3Systimer systimer = new Esp32c3Systimer(clock);
        Esp32c3SarAdc adc = new Esp32c3SarAdc();
        Esp32c3UsbSerialJtag usb = new Esp32c3UsbSerialJtag(uart.output(), clock);
        // Keyboard input goes to the USB console too, unless a TCP client is its host;
        // Enter is sent as CR, as a serial terminal does (MicroPython's REPL needs it).
        uart.tapInput(b -> {
            if (!usb.attached()) {
                usb.receive(new byte[] {(byte) (b == '\n' ? '\r' : b)});
            }
        });
        
        Esp32c3System system = new Esp32c3System();
        Esp32c3Intc intc = new Esp32c3Intc();
        mem.registerPeripheral(Esp32c3MemoryMap.TIMG0_BASE, 0x1000, timg0);
        mem.registerPeripheral(Esp32c3MemoryMap.TIMG1_BASE, 0x1000, timg1);
        mem.registerPeripheral(Esp32c3MemoryMap.SYSTIMER_BASE, 0x1000, systimer);
        mem.registerPeripheral(Esp32c3MemoryMap.APB_SARADC_BASE, 0x1000, adc);
        mem.registerPeripheral(Esp32c3MemoryMap.USB_SERIAL_JTAG_BASE, 0x1000, usb);
        mem.registerPeripheral(Esp32c3MemoryMap.SYSTEM_BASE, 0x1000, system);
        mem.registerPeripheral(Esp32c3MemoryMap.INTERRUPT_BASE, 0x1000, intc);
        
        // interrupt lines into the matrix
        intc.connect(Esp32c3Intc.SRC_TG0_T0, timg0::interruptPending);
        intc.connect(Esp32c3Intc.SRC_TG1_T0, timg1::interruptPending);
        for (int i = 0; i < 3; i++) {
            int bit = 1 << i;
            intc.connect(Esp32c3Intc.SRC_SYSTIMER_TARGET0 + i, () -> (systimer.interruptStatus() & bit) != 0);
        }
        for (int i = 0; i < 4; i++) {
            int n = i;
            intc.connect(Esp32c3Intc.SRC_FROM_CPU_INTR0 + i, () -> system.fromCpu(n));
        }
        intc.connect(Esp32c3Intc.SRC_APB_ADC, adc::interruptPending);
        intc.connect(Esp32c3Intc.SRC_USB_SERIAL_JTAG, usb::interruptPending);
        sim.setInterruptController(intc);
        sim.setMemoryMap(mem);
        return mem;
    }

    /** Raw load for test programs: copies {@code image} to SRAM_BASE. PC is left at the reset vector. */
    public static CPU loadImage(byte[] image) throws BusErrorException {
        CPU sim = new CPU();
        Esp32c3MemoryMap mem = sim.code;
        for (int i = 0; i < Math.min(image.length, SRAM_SIZE); i++) {
            mem.writeByte(SRAM_BASE + i, image[i]);
        }
        // Also copy into CPU's code Memory so step()/go() can fetch the instructions
        /*for (int i = 0; i < Math.min(image.length, SRAM_SIZE); i++) {
            sim.code.write(SRAM_BASE + i, image[i]);
        }*/
        sim.reset();
        return sim;
    }

    /**
     * Loads a merged flash image or a single app image and points the PC at the
     * app's entry point.
     */
    public static CPU loadFirmware(byte[] flash) throws BusErrorException {
        CPU sim = new CPU();
        loadFirmware(sim, flash);
        return sim;
    }

    /** True if {@code flash} holds an ESP32-C3 app image (alone, or after a bootloader and partition table). */
    public static boolean isFirmwareImage(byte[] flash) {
        try {
            return parseImage(flash, findAppOffset(flash)).chipId == CHIP_ID_ESP32C3;
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            return false;
        }
    }

    /**
     * Loads {@code flash} into {@code sim} on a fresh board, as the ROM bootloader
     * would, and leaves it at the app's entry. {@code sim}'s reset() then reboots
     * this firmware. Used for an existing CPU, such as the GUI's.
     */
    public static void loadFirmware(CPU sim, byte[] flash) throws BusErrorException {
        AppImage app = parseImage(flash, findAppOffset(flash));
        if (app.chipId != CHIP_ID_ESP32C3) {
            System.err.println("warning: image chip id is " + app.chipId + ", not ESP32-C3 (5)");
        }
        int sizeCode = (flash[app.offset + 3] >> 4) & 0xF; // 0 = 1 MB, 1 = 2 MB, 2 = 4 MB, ...
        SpiFlashChip chip = SpiFlashChip.withImage(flash, sizeCode <= 4 ? (1 << 20) << sizeCode : 4 << 20);
        if (sim.usbConsole != null) {   // loaded before: free the old board's TCP port
            try {
                sim.usbConsole.close();
            } catch (java.io.IOException e) {
                // already closed
            }
            sim.usbConsole = null;
        }
        Esp32c3MemoryMap mem = newBoard(sim, sim.uart);
        // The cache windows and the SPI1 controller see the same flash; the file is not modified.
        mem.setFlash(chip.data());
        chip.setChangeListener(mem::flashChanged);
        mem.registerPeripheral(Esp32c3MemoryMap.SPI1_BASE, 0x1000, new Esp32c3SpiMem(chip));
        for (Segment s : app.segments) {
            if (s.length == 0) {
                continue;
            }
            if (Esp32c3MemoryMap.isFlashWindow(s.loadAddress)) {
                mem.mapFlash(s.loadAddress, s.fileOffset, s.length);
            } else if (Esp32c3MemoryMap.isLoadable(s.loadAddress)
                    && Esp32c3MemoryMap.isLoadable(s.loadAddress + s.length - 1)) {
                for (int i = 0; i < s.length; i++) {
                    mem.writeByte(s.loadAddress + i, flash[s.fileOffset + i]);
                }
            } else {
                throw new IllegalArgumentException("segment outside ESP32-C3 memory: " + s);
            }
        }
        sim.rom.initData(chip.size());
        applyFirmwareHooks(sim, appElfSha256(flash, app));
        sim.usbConsole = startTcpConsole(mem);
        sim.resetState();
        sim.setFetchFromMemoryMap(true);
        sim.setTrapHandling(true);
        sim.pc = app.entry;
        // The bootloader enters the app on the ROM stack; ESP-IDF keeps that
        // region out of its heap until the scheduler starts.
        sim.reg[2] = ROM_STACK_TOP;
        sim.firmware = chip.data();   // a reboot keeps what the firmware wrote to flash
    }

    /**
     * With -Desp32c3.usb.port=PORT (0 = any free port), serves the USB
     * Serial/JTAG console on 127.0.0.1:PORT, so a host tool can talk to the
     * firmware (see {@link Esp32c3TcpConsole}).
     */
    static Esp32c3TcpConsole startTcpConsole(Esp32c3MemoryMap mem) {
        String port = "5555";//System.getProperty("esp32c3.usb.port");
        if (port == null || port.isEmpty()) {
            return null;
        }
        try {
            Esp32c3TcpConsole console = new Esp32c3TcpConsole(mem.peripheral(Esp32c3UsbSerialJtag.class), Integer.parseInt(port));
            System.err.println("simulator: USB Serial/JTAG console on tcp://127.0.0.1:" + console.port());
            return console;
        } catch (java.io.IOException | NumberFormatException e) {
            throw new IllegalArgumentException("cannot serve the USB console on port " + port + ": " + e.getMessage(), e);
        }
    }

    /** esp_app_desc_t, at the start of the app's first segment: magic, and the ELF's SHA-256 at +0x90. */
    static final int APP_DESC_MAGIC = 0xABCD5432, APP_DESC_ELF_SHA256 = 0x90;

    /** The app's ELF SHA-256 from its esp_app_desc_t, as hex; "" if the image has none. */
    public static String appElfSha256(byte[] flash, AppImage app) {
        if (app.segments.isEmpty()) {
            return "";
        }
        int d = app.segments.get(0).fileOffset;
        if (d + APP_DESC_ELF_SHA256 + 32 > flash.length || u32(flash, d) != APP_DESC_MAGIC) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            sb.append(String.format("%02x", flash[d + APP_DESC_ELF_SHA256 + i] & 0xFF));
        }
        return sb.toString();
    }

    public static final int ESP_OK = 0, ESP_ERR_INVALID_ARG = 0x102;
    /** ELF SHA-256 of FlintJVM V0.8.1 for ESP32-C3FH4 (ESP-IDF v5.5.4). */
    public static final String FLINTJVM_0_8_1_C3 = "419c15b39f2ed9e03bb67f8c64ae02be27fde39ca61c317d19ae87ff614508ae";
    /** esp_wifi_init in that build. */
    public static final int FLINTJVM_0_8_1_C3_ESP_WIFI_INIT = 0x42083f14;
    /** The Wi-Fi library's "is Wi-Fi initialised" check (returns 1 when it is), called by every esp_wifi_* API. */
    public static final int FLINTJVM_0_8_1_C3_WIFI_IS_INIT = 0x420836cc;
    /**
     * Posts an esp_wifi_* request (a heap message, type in byte 0) to the
     * Wi-Fi task and waits for the result; every API ends here.
     */
    public static final int FLINTJVM_0_8_1_C3_WIFI_API_REQUEST = 0x42082b64;
    /** ELF SHA-256 of the FlintJVM development build V0.8.1-13-gebdf98e for ESP32-C3FH4 (ESP-IDF v5.5.4-dirty). */
    public static final String FLINTJVM_0_8_1_13_C3 = "e54c454f038e92706709bb0ecb7fb3d73d0a21e44707160dd95c83ebefb1a90b";
    /** The same three functions in that build; its Wi-Fi library is V0.8.1's, 0x3b4a bytes further on. */
    public static final int FLINTJVM_0_8_1_13_C3_ESP_WIFI_INIT = 0x42087a5e;
    public static final int FLINTJVM_0_8_1_13_C3_WIFI_IS_INIT = 0x42087216;
    public static final int FLINTJVM_0_8_1_13_C3_WIFI_API_REQUEST = 0x420866ae;
    /** Offset of _free in that build's Wi-Fi OS adapter table (g_osi_funcs_p), as the firmware uses it. */
    static final int OSI_FREE = 0xb0;

    /**
     * Patches known builds where the simulator cannot follow the firmware.
     * Wi-Fi runs in ROM tasks (ppTask) that are not emulated, so for FlintJVM
     * V0.8.1 and V0.8.1-13-gebdf98e Wi-Fi is faked: esp_wifi_init only installs the OS adapter table
     * from its config and succeeds, Wi-Fi reports itself
     * initialised, and every esp_wifi_* request succeeds at once without
     * doing anything (its message is freed as the Wi-Fi task would). Get
     * functions leave their outputs unwritten; no station ever connects.
     * Hooks are matched by the app's ELF SHA-256, so other builds are never
     * patched. Run with -Desp32c3.hooks=false to turn them off.
     */
    /** Adafruit CircuitPython 10.3.2 for the Seeed Studio XIAO ESP32C3: ELF SHA-256 from its esp_app_desc_t. */
    public static final String CIRCUITPYTHON_10_3_2_XIAO_C3 = "d2067aedef7174891f6706d667a07e23e679e38f66ebbf78df9a59bc9eb96f60";
    /**
     * supervisor_start_bluetooth() in that build. It returns at once when the
     * BLE workflow is off; otherwise it enables the Bluetooth controller,
     * which needs the ROM's Bluetooth stack.
     */
    public static final int CIRCUITPYTHON_10_3_2_XIAO_C3_START_BLUETOOTH = 0x42021a64;

    static void applyFirmwareHooks(CPU sim, String elfSha256) {
        if (!Boolean.parseBoolean(System.getProperty("esp32c3.hooks", "true"))) {
            return;
        }
        if (CIRCUITPYTHON_10_3_2_XIAO_C3.equals(elfSha256)) {
            sim.rom.hook(CIRCUITPYTHON_10_3_2_XIAO_C3_START_BLUETOOTH, "supervisor_start_bluetooth", cpu -> { });
            System.err.println("simulator: Bluetooth is not emulated; the BLE workflow stays off");
        }
        if (FLINTJVM_0_8_1_C3.equals(elfSha256)) {
            fakeWifi(sim, FLINTJVM_0_8_1_C3_ESP_WIFI_INIT, FLINTJVM_0_8_1_C3_WIFI_IS_INIT, FLINTJVM_0_8_1_C3_WIFI_API_REQUEST);
        }
        if (FLINTJVM_0_8_1_13_C3.equals(elfSha256)) {
            fakeWifi(sim, FLINTJVM_0_8_1_13_C3_ESP_WIFI_INIT, FLINTJVM_0_8_1_13_C3_WIFI_IS_INIT,
                    FLINTJVM_0_8_1_13_C3_WIFI_API_REQUEST);
        }
    }

    /** Fakes Wi-Fi for a FlintJVM build, given where its esp_wifi_init, is-initialised check and API request are. */
    private static void fakeWifi(CPU sim, int espWifiInit, int wifiIsInit, int wifiApiRequest) {
        Esp32c3Rom rom = sim.rom;
        // esp_wifi_init(const wifi_init_config_t *config): keeps only what the rest of the
        // Wi-Fi library reads, the OS adapter table (config->osi_funcs, the first field)
        rom.hook(espWifiInit, "esp_wifi_init", cpu -> {
            int config = cpu.reg[10];
            if (config == 0) {
                cpu.reg[10] = ESP_ERR_INVALID_ARG;
                return;
            }
            cpu.code.write32(Esp32c3Rom.address("g_osi_funcs_p"), cpu.code.read32(config));
            cpu.reg[10] = ESP_OK;
        });
        rom.hookReturn(wifiIsInit, "wifi_is_initialised", 1);
        rom.hook(wifiApiRequest, "wifi_api_request", cpu -> {
            int msg = cpu.reg[10];
            if (msg != 0) {
                int osi = cpu.code.read32(Esp32c3Rom.address("g_osi_funcs_p"));
                rom.callFirmware(cpu, cpu.code.read32(osi + OSI_FREE), msg);
            }
            cpu.reg[10] = ESP_OK;
        });
        System.err.println("simulator: Wi-Fi is not emulated; esp_wifi_* calls succeed without doing anything");
    }

    /**
     * Finds the app image in {@code flash}: the first app partition (factory
     * preferred) when a partition table is present, else offset 0.
     */
    public static int findAppOffset(byte[] flash) {
        if (flash.length >= PARTITION_TABLE_OFFSET + PARTITION_ENTRY_SIZE
                && u16(flash, PARTITION_TABLE_OFFSET) == PARTITION_MAGIC) {
            int firstApp = -1;
            for (int e = PARTITION_TABLE_OFFSET; e + PARTITION_ENTRY_SIZE <= flash.length; e += PARTITION_ENTRY_SIZE) {
                if (u16(flash, e) != PARTITION_MAGIC) {
                    break; // 0xEBEB (MD5 entry) or 0xFFFF (end) closes the table
                }
                int type = flash[e + 2] & 0xFF;
                int subtype = flash[e + 3] & 0xFF;
                int offset = u32(flash, e + 4);
                if (type != PARTITION_TYPE_APP || offset < 0 || offset >= flash.length
                        || (flash[offset] & 0xFF) != IMAGE_MAGIC) {
                    continue;
                }
                if (subtype == PARTITION_SUBTYPE_FACTORY) {
                    return offset;
                }
                if (firstApp < 0) {
                    firstApp = offset;
                }
            }
            if (firstApp >= 0) {
                return firstApp;
            }
            throw new IllegalArgumentException("partition table has no app partition with an image in this file");
        }
        if (flash.length > 0 && (flash[0] & 0xFF) == IMAGE_MAGIC) {
            return 0;
        }
        throw new IllegalArgumentException("not an ESP image: no 0xE9 header and no partition table at 0x8000");
    }

    /** Parses the ESP image header and segment table at {@code offset}. */
    public static AppImage parseImage(byte[] flash, int offset) {
        if (offset + IMAGE_HEADER_SIZE > flash.length || (flash[offset] & 0xFF) != IMAGE_MAGIC) {
            throw new IllegalArgumentException(String.format("no ESP image header at 0x%x", offset));
        }
        int count = flash[offset + 1] & 0xFF;
        int entry = u32(flash, offset + 4);
        int chipId = u16(flash, offset + 12);
        List<Segment> segments = new ArrayList<>();
        int p = offset + IMAGE_HEADER_SIZE;
        for (int i = 0; i < count; i++) {
            if (p + 8 > flash.length) {
                throw new IllegalArgumentException("image truncated in segment header " + i);
            }
            int addr = u32(flash, p);
            int len = u32(flash, p + 4);
            if (len < 0 || p + 8 + len > flash.length) {
                throw new IllegalArgumentException(String.format("segment %d (0x%08x) runs past end of file", i, addr));
            }
            segments.add(new Segment(addr, p + 8, len));
            p += 8 + len;
        }
        return new AppImage(offset, entry, chipId, segments);
    }

    static String region(int addr) {
        if (addr >= Esp32c3MemoryMap.IROM_BASE && addr < Esp32c3MemoryMap.IROM_BASE + Esp32c3MemoryMap.FLASH_WINDOW_SIZE) return "IROM";
        if (addr >= Esp32c3MemoryMap.DROM_BASE && addr < Esp32c3MemoryMap.DROM_BASE + Esp32c3MemoryMap.FLASH_WINDOW_SIZE) return "DROM";
        if (addr >= Esp32c3MemoryMap.IRAM_BASE && addr < Esp32c3MemoryMap.IRAM_END) return "IRAM";
        if (addr >= SRAM_BASE && addr < SRAM_BASE + SRAM_SIZE) return "DRAM";
        if (addr >= Esp32c3MemoryMap.RTC_FAST_BASE && addr < Esp32c3MemoryMap.RTC_FAST_BASE + Esp32c3MemoryMap.RTC_FAST_SIZE) return "RTC";
        return "?";
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8);
    }

    private static int u32(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16) | ((b[i + 3] & 0xFF) << 24);
    }

    public static void main(String[] args) throws Exception {
        String path = //args.length > 0 ? args[0]
            //"/Users/xuyi/Downloads/OVMF-X64-r15214/firmware/ESP32-C3FH4_FlintJVM_Release.bin";
            "/Users/xuyi/Downloads/OVMF-X64-r15214/firmware/circuitpython.bin";
        byte[] flash = Files.readAllBytes(Paths.get(path));

        /*AppImage app = parseImage(flash, findAppOffset(flash));
        System.err.printf("app image at 0x%x, entry 0x%08x, %d segments%n", app.offset, app.entry, app.segments.size());
        for (Segment s : app.segments) {
            System.err.println("  " + s);
        }*/

        CPU sim = loadFirmware(flash);
        sim.rom.trace = Boolean.getBoolean("esp32c3.romtrace"); // -Desp32c3.romtrace=true
        sim.runUntilHalt(); // firmware idles waiting for input; stop with Ctrl-C
    }
}
