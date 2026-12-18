package AI;

import jx.devices.pci.PCIAccess;
import jx.devices.pci.PCICodes;
import jx.devices.pci.PCIDevice;
import jx.netmanager.NetInit;

import jx.timer.TimerManager;

import jx.zero.Debug;
import jx.zero.Naming;
import jx.zero.debug.DebugChannel;
import jx.zero.debug.DebugOutputStream;
import jx.zero.debug.DebugPrintStream;
import jx.zero.timer.SleepManager;

import org.jnode.driver.block.usb.storage.scsi.USBStorageMount;
import org.jnode.driver.bus.usb.USBHotplugMonitor;
import org.jnode.driver.bus.usb.USBHubMonitor;
import org.jnode.driver.bus.usb.ehci.EHCIHandoff;
import org.jnode.driver.bus.usb.uhci.UHCIDriver;
import org.jnode.driver.input.usb.USBInputStarter;
import org.jnode.driver.net.usb.USBNetworkStarter;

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

    // instance variables
    private final AIIO IO;
    private final AILogic log;
    private final Thread logThread;
    private final USBHotplugMonitor hotplug;
    private final BootLogSaver bootLog;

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
        // There is no driver for EHCI: give the ports to the UHCI controllers before they start
        for(int i = 0; i < pci.getNumberOfDevices(); i++){
            PCIDevice dev = pci.getDeviceAt(i);
            if(dev.getClassCode() == EHCIHandoff.CLASSCODE_EHCI){
                try {
                    EHCIHandoff.routePortsToCompanions(dev, sleepManager);
                } catch (Throwable t) {
                    Debug.out.println("AI: EHCI handoff failed: " + t.getMessage());
                }
            }
        }
        // The drivers for the devices at all controllers: keyboards and mice for the window manager,
        // a mass storage device with a FatFileSystem, and a network adapter if there is no network card
        USBInputStarter input = new USBInputStarter("USBInput");
        USBStorageMount storage = new USBStorageMount();
        USBNetworkStarter network = new USBNetworkStarter(IO.getMemory().getInitialNaming(), "NET");
        hotplug = new USBHotplugMonitor((TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
        // The console output goes to bootlog.txt on the USB stick
        bootLog = new BootLogSaver(IO.getMemory().getInitialNaming(), storage,
            (TimerManager)IO.getMemory().getInitialNaming().lookup("TimerManager"));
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
                    monitor.startMonitor();
                    hotplug.add(monitor);
                } catch (Throwable t) {
                    Debug.out.println("AI: continuing without a USB controller: " + t.getMessage());
                }
            }
        }
        network.startWithoutAdapter();
    }
    
    public void start()
    {
        try {
            logThread.start();
            IO.start();
            hotplug.start();
            bootLog.start();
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
