package jCPU.x86;

/**
 * PS/2 mouse device on the keyboard controller's auxiliary channel.
 *
 * <p>The mouse controller tracks relative motion and button state.  Motion and
 * button events are injected via {@link #pushMouse(int, int, int)} from a host
 * input source (e.g. the host GUI).  Each event is encoded as a 3-byte PS/2
 * mouse packet and delivered to the attached keyboard controller's auxiliary
 * output buffer, from which guest software can read it on port {@code 0x60}
 * with the {@code STAT_AUX_OBUF_FUL} status bit set.</p>
 */
public class X86MouseController {
    /* PS/2 mouse packet first-byte flags. */
    private static final byte PKT_X_SIGN     = 0x10;    // bit 4
    private static final byte PKT_Y_SIGN     = 0x20;    // bit 5
    private static final byte PKT_ALWAYS_SET = 0x08;

    private int mouseX  = 0;
    private int mouseY  = 0;
    private int buttons = 0;          /* bit 0 = left, bit 1 = right, bit 2 = middle */

    private X86KeyboardController kbc;

    public X86MouseController() {
        this(null);
    }

    public X86MouseController(X86KeyboardController kbc) {
        this.kbc = kbc;
    }

    /** Attach a keyboard controller so mouse packets are delivered to it.
     * @param kbc */
    public void setKeyboardController(X86KeyboardController kbc) {
        this.kbc = kbc;
    }

    /** Largest movement one packet carries: 9-bit two's complement. */
    private static final int MAX_STEP = 255;

    /**
     * A movement and the buttons now held, as screen coordinates give them
     * (y grows downwards).  PS/2 counts y upwards, and a packet carries at
     * most 255 counts per axis, so a long move becomes several packets.
     *
     * @param dx      movement to the right
     * @param dy      movement downwards
     * @param buttons bit 0 = left, bit 1 = right, bit 2 = middle
     */
    public void pushMouse(int dx, int dy, int buttons) {
        this.mouseX += dx;
        this.mouseY += dy;
        this.buttons = buttons & 0x07;
        int up = -dy;
        do {
            int sx = Math.max(-MAX_STEP, Math.min(MAX_STEP, dx));
            int sy = Math.max(-MAX_STEP, Math.min(MAX_STEP, up));
            dx -= sx;
            up -= sy;
            if (kbc != null) {
                kbc.deliverAuxPacket(encodeFirstByte(sx, sy), (byte) sx, (byte) sy);
            }
        } while (dx != 0 || up != 0);
    }

    public int getX() {
        return mouseX;
    }

    public int getY() {
        return mouseY;
    }

    public int getButtons() {
        return buttons;
    }

    public boolean isButtonDown(int button) {
        return (buttons & button) != 0;
    }

    private byte encodeFirstByte(int dx, int dy) {
        byte b0 = PKT_ALWAYS_SET;
        b0 |= (byte) (buttons & 0x07);
        if (dy < 0) b0 |= PKT_Y_SIGN;   // Y sign bit (PS/2: negative is down)
        if (dx < 0) b0 |= PKT_X_SIGN;   // X sign bit
        return b0;
    }
}
