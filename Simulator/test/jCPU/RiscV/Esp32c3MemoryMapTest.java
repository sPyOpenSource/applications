package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

public class Esp32c3MemoryMapTest {
    @Test
    public void testSramBase() {
        assertEquals(0x3FC80000, Esp32c3MemoryMap.SRAM_BASE);
    }

    @Test
    public void testSramSize() {
        assertEquals(0x60000, Esp32c3MemoryMap.SRAM_SIZE);
    }

    @Test
    public void testPeripheralBase() {
        assertEquals(0x60000000, Esp32c3MemoryMap.PERIPHERAL_BASE);
    }

    @Test
    public void testUartBase() {
        assertEquals(0x60000000, Esp32c3MemoryMap.UART_BASE);
    }

    @Test
    public void testGpioBase() {
        assertEquals(0x60004000, Esp32c3MemoryMap.GPIO_BASE);
    }

    @Test
    public void testTimerBase() {
        assertEquals(0x60023000, Esp32c3MemoryMap.TIMER_BASE);
    }

    @Test
    public void testResetVector() {
        assertEquals(0x40000000, Esp32c3MemoryMap.RESET_VECTOR);
    }

    @Test
    public void testRomBase() {
        assertEquals(0x40000000, Esp32c3MemoryMap.ROM_BASE);
    }
}
