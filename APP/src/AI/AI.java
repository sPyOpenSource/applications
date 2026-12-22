package AI;

import jx.devices.pci.PCIAccess;
import jx.devices.pci.PCICodes;
import jx.devices.pci.PCIDevice;
import jx.netmanager.NetInit;
import jx.netmanager.NetworkService;

import jx.timer.TimerManager;

import jx.zero.Debug;
import jx.zero.Naming;
import jx.zero.debug.DebugChannel;
import jx.zero.debug.DebugOutputStream;
import jx.zero.debug.DebugPrintStream;
import jx.zero.timer.SleepManager;

import org.jnode.driver.block.usb.storage.scsi.USBStorageMount;
import org.jnode.driver.bluetooth.BluetoothStarter;
import org.jnode.driver.bus.usb.USBHotplugMonitor;
import org.jnode.driver.bus.usb.USBHubMonitor;
import org.jnode.driver.bus.usb.ehci.EHCIDriver;
import org.jnode.driver.bus.usb.ehci.EHCIHandoff;
import org.jnode.driver.bus.usb.uhci.UHCIDriver;
import org.jnode.driver.input.usb.USBInputStarter;
import org.jnode.driver.net.ath10k.WiFiStarter;
import org.jnode.driver.net.usb.USBNetworkStarter;
import org.jnode.driver.sound.IntelSoundDevices;

/**
 * This is a class initialize an artificial intelligence service.
 * 
 * @author X. Wang
 * @version 1.0
 */
public final class AI
{
    // PCI class code (class, subclass, programming interface) of a UHCI controller
    private static final int CLASSCODE_UHCI = 0x0c0300;
    private static final int CLASSCODE_XHCI = 0x0c0330;
    private static final int VENDOR_INTEL = 0x8086;
    /** Intel xHCI configuration registers, as DWORD numbers: USB 2.0 port routing, USB 3.0 enable */
    private static final int XUSB2PR = 0xD0 >> 2;
    private static final int USB3_PSSEN = 0xD8 >> 2;

    // instance variables
    private final AIIO IO;
    private final AILogic log;
    private final Thread logThread;
    private final USBHotplugMonitor hotplug;
    private final BootLogSaver bootLog;
    private IntelSoundDevices sound;
    private WiFiStarter wifi;

