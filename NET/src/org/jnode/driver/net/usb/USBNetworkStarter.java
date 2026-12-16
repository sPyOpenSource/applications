package org.jnode.driver.net.usb;

import jx.netmanager.NetInit;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBHubMonitor;

/**
 * Starts the network with the first USB network adapter, if there is no network yet.
 */
public final class USBNetworkStarter implements USBHubMonitor.USBDeviceAttachListener {

    private final Naming naming;
    private final String portalName;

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
        if (InitialNaming.getInitialNaming().lookup(portalName) != null) {
            return;
        }
        try {
            final CDCEthernetDriver driver = CDCEthernetDriver.find(device);
            if (driver == null) {
                return;
            }
            Debug.out.println("USB network adapter found (CDC ECM)");
            driver.start();
            NetInit.start(naming, driver, portalName);
        } catch (Throwable t) {
            Debug.out.println("USB network adapter not started: " + t);
        }
    }
}
