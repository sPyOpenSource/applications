package org.jnode.driver.net.usb;

import jx.netmanager.NetInit;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBHubMonitor;

/**
 * Starts the network with the first USB network adapter, if there is no network yet. This adapter can
 * be unplugged and plugged in again. Use one instance for all controllers.
 */
public final class USBNetworkStarter implements USBHubMonitor.USBDeviceAttachListener {

    private final Naming naming;
    private final String portalName;
    private USBNetworkAdapter adapter;
    /** The connected device of the adapter and its driver */
    private USBDevice device;
    private CDCEthernetDriver driver;
    private boolean startFinished;

    /**
     * @param naming the naming that has the TimerManager
     * @param portalName the name of the portal for the network
     */
    public USBNetworkStarter(Naming naming, String portalName) {
        this.naming = naming;
        this.portalName = portalName;
    }

    @Override
    public void deviceAttached(USBDevice device) {
        // NetInit registers the network there, whatever naming it gets
        if (this.device != null
            || (adapter == null && InitialNaming.getInitialNaming().lookup(portalName) != null)) {
            return;
        }
        CDCEthernetDriver driver = null;
        try {
            driver = CDCEthernetDriver.find(device);
            if (driver == null) {
                return;
            }
            Debug.out.println("USB network adapter found (CDC ECM)");
            if (adapter == null && startFinished) {
                Debug.out.println("USB network: plug the adapter in before the start of the system");
                return;
            }
            driver.start();
            if (adapter == null) {
                final USBNetworkAdapter first = new USBNetworkAdapter(driver);
                NetInit.start(naming, first, portalName);
                adapter = first;
            } else if (adapter.reconnect(driver)) {
                Debug.out.println("USB network: connected again");
            } else {
                Debug.out.println("USB network: this is another adapter, restart the system to use it");
                driver.close();
                return;
            }
            this.device = device;
            this.driver = driver;
        } catch (Throwable t) {
            Debug.out.println("USB network adapter not started: " + t);
            if (driver != null) {
                driver.close();
            }
        }
    }

    /**
     * The programs that use the network look for it when they start, so from now on no new network
     * is started.
     */
    public void startFinished() {
        startFinished = true;
    }

    @Override
    public void deviceDetached(USBDevice device) {
        if (device == this.device) {
            Debug.out.println("USB network: adapter removed");
            driver.close();
            this.device = null;
            this.driver = null;
        }
    }
}
