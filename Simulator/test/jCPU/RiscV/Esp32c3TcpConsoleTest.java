package jCPU.RiscV;

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.Socket;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The USB Serial/JTAG console served over TCP. */
public class Esp32c3TcpConsoleTest {
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private Esp32c3UsbSerialJtag usb;
    private Esp32c3TcpConsole console;

    @Before
    public void setUp() throws Exception {
        usb = new Esp32c3UsbSerialJtag(new PrintStream(stdout), new Esp32c3Clock(() -> 0L));
        console = new Esp32c3TcpConsole(usb, 0);
    }

    @After
    public void tearDown() throws Exception {
        console.close();
    }

    private Socket connect() throws Exception {
        Socket s = new Socket(InetAddress.getLoopbackAddress(), console.port());
        s.setSoTimeout(2000);
        waitFor(() -> usb.attached());
        return s;
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 2000;
        while (!condition.getAsBoolean()) {
            assertTrue("timed out", System.currentTimeMillis() < end);
            Thread.sleep(5);
        }
    }

    private void firmwareWrites(String text) {
        for (char c : text.toCharArray()) usb.writeWord(Esp32c3UsbSerialJtag.EP1, c);
        usb.writeWord(Esp32c3UsbSerialJtag.EP1_CONF, Esp32c3UsbSerialJtag.WR_DONE);
    }

    private static String read(InputStream in, int n) throws Exception {
        byte[] b = in.readNBytes(n);
        return new String(b, "ISO-8859-1");
    }

    @Test
    public void clientBytesReachTheFirmware() throws Exception {
        try (Socket s = connect()) {
            s.getOutputStream().write(new byte[] {'a', 'b', (byte) 0xFF});
            waitFor(() -> (usb.readWord(Esp32c3UsbSerialJtag.EP1_CONF) & Esp32c3UsbSerialJtag.OUT_EP_DATA_AVAIL) != 0);
            waitFor(() -> (usb.readWord(Esp32c3UsbSerialJtag.INT_RAW) & Esp32c3UsbSerialJtag.INT_SERIAL_OUT_RECV_PKT) != 0);
            StringBuilder got = new StringBuilder();
            long end = System.currentTimeMillis() + 2000;
            while (got.length() < 3 && System.currentTimeMillis() < end) {
                if ((usb.readWord(Esp32c3UsbSerialJtag.EP1_CONF) & Esp32c3UsbSerialJtag.OUT_EP_DATA_AVAIL) != 0) {
                    got.append((char) usb.readWord(Esp32c3UsbSerialJtag.EP1));
                }
            }
            assertEquals("ab\u00FF", got.toString());
        }
    }

    @Test
    public void firmwareOutputGoesToTheClientNotStdout() throws Exception {
        try (Socket s = connect()) {
            firmwareWrites("ready\n");
            assertEquals("ready\n", read(s.getInputStream(), 6));
            assertEquals("", stdout.toString());
        }
    }

    @Test
    public void fullFifoIsSentWithoutAFlush() throws Exception {
        try (Socket s = connect()) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < Esp32c3UsbSerialJtag.FIFO_SIZE; i++) text.append((char) ('A' + i % 26));
            for (char c : text.toString().toCharArray()) usb.writeWord(Esp32c3UsbSerialJtag.EP1, c);
            assertEquals(text.toString(), read(s.getInputStream(), Esp32c3UsbSerialJtag.FIFO_SIZE));
        }
    }

    @Test
    public void outputReturnsToStdoutWhenTheClientLeavesAndANewClientCanConnect() throws Exception {
        connect().close();
        waitFor(() -> !usb.attached());
        firmwareWrites("x");
        assertEquals("x", stdout.toString());
        try (Socket s = connect()) {
            firmwareWrites("y");
            assertEquals("y", read(s.getInputStream(), 1));
        }
    }

    @Test
    public void loaderOptionStartsTheConsoleOnTheBoardsUsbPort() throws Exception {
        CPU cpu = Esp32c3Loader.loadFirmware(Esp32c3FirmwareLoaderTest.mergedImage());
        System.setProperty("esp32c3.usb.port", "0");
        Esp32c3TcpConsole c;
        try {
            c = Esp32c3Loader.startTcpConsole(cpu.memoryMap);
        } finally {
            System.clearProperty("esp32c3.usb.port");
        }
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), c.port())) {
            s.setSoTimeout(2000);
            Esp32c3UsbSerialJtag boardUsb = cpu.memoryMap.peripheral(Esp32c3UsbSerialJtag.class);
            waitFor(boardUsb::attached);
            cpu.memoryMap.write32(Esp32c3MemoryMap.USB_SERIAL_JTAG_BASE + Esp32c3UsbSerialJtag.EP1, 'Z');
            cpu.memoryMap.write32(Esp32c3MemoryMap.USB_SERIAL_JTAG_BASE + Esp32c3UsbSerialJtag.EP1_CONF,
                    Esp32c3UsbSerialJtag.WR_DONE);
            assertEquals("Z", read(s.getInputStream(), 1));
        } finally {
            c.close();
        }
    }

    @Test
    public void noConsoleWithoutTheOption() throws Exception {
        CPU cpu = Esp32c3Loader.loadFirmware(Esp32c3FirmwareLoaderTest.mergedImage());
        assertNull(Esp32c3Loader.startTcpConsole(cpu.memoryMap));
    }
}
