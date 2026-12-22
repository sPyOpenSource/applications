package org.jnode.driver.net.ath10k;

import jx.devices.pci.PCIAccess;
import jx.devices.pci.PCIDevice;
import jx.fs.FS;
import jx.fs.InodeImpl;
import jx.fs.Node;
import jx.netmanager.NetInit;
import jx.timer.TimerManager;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;

/**
 * Starts the wireless network if there is a card for it, no other network, and a directory "wifi" on
 * the USB stick with the settings and the two firmware files. In all other cases nothing changes.
 */
public final class WiFiStarter implements Runnable {

    /** The web server does not show this directory to anybody. */
    public static final String DIRECTORY = "wifi";
    private static final String CONFIG = "wifi.txt";
    private static final String FIRMWARE = "firmware-6.bin";
    private static final String BOARD = "board-2.bin";
    private static final int MAX_CONFIG = 4096;
    private static final int MAX_FILE = 4 << 20;
    private static final int PIECE = 4096;

    private final TimerManager timerManager;
    private static final int MODE = InodeImpl.S_IWUSR | InodeImpl.S_IRUSR;

    private static volatile String problem;
    private FS files;
    /** To be written to the stick, null if there is nothing to write */
    private volatile WiFiConfig toSave;
    /** The wish of the user that is to be saved when it has worked */
    private volatile WiFiConfig saveWanted;
    private NetInit net;
    private WiFiDriver driver;
    private volatile boolean setupWanted;
    private volatile boolean setupRunning;

    private WiFiStarter(TimerManager timerManager) {
        this.timerManager = timerManager;
    }

    /**
     * Look for the card and the files.
     *
     * @param naming the naming that has the TimerManager
     * @param pci
     * @param fs the files on the USB stick, null without a stick
     * @param portalName the name of the portal for the network
     * @return null if there is nothing to start
     */
    public static WiFiStarter prepare(Naming naming, PCIAccess pci, FS fs, String portalName) {
        PCIDevice device = null;
        for (int i = 0; i < pci.getNumberOfDevices() && device == null; i++) {
            final PCIDevice candidate = pci.getDeviceAt(i);
            if (WiFiDriver.isSupported(candidate)) {
                device = candidate;
            }
        }
        if (device == null) {
            return null;
        }
        log("card found: QCA6174");
        if (InitialNaming.getInitialNaming().lookup(portalName) != null) {
            return refuse("not used, there is another network");
        }
        if (fs == null) {
            return refuse("not used, no USB stick with the directory " + DIRECTORY);
        }
        final Node directory = getNode(fs.getCwdNode(), DIRECTORY);
        final Memory text = directory == null ? null : read(directory, CONFIG, MAX_CONFIG);
        if (text == null) {
            return refuse("not used, no file " + DIRECTORY + "/" + CONFIG);
        }
        final byte[] bytes = new byte[getLength(directory, CONFIG)];
        text.copyToByteArray(bytes, 0, 0, bytes.length);
        final WiFiConfig config = new WiFiConfig(bytes);
        final Memory firmware = read(directory, FIRMWARE, MAX_FILE);
        final Memory board = read(directory, BOARD, MAX_FILE);
        if (firmware == null || board == null) {
            return refuse("not used, no file " + DIRECTORY + "/" + (firmware == null ? FIRMWARE : BOARD));
        }
        final FirmwareFiles files;
        try {
            files = new FirmwareFiles(firmware, getLength(directory, FIRMWARE), board, getLength(directory, BOARD));
        } catch (RuntimeException ex) {
            return refuse("not used, " + ex.getMessage());
        }
        final WiFiStarter starter = new WiFiStarter((TimerManager) naming.lookup("TimerManager"));
        starter.files = fs;
        starter.driver = new WiFiDriver(device, files, config, starter);
        // The programs that use the network look for it when they start, long before it is joined
        starter.net = NetInit.start(naming, starter.driver.getAdapter(), portalName, false);
        return starter;
    }

    /** Why prepare() has found a card but does not use it, or null
     * @return  */
    public static String getProblem() {
        return problem;
    }

    private static WiFiStarter refuse(String reason) {
        problem = reason;
        log(reason);
        return null;
    }

    private static void log(String message) {
        Debug.out.println("WiFi: " + message);
    }

