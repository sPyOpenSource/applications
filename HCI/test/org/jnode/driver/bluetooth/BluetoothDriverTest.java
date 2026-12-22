package org.jnode.driver.bluetooth;

import jx.bluetooth.BluetoothException;
import jx.bluetooth.BluetoothTest;
import jx.bluetooth.FakeAdapter;
import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.timer.SleepManager;

import org.jnode.driver.bus.usb.USBHubMonitor;

/**
 * Tests the driver on JX with simulated adapters, from the USB descriptors to the pointer on the
 * screen. Not a part of the system: a test build starts it next to the real driver.
 */
public final class BluetoothDriverTest extends Thread {

    private final BluetoothStarter starter;
    private final StickFiles files;
    private final FakeUsb usb = new FakeUsb();
    private final USBHubMonitor monitor;
    private String last = "";
    private final Clock clock = (Clock) InitialNaming.getInitialNaming().lookup("Clock");

    public BluetoothDriverTest(BluetoothStarter starter, SleepManager sleepManager) {
        super("BluetoothDriverTest");
        this.starter = starter;
        this.files = starter.files;
        this.monitor = new USBHubMonitor(null, usb, sleepManager);
        this.monitor.addAttachListener(starter);
    }

    private static void say(String s) {
        Debug.out.println("BTTEST " + s);
    }

    /** Lets the simulation go on until the status has this text */
    private boolean until(String text, int millis) throws BluetoothException {
        final int from = clock.getTimeInMillis();
        while (clock.getTimeInMillis() - from < millis) {
            usb.run();
            final String s = starter.status.get();
            if (!s.equals(last)) {
                last = s;
                say("status: " + s);
            }
            if (s.indexOf(text) >= 0) {
                return true;
            }
            Thread.yield();
        }
        return false;
    }

    private void pause(int millis) throws BluetoothException {
        until("(never)", millis);
    }

    private void check(String what, boolean ok) {
        say((ok ? "ok " : "FAILED ") + what);
    }

    private void move(FakeAdapter a, int steps, int dx, int dy) throws BluetoothException {
        for (int i = 0; i < steps; i++) {
            a.move(0, dx, dy);
            pause(15);
        }
    }

    private FakeAdapter plug(boolean classic, FakeAdapter before, boolean qualcomm) {
        final FakeAdapter a = new FakeAdapter(classic, before);
        usb.plug(a, qualcomm);
        monitor.pollPorts();
        return a;
    }

    private void unplug() throws BluetoothException {
        usb.unplug();
        monitor.pollPorts();
        check("no adapter", until("There is no Bluetooth adapter", 3000));
    }

    @Override
    public void run() {
        try {
            test();
        } catch (Throwable t) {
            say("FAILED " + t);
            t.printStackTrace();
        }
        say("END");
    }

    private void test() throws BluetoothException {
        say("protocols: " + BluetoothTest.run(new BluetoothTest.Output() {
            @Override
            public void println(String line) {
                say(line);
            }
        }, 1000) + " failures");
        monitor.startMonitor();
        while (!files.isThere() || clock.getTimeInMillis() < 60000) {
            Thread.yield();
        }
        final byte[] stored = files.loadBonds();
        say("bond file at the start: " + stored.length + " bytes");

        // 1. A user pairs a Low Energy mouse
        FakeAdapter a = plug(false, null, false);
        say("PAIR NOW");
        if (!until("is ready", 60000)) {
            say("nobody has pressed the button");
            starter.startPairing();
            check("paired", until("is ready", 60000));
        }
        final byte[] bonds = files.loadBonds();
        check("bond file, " + bonds.length + " bytes", bonds.length > 0);
        say("MOVE");
        move(a, 100, 2, 1);
        pause(3000);
        say("MOVED");
        pause(8000);

        // 2. Errors at the endpoints, then it still works
        usb.fail(true);
        pause(500);
        usb.fail(false);
        pause(500);
        check("halts cleared: " + usb.halts, usb.halts == 2);
        move(a, 50, -2, -1);
        // Many packets at once
        for (int i = 0; i < 400; i++) {
            a.move(0, 1, 0);
        }
        pause(2000);
        check("still ready", a.isReady());
        check("controller: " + a.violation(), a.violation() == null);
        unplug();

        // 3. The same mouse comes back by itself
        FakeAdapter b = plug(false, a, false);
        check("reconnected", until(": connected", 20000) && b.isReady());
        move(b, 20, 0, 2);
        unplug();

        // 4. A classic mouse
        a = plug(true, null, false);
        pause(3000);
        starter.startPairing();
        check("classic paired", until("is ready", 90000) && a.isReady());
        move(a, 20, 0, 2);
        unplug();

        // 5. A chip that needs firmware
        a = plug(true, null, true);
        check("firmware", until(files.firmware("rampatch_usb_00000302.bin") == null ? "needs the file" : "Ready.", 20000));
        say("firmware: " + usb.firmwareBytes + " bytes, sum " + usb.firmwareSum);
        pause(3000);
        unplug();
        starter.forgetAll();
        say("longest command " + usb.longestCommand);
    }
}
