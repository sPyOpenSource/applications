package jCPU.x86;

import jCPU.Peripheral;

/**
 * PC keyboard controller (8042) emulation at I/O ports {@code 0x60} and
 * {@code 0x64}.
 *
 * <p>The controller presents a PS/2 keyboard to guest software.  Key
 * scancodes injected via {@link #pushKey(int, int)} are placed in the
 * controller's output buffer and forwarded to the BIOS so that INT 0x16
 * keyboard services can return them.  The status register (port {@code 0x64})
 * and data port (port {@code 0x60}) follow the PC keyboard controller
 * interface so guest operating systems that poll the hardware keyboard port
 * work correctly.</p>
 *
 * <p>An optional {@link X86MouseController} can be attached to the auxiliary
 * (PS/2 mouse) channel; mouse packets delivered to the controller are routed
 * there.</p>
 */
public class X86KeyboardController implements Peripheral {
    /* ---------------- I/O ports ---------------- */
    private static final int PORT_DATA      = 0x60;      /* keyboard data / input buffer */
    private static final int PORT_STAT_CMD  = 0x64;  /* status (read) / command (write) */

    /* ---------------- Status register bits (port 0x64 read) ---------------- */
    private static final byte STAT_OBUF_FUL = 0x01;   /* output buffer (to CPU) full */
    private static final byte STAT_IBUF_FUL = 0x02;   /* input buffer (from CPU) full */
    private static final byte STAT_AUX_OBUF_FUL = 0x20; /* output buffer holds aux (mouse) data */

    /* ---------------- Controller commands (written to port 0x64) ---------------- */
    private static final byte CMD_READ_CCB = 0x20;    /* read controller command byte */
    private static final byte CMD_WRITE_CCB = 0x60;   /* write controller command byte */
    private static final byte CMD_DISABLE_KBD = (byte) 0xad;
    private static final byte CMD_ENABLE_KBD = (byte) 0xae;
    private static final byte CMD_DISABLE_AUX = (byte) 0xa7;
    private static final byte CMD_ENABLE_AUX = (byte) 0xa8;
    private static final byte CMD_READ_OUTPUT_PORT = (byte) 0xd0;
    private static final byte CMD_WRITE_OUTPUT_PORT = (byte) 0xd1;
    private static final byte CMD_WRITE_TO_MOUSE = (byte) 0xd4;
    private static final byte CMD_PULSE = (byte) 0xff;

    /* ---------------- Keyboard commands (written to port 0x60 after CMD_WRITE_TO_MOUSE etc.) ---------------- */
    private static final byte KBD_ENABLE_SCANNING = (byte) 0xf4;
    private static final byte KBD_RESET           = (byte) 0xff;
    private static final byte KBD_RESEND          = (byte) 0xfe;
    private static final byte KBD_ACK             = (byte) 0xfa;
    private static final byte KBD_BAT_COMPLETE    = (byte) 0xaa;

    private final X86BiosFirmware bios;
    private final X86MouseController mouse;

    /* Output buffer: a scancode (or mouse packet byte) waiting to be read
       from port 0x60; -1 when empty. */
    private volatile int outBuffer = -1;
    /* Input buffer: a byte written to port 0x60 awaiting processing. */
    private int inBuffer = -1;

    private volatile byte status = 0;
    private byte commandByte = 0x01;       /* IRQ1 enabled by default */
    private byte outputPort = 0x02;        /* bit 1 = A20 gate */

    private boolean kbdEnabled = true;
    private boolean auxEnabled = false;

    /* When a port-0x64 command expects a following byte on port 0x60. */
    private boolean expectByte = false;
    /* What the expected byte is for. */
    private int expectMode = 0;            /* 0=CCB, 1=output port, 2=mouse */

    private final java.util.Queue<Integer> keyQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
    /* Aux (mouse) output packet bytes waiting to be read from port 0x60. */
    private final java.util.Queue<Integer> auxQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();

    public X86KeyboardController(X86BiosFirmware bios) {
        this(bios, null);
    }

    public X86KeyboardController(X86BiosFirmware bios, X86MouseController mouse) {
        this.bios = bios;
        this.mouse = mouse;
    }

    /* ---------------- Input injection (called by the host input source) ---------------- */

    /**
     * Inject a keyboard event from an input source (e.g. the host GUI).
     *
     * @param scanCode PC scancode set 1 make/break code (bit 0x80 set on key
     *                 release)
     * @param ascii    translated ASCII character, or 0 for non-character keys
     */
    public void pushKey(int scanCode, int ascii) {
        if (!kbdEnabled) {
            return;
        }
        // Deliver the raw scancode to the hardware output buffer so guest
        // code reading port 0x60 sees it.
        keyQueue.add(scanCode & 0xFF);
        flushQueue();

        // Forward to the BIOS INT 0x16 keyboard queue as AH=scan / AL=ascii.
        if (bios != null) {
            int packed = (scanCode & 0xFF) << 8;
            if ((scanCode & 0x80) == 0) {
                packed |= ascii & 0xFF;
            }
            bios.pushKey(packed);
        }
    }

