package jCPU.x86;

import jCPU.Peripheral;
import java.util.ArrayDeque;

/**
 * PC keyboard controller (8042) emulation at I/O ports {@code 0x60} and
 * {@code 0x64}, with a PS/2 keyboard and a PS/2 mouse behind it.
 *
 * <p>Key scancodes injected via {@link #pushKey(int, int)} and mouse packets
 * from {@link X86MouseController} wait in one output queue, in the order they
 * arrived, and are read one byte at a time from port {@code 0x60}.  The
 * status register (port {@code 0x64}) says whether a byte is waiting
 * ({@code STAT_OBUF_FUL}) and whether it came from the mouse
 * ({@code STAT_AUX_OBUF_FUL}), which is how a driver tells them apart.  Key
 * presses also go to the BIOS so that INT 0x16 keyboard services see them.</p>
 *
 * <p>Both devices answer their commands as real ones do: each byte is
 * acknowledged with {@code 0xFA}, a reset answers {@code 0xAA} (and the mouse
 * its ID {@code 0x00}), and so on, since drivers wait for these answers
 * before they use a device.</p>
 *
 * <p>Connected to a {@link X86PicPeripheral}, the controller raises IRQ 1
 * while a keyboard byte waits and IRQ 12 while a mouse byte waits, if the
 * command byte enables that interrupt.  Each byte read lowers the line, so
 * the next waiting byte is a new request.</p>
 */
public class X86KeyboardController implements Peripheral {
    /* ---------------- I/O ports ---------------- */
    private static final int PORT_DATA      = 0x60;  /* keyboard data / input buffer */
    private static final int PORT_STAT_CMD  = 0x64;  /* status (read) / command (write) */

    /* ---------------- Status register bits (port 0x64 read) ---------------- */
    private static final int STAT_OBUF_FUL     = 0x01;  /* output buffer (to CPU) full */
    private static final int STAT_SYSTEM       = 0x04;  /* system flag: self-test passed */
    private static final int STAT_CMD          = 0x08;  /* last write was to port 0x64 */
    private static final int STAT_AUX_OBUF_FUL = 0x20;  /* output buffer holds mouse data */

    /* ---------------- Controller command byte bits ---------------- */
    private static final int CCB_KBD_INT     = 0x01;
    private static final int CCB_AUX_INT     = 0x02;
    private static final int CCB_SYSTEM      = 0x04;
    private static final int CCB_KBD_DISABLE = 0x10;
    private static final int CCB_AUX_DISABLE = 0x20;

    /* ---------------- Controller commands (written to port 0x64) ---------------- */
    private static final int CMD_READ_CCB          = 0x20;
    private static final int CMD_WRITE_CCB         = 0x60;
    private static final int CMD_DISABLE_AUX       = 0xA7;
    private static final int CMD_ENABLE_AUX        = 0xA8;
    private static final int CMD_TEST_AUX          = 0xA9;
    private static final int CMD_SELF_TEST         = 0xAA;
    private static final int CMD_TEST_KBD          = 0xAB;
    private static final int CMD_DISABLE_KBD       = 0xAD;
    private static final int CMD_ENABLE_KBD        = 0xAE;
    private static final int CMD_READ_OUTPUT_PORT  = 0xD0;
    private static final int CMD_WRITE_OUTPUT_PORT = 0xD1;
    private static final int CMD_WRITE_KBD_OBUF    = 0xD2;
    private static final int CMD_WRITE_AUX_OBUF    = 0xD3;
    private static final int CMD_WRITE_TO_MOUSE    = 0xD4;

    /* Custom emulator-only mouse commands used to negotiate absolute mode.
     * A real mouse ACKs 0xF8 without the magic reply, so the guest only sends
     * 0xF9 when talking to this emulator. */
    private static final int CMD_ABSOLUTE_PROBE   = 0xF8;
    private static final int CMD_ABSOLUTE_ENABLE  = 0xF9;
    private static final int ABSOLUTE_MAGIC       = 0xA5;

    /* ---------------- Device answers ---------------- */
    private static final int ACK = 0xFA;
    private static final int BAT_OK = 0xAA;

    /* What the next byte written to port 0x60 is for. */
    private static final int NEXT_DEVICE = 0;        /* a keyboard command */
    private static final int NEXT_CCB = 1;
    private static final int NEXT_OUTPUT_PORT = 2;
    private static final int NEXT_KBD_OBUF = 3;
    private static final int NEXT_AUX_OBUF = 4;
    private static final int NEXT_MOUSE = 5;

