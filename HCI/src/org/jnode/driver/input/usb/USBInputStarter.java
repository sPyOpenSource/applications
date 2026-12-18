package org.jnode.driver.input.usb;

import jx.zero.Debug;
import jx.zero.InitialNaming;

import org.jnode.driver.bus.usb.USBConfiguration;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBHubMonitor;

/**
 * Starts the drivers for USB keyboards and mice. Use one instance for all controllers: the events
 * of all devices go to one portal. It exists from the beginning, because a device can be plugged in
 * at any time.
 */
public final class USBInputStarter implements USBHubMonitor.USBDeviceAttachListener {

    private final InputQueue queue = new InputQueue();

    public USBInputStarter(String portalName) {
        InitialNaming.getInitialNaming().registerPortal(queue, portalName);
    }

    @Override
    public void deviceAttached(USBDevice device) {
        final USBConfiguration conf = device.getConfiguration();
        final int count = conf.getDescriptor().getNumInterfaces();
        // A wireless receiver has its keyboard and its mouse in two interfaces
        for (int i = 0; i < count; i++) {
            try {
                final HIDBootDriver driver = HIDBootDriver.find(device, conf.getInterface(i), queue);
                if (driver == null) {
                    continue;
                }
                driver.start();
                queue.addDriver(driver);
            } catch (Throwable t) {
                Debug.out.println("USB input device not started: " + t);
            }
        }
    }

    @Override
    public void deviceDetached(USBDevice device) {
        queue.removeDrivers(device);
    }
}
