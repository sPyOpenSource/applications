package jCPU.x86;

import static org.junit.Assert.*;

import org.junit.Before;
import org.junit.Test;

/**
 * The 8042 keyboard controller and the PS/2 mouse behind it, driven through
 * ports 0x60 and 0x64 the way an operating system's driver does.
 */
public class X86KeyboardControllerTest
{
    private static final int DATA = 0x60;
    private static final int STATUS = 0x64;
    private static final int OBUF_FULL = 0x01;
    private static final int AUX = 0x20;

    private X86MouseController mouse;
    private X86KeyboardController kbc;

    @Before
    public void setUp()
    {
        mouse = new X86MouseController();
        kbc = new X86KeyboardController(null, mouse);
        mouse.setKeyboardController(kbc);
    }

    private void command(int c)
    {
        kbc.write(STATUS, (byte) c);
    }

    private void data(int d)
    {
        kbc.write(DATA, (byte) d);
    }

    private void toMouse(int d)
    {
        command(0xD4);
        data(d);
    }

    /** Read one byte, checking the status says it is there and who sent it. */
    private int read(boolean fromMouse)
    {
        int status = kbc.read(STATUS) & 0xFF;
        assertEquals("output buffer full", OBUF_FULL, status & OBUF_FULL);
        assertEquals(fromMouse ? "byte from the mouse" : "byte from the keyboard",
                fromMouse ? AUX : 0, status & AUX);
        return kbc.read(DATA) & 0xFF;
    }

    private void assertEmpty()
    {
        assertEquals("nothing more to read", 0, kbc.read(STATUS) & OBUF_FULL);
    }

    /** What jxcore's KeyboardImpl does: detect the port, reset and set up the mouse. */
    private void openMouse()
    {
        command(0xD3);                          // detect: echo a byte as mouse data
        data(0x5A);
        assertEquals(0x5A, read(true));
        command(0xA8);                          // enable the mouse port
        toMouse(0xFF);                          // reset
        assertEquals(0xFA, read(true));
        assertEquals(0xAA, read(true));
        assertEquals(0x00, read(true));         // device ID
        toMouse(0xF3);                          // sample rate 100
        assertEquals(0xFA, read(true));
        toMouse(100);
        assertEquals(0xFA, read(true));
        toMouse(0xF4);                          // enable data reporting
        assertEquals(0xFA, read(true));
        assertEmpty();
    }

    @Test
    public void testStatusShowsWaitingMouseDataBeforeItIsRead()
    {
        openMouse();
        mouse.pushMouse(3, 0, 0);
        // A driver polls the status first; the byte must show up there.
        assertEquals(OBUF_FULL | AUX, kbc.read(STATUS) & (OBUF_FULL | AUX));
    }

    @Test
    public void testMovementPacket()
    {
        openMouse();
        mouse.pushMouse(10, 5, 0x01);           // right 10, down 5, left button
        assertEquals("buttons, always-1 bit, Y sign (bit 5)", 0x08 | 0x01 | 0x20, read(true));
        assertEquals(10, read(true));
        assertEquals("down is negative in PS/2", -5 & 0xFF, read(true));
        assertEmpty();
    }

    @Test
    public void testButtonChangeWithoutMotionSendsPacket()
    {
        openMouse();
        mouse.pushMouse(0, 0, 0x01);
        assertEquals("buttons, always-1 bit", 0x08 | 0x01, read(true));
        assertEquals(0, read(true));
        assertEquals(0, read(true));
        assertEmpty();
    }

    @Test
    public void testMovementWhilePacketPendingIsHeldThenSent()
    {
        openMouse();
        mouse.pushMouse(3, 0, 0);
        mouse.pushMouse(4, 2, 0);       // held until the first packet is read
        assertEquals(0x08, read(true));
        assertEquals(3, read(true));
        assertEquals(0, read(true));
        // Reading the last byte releases the next packet, with the new motion.
        assertEquals(0x08 | 0x20, read(true));
        assertEquals(4, read(true));
        assertEquals(-2 & 0xFF, read(true));
        assertEmpty();
    }

    @Test
    public void testLongMoveIsSplitIntoPackets()
    {
        openMouse();
        mouse.pushMouse(-300, 0, 0);
        assertEquals("X sign (bit 4)", 0x08 | 0x10, read(true));
        assertEquals(-255 & 0xFF, read(true));
        assertEquals(0, read(true));
        assertEquals(0x08 | 0x10, read(true));
        assertEquals(-45 & 0xFF, read(true));
        assertEquals(0, read(true));
        assertEmpty();
    }

    @Test
    public void testNoPacketsUntilReportingIsEnabled()
    {
        command(0xA8);
        mouse.pushMouse(1, 1, 0);
        assertEmpty();
        toMouse(0xF4);
        assertEquals(0xFA, read(true));
        toMouse(0xF5);                          // and none after it is disabled again
        assertEquals(0xFA, read(true));
        mouse.pushMouse(1, 1, 0);
        assertEmpty();
    }

    @Test
    public void testKeysAndMouseDataKeepTheirOrderAndSource()
    {
        openMouse();
        kbc.pushKey(0x1E, 'a');
        mouse.pushMouse(1, 0, 0);
        kbc.pushKey(0x9E, 0);
        assertEquals(0x1E, read(false));
        assertEquals(0x08, read(true));
        assertEquals(1, read(true));
        assertEquals(0, read(true));
        assertEquals(0x9E, read(false));
        assertEmpty();
    }

    @Test
    public void testKeyboardCommandsAreAcknowledged()
    {
        data(0xED);                             // set LEDs
        assertEquals(0xFA, read(false));
        data(0x02);
        assertEquals(0xFA, read(false));
        data(0xFF);                             // reset
        assertEquals(0xFA, read(false));
        assertEquals(0xAA, read(false));
        assertEmpty();
    }

    @Test
    public void testExtendedKeySendsPrefixAndCode()
    {
        kbc.pushKey(X86KeyboardController.SCAN_E0 | 0x4B, 0);   // Left arrow
        assertEquals(0xE0, read(false));
        assertEquals(0x4B, read(false));
        assertEmpty();
    }

    @Test
    public void testAbsolutePositionMode()
    {
        openMouse();
        toMouse(0xF8);                          // probe for absolute mode
        assertEquals(0xFA, read(true));
        assertEquals(0xA5, read(true));         // emulator-only handshake
        toMouse(0xF9);                          // enable absolute packets
        assertEquals(0xFA, read(true));

        mouse.pushAbsolute(123, 45, 0x01);
        assertEquals(0x08 | 0x01, read(true));
        assertEquals(123, read(true));
        assertEquals(45, read(true));

        mouse.pushAbsolute(700, 400, 0x01);     // X bits 8-9 = 2, Y bits 8-9 = 1
        assertEquals(0x08 | 0x01 | 0x20 | 0x40, read(true));
        assertEquals(700 & 0xFF, read(true));
        assertEquals(400 & 0xFF, read(true));
        assertEmpty();
    }

    @Test
    public void testControllerCommands()
    {
        command(0xAA);                          // self-test
        assertEquals(0x55, read(false));
        command(0x60);                          // write the command byte
        data(0x47);
        command(0x20);
        assertEquals(0x47, read(false));
        assertEmpty();
    }
}