    private final X86BiosFirmware bios;
    private final X86MouseController mouse;
    private X86PicPeripheral pic;
    private static final int IRQ_KEYBOARD = 1;
    private static final int IRQ_MOUSE = 12;

    /* Bytes waiting to be read from port 0x60; AUX marks those from the mouse. */
    private static final int AUX = 0x100;
    private final ArrayDeque<Integer> output = new ArrayDeque<>();
    private static final int OUTPUT_LIMIT = 1024;
    private int lastRead;

    private int commandByte = CCB_KBD_INT | CCB_SYSTEM | CCB_AUX_DISABLE;
    private int outputPort = 0x02;          /* bit 1 = A20 gate */
    private boolean lastWriteWasCommand;
    private int next = NEXT_DEVICE;

    /* A keyboard or mouse command that takes an argument byte, or -1. */
    private int kbdPending = -1;
    private int mousePending = -1;

    /* Keyboard: sends scancodes once enabled (it is after power-on). */
    private boolean kbdScanning = true;
    /* Mouse: sends movement only once the driver enables data reporting (0xF4). */
    private boolean mouseReporting;
    private int mouseSampleRate = 100;
    private int mouseResolution = 2;
    private boolean mouseScaling21;

    public X86KeyboardController(X86BiosFirmware bios) {
        this(bios, null);
    }

    public X86KeyboardController(X86BiosFirmware bios, X86MouseController mouse) {
        this.bios = bios;
        this.mouse = mouse;
    }

    /** Raise IRQ 1 and IRQ 12 on {@code pic}. */
    public synchronized void connectIrq(X86PicPeripheral pic) {
        this.pic = pic;
        updateIrq();
    }

    /* The IRQ lines follow the byte at the head of the output queue. */
    private void updateIrq() {
        if (pic == null) {
            return;
        }
        Integer head = output.peek();
        boolean aux = head != null && (head & AUX) != 0;
        pic.setIrq(IRQ_KEYBOARD, head != null && !aux && (commandByte & CCB_KBD_INT) != 0);
        pic.setIrq(IRQ_MOUSE, aux && (commandByte & CCB_AUX_INT) != 0);
    }

    /* ---------------- Input injection (called by the host input source) ---------------- */

    /** Bit in {@link #pushKey(int, int)}'s scan code marking an 0xE0-prefixed key. */
    public static final int SCAN_E0 = 0x100;

    /**
     * Inject a keyboard event from an input source (e.g. the host GUI).
     * Extended (0xE0-prefixed) keys set {@link #SCAN_E0} in {@code scanCode};
     * the prefix is sent as a separate byte, as the guest keyboard driver
     * expects.
     *
     * @param scanCode PC scancode set 1 make/break code (bit 0x80 set on key
     *                 release, {@link #SCAN_E0} for an extended key)
     * @param ascii    translated ASCII character, or 0 for non-character keys
     */
    public void pushKey(int scanCode, int ascii) {
        int code = scanCode & 0xFF;
        boolean extended = (scanCode & SCAN_E0) != 0;
        synchronized (this) {
            if (kbdScanning && (commandByte & CCB_KBD_DISABLE) == 0) {
                if (extended) {
                    queue(0xE0);
                }
                queue(code);
                updateIrq();
            }
        }
        // Forward to the BIOS INT 0x16 keyboard queue as AH=scan / AL=ascii.
        if (bios != null) {
            if (extended) {
                bios.pushKey(0xE0 << 8);
                bios.pushKey(code << 8);
            } else {
                int packed = code << 8;
                if ((code & 0x80) == 0) {
                    packed |= ascii & 0xFF;
                }
                bios.pushKey(packed);
            }
        }
    }

    /** Queue a 3-byte PS/2 mouse packet, if the guest has turned the mouse on.
     * @param b0 buttons and sign bits
     * @param b1 X movement
     * @param b2 Y movement
     * @return true if the packet was accepted
     */
    public synchronized boolean deliverAuxPacket(int b0, byte b1, byte b2) {
        if (!canAcceptMousePacket()) {
            return false;
        }
        queue(AUX | (b0 & 0xFF));
        queue(AUX | (b1 & 0xFF));
        queue(AUX | (b2 & 0xFF));
        mousePacketBytes += 3;
        updateIrq();
        return true;
    }

