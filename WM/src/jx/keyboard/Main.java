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
	}

	final WindowManager m_cWindowManager =
	    (WindowManager)LookupHelper.waitUntilPortalAvailable(naming, wmName);
	// Both at the same time: nearly every PC has a PS/2 controller, also when its mouse is a USB one
	if (usb != null) {
	    new USBInputListener (m_cWindowManager, usb);
	} else {
	    final Naming n = naming;
	    new Thread(new Runnable() {
		public void run() {
		    InputEventSource u = (InputEventSource)LookupHelper.waitUntilPortalAvailable(n, "USBInput");
		    new USBInputListener (m_cWindowManager, u);
		}
	    }, "USBInputWait").start();
	}
	if (ps2) {
	    // Use the USB mouse as the pointer: do not also start the PS/2 mouse listener,
	    // otherwise both drivers deliver mouse events to the window manager.
	    new KeyboardListener (m_cWindowManager, keyboard);
	}
    }
}
