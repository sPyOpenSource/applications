package org.jnode.driver.input.usb;

import jx.zero.Debug;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Memory;

import org.jnode.driver.bus.usb.InterfaceDescriptor;
import org.jnode.driver.bus.usb.SetupPacket;
import org.jnode.driver.bus.usb.USBConstants;
import org.jnode.driver.bus.usb.USBControlPipe;
import org.jnode.driver.bus.usb.USBDataPipe;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBEndPoint;
import org.jnode.driver.bus.usb.USBException;
import org.jnode.driver.bus.usb.USBHostControllerAPI;
import org.jnode.driver.bus.usb.USBInterface;
import org.jnode.driver.bus.usb.USBPacket;
import org.jnode.driver.bus.usb.USBPipeListener;
import org.jnode.driver.bus.usb.USBRequest;

/**
 * Driver for one keyboard or mouse interface of a USB device. It uses the boot protocol of the HID
 * class, which has a fixed format, so the report descriptor is not needed.
 *
 * <p>The listener methods run in the interrupt handler. The pipe submits the request again after
 * each report, but not after an error.
 */
final class HIDBootDriver implements USBPipeListener, USBConstants {

    private static final int SUBCLASS_BOOT = 1;
    private static final int PROTOCOL_KEYBOARD = 1;
    private static final int PROTOCOL_MOUSE = 2;
    private static final int BOOT_PROTOCOL = 0;

    private static final int KEYBOARD_REPORT = 8;
    private static final int MOUSE_REPORT = 3;
    private static final int MOUSE_WHEEL_REPORT = 4;
    /** The keys follow the modifiers and a reserved byte */
    private static final int FIRST_KEY = 2;
    /** Smaller values are error codes, for example for too many keys */
    private static final int MIN_USAGE = 4;
    private static final int USAGE_LEFT_CONTROL = 0xE0;

    private static final int MAX_FAILURES = 5;

    private final USBDevice device;
    private final int interfaceNumber;
    private final boolean keyboard;
    private final USBEndPoint endPoint;
    private final InputQueue queue;
    private final USBHostControllerAPI hc;
    private final IRQ irq;

    private USBDataPipe pipe;
    private USBRequest request;
    private Memory data;
    private final int[] report = new int[KEYBOARD_REPORT];
    private final int[] lastReport = new int[KEYBOARD_REPORT];
    private int lastButtons;
    /** Some wireless dongles keep a HID Report ID byte in front of the boot report. */
    private int reportOffset;
    private int idCandidates;

    private volatile boolean failed;
    private volatile int failures;
    private volatile boolean stopped;
    private volatile int dbgReports;
    private volatile int dbgMoves;

    private HIDBootDriver(USBDevice device, int interfaceNumber, boolean keyboard, USBEndPoint endPoint,
                          InputQueue queue) {
        this.device = device;
        this.interfaceNumber = interfaceNumber;
        this.keyboard = keyboard;
        this.endPoint = endPoint;
        this.queue = queue;
        this.hc = device.getUSBBus().getHcApi();
        this.irq = (IRQ) InitialNaming.getInitialNaming().lookup("IRQ");
    }

    /**
     * @return the driver, not started yet, or null if the interface is no boot keyboard or mouse
     */
    static HIDBootDriver find(USBDevice device, USBInterface intf, InputQueue queue) {
        final InterfaceDescriptor descr = intf.getDescriptor();
        final int protocol = descr.getInterfaceProtocol();
        if (descr.getInterfaceClass() != USB_CLASS_HID) {
            return null;
        }
        final boolean keyboard = protocol == PROTOCOL_KEYBOARD;
        final boolean mouse = protocol == PROTOCOL_MOUSE;
        if (!keyboard && !mouse) {
            Debug.out.println("USB HID ignored: subclass " + descr.getInterfaceSubClass()
                + ", protocol " + protocol);
            return null;
        }
        if (descr.getInterfaceSubClass() != SUBCLASS_BOOT) {
            Debug.out.println("USB HID " + (keyboard ? "keyboard" : "mouse")
                + " uses no boot subclass (" + descr.getInterfaceSubClass() + "), trying anyway");
        }
        for (int i = 0; i < descr.getNumEndPoints(); i++) {
            final USBEndPoint ep = intf.getEndPoint(i);
            if (ep.getDescriptor().isIntTransfer() && ep.getDescriptor().isDirIn()) {
                return new HIDBootDriver(device, descr.getInterfaceNumber(), keyboard, ep, queue);
            }
        }
        Debug.out.println("USB HID " + (keyboard ? "keyboard" : "mouse") + " has no interrupt IN endpoint");
        return null;
    }

