package org.jnode.driver.bluetooth;

import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.InitialNaming;

/** The text for the user, and the threads that wait for another one. */
final class BluetoothStatus {

    private final AtomicVariable current;
    private volatile String text;

    BluetoothStatus(String first) {
        text = first;
        current = ((CPUManager) InitialNaming.getInitialNaming().lookup("CPUManager")).getAtomicVariable();
        current.set(first);
        current.activateListMode();
    }

    String get() {
        return text;
    }

    void set(String s) {
        text = s;
        current.atomicUpdateUnblock(s, null);
    }

    String waitForAnother(String last) {
        while (true) {
            // The same object as in the variable, so that a change in between is not missed
            final String now = text;
            if (last == null || !now.equals(last)) {
                return now;
            }
            current.blockIfEqual(now);
        }
    }
}
