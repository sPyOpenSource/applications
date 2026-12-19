package jCPU.x86;

/**
 * PS/2 mouse device on the keyboard controller's auxiliary channel.
 *
 * <p>Normally the mouse tracks relative motion: motion injected via
 * {@link #pushMouse(int, int, int)} is accumulated and emitted as a single
 * 3-byte PS/2 packet carrying the total (clamped to the 9-bit range a packet
 * can hold).  While a packet is still waiting to be read, further movement is
 * held back and merged into the next packet once the guest has consumed the
 * previous one.</p>
 *
 * <p>The emulator also offers an absolute-position mode.  Once the guest
 * negotiates it, {@link #pushAbsolute(int, int, int)} sends the current pointer
 * position directly.  In that mode bits 4-7 of the first packet byte carry the
 * high two bits of 10-bit X and Y coordinates, so the standard 3-byte packet
 * still carries an exact position and the guest can place its cursor without
 * homing or delta arithmetic.</p>
 */
public class X86MouseController {
    /* PS/2 mouse packet first-byte flags. */
    private static final byte PKT_X_SIGN     = 0x10;    // bit 4: relative X sign
    private static final byte PKT_Y_SIGN     = 0x20;    // bit 5: relative Y sign
    private static final byte PKT_ALWAYS_SET = 0x08;    // bit 3: first byte marker
    /* In absolute mode bits 4-5 are X bits 8-9 and bits 6-7 are Y bits 8-9. */
    private static final int PKT_ABS_X_HIGH  = 0x30;
    private static final int PKT_ABS_Y_HIGH  = 0xC0;

    /** Largest movement one relative packet carries: 9-bit two's complement. */
    private static final int MAX_STEP = 255;
    /** Largest coordinate one absolute packet carries: 10 bits. */
    private static final int ABS_MAX = 1023;

    private int mouseX  = 0;
    private int mouseY  = 0;
    private int buttons = 0;          /* bit 0 = left, bit 1 = right, bit 2 = middle */

    /* Motion waiting to be sent, in PS/2 counts (y is up). */
    private int pendingX = 0;
    private int pendingY = 0;
    /* Latest absolute position waiting to be sent (screen coordinates). */
    private int absoluteX = 0;
    private int absoluteY = 0;
    private boolean absolutePending = false;
    private boolean absoluteMode = false;
    /* Button state has changed since the last packet sent. */
    private boolean buttonPending = false;
    private int lastSentButtons = 0;
    /* A movement packet has been queued and not fully read by the guest. */
    private boolean packetPending = false;

    private X86KeyboardController kbc;

    public X86MouseController() {
        this(null);
    }

    public X86MouseController(X86KeyboardController kbc) {
        this.kbc = kbc;
    }

    /** Attach a keyboard controller so mouse packets are delivered to it.
     * @param kbc */
    public synchronized void setKeyboardController(X86KeyboardController kbc) {
        this.kbc = kbc;
    }

    /**
     * A movement and the buttons now held, as screen coordinates give them
     * (y grows downwards).  The movement is added to the pending counters; if
     * no packet is waiting it is sent immediately, otherwise it is merged into
     * the next packet sent once the guest reads the current one.
     *
     * @param dx      movement to the right
     * @param dy      movement downwards
     * @param buttons bit 0 = left, bit 1 = right, bit 2 = middle
     */
    public void pushMouse(int dx, int dy, int buttons) {
        X86KeyboardController c;
        synchronized (this) {
            c = this.kbc;
            this.mouseX += dx;
            this.mouseY += dy;
            setButtons(buttons);
            pendingX += dx;
            pendingY += -dy;            // PS/2 counts y upwards
        }
        if (c != null) {
            synchronized (c) {
                flushIfReady();
            }
        }
    }