    /** True when a movement packet can be queued (guest enabled, room available). */
    synchronized boolean canAcceptMousePacket() {
        return mouseReporting && (commandByte & CCB_AUX_DISABLE) == 0
                && output.size() + 3 <= OUTPUT_LIMIT;
    }

    /* Bytes of a queued movement packet still awaiting read by the guest. */
    private int mousePacketBytes;

    private void queue(int entry) {
        if (output.size() < OUTPUT_LIMIT) {
            output.add(entry);
        }
    }

    private void queueAux(int... bytes) {
        for (int b : bytes) {
            queue(AUX | (b & 0xFF));
        }
    }

    /* ---------------- Peripheral interface (I/O ports 0x60 / 0x64) ---------------- */

    @Override
    public synchronized byte read(int port) {
        if (port == PORT_DATA) {
            Integer entry = output.poll();
            if (entry != null) {
                lastRead = entry & 0xFF;
                if ((entry & AUX) != 0 && mousePacketBytes > 0) {
                    --mousePacketBytes;
                    if (mousePacketBytes == 0 && mouse != null) {
                        mouse.onPacketRead();   // let the next accumulated packet through
                    }
                }
                if (pic != null) {          // a falling edge, so the next byte is a new request
                    pic.setIrq(IRQ_KEYBOARD, false);
                    pic.setIrq(IRQ_MOUSE, false);
                    updateIrq();
                }
            }
            return (byte) lastRead;         // an empty buffer reads the last byte again
        }
        if (port == PORT_STAT_CMD) {
            return (byte) status();
        }
        return 0;
    }

    private int status() {
        int s = STAT_SYSTEM;
        Integer head = output.peek();
        if (head != null) {
            s |= STAT_OBUF_FUL;
            if ((head & AUX) != 0) {
                s |= STAT_AUX_OBUF_FUL;
            }
        }
        if (lastWriteWasCommand) {
            s |= STAT_CMD;
        }
        return s;
    }

    @Override
    public synchronized void write(int port, byte value) {
        int v = value & 0xFF;
        if (port == PORT_DATA) {
            lastWriteWasCommand = false;
            int target = next;
            next = NEXT_DEVICE;
            switch (target) {
                case NEXT_CCB:          commandByte = v; break;
                case NEXT_OUTPUT_PORT:  outputPort = v; break;
                case NEXT_KBD_OBUF:     queue(v); break;
                case NEXT_AUX_OBUF:     queue(AUX | v); break;
                case NEXT_MOUSE:        mouseCommand(v); break;
                default:                keyboardCommand(v); break;
            }
            updateIrq();
            return;
        }
        if (port == PORT_STAT_CMD) {
            lastWriteWasCommand = true;
            controllerCommand(v);
            updateIrq();
        }
    }

    private void controllerCommand(int v) {
        switch (v) {
            case CMD_READ_CCB:          queue(commandByte); break;
            case CMD_WRITE_CCB:         next = NEXT_CCB; break;
            case CMD_DISABLE_AUX:       commandByte |= CCB_AUX_DISABLE; break;
            case CMD_ENABLE_AUX:        commandByte &= ~CCB_AUX_DISABLE; break;
            case CMD_TEST_AUX:          queue(0x00); break;     // interface OK
            case CMD_SELF_TEST:         queue(0x55); break;     // controller OK
            case CMD_TEST_KBD:          queue(0x00); break;
            case CMD_DISABLE_KBD:       commandByte |= CCB_KBD_DISABLE; break;
            case CMD_ENABLE_KBD:        commandByte &= ~CCB_KBD_DISABLE; break;
            case CMD_READ_OUTPUT_PORT:  queue(outputPort); break;
            case CMD_WRITE_OUTPUT_PORT: next = NEXT_OUTPUT_PORT; break;
            case CMD_WRITE_KBD_OBUF:    next = NEXT_KBD_OBUF; break;
            case CMD_WRITE_AUX_OBUF:    next = NEXT_AUX_OBUF; break;
            case CMD_WRITE_TO_MOUSE:    next = NEXT_MOUSE; break;
            default:
                // 0xF0-0xFF pulse output lines (0xFE resets the machine): ignored.
                break;
        }
    }

    /* ---------------- Keyboard device ---------------- */

