package jCPU.RiscV;

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import org.junit.Test;

/** SAR ADC, USB Serial/JTAG console, SYSTEM software interrupts, cache MMU table. */
public class Esp32c3PeripheralTest {
    private long cycles;
    private final Esp32c3Clock clock = new Esp32c3Clock(() -> cycles);

    @Test
    public void adcOneShotConvertsAtOnce() {
        Esp32c3SarAdc adc = new Esp32c3SarAdc();
        adc.setInput(0, 3, 1000);
        adc.writeWord(Esp32c3SarAdc.INT_CLR, Esp32c3SarAdc.ADC1_DONE);
        int sample = Esp32c3SarAdc.ADC1_ONETIME | (3 << 25);
        adc.writeWord(Esp32c3SarAdc.ONETIME_SAMPLE, sample);
        assertEquals(0, adc.readWord(Esp32c3SarAdc.INT_RAW));           // not started yet
        adc.writeWord(Esp32c3SarAdc.ONETIME_SAMPLE, sample | Esp32c3SarAdc.ONETIME_START);
        assertEquals(Esp32c3SarAdc.ADC1_DONE, adc.readWord(Esp32c3SarAdc.INT_RAW));
        int v = adc.readWord(Esp32c3SarAdc.ADC1_DATA);
        assertTrue("value " + v, Math.abs(v - 1000) <= Esp32c3SarAdc.NOISE);
        assertFalse(adc.interruptPending());
        adc.writeWord(Esp32c3SarAdc.INT_ENA, Esp32c3SarAdc.ADC1_DONE);
        assertTrue(adc.interruptPending());
        adc.writeWord(Esp32c3SarAdc.INT_CLR, Esp32c3SarAdc.ADC1_DONE);
        assertEquals(0, adc.readWord(Esp32c3SarAdc.INT_RAW));
    }

    @Test
    public void adcSamplesVaryButRepeatBetweenRuns() {
        int[] first = samples(new Esp32c3SarAdc()), second = samples(new Esp32c3SarAdc());
        assertArrayEquals(first, second);
        assertTrue(java.util.Arrays.stream(first).distinct().count() > 1);
    }

    private static int[] samples(Esp32c3SarAdc adc) {
        int[] v = new int[16];
        for (int i = 0; i < v.length; i++) {
            adc.writeWord(Esp32c3SarAdc.ONETIME_SAMPLE, Esp32c3SarAdc.ADC2_ONETIME);
            adc.writeWord(Esp32c3SarAdc.ONETIME_SAMPLE, Esp32c3SarAdc.ADC2_ONETIME | Esp32c3SarAdc.ONETIME_START);
            v[i] = adc.readWord(Esp32c3SarAdc.ADC2_DATA);
        }
        return v;
    }

