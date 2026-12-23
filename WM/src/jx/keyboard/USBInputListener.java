package jx.keyboard;

import jx.devices.InputEventSource;
import jx.wm.EventListener;
import jx.wm.WindowManager;
import jx.zero.Debug;

/**
 * Brings the events of USB keyboards and mice to the window manager.
 */
public class USBInputListener extends EventListener implements Runnable
{
    /** HID usage to the key code of the window manager, the same codes as in KeyboardImpl.
     * NumLock is missing there too. */
    private static final int[] KEYS = {
        0x00, 0x00, 0x00, 0x00, 0x3c, 0x50, 0x4e, 0x3e, // 0x00: (none), errors, A-D
        0x29, 0x3f, 0x40, 0x41, 0x2e, 0x42, 0x43, 0x44, // 0x08: E-L
        0x52, 0x51, 0x2f, 0x30, 0x27, 0x2a, 0x3d, 0x2b, // 0x10: M-T
        0x2d, 0x4f, 0x28, 0x4d, 0x2c, 0x4c, 0x12, 0x13, // 0x18: U-Z, 1, 2
        0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, // 0x20: 3-0
        0x47, 0x01, 0x1e, 0x26, 0x5e, 0x1c, 0x1d, 0x31, // 0x28: Enter, Escape, Backspace, Tab, Space, - = [
        0x32, 0x33, 0x33, 0x45, 0x46, 0x11, 0x53, 0x54, // 0x30: ] \\ # ; ' ` , .
        0x55, 0x3b, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, // 0x38: /, CapsLock, F1-F6
        0x08, 0x09, 0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f, // 0x40: F7-F12, PrintScreen, ScrollLock
        0x10, 0x1f, 0x20, 0x21, 0x34, 0x35, 0x36, 0x63, // 0x48: Pause, Insert, Home, PageUp, Delete, End, PageDown, right
        0x61, 0x62, 0x57, 0x00, 0x23, 0x24, 0x25, 0x3a, // 0x50: left, down, up, NumLock, keypad / * - +
        0x5b, 0x58, 0x59, 0x5a, 0x48, 0x49, 0x4a, 0x37, // 0x58: keypad Enter, 1-7
        0x38, 0x39, 0x64, 0x65, 0x69, // 0x60: keypad 8, 9, 0, ., < >
    };

    private static final int FIRST_MODIFIER = 0xe0;
    /** left Ctrl, Shift, Alt, Windows; right Ctrl, Shift, Alt, Windows */
    private static final int[] MODIFIERS = { 0x5c, 0x4b, 0x5d, 0x66, 0x60, 0x56, 0x5f, 0x67 };

    /** The window manager has two buttons, 1 and 2. */
    private static final int BUTTONS = 3;
    private static final int WHEEL = 0x40000000;
    private static final boolean DEBUG_MOUSE = true;

    private final InputEventSource source;
    private int lastButtons = 0;

    public USBInputListener (WindowManager wm, InputEventSource source)
    {
        super(wm);
        this.source = source;
        new Thread (this, "USBInputListener").start();
    }

    @Override
    public void run()
    {
        while (true)
        {
            int event = source.readEvent();
            if ((event & InputEventSource.MOUSE) != 0)
                handleMouse (event);
            else if ((event & InputEventSource.KEY) != 0)
                handleKey (event & 0xff, (event & InputEventSource.KEY_PRESSED) != 0);
        }
    }

    private void handleKey (int usage, boolean pressed)
    {
        int code = 0;
        if (usage < KEYS.length)
            code = KEYS[usage];
        else if (usage >= FIRST_MODIFIER && usage < FIRST_MODIFIER + MODIFIERS.length)
            code = MODIFIERS[usage - FIRST_MODIFIER];
        if (code == 0)
            return;
        if (pressed)
            handleKeyDown (code);
        else
            handleKeyUp (code);
    }

    private void handleMouse (int event)
    {
        int shift = 32 - InputEventSource.DELTA_BITS;
        int dx = (event << shift) >> shift;
        int dy = (event << (shift - InputEventSource.DELTA_BITS)) >> shift;
        int wheel = 0;
        if ((event & WHEEL) != 0) {
            wheel = dy;
            dy = 0;
        }
        int buttons = (event >> InputEventSource.BUTTON_SHIFT) & BUTTONS;
        int changed = buttons ^ lastButtons;
        if (DEBUG_MOUSE && ((event & WHEEL) != 0 || dx != 0 || dy != 0 || changed != 0)) {
            Debug.out.println("USB mouse: event=0x" + Integer.toHexString(event)
                + " buttons=" + buttons + " dx=" + dx + " dy=" + dy + " wheel=" + wheel);
        }
        lastButtons = buttons;
        for (int button = 1; button <= 2; button++)
        {
            if ((changed & button) == 0)
                continue;
            if ((buttons & button) != 0)
                handleMouseDown (button);
            else
                handleMouseUp (button);
        }
        if (dx != 0 || dy != 0)
            handleMouseMoved (dx, dy);
        if (wheel != 0) {
            // No wheel event path in WM yet; map to vertical movement for debugging.
            handleMouseMoved (0, -wheel * 8);
        }
    }
}