    /** Move the next queued scancode into the output buffer if it is empty. */
    private void flushQueue() {
        if (outBuffer < 0 && !keyQueue.isEmpty()) {
            outBuffer = keyQueue.poll();
            status |= STAT_OBUF_FUL;
        }
    }

    /** Queue a 3-byte PS/2 aux (mouse) packet for delivery on port 0x60.
     * @param b0
     * @param b1
     * @param b2 */
    public void deliverAuxPacket(int b0, byte b1, byte b2) {
        if (!auxEnabled) {
            return;
        }
        auxQueue.add(b0 & 0xFF);
        auxQueue.add(b1 & 0xFF);
        auxQueue.add(b2 & 0xFF);
    }

    /* ---------------- Peripheral interface (I/O ports 0x60 / 0x64) ---------------- */

    @Override
    public byte read(int port) {
        if (port == PORT_DATA) {
            // Aux (mouse) packet bytes take precedence and set the AUX bit.
            if (!auxQueue.isEmpty()) {
                int val = auxQueue.poll();
                status |= STAT_OBUF_FUL | STAT_AUX_OBUF_FUL;
                return (byte) val;
            }
            if ((status & STAT_OBUF_FUL) != 0 && outBuffer >= 0) {
                int val = outBuffer;
                outBuffer = -1;
                status &= (byte) ~STAT_OBUF_FUL;
                status &= (byte) ~STAT_AUX_OBUF_FUL;
                return (byte) val;
            }
            return 0;
        }
        if (port == PORT_STAT_CMD) {
            return status;
        }
        return 0;
    }

    @Override
    public void write(int port, byte value) {
        int v = value & 0xFF;
        if (port == PORT_DATA) {
            if (expectByte) {
                switch (expectMode) {
                    case 0: commandByte = (byte) v; break;
                    case 1: outputPort = (byte) v; break;
                    case 2:
                        // Byte written to the auxiliary (mouse) device.
                        if (v == 0xf4) auxEnabled = true;    // AUX_ENABLE_DEV
                        if (v == 0xf5) auxEnabled = false;   // AUX_DISABLE_DEV
                        break;
                }
                expectByte = false;
                status &= (byte) ~STAT_IBUF_FUL;
                return;
            }
            inBuffer = v;
            status |= STAT_IBUF_FUL;
            handleKeyboardCommand(v);
            status &= (byte) ~STAT_IBUF_FUL;
            return;
        }
        if (port == PORT_STAT_CMD) {
            switch (v) {
                case CMD_READ_CCB:
                    outBuffer = commandByte & 0xFF;
                    status |= STAT_OBUF_FUL;
                    break;
                case CMD_WRITE_CCB:
                    expectByte = true;
                    expectMode = 0;
                    break;
                case CMD_DISABLE_KBD:
                    kbdEnabled = false;
                    break;
                case CMD_ENABLE_KBD:
                    kbdEnabled = true;
                    break;
                case CMD_DISABLE_AUX:
                    auxEnabled = false;
                    break;
                case CMD_ENABLE_AUX:
                    auxEnabled = true;
                    break;
                case CMD_READ_OUTPUT_PORT:
                    outBuffer = outputPort & 0xFF;
                    status |= STAT_OBUF_FUL;
                    break;
                case CMD_WRITE_OUTPUT_PORT:
                    expectByte = true;
                    expectMode = 1;
                    break;
                case CMD_WRITE_TO_MOUSE:
                    expectByte = true;
                    expectMode = 2;
                    break;
                case CMD_PULSE:
                    if ((v & 0x01) != 0) {
                        // Full system reset requested; no-op in this emulator.
                    }
                    break;
                default:
                    break;
            }
        }
    }

    /* ---------------- Keyboard command handling (data written to port 0x60) ---------------- */

    private void handleKeyboardCommand(int v) {
        switch (v) {
            case KBD_RESET:
                keyQueue.clear();
                outBuffer = KBD_BAT_COMPLETE;
                status |= STAT_OBUF_FUL;
                break;
            case KBD_RESEND:
                break;
            case KBD_ENABLE_SCANNING:
                kbdEnabled = true;
                break;
            default:
                break;
        }
    }

    public byte getStatus() {
        return status;
    }

    public boolean hasOutputBuffer() {
        return (status & STAT_OBUF_FUL) != 0;
    }
}
