package jx.keyboard;

import jx.devices.InputEventSource;
import jx.zero.*;
import jx.wm.WindowManager;

public class Main
{
    public static void main(String[] args) {
	Naming naming = InitialNaming.getInitialNaming();
	String wmName = args.length > 0 ? args[0] : "WindowManager";
	KeyboardImpl keyboard = new KeyboardImpl();
	boolean ps2 = keyboard.keyboardHardwareAvailable();
	InputEventSource usb = (InputEventSource)naming.lookup("USBInput");

	if (ps2) {
	    ; // Debug.out.println ("    init keyboard");
	    keyboard.init();
	    ; // Debug.out.println ("    keyboard initialized");
	} else {
	    Debug.out.println ("************ NO PS/2 KEYBOARD FOUND!! **************");
	    if (usb == null)
		return;
	}

	WindowManager m_cWindowManager =
	    (WindowManager)LookupHelper.waitUntilPortalAvailable(naming, wmName);
	if (ps2) {
	    // PS/2 takes priority over USB for both keyboard and mouse.
	    new KeyboardListener (m_cWindowManager, keyboard);
	    new MouseListener (m_cWindowManager, keyboard);
	} else if (usb != null) {
	    // Fall back to USB input only when PS/2 is not available.
	    new USBInputListener (m_cWindowManager, usb);
	}
    }
}