    /**
     * Inject the host pointer's absolute screen position.  In absolute mode
     * this is sent directly to the guest; otherwise it is converted to the
     * equivalent relative motion for guests without absolute support.
     *
     * @param x       horizontal position, 0 at the left edge
     * @param y       vertical position, 0 at the top edge
     * @param buttons bit 0 = left, bit 1 = right, bit 2 = middle
     */
    public void pushAbsolute(int x, int y, int buttons) {
        X86KeyboardController c;
        synchronized (this) {
            c = this.kbc;
            int oldX = this.mouseX;
            int oldY = this.mouseY;
            this.mouseX = clampAbs(x);
            this.mouseY = clampAbs(y);
            setButtons(buttons);
            if (absoluteMode) {
                absoluteX = this.mouseX;
                absoluteY = this.mouseY;
                absolutePending = true;
            } else {
                // Guests that did not negotiate absolute mode still receive
                // the position as ordinary relative motion.
                pendingX += this.mouseX - oldX;
                pendingY += -(this.mouseY - oldY);
            }
        }
        if (c != null) {
            synchronized (c) {
                flushIfReady();
            }
        }
    }

    /** Switch between standard relative packets and 10-bit absolute packets. */
    synchronized void setAbsoluteMode(boolean on) {
        absoluteMode = on;
        pendingX = 0;
        pendingY = 0;
        absolutePending = false;
        buttonPending = false;
        packetPending = false;
    }

    synchronized boolean isAbsoluteMode() {
        return absoluteMode;
    }

    /**
     * Called by the keyboard controller (while holding its lock) when the last
     * byte of a movement packet has been read, so the next accumulated packet
     * can be sent.
     */
    void onPacketRead() {
        packetPending = false;
        flushIfReady();
    }

    /** Discard motion not yet sent (when reporting is disabled or the device resets). */
    synchronized void clearPendingMotion() {
        pendingX = 0;
        pendingY = 0;
        absolutePending = false;
        buttonPending = false;
        packetPending = false;
    }

    /* Caller must hold the keyboard controller's monitor. */
    private void flushIfReady() {
        if (packetPending || kbc == null || !kbc.canAcceptMousePacket()) {
            return;
        }
        synchronized (this) {
            if (absoluteMode) {
                if (!absolutePending && !buttonPending) {
                    return;
                }
                byte b0 = encodeAbsoluteFirstByte(absoluteX, absoluteY);
                if (!kbc.deliverAuxPacket(b0, (byte) absoluteX, (byte) absoluteY)) {
                    return;
                }
                absolutePending = false;
            } else {
                if (pendingX == 0 && pendingY == 0 && !buttonPending) {
                    return;
                }
                int sx = clamp(pendingX);
                int sy = clamp(pendingY);
                byte b0 = encodeFirstByte(sx, sy);
                if (!kbc.deliverAuxPacket(b0, (byte) sx, (byte) sy)) {
                    return;
                }
                pendingX -= sx;
                pendingY -= sy;
            }
            lastSentButtons = buttons;
            buttonPending = false;
        }
        // The packet is in the output buffer; hold further packets until the
        // guest reads it.  Any relative remainder stays in the counters and is
        // sent on the next onPacketRead().
        packetPending = true;
    }

    private void setButtons(int value) {
        int b = value & 0x07;
        if (b != lastSentButtons) {
            buttonPending = true;
        }
        buttons = b;
    }

    private static int clamp(int v) {
        return Math.max(-MAX_STEP, Math.min(MAX_STEP, v));
    }

    private static int clampAbs(int v) {
        return Math.max(0, Math.min(ABS_MAX, v));
    }

    public synchronized int getX() {
        return mouseX;
    }

    public synchronized int getY() {
        return mouseY;
    }

    public synchronized int getButtons() {
        return buttons;
    }

    public synchronized boolean isButtonDown(int button) {
        return (buttons & button) != 0;
    }

    private byte encodeFirstByte(int dx, int dy) {
        byte b0 = PKT_ALWAYS_SET;
        b0 |= (byte) (buttons & 0x07);
        if (dy < 0) b0 |= PKT_Y_SIGN;   // Y sign bit (PS/2: negative is down)
        if (dx < 0) b0 |= PKT_X_SIGN;   // X sign bit
        return b0;
    }

    private byte encodeAbsoluteFirstByte(int x, int y) {
        byte b0 = PKT_ALWAYS_SET;
        b0 |= (byte) (buttons & 0x07);
        b0 |= (byte) ((x >> 4) & PKT_ABS_X_HIGH);   // X bits 8-9 -> packet bits 4-5
        b0 |= (byte) ((y >> 2) & PKT_ABS_Y_HIGH);   // Y bits 8-9 -> packet bits 6-7
        return b0;
    }
}
