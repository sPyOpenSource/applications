package org.jnode.driver.input.usb;

import jx.zero.Debug;
import jx.zero.IRQ;
import jx.zero.InitialNaming;

import org.jnode.driver.bus.usb.InterfaceDescriptor;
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
    private HIDBootDriver lastKeyboard;
    private HIDBootDriver lastMouse;

    public USBInputStarter(String portalName) {
        InitialNaming.getInitialNaming().registerPortal(queue, portalName);
        Debug.out.println("USB input: ready (using last attached keyboard/mouse)");
    }

    /**
     * A movement of a mouse that is not at USB itself, such as a Bluetooth mouse. Not for interrupt
     * handlers.
     *
     * @param buttons the buttons that are down: bit 0 left, 1 right, 2 middle
     * @param dx
     * @param dy
     */
    public void mouse(int buttons, int dx, int dy) {
        final IRQ irq = (IRQ) InitialNaming.getInitialNaming().lookup("IRQ");
        irq.disableAll();
        queue.mouse(buttons, dx, dy);
        irq.enableAll();
    }

    @Override
    public void deviceAttached(USBDevice device) {
        try {
            final USBConfiguration conf = device.getConfiguration();
            if (conf == null) {
                Debug.out.println("USB input: no configuration for device");
                return;
            }
            final int count = conf.getDescriptor().getNumInterfaces();
            Debug.out.println("USB input: checking device, " + count + " interface(s)");
            boolean found = false;
            // A wireless receiver has its keyboard and its mouse in two interfaces
            for (int i = 0; i < count; i++) {
                try {
                    final InterfaceDescriptor descr = conf.getInterface(i).getDescriptor();
                    Debug.out.println("USB input: iface " + i + " class=" + descr.getInterfaceClass()
                        + " subclass=" + descr.getInterfaceSubClass()
                        + " protocol=" + descr.getInterfaceProtocol()
                        + " endpoints=" + descr.getNumEndPoints());
                    final HIDBootDriver driver = HIDBootDriver.find(device, conf.getInterface(i), queue);
                    if (driver == null) {
                        continue;
                    }
                    found = true;
                    driver.start();
                    if (driver.isKeyboard()) {
                        if (lastKeyboard != null) {
                            Debug.out.println("USB input: replacing previous keyboard");
                            queue.removeDriver(lastKeyboard);
                            lastKeyboard.stop();
                        }
                        lastKeyboard = driver;
                    } else {
                        if (lastMouse != null) {
                            Debug.out.println("USB input: replacing previous mouse");
                            queue.removeDriver(lastMouse);
                            lastMouse.stop();
                        }
                        lastMouse = driver;
                    }
                    queue.addDriver(driver);
                } catch (Throwable t) {
                    Debug.out.println("USB input device not started: " + t);
                    //t.printStackTrace(Debug.out);
                }
            }
            if (!found) {
                Debug.out.println("USB input: no boot HID keyboard/mouse on device (" + count + " interfaces)");
            }
        } catch (Throwable t) {
            Debug.out.println("USB input: attach failed: " + t);
            //t.printStackTrace(Debug.out);
        }
    }

    @Override
    public void deviceDetached(USBDevice device) {
        if (lastKeyboard != null && lastKeyboard.belongsTo(device)) {
            lastKeyboard = null;
        }
        if (lastMouse != null && lastMouse.belongsTo(device)) {
            lastMouse = null;
        }
        queue.removeDrivers(device);
    }
}
