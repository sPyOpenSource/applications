package jx.netmanager;

import jx.devices.NetworkControl;
import jx.timer.TimerHandler;
import jx.timer.TimerManager;
import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.InitialNaming;
import jx.zero.Naming;
import jx.zero.Service;

import org.jnode.driver.net.ath10k.WiFiStarter;

/** The network manager for the desktop. It is there on every computer, also without a network. */
public final class NetworkService implements NetworkControl, Service {

    private static final int INTERVAL = 500;
    private static final Object WAITING = new Object();
    private static final Object SIGNAL = new Object();

    /** null if there is no wireless card that can be used */
    private final WiFiStarter wifi;
    private final TimerManager timerManager;
    private final AtomicVariable wakeup;
    private boolean timer;
    private int seenScans;

    private NetworkService(WiFiStarter wifi, TimerManager timerManager) {
        this.wifi = wifi;
        this.timerManager = timerManager;
        this.wakeup = ((CPUManager) InitialNaming.getInitialNaming().lookup("CPUManager")).getAtomicVariable();
        this.wakeup.set(SIGNAL);
        this.wakeup.activateListMode();
    }

    /** @param wifi null without a wireless card */
    public static void start(WiFiStarter wifi, TimerManager timerManager) {
        final Naming naming = InitialNaming.getInitialNaming();
        naming.registerPortal(new NetworkService(wifi, timerManager), PORTAL_NAME);
        naming.registerPortal(new NetworkService(wifi, timerManager), STATUS_NAME);
    }

    @Override
    public String getStatus() {
        final NetInit net = NetInit.getCurrent();
        if (wifi != null) {
            final String state = "WiFi: " + wifi.getState();
            return wifi.isConnected() && net != null ? state + "\n" + net.getDescription() : state;
        }
        final String wired = net == null ? "There is no network." : net.getDescription();
        final String problem = WiFiStarter.getProblem();
        return problem == null ? wired : wired + "\nWiFi card: " + problem;
    }

    /** A class of its own: the kernel takes no service with two portal interfaces. */
    private static final class Ticker implements TimerHandler {

        private final AtomicVariable wakeup;

        Ticker(AtomicVariable wakeup) {
            this.wakeup = wakeup;
        }

        @Override
        public void timer(Object arg) {
            wakeup.atomicUpdateUnblock(SIGNAL, null);
        }
    }

    @Override
    public String waitForStatus(String last) {
        if (!timer) {
            timer = true;
            timerManager.addMillisIntervalTimer(INTERVAL, INTERVAL, new Ticker(wakeup), null);
        }
        while (true) {
            final int scans = wifi == null ? 0 : wifi.getScanCount();
            final String status = getStatus();
            if (scans != seenScans || last == null || !status.equals(last)) {
                seenScans = scans;
                return status;
            }
            wakeup.set(WAITING);
            wakeup.blockIfEqual(WAITING);
        }
    }

    @Override
    public boolean hasWiFi() {
        return wifi != null;
    }

    @Override
    public void scan() {
        if (wifi != null) {
            wifi.scan();
        }
    }

    @Override
    public String getNetworks() {
        return wifi == null ? "" : wifi.getNetworks();
    }

    @Override
    public String connect(String name, String password, boolean save) {
        return wifi == null ? "there is no wireless card" : wifi.connect(name, password, save);
    }

    @Override
    public void disconnect() {
        if (wifi != null) {
            wifi.disconnect();
        }
    }
}
