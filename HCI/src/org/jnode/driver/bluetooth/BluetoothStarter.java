package org.jnode.driver.bluetooth;

import jx.bluetooth.BluetoothException;
import jx.bluetooth.BluetoothHost;
import jx.bluetooth.BluetoothPlatform;
import jx.devices.BluetoothControl;
import jx.net.tls.Entropy;
import jx.timer.TimerHandler;
import jx.timer.TimerManager;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

import org.jnode.driver.block.usb.storage.scsi.USBStorageMount;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBException;
import org.jnode.driver.bus.usb.USBHubMonitor;
import org.jnode.driver.input.usb.USBInputStarter;

/**
 * Starts the driver for Bluetooth mice when an adapter is plugged in. Use one instance for all
 * controllers: it takes the first adapter. The movements go the same way as those of USB mice.
 */
public final class BluetoothStarter implements USBHubMonitor.USBDeviceAttachListener, BluetoothPlatform,
    TimerHandler, Runnable, QualcommFirmware.Files {

    private static final String NO_ADAPTER = "There is no Bluetooth adapter.";
    private static final int TICK = 100;
    private static final int STICK_TIMEOUT = 60000;
    private static final int RESTART_DELAY = 1000;
    private static final int MAX_RESTARTS = 3;
    private static final int SEED_SAMPLES = 512;

    final BluetoothStatus status;
    private final USBInputStarter input;
    private final TimerManager timerManager;
    final StickFiles files;
    /** The adapter that is used now, or null */
    private volatile UsbHciTransport adapter;
    private volatile BluetoothHost host;
    /** An adapter that is still plugged in, but the driver has given it up */
    private volatile USBDevice failed;
    private boolean timer;

    /**
     * @param input gets the movements
     * @param storage the USB stick for the keys
     */
    public BluetoothStarter(USBInputStarter input, USBStorageMount storage, TimerManager timerManager) {
        this.input = input;
        this.timerManager = timerManager;
        this.files = new StickFiles(storage);
        this.status = new BluetoothStatus(NO_ADAPTER);
        final Naming naming = InitialNaming.getInitialNaming();
        naming.registerPortal(new BluetoothService(this), BluetoothControl.PORTAL_NAME);
        naming.registerPortal(new BluetoothService(this), BluetoothControl.STATUS_NAME);
    }

    // ---------------------------------------------------------------- the adapter

    @Override
    public void deviceAttached(USBDevice device) {
        // Also the other devices: the log shows whether an adapter is not there or not recognized
        Debug.out.println("USB device: " + device.getDescriptor());
        if (adapter != null) {
            return;
        }
        final UsbHciTransport found = UsbHciTransport.find(device);
        if (found == null) {
            return;
        }
        // The id tells which chip it is, so it is worth a line in the log
        Debug.out.println("Bluetooth: adapter " + device.getDescriptor());
        failed = null;
        adapter = found;
        // The thread does the rest, so the start of the system does not wait for it
        new Thread(this, "Bluetooth").start();
    }

    @Override
    public void deviceDetached(USBDevice device) {
        final UsbHciTransport t = adapter;
        if (t != null && t.belongsTo(device)) {
            Debug.out.println("Bluetooth: adapter removed");
            t.close();
        }
        if (failed == device) {
            failed = null;
            status.set(NO_ADAPTER);
        }
    }

    @Override
    public void timer(Object arg) {
        final UsbHciTransport t = adapter;
        if (t != null) {
            t.tick();
        }
    }

    @Override
    public void run() {
        final UsbHciTransport transport = adapter;
        String end = NO_ADAPTER;
        try {
            if (!timer) {
                timerManager.addMillisIntervalTimer(TICK, TICK, this, null);
                timer = true;
            }
            transport.start();
            prepare(transport);
            Entropy.stir(SEED_SAMPLES);
            work(transport);
        } catch (BluetoothException e) {
            end = "The Bluetooth adapter has stopped: " + e.getMessage() + ".";
        } catch (USBException e) {
            end = "The Bluetooth adapter does not start: " + e.getMessage() + ".";
        } catch (Throwable t) {
            end = "The Bluetooth driver has failed: " + t;
        }
        host = null;
        transport.close();
        final boolean there = transport.getDevice().isConnected();
        Debug.out.println("Bluetooth: " + end);
        status.set(there ? end : NO_ADAPTER);
        // An adapter that is still there but does not work must be plugged in again
        failed = there ? transport.getDevice() : null;
        adapter = null;
    }

    private void work(UsbHciTransport transport) throws BluetoothException {
        int restarts = 0;
        while (true) {
            final int start = transport.now();
            try {
                final BluetoothHost h = new BluetoothHost(transport, this);
                host = h;
                h.run();
                return;
            } catch (BluetoothException e) {
                if (transport.now() - start > STICK_TIMEOUT) {
                    restarts = 0; // it has worked for some time
                }
                restarts++;
                if (restarts > MAX_RESTARTS || !transport.getDevice().isConnected()) {
                    throw e;
                }
                Debug.out.println("Bluetooth: starting the adapter again: " + e.getMessage());
                transport.receive(0);
                transport.delay(RESTART_DELAY);
            }
        }
    }

    /** Firmware, for the chips that need it */
    private void prepare(final UsbHciTransport transport) throws BluetoothException {
        if (!QualcommFirmware.isPossible(transport.getDevice().getDescriptor().getVendorID())) {
            return;
        }
        final QualcommFirmware.Chip chip = new QualcommChip(transport);
        final int rom = QualcommFirmware.version(chip);
        if (rom == 0) {
            return;
        }
        Debug.out.println("Bluetooth: Qualcomm chip, version 0x" + Integer.toHexString(rom));
        status.set("Loading the firmware of the adapter...");
        // The stick with the files can come later than the adapter
        final int start = transport.now();
        while (!files.isThere() && transport.now() - start < STICK_TIMEOUT) {
            transport.receive(1000);
        }
        QualcommFirmware.load(chip, rom, this);
        Debug.out.println("Bluetooth: firmware is loaded");
    }

    private static final class QualcommChip implements QualcommFirmware.Chip {
        private final UsbHciTransport transport;

        QualcommChip(UsbHciTransport transport) {
            this.transport = transport;
        }

        @Override
        public byte[] vendorIn(int request, int length) throws BluetoothException {
            return transport.vendorIn(request, length);
        }

        @Override
        public void vendorOut(int request, byte[] data) throws BluetoothException {
            transport.vendorOut(request, data);
        }

        @Override
        public void bulkOut(byte[] data, int offset, int size) throws BluetoothException {
            transport.bulkOut(data, offset, size);
        }

        @Override
        public void delay(int ms) {
            transport.delay(ms);
        }
    }

    @Override
    public byte[] firmware(String name) {
        return files.firmware(name);
    }

    // ---------------------------------------------------------------- for the user

    void startPairing() {
        final BluetoothHost h = host;
        if (h != null) {
            h.startPairing();
        }
    }

    void cancelPairing() {
        final BluetoothHost h = host;
        if (h != null) {
            h.cancelPairing();
        }
    }

    void forgetAll() {
        final BluetoothHost h = host;
        if (h != null) {
            h.forgetAll();
        }
    }

    // ---------------------------------------------------------------- for the protocols

    @Override
    public byte[] random() {
        return Entropy.next();
    }

    @Override
    public void log(String message) {
        Debug.out.println("Bluetooth: " + message);
    }

    @Override
    public void status(String text) {
        status.set(text);
    }

    @Override
    public void mouse(int buttons, int dx, int dy) {
        input.mouse(buttons, dx, dy);
    }

    @Override
    public byte[] loadBonds() {
        return files.loadBonds();
    }

    @Override
    public boolean saveBonds(byte[] data) {
        return files.saveBonds(data);
    }
}
