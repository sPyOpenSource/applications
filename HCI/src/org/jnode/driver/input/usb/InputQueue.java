package org.jnode.driver.input.usb;

import jx.devices.InputEventSource;
import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Naming;

import org.jnode.driver.bus.usb.USBDevice;

/**
 * Brings the events from the interrupt handlers to the window manager. The thread of the reader
 * also does the work that can not be done in an interrupt handler.
 */
final class InputQueue implements InputEventSource {

    private static final int SIZE = 256;
    /** Mouse events leave this space free: the next one has the buttons again, but a lost key stays down */
    private static final int KEY_RESERVE = 64;
    private static final int DELTA_MASK = (1 << DELTA_BITS) - 1;
    private static final int DELTA_MAX = DELTA_MASK >> 1;

    private static final Object WAITING = new Object();
    private static final Object SIGNAL = new Object();

    private final int[] events = new int[SIZE];
    private int first;
    private int count;
    private volatile HIDBootDriver[] drivers = new HIDBootDriver[0];

    private final CPUManager cpuManager;
    private final IRQ irq;
    private final AtomicVariable wakeup;

    InputQueue() {
        final Naming naming = InitialNaming.getInitialNaming();
        cpuManager = (CPUManager) naming.lookup("CPUManager");
        irq = (IRQ) naming.lookup("IRQ");
        wakeup = cpuManager.getAtomicVariable();
        wakeup.set(SIGNAL);
        wakeup.activateListMode();
    }

    void addDriver(HIDBootDriver driver) {
        final HIDBootDriver[] more = new HIDBootDriver[drivers.length + 1];
        System.arraycopy(drivers, 0, more, 0, drivers.length);
        more[drivers.length] = driver;
        drivers = more;
        wakeReader(); // it may have to poll for the new device
    }

    void removeDriver(HIDBootDriver driver) {
        final HIDBootDriver[] old = drivers;
        int left = 0;
        for (HIDBootDriver d : old) {
            if (d != driver) {
                left++;
            }
        }
        if (left == old.length) {
            return;
        }
        final HIDBootDriver[] others = new HIDBootDriver[left];
        int i = 0;
        for (HIDBootDriver d : old) {
            if (d != driver) {
                others[i++] = d;
            }
        }
        drivers = others;
    }

    /** Stop the drivers of a device that is gone. */
    void removeDrivers(USBDevice device) {
        final HIDBootDriver[] old = drivers;
        int left = 0;
        for (HIDBootDriver driver : old) {
            if (driver.belongsTo(device)) {
                driver.stop();
            } else {
                left++;
            }
        }
        final HIDBootDriver[] others = new HIDBootDriver[left];
        int i = 0;
        for (HIDBootDriver driver : old) {
            if (!driver.belongsTo(device)) {
                others[i++] = driver;
            }
        }
        drivers = others;
    }

    /** Interrupts must be off. */
    void key(int usage, boolean pressed) {
        if (count < SIZE) {
            append(KEY | (pressed ? KEY_PRESSED : 0) | usage);
        }
    }

    static final int WHEEL = 0x40000000;

    /** Interrupts must be off. */
    void mouse(int buttons, int dx, int dy) {
        mouse(buttons, dx, dy, 0);
    }

    /** Interrupts must be off. */
    void mouse(int buttons, int dx, int dy, int wheel) {
        if (wheel != 0) {
            if (count < SIZE - KEY_RESERVE) {
                append(mouseEvent(buttons, dx, dy, wheel));
            }
            return;
        }
        if (count > 0) {
            // A slow reader gets one long movement instead of many short ones
            final int index = (first + count - 1) % SIZE;
            final int last = events[index];
            if ((last & MOUSE) != 0 && (last & WHEEL) == 0 && ((last >> BUTTON_SHIFT) & 7) == buttons) {
                final int x = deltaX(last) + dx;
                final int y = deltaY(last) + dy;
                if (x >= -DELTA_MAX && x <= DELTA_MAX && y >= -DELTA_MAX && y <= DELTA_MAX) {
                    events[index] = mouseEvent(buttons, x, y, 0);
                    return;
                }
            }
        }
        if (count < SIZE - KEY_RESERVE) {
            append(mouseEvent(buttons, dx, dy, 0));
        }
    }

    private static int mouseEvent(int buttons, int dx, int dy, int wheel) {
        int event = MOUSE | (buttons << BUTTON_SHIFT) | ((dy & DELTA_MASK) << DELTA_BITS) | (dx & DELTA_MASK);
        if (wheel != 0) {
            // Reuse dy slot for wheel delta and mark as wheel event.
            event = MOUSE | WHEEL | (buttons << BUTTON_SHIFT) | ((wheel & DELTA_MASK) << DELTA_BITS) | (dx & DELTA_MASK);
        }
        return event;
    }

    private static int deltaX(int event) {
        return (event << (32 - DELTA_BITS)) >> (32 - DELTA_BITS);
    }

    private static int deltaY(int event) {
        return (event << (32 - 2 * DELTA_BITS)) >> (32 - DELTA_BITS);
    }

    private void append(int event) {
        events[(first + count) % SIZE] = event;
        count++;
        wakeReader();
    }

    void wakeReader() {
        wakeup.atomicUpdateUnblock(SIGNAL, null);
    }

    @Override
    public int readEvent() {
        while (true) {
            // Before the tests: a later interrupt changes it again, so blockIfEqual does not block
            wakeup.set(WAITING);
            int event = 0;
            irq.disableAll();
            if (count > 0) {
                event = events[first];
                first = (first + 1) % SIZE;
                count--;
            }
            irq.enableAll();
            if (event != 0) {
                return event;
            }
            boolean polling = false;
            for (HIDBootDriver driver : drivers) {
                polling |= driver.service();
            }
            if (polling) {
                cpuManager.yield();
            } else {
                wakeup.blockIfEqual(WAITING);
            }
        }
    }
}
