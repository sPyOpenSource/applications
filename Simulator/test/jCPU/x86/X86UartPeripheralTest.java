package jCPU.x86;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import org.junit.Test;

/**
 * The UART receives the bytes of standard input unchanged, like a serial
 * line, also bytes that are not ASCII.
 */
public class X86UartPeripheralTest
{
    private static final int COM1 = 0x3F8;

    @Test
    public void testReceivesRawBytes() throws Exception
    {
        byte[] input = { (byte) 0xC3, (byte) 0xA9, 'A' };   // "é" in UTF-8, then 'A'
        InputStream saved = System.in;
        System.setIn(new ByteArrayInputStream(input));
        try {
            X86UartPeripheral uart = new X86UartPeripheral();
            for (int i = 0; i < 200 && (uart.read(COM1 + 5) & 1) == 0; i++) {
                Thread.sleep(10);
            }
            Thread.sleep(50);   // let the reader thread take all bytes
            for (byte expected : input) {
                assertEquals("data ready", 1, uart.read(COM1 + 5) & 1);
                assertEquals(expected, uart.read(COM1));
            }
            assertEquals("no more data", 0, uart.read(COM1 + 5) & 1);
        } finally {
            System.setIn(saved);
        }
    }

    /** Bytes the UART transmits while {@code r} runs. */
    private static String transmitted(Runnable r)
    {
        java.io.PrintStream saved = System.out;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(out, true));
        try {
            r.run();
        } finally {
            System.setOut(saved);
        }
        return out.toString();
    }

    @Test
    public void testScratchRegisterKeepsWhatIsWritten()
    {
        // How an operating system finds out that there is a UART.
        X86UartPeripheral uart = new X86UartPeripheral();
        uart.write(COM1 + 7, (byte) 0x5A);
        assertEquals((byte) 0x5A, uart.read(COM1 + 7));
        uart.write(COM1 + 7, (byte) 0xA5);
        assertEquals((byte) 0xA5, uart.read(COM1 + 7));
    }

    @Test
    public void testDivisorLatchIsNotTransmitted()
    {
        X86UartPeripheral uart = new X86UartPeripheral();
        String out = transmitted(() -> {
            uart.write(COM1 + 3, (byte) 0x83);     // DLAB = 1, 8N1
            uart.write(COM1 + 0, (byte) 0x01);     // divisor 1: 115200 baud
            uart.write(COM1 + 1, (byte) 0x00);
            uart.write(COM1 + 3, (byte) 0x03);     // DLAB = 0
            uart.write(COM1 + 0, (byte) 'O');
            uart.write(COM1 + 0, (byte) 'K');
        });
        assertEquals("OK", out);
        uart.write(COM1 + 3, (byte) 0x83);
        assertEquals("divisor low", 0x01, uart.read(COM1 + 0));
        assertEquals("divisor high", 0x00, uart.read(COM1 + 1));
        uart.write(COM1 + 3, (byte) 0x03);
        assertEquals("LCR", 0x03, uart.read(COM1 + 3));
        assertEquals("transmitter empty", 0x60, uart.read(COM1 + 5) & 0x60);
    }
}
