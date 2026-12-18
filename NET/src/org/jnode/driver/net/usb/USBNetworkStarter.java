package org.jnode.driver.net.usb;

import jx.netmanager.NetInit;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBHubMonitor;

/**
 * Connects the network with the first USB network adapter or phone, if there is no network card. It can
 * be plugged in, unplugged and exchanged at any time. Use one instance for all controllers.
 */
public final class USBNetworkStarter implements USBHubMonitor.USBDeviceAttachListener, Runnable {

    private final Naming naming;
    private final String portalName;
    /** null if there is a network card, or before the start of the network */
    private USBNetworkAdapter adapter;
    private NetInit net;
    /** The device that is connected now */
    private USBDevice device;
    private volatile boolean setupWanted;
    private volatile boolean setupRunning;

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
        if (this.device != null || (adapter == null && hasNetwork())) {
            return;
        }
        CDCEthernetDriver driver = null;
        try {
            driver = CDCEthernetDriver.find(device);
            if (driver == null) {
                return;
            }
            Debug.out.println("USB network adapter found, " + driver.getFormatName());
            driver.start();
            this.device = device;
            if (adapter == null) {
                startNetwork(driver);
            } else {
                adapter.connect(driver);
                setup();
            }
        } catch (Throwable t) {
            Debug.out.println("USB network adapter not started: " + t);
            this.device = null;
            if (driver != null) {
                driver.close();
            }
        }
    }

    private boolean hasNetwork() {
        // NetInit registers the network there, whatever naming it gets
        return InitialNaming.getInitialNaming().lookup(portalName) != null;
    }

    /**
     * Start the network for an adapter that is plugged in later, if there is no network yet. The
     * programs that use the network look for it when they start.
     */
    public void startWithoutAdapter() {
        if (adapter == null && !hasNetwork()) {
            startNetwork(null);
        }
    }

    private void startNetwork(CDCEthernetDriver driver) {
        final USBNetworkAdapter first = new USBNetworkAdapter();
        if (driver != null) {
            first.connect(driver);
        }
        net = NetInit.start(naming, first, portalName, driver != null);
        adapter = first;
    }

    /** Get an address in the new network. This can take some time, so it has its own thread. */
    private void setup() {
        setupWanted = true;
        if (!setupRunning) {
            setupRunning = true;
            new Thread(this, "USB-Network-Setup").start();
        }
    }

    @Override
    public void run() {
        do {
            setupRunning = true;
            while (setupWanted) {
                setupWanted = false;
                try {
                    net.configure();
                } catch (Throwable t) {
                    Debug.out.println("USB network: no address: " + t);
                }
            }
            setupRunning = false;
        } while (setupWanted);
    }

    @Override
    public void deviceDetached(USBDevice device) {
        if (device == this.device) {
            Debug.out.println("USB network adapter removed");
            this.device = null;
            adapter.disconnect();
        }
    }
}