    private void keyboardCommand(int v) {
        if (kbdPending >= 0) {              // the argument of ED, F0 or F3
            int cmd = kbdPending;
            kbdPending = -1;
            queue(ACK);
            if (cmd == 0xF0 && v == 0) {
                queue(0x02);                // current scancode set
            }
            return;
        }
        switch (v) {
            case 0xED:                      // set LEDs
            case 0xF0:                      // get/set scancode set
            case 0xF3:                      // set typematic rate
                kbdPending = v;
                queue(ACK);
                break;
            case 0xEE:                      // echo
                queue(0xEE);
                break;
            case 0xF2:                      // identify: MF2 keyboard
                queue(ACK);
                queue(0xAB);
                queue(0x83);
                break;
            case 0xF4:                      // enable scanning
                kbdScanning = true;
                queue(ACK);
                break;
            case 0xF5:                      // disable scanning, set defaults
                kbdScanning = false;
                queue(ACK);
                break;
            case 0xFF:                      // reset
                output.removeIf(e -> (e & AUX) == 0);
                kbdScanning = true;
                queue(ACK);
                queue(BAT_OK);
                break;
            default:                        // F6 defaults, F7-FD typematic modes, ...
                queue(ACK);
                break;
        }
    }

    /* ---------------- Mouse device ---------------- */

    private void mouseCommand(int v) {
        if (mousePending >= 0) {            // the argument of E8 or F3
            int cmd = mousePending;
            mousePending = -1;
            if (cmd == 0xE8) {
                mouseResolution = v & 3;
            } else {
                mouseSampleRate = v;
            }
            queueAux(ACK);
            return;
        }
        switch (v) {
            case 0xE6:                      // scaling 1:1
            case 0xE7:                      // scaling 2:1
                mouseScaling21 = v == 0xE7;
                queueAux(ACK);
                break;
            case 0xE8:                      // set resolution
            case 0xF3:                      // set sample rate
                mousePending = v;
                queueAux(ACK);
                break;
            case 0xE9: {                    // status request
                int buttons = mouse != null ? mouse.getButtons() : 0;
                int s = (buttons & 1) << 2 | (buttons & 4) >> 1 | (buttons & 2) >> 1;
                if (mouseScaling21) s |= 0x10;
                if (mouseReporting) s |= 0x20;
                queueAux(ACK, s, mouseResolution, mouseSampleRate);
                break;
            }
            case 0xEB:                      // read data: one packet with no movement
                queueAux(ACK, 0x08 | (mouse != null ? mouse.getButtons() : 0), 0, 0);
                break;
            case 0xF2:                      // get device ID: standard mouse
                queueAux(ACK, 0x00);
                break;
            case CMD_ABSOLUTE_PROBE:        // emulator-only absolute mode probe
                queueAux(ACK, ABSOLUTE_MAGIC);
                break;
            case CMD_ABSOLUTE_ENABLE:       // commit to absolute position packets
                if (mouse != null) mouse.setAbsoluteMode(true);
                queueAux(ACK);
                break;
            case 0xF4:                      // enable data reporting
                mouseReporting = true;
                queueAux(ACK);
                break;
            case 0xF5:                      // disable data reporting
                mouseReporting = false;
                mousePacketBytes = 0;
                if (mouse != null) mouse.clearPendingMotion();
                queueAux(ACK);
                break;
            case 0xF6:                      // set defaults
                mouseDefaults();
                queueAux(ACK);
                break;
            case 0xFF:                      // reset: self-test passed, ID 0
                output.removeIf(e -> (e & AUX) != 0);
                mousePacketBytes = 0;
                if (mouse != null) mouse.clearPendingMotion();
                mouseDefaults();
                queueAux(ACK, BAT_OK, 0x00);
                break;
            default:                        // EA stream mode, F0 remote mode, ...
                queueAux(ACK);
                break;
        }
    }

    private void mouseDefaults() {
        mouseReporting = false;
        mouseSampleRate = 100;
        mouseResolution = 2;
        mouseScaling21 = false;
        if (mouse != null) mouse.setAbsoluteMode(false);
    }

    public synchronized byte getStatus() {
        return (byte) status();
    }

    public synchronized boolean hasOutputBuffer() {
        return !output.isEmpty();
    }

    /** True once the guest has turned on the mouse port and its data reporting. */
    public synchronized boolean isMouseReporting() {
        return mouseReporting && (commandByte & CCB_AUX_DISABLE) == 0;
    }
}