    /**
     * Constructor for objects of class AI
     * @param naming
     */
    public AI(Naming naming)
    {
        Debug.out = new DebugPrintStream(new DebugOutputStream((DebugChannel) naming.lookup("DebugChannel0")));
        IO = new AIIO(naming);
        log = new AILogic(IO.getMemory());
        logThread = new Thread(log, "logic");
        // A machine without a supported network card must still start USB and the desktop
        try {
            NetInit.init(IO.getMemory().getInitialNaming(), new String[]{"NET"});
        } catch (Throwable t) {
            Debug.out.println("AI: no network yet: " + t.getMessage());
        }
        PCIAccess pci = (PCIAccess)IO.getMemory().getInitialNaming().lookup("PCIAccess");
        SleepManager sleepManager = (SleepManager)IO.getMemory().getInitialNaming().lookup("SleepManager");
        // There is no driver for xHCI (USB 3.0): on Intel chipsets the USB 2.0 ports go to EHCI then
        for(int i = 0; i < pci.getNumberOfDevices(); i++){
            PCIDevice dev = pci.getDeviceAt(i);
            if(dev.getClassCode() == CLASSCODE_XHCI && (dev.getVendorID() & 0xFFFF) == VENDOR_INTEL){
                routeIntelPortsToEHCI(dev);
            }
        }
        // The drivers for the devices at all controllers: keyboards and mice for the window manager,
        // a mass storage device with a FatFileSystem, and a network adapter if there is no network card
        USBInputStarter input = new USBInputStarter("USBInput");
        USBStorageMount storage = new USBStorageMount();
        USBNetworkStarter network = new USBNetworkStarter(IO.getMemory().getInitialNaming(), "NET");
        BluetoothStarter bluetooth = new BluetoothStarter(input, storage,
            (TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
        hotplug = new USBHotplugMonitor((TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
        // The console output goes to bootlog.txt on the USB stick
        bootLog = new BootLogSaver(IO.getMemory().getInitialNaming(), storage,
            (TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
        // EHCI (USB 2.0) first: it gives the full- and low-speed devices to its companion
        // controllers, which find them when they start below
        for(int i = 0; i < pci.getNumberOfDevices(); i++){
            PCIDevice dev = pci.getDeviceAt(i);
            if(dev.getClassCode() != EHCIHandoff.CLASSCODE_EHCI)
                continue;
            try {
                EHCIDriver driver = new EHCIDriver(dev, sleepManager);
                USBHubMonitor monitor = new USBHubMonitor(dev, driver.getAPI(), sleepManager);
                monitor.addAttachListener(storage);
                monitor.addAttachListener(network);
                monitor.addAttachListener(input);
                monitor.addAttachListener(bluetooth);
                monitor.startMonitor();
                hotplug.add(monitor);
            } catch (Throwable t) {
                Debug.out.println("AI: EHCI driver not started (" + t.getMessage() + "), ports go to the companions");
                try {
                    EHCIHandoff.routePortsToCompanions(dev, sleepManager);
                } catch (Throwable t2) {
                    Debug.out.println("AI: EHCI handoff failed: " + t2.getMessage());
                }
            }
        }
        for(int i = 0; i < pci.getNumberOfDevices(); i++){
            PCIDevice dev = pci.getDeviceAt(i);
            String name = PCICodes.lookupClass(dev.getClassCode());
            if(name.startsWith("USB")){
                // OHCI, EHCI and xHCI controllers are USB too, but UHCIDriver would
                // take their memory address for an I/O port
                if(dev.getClassCode() == EHCIHandoff.CLASSCODE_EHCI)
                    continue;
                if(dev.getClassCode() != CLASSCODE_UHCI){
                    Debug.out.println("AI: skipping USB controller, not UHCI: class code 0x" + Integer.toHexString(dev.getClassCode()));
                    continue;
                }
                try {
                    UHCIDriver driver = new UHCIDriver(dev, sleepManager);
                    USBHubMonitor monitor = new USBHubMonitor(dev, driver.getAPI(), sleepManager);
                    monitor.addAttachListener(storage);
                    monitor.addAttachListener(network);
                    monitor.addAttachListener(input);
                    monitor.addAttachListener(bluetooth);
                    monitor.startMonitor();
                    hotplug.add(monitor);
                } catch (Throwable t) {
                    Debug.out.println("AI: continuing without a USB controller: " + t.getMessage());
                }
            }
        }
        // A wireless card, if there is no other network and the USB stick has the directory "wifi"
        try {
            wifi = WiFiStarter.prepare(IO.getMemory().getInitialNaming(), pci,
                storage.isMounted() ? storage.getFileSystem() : null, "NET");
        } catch (Throwable t) {
            Debug.out.println("AI: continuing without WiFi: " + t);
        }
        try {
            NetworkService.start(wifi,
                (TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
        } catch (Throwable t) {
            Debug.out.println("AI: continuing without the network manager: " + t);
        }
        network.startWithoutAdapter();
        try {
            sound = new IntelSoundDevices(pci, sleepManager);
        } catch (Throwable t) {
            Debug.out.println("AI: continuing without sound: " + t.getMessage());
        }
    }
    
    /**
     * Intel chipsets from the 7 series on have xHCI and EHCI for the same connectors; the BIOS may
     * give the ports to xHCI, which has no driver here. Routing them to EHCI makes USB 3.0 devices
     * work at USB 2.0 speed.
     */
    private static void routeIntelPortsToEHCI(PCIDevice dev)
    {
        try {
            dev.writeConfig(USB3_PSSEN, 0);
            dev.writeConfig(XUSB2PR, 0);
            Debug.out.println("AI: USB 3.0 controller (Intel xHCI): ports given to the USB 2.0 controllers");
        } catch (Throwable t) {
            Debug.out.println("AI: Intel xHCI port routing failed: " + t.getMessage());
        }
    }

    public void start()
    {
        try {
            AlarmClockService.start(
                (TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
            logThread.start();
            IO.start();
            hotplug.start();
            bootLog.start();
            if (wifi != null) {
                wifi.start();
            }
            if (sound != null && !sound.isEmpty()) {
                SoundService.start(sound,
                    (TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
            }
            // Verify the USB mass storage mount (waits for the USBFS portal)
            /*new Thread(new Runnable() {
            @Override
            public void run() {
            USBMassStorageTest.main(null);
            }
            }, "USBMassStorageTest").start();*/
            // Media change / eject/insert test
            /*new Thread(new Runnable() {
            @Override
            public void run() {
            MediaChangeTest.main(null);
            }
            }, "MediaChangeTest").start();*/
            // Large file / multi-sector transfer test
            /*new Thread(new Runnable() {
            @Override
            public void run() {
            LargeFileTest.main(null);
            }
            }, "LargeFileTest").start();*/
            System.out.println("AI running...");
            jx.init.Main.init(IO.getMemory().getInitialNaming());
        } catch (Exception ex) {
            //Logger.getLogger(AI.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
    
    public AIIO getIO(){
        return IO;
    }
    
    public static void init(Naming naming) throws Exception {
        AI instance = new AI(naming);
        instance.start();
    }
    
    public static void main(String[] args){
        try {
            //POST post = new POST(Init.naming);
            //post.test();
            /*if(InitialNaming.getInitialNaming() == null){
                Init.init();
                InitialNaming.naming = Init.naming;
            }*/
            //AI instance = new AI();
            //instance.start();
            //ConsoleImpl.init(InitialNaming.getInitialNaming());
        } catch (Exception ex) {
            //Logger.getLogger(AI.class.getName()).log(Level.SEVERE, null, ex);
        }
    }
}