    @Test
    public void usbSerialJtagWritesToTheConsole() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Esp32c3UsbSerialJtag usb = new Esp32c3UsbSerialJtag(new PrintStream(out), clock);
        int conf = usb.readWord(Esp32c3UsbSerialJtag.EP1_CONF);
        assertNotEquals(0, conf & Esp32c3UsbSerialJtag.IN_EP_DATA_FREE);
        for (char ch : "hi\n".toCharArray()) usb.writeWord(Esp32c3UsbSerialJtag.EP1, ch);
        usb.writeWord(Esp32c3UsbSerialJtag.EP1_CONF, Esp32c3UsbSerialJtag.WR_DONE);
        assertEquals("hi\n", out.toString());
    }

    @Test
    public void usbSerialJtagInputAndInterrupts() {
        Esp32c3UsbSerialJtag usb = new Esp32c3UsbSerialJtag(new PrintStream(new ByteArrayOutputStream()), clock);
        // TX FIFO empty is raised at reset; cleared, then raised again by a flush
        assertNotEquals(0, usb.readWord(Esp32c3UsbSerialJtag.INT_RAW) & Esp32c3UsbSerialJtag.INT_SERIAL_IN_EMPTY);
        usb.writeWord(Esp32c3UsbSerialJtag.INT_CLR, Esp32c3UsbSerialJtag.INT_SERIAL_IN_EMPTY);
        assertEquals(0, usb.readWord(Esp32c3UsbSerialJtag.INT_RAW));
        usb.writeWord(Esp32c3UsbSerialJtag.EP1_CONF, Esp32c3UsbSerialJtag.WR_DONE);
        assertNotEquals(0, usb.readWord(Esp32c3UsbSerialJtag.INT_RAW) & Esp32c3UsbSerialJtag.INT_SERIAL_IN_EMPTY);

        usb.writeWord(Esp32c3UsbSerialJtag.INT_ENA, Esp32c3UsbSerialJtag.INT_SERIAL_OUT_RECV_PKT);
        assertFalse(usb.interruptPending());
        usb.receive("ok".getBytes());
        assertTrue(usb.interruptPending());
        assertNotEquals(0, usb.readWord(Esp32c3UsbSerialJtag.EP1_CONF) & Esp32c3UsbSerialJtag.OUT_EP_DATA_AVAIL);
        assertEquals('o', usb.readWord(Esp32c3UsbSerialJtag.EP1));
        assertEquals('k', usb.readWord(Esp32c3UsbSerialJtag.EP1));
        assertEquals(0, usb.readWord(Esp32c3UsbSerialJtag.EP1_CONF) & Esp32c3UsbSerialJtag.OUT_EP_DATA_AVAIL);
        assertFalse(usb.interruptPending());
    }

    @Test
    public void usbFrameNumberAdvancesSoThePortLooksConnected() {
        Esp32c3UsbSerialJtag usb = new Esp32c3UsbSerialJtag(new PrintStream(new ByteArrayOutputStream()), clock);
        int f0 = usb.readWord(Esp32c3UsbSerialJtag.FRAM_NUM);
        cycles += Esp32c3Clock.CPU_HZ / 100;   // 10 ms
        assertEquals(10, usb.readWord(Esp32c3UsbSerialJtag.FRAM_NUM) - f0);
    }

    @Test
    public void usbConsoleIsOnTheBoardAndSharesUartOutput() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        UartPeripheral uart = new UartPeripheral(new java.io.ByteArrayInputStream(new byte[0]), new PrintStream(out));
        CPU cpu = Esp32c3Loader.loadFirmware(Esp32c3FirmwareLoaderTest.mergedImage(), uart);
        cpu.memoryMap.write32(Esp32c3MemoryMap.USB_SERIAL_JTAG_BASE + Esp32c3UsbSerialJtag.EP1, 'U');
        cpu.memoryMap.write32(Esp32c3MemoryMap.UART_BASE, 'A');
        assertEquals("UA", out.toString());
    }

    @Test
    public void systemSoftwareInterruptLines() {
        Esp32c3System sys = new Esp32c3System();
        assertFalse(sys.fromCpu(2));
        sys.writeWord(Esp32c3System.CPU_INTR_FROM_CPU_0 + 8, 1);
        assertTrue(sys.fromCpu(2));
        assertEquals(1, sys.readWord(Esp32c3System.CPU_INTR_FROM_CPU_0 + 8));
        sys.writeWord(Esp32c3System.CPU_INTR_FROM_CPU_0 + 8, 0);
        assertFalse(sys.fromCpu(2));
    }

    @Test
    public void mmuTableMapsFlashPagesIntoBothWindows() throws Exception {
        CPU cpu = Esp32c3Loader.loadFirmware(Esp32c3FirmwareLoaderTest.mergedImage());
        Esp32c3MemoryMap mem = cpu.memoryMap;
        int entry = Esp32c3MemoryMap.MMU_TABLE_BASE + 4 * 100;
        assertEquals(Esp32c3MemoryMap.MMU_INVALID, mem.read32(entry));
        mem.write32(entry, 0);   // flash page 0 (the bootloader header, 0xE9 at offset 0)
        assertEquals(0, mem.read32(entry));
        assertEquals((byte) 0xE9, mem.readByte(Esp32c3MemoryMap.DROM_BASE + 100 * Esp32c3MemoryMap.MMU_PAGE_SIZE));
        assertEquals((byte) 0xE9, mem.readByte(Esp32c3MemoryMap.IROM_BASE + 100 * Esp32c3MemoryMap.MMU_PAGE_SIZE));
        mem.write32(entry, Esp32c3MemoryMap.MMU_INVALID);
        try {
            mem.readByte(Esp32c3MemoryMap.DROM_BASE + 100 * Esp32c3MemoryMap.MMU_PAGE_SIZE);
            fail("unmapped page must fault");
        } catch (BusErrorException expected) {
        }
    }

    @Test
    public void wifiRomVersionGettersReturnAString() throws Exception {
        CPU cpu = Esp32c3Loader.loadFirmware(Esp32c3FirmwareLoaderTest.mergedImage());
        cpu.reg[1] = Esp32c3MemoryMap.SRAM_BASE;
        cpu.pc = Esp32c3Rom.address("esp_pp_rom_version_get");
        cpu.step();
        StringBuilder sb = new StringBuilder();
        for (int p = cpu.reg[10]; cpu.memoryMap.readByte(p) != 0; p++) sb.append((char) cpu.memoryMap.readByte(p));
        assertEquals(Esp32c3Rom.ROM_VERSION, sb.toString());
    }
}