    boolean isKeyboard() {
        return keyboard;
    }

    void start() throws USBException {
        classRequest(USB_REQ_SET_PROTOCOL, BOOT_PROTOCOL);
        if (keyboard) {
            classRequest(USB_REQ_SET_IDLE, 0); // reports only after a change
        }
        final USBPacket packet = new USBPacket(endPoint.getDescriptor().getMaxPacketSize());
        data = packet.getData();
        pipe = (USBDataPipe) endPoint.getPipe();
        request = pipe.createRequest(packet);
        pipe.addListener(this);
        pipe.open();
        irq.disableAll();
        submit();
        irq.enableAll();
        Debug.out.println(keyboard ? "USB keyboard ready" : "USB mouse ready");
    }

    /** Some devices do not know these requests and work nevertheless. */
    private void classRequest(int type, int value) {
        try {
            final USBControlPipe control = device.getDefaultControlPipe();
            control.syncSubmit(control.createRequest(
                new SetupPacket(USB_DIR_OUT | USB_TYPE_CLASS | USB_RECIP_INTERFACE, type, value, interfaceNumber, 0),
                null), SET_TIMEOUT);
        } catch (USBException ex) {
            Debug.out.println("USB input: request " + type + " refused: " + ex.getMessage());
        }
    }

    /** Interrupts must be off. */
    private void submit() {
        try {
            pipe.asyncSubmit(request);
        } catch (USBException ex) {
            failed = true;
            queue.wakeReader();
        }
    }

    @Override
    public void requestCompleted(USBRequest request) {
        failures = 0;
        final int length = request.getActualLength();
        if (keyboard) {
            if (reportOffset == 0 && length >= 4) {
                // Plain boot report has 0 in the reserved byte 1 and key usages from byte 2.
                // With a Report ID prefix, byte 1 is the modifier and byte 2 is reserved (0).
                final int first = data.get8(0) & 0xFF;
                if (first >= 1 && first <= 7 && data.get8(1) == 0 && data.get8(2) == 0
                    && (data.get8(3) != 0 || data.get8(4) != 0 || data.get8(5) != 0
                        || data.get8(6) != 0 || data.get8(7) != 0)) {
                    if (++idCandidates >= 3) {
                        reportOffset = 1;
                        Debug.out.println("USB input: interface " + interfaceNumber
                            + " uses Report ID prefix");
                    }
                } else {
                    idCandidates = 0;
                }
            }
            for (int i = 0; i < KEYBOARD_REPORT; i++) {
                final int pos = reportOffset + i;
                report[i] = (pos < length) ? data.get8(pos) & 0xFF : 0;
            }
            if (length > reportOffset + FIRST_KEY) {
                keyboardReport();
            }
        } else {
            // A boot mouse report is at most 4 bytes; anything longer has a Report ID prefix.
            if (reportOffset == 0) {
                if (length >= MOUSE_WHEEL_REPORT + 1) {
                    reportOffset = 1;
                    Debug.out.println("USB input: interface " + interfaceNumber + " uses Report ID prefix");
                } else if (length == MOUSE_WHEEL_REPORT) {
                    // 4 bytes can be [buttons, dx, dy, wheel] or [ID, buttons, dx, dy].
                    // A constant small first byte followed by zero buttons and movement means ID.
                    final int first = data.get8(0) & 0xFF;
                    final int second = data.get8(1) & 0xFF;
                    if (first >= 1 && first <= 7 && second == 0
                        && (data.get8(2) != 0 || data.get8(3) != 0)) {
                        if (++idCandidates >= 4) {
                            reportOffset = 1;
                            Debug.out.println("USB input: interface " + interfaceNumber
                                + " uses Report ID prefix");
                        }
                    } else {
                        idCandidates = 0;
                    }
                }
            }
            if (length >= reportOffset + MOUSE_REPORT) {
                final int off = reportOffset;
                final int buttons = data.get8(off) & 7;
                final int dx = data.get8(off + 1);
                final int dy = data.get8(off + 2);
                int wheel = 0;
                if (length >= off + MOUSE_WHEEL_REPORT) {
                    wheel = data.get8(off + 3);
                }
                final boolean moved = buttons != lastButtons || dx != 0 || dy != 0 || wheel != 0;
                if (dbgReports < 20 || (moved && dbgMoves < 50)) {
                    Debug.out.println("USB mouse report len=" + length
                        + " b=" + buttons + " dx=" + dx + " dy=" + dy + " wheel=" + wheel);
                    if (moved) dbgMoves++; else dbgReports++;
                }
                if (moved) {
                    lastButtons = buttons;
                    queue.mouse(buttons, dx, dy, wheel);
                }
            }
        }
    }