    private static Node getNode(Node directory, String name) {
        try {
            return directory.getNode(name);
        } catch (Throwable t) { // it is not there
            return null;
        }
    }

    private static int getLength(Node directory, String name) {
        try {
            return directory.getNode(name).getLength();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** @return the file, null if it is not there or cannot be read */
    private static Memory read(Node directory, String name, int limit) {
        try {
            final Node file = getNode(directory, name);
            final int length = file == null ? 0 : file.getLength();
            if (length <= 0 || length > limit) {
                return null;
            }
            final MemoryManager memoryManager =
                (MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager");
            final Memory data = memoryManager.alloc(length + 3 & ~3);
            final Memory piece = memoryManager.alloc(PIECE);
            int position = 0;
            while (position < length) {
                final int n = file.read(piece, position, Math.min(PIECE, length - position));
                if (n <= 0) {
                    return null;
                }
                data.copyFromMemory(piece, 0, position, n);
                position += n;
            }
            return data;
        } catch (Throwable t) { // an Error if the stick is gone
            return null;
        }
    }

    // ---------------------------------------------------------------- the network manager

    /** @return one line of text for the user */
    public String getState() {
        return driver.getState();
    }

    public boolean isConnected() {
        return driver.isConnected();
    }

    public void scan() {
        driver.scan();
    }

    /** Counts the lists that getNetworks() has given
     * @return  */
    public int getScanCount() {
        return driver.getScanCount();
    }

    /** @return see NetworkControl.getNetworks() */
    public String getNetworks() {
        return driver.getNetworks();
    }

    /**
     * @param name *  @return see NetworkControl.connect()
     * @param password
     * @param save
     * @return  */
    public String connect(String name, String password, boolean save) {
        final WiFiConfig config = new WiFiConfig(getBytes(name), getBytes(password));
        if (config.getProblem() == null) {
            saveWanted = save ? config : null;
            driver.setWish(config);
        }
        return config.getProblem();
    }

    public void disconnect() {
        saveWanted = null;
        driver.setWish(new WiFiConfig(new byte[0], new byte[0]));
    }

    private static byte[] getBytes(String text) {
        final byte[] bytes = new byte[text.length()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) text.charAt(i);
        }
        return bytes;
    }

    /** Write the network to the settings on the stick, for the next start. */
    private void save() {
        final WiFiConfig config = toSave;
        toSave = null;
        if (config == null) {
            return;
        }
        boolean good = false;
        try {
            final Node directory = files.getCwdNode().getNode(DIRECTORY);
            final int length = getLength(directory, CONFIG);
            final Memory old = read(directory, CONFIG, MAX_CONFIG);
            if (old != null || length == 0) {
                final byte[] before = new byte[length];
                if (length > 0) {
                    old.copyToByteArray(before, 0, 0, length);
                }
                final byte[] text = config.toFile(before);
                final Memory data = ((MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager"))
                    .alloc(text.length);
                data.copyFromByteArray(text, 0, 0, text.length);
                good = text.length <= MAX_CONFIG
                    && directory.create(CONFIG, MODE).write(data, 0, text.length) == text.length;
            }
        } catch (Throwable t) { // an Error if the stick is gone
            log("cannot write the settings: " + t);
            return;
        }
        log(good ? "network saved in " + DIRECTORY + "/" + CONFIG : "cannot write " + DIRECTORY + "/" + CONFIG);
    }

    TimerManager getTimerManager() {
        return timerManager;
    }

    /** Start the card and join the network. This takes some seconds, so it has its own thread. */
    public void start() {
        new Thread(driver, "WiFi").start();
    }

    /** The driver is in the network: get an address there, in another thread. */
    void networkJoined(WiFiConfig config) {
        if (saveWanted == config) {
            saveWanted = null;
            toSave = config;
        }
        setupWanted = true;
        if (!setupRunning) {
            setupRunning = true;
            new Thread(this, "WiFi-Setup").start();
        }
    }

    @Override
    public void run() {
        do {
            setupRunning = true;
            while (setupWanted) {
                setupWanted = false;
                save();
                try {
                    net.configure();
                } catch (Throwable t) {
                    log("no address: " + t);
                }
            }
            setupRunning = false;
        } while (setupWanted);
    }
}
