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
}