    @Override
    public void requestFailed(USBRequest request) {
        failed = true;
        queue.wakeReader();
    }

    /** Send the differences between two reports. */
    private void keyboardReport() {
        if (report[FIRST_KEY] != 0 && report[FIRST_KEY] < MIN_USAGE) {
            return; // the keyboard can not tell which keys are down
        }
        final int changed = report[0] ^ lastReport[0];
        for (int i = 0; i < 8; i++) {
            if ((changed & (1 << i)) != 0) {
                queue.key(USAGE_LEFT_CONTROL + i, (report[0] & (1 << i)) != 0);
            }
        }
        sendMissing(lastReport, report, false);
        sendMissing(report, lastReport, true);
        System.arraycopy(report, 0, lastReport, 0, KEYBOARD_REPORT);
    }

    /** An event for each key that is in one report, but not in the other one. */
    private void sendMissing(int[] keys, int[] other, boolean pressed) {
        for (int i = FIRST_KEY; i < KEYBOARD_REPORT; i++) {
            boolean missing = keys[i] >= MIN_USAGE;
            for (int j = FIRST_KEY; missing && j < KEYBOARD_REPORT; j++) {
                missing = (other[j] != keys[i]);
            }
            if (missing) {
                queue.key(keys[i], pressed);
            }
        }
    }

    /**
     * Called by the thread of the reader: restarts the pipe after an error, and does the work of the
     * interrupt handler if the controller has no interrupts.
     *
     * @return true if it must be called again soon
     */
    boolean service() {
        if (stopped) {
            return false;
        }
        if (failed) {
            recover();
        }
        // Poll the controller from the reader thread as well: some controllers never
        // report needsPolling() but still deliver async interrupt completions here.
        if (!stopped) {
            hc.poll();
            return true;
        }
        return false;
    }

    private void recover() {
        if (!device.isConnected()) {
            return; // the hotplug monitor will stop this driver
        }
        if (++failures > MAX_FAILURES) {
            Debug.out.println(keyboard ? "USB keyboard does not respond, stopped" : "USB mouse does not respond, stopped");
            stop();
            return;
        }
        try {
            endPoint.clearHalt();
        } catch (USBException ex) {
            // The device is gone, or it does not know the request. The next transfer shows which.
            hc.delay(100);
        }
        irq.disableAll();
        if (!stopped) { // by the thread that has seen that the device is gone
            failed = false;
            submit();
        }
        irq.enableAll();
    }

    boolean belongsTo(USBDevice device) {
        return this.device == device;
    }

    /** The driver can not be started again. */
    void stop() {
        if (stopped) {
            return;
        }
        stopped = true;
        try {
            if (pipe != null) {
                pipe.close();
            }
        } catch (Throwable t) {
            // device may already be gone
        }
        // Nothing stays pressed
        irq.disableAll();
        if (keyboard) {
            for (int i = 0; i < KEYBOARD_REPORT; i++) {
                report[i] = 0;
            }
            keyboardReport();
        } else if (lastButtons != 0) {
            lastButtons = 0;
            queue.mouse(0, 0, 0);
        }
        irq.enableAll();
    }
}
