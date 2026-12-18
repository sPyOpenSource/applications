package org.jnode.driver.net.usb;

import jx.devices.DeviceConfiguration;
import jx.devices.DeviceConfigurationTemplate;
import jx.devices.net.NetworkDevice;
import jx.fs.buffer.separator.NonBlockingMemoryConsumer;
import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;

import org.jnode.driver.bus.usb.EndPointDescriptor;
import org.jnode.driver.bus.usb.InterfaceDescriptor;
import org.jnode.driver.bus.usb.SetupPacket;
import org.jnode.driver.bus.usb.USBConfiguration;
import org.jnode.driver.bus.usb.USBConstants;
import org.jnode.driver.bus.usb.USBControlPipe;
import org.jnode.driver.bus.usb.USBDataPipe;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBEndPoint;
import org.jnode.driver.bus.usb.USBException;
import org.jnode.driver.bus.usb.USBHostControllerAPI;
import org.jnode.driver.bus.usb.USBInterface;
import org.jnode.driver.bus.usb.USBPacket;
import org.jnode.driver.bus.usb.USBPipeListener;
import org.jnode.driver.bus.usb.USBRequest;
import org.jnode.driver.bus.usb.spi.AbstractUSBDataRequest;

/**
 * Driver for USB network adapters and for phones that share their network by USB. They differ in the
 * {@link FrameFormat}: CDC ECM for adapters (many, such as those with a Realtek RTL8152/8153, offer
 * it in their second configuration), RNDIS or CDC NCM for Android phones.
 *
 * <p>Each pipe has at most one active request, and the requests are used again and again. The
 * listener methods run in the interrupt handler. The compiler ignores "synchronized", so a thread
 * turns the interrupts off while it uses the transmit queue.
 */
public final class CDCEthernetDriver implements NetworkDevice, USBPipeListener, USBConstants, Runnable,
    FrameFormat.Control, FrameFormat.Receiver {

    private static final int CLASS_COMMUNICATION = 0x02;
    private static final int SUBCLASS_ECM = 0x06;
    private static final int SUBCLASS_NCM = 0x0D;
    /** The classes, subclasses and protocols that stand for RNDIS */
    private static final int[] RNDIS = {0x0202FF, 0xE00103, 0xEF0401, 0xEF0101};
    private static final int CLASS_CDC_DATA = 0x0A;
    private static final int DT_CLASS_INTERFACE = 0x24;
    private static final int FUNCTION_UNION = 0x06;
    private static final int FUNCTION_ETHERNET = 0x0F;

    private static final int MTU = 1500;
    private static final int MIN_FRAME = 60;
    private static final int MAX_FRAME = 1514;
    private static final int HEADER = 14;
    private static final int SETUP_SIZE = 8;
    private static final int TX_SLOTS = 16;
    private static final int TX_WAIT = 100;
    private static final int MAX_FAILURES = 5;

    private static final Object WAITING = new Object();
    private static final Object SIGNAL = new Object();

    private final USBDevice device;
    private final USBConfiguration conf;
    private final int controlInterface;
    private final InterfaceDescriptor dataInterface;
    private final USBEndPoint inEndPoint;
    private final USBEndPoint outEndPoint;
    private final int macStringIndex;
    private final FrameFormat format;

    private final MemoryManager rm;
    private final CPUManager cpuManager;
    private final Clock clock;
    private final IRQ irq;
    private final USBHostControllerAPI hc;
    /** The service thread waits until this changes */
    private final AtomicVariable wakeup;

    private byte[] mac;
    private NonBlockingMemoryConsumer consumer;
    private USBDataPipe inPipe;
    private USBDataPipe outPipe;
    private volatile boolean running;
    private volatile boolean rxFailed;
    private volatile boolean txFailed;
    private volatile int failures;

    private Memory rxBuffer;
    private USBRequest rxRequest;

    private final Memory[] txBuffers = new Memory[TX_SLOTS];
    private final AbstractUSBDataRequest[] txRequests = new AbstractUSBDataRequest[TX_SLOTS];
    private int txFirst;
    private volatile int txCount;
    private boolean txActive;

    private CDCEthernetDriver(USBDevice device, USBConfiguration conf, int controlInterface,
                              InterfaceDescriptor dataInterface, USBEndPoint in, USBEndPoint out,
                              int macStringIndex, FrameFormat format) {
        this.device = device;
        this.conf = conf;
        this.controlInterface = controlInterface;
        this.dataInterface = dataInterface;
        this.inEndPoint = in;
        this.outEndPoint = out;
        this.macStringIndex = macStringIndex;
        this.format = format;
        final Naming naming = InitialNaming.getInitialNaming();
        this.rm = (MemoryManager) naming.lookup("MemoryManager");
        this.cpuManager = (CPUManager) naming.lookup("CPUManager");
        this.clock = (Clock) naming.lookup("Clock");
        this.irq = (IRQ) naming.lookup("IRQ");
        this.hc = device.getUSBBus().getHcApi();
        this.wakeup = cpuManager.getAtomicVariable();
        this.wakeup.set(SIGNAL);
        this.wakeup.activateListMode();
    }

    /**
     * Look for a network function in all configurations of a device. RNDIS is the last choice.
     *
     * @param device
     * @return the driver, not started yet, or null if the device has no such function
     * @throws USBException
     */
    public static CDCEthernetDriver find(USBDevice device) throws USBException {
        final int count = device.getDescriptor().getNumConfigurations();
        for (int i = 0; i < 2 * count; i++) {
            final int index = i % count;
            final CDCEthernetDriver driver = find(device, device.getConfiguration(index), index, i >= count);
            if (driver != null) {
                return driver;
            }
        }
        return null;
    }

    /** @return the format of the interface, or null if it is no control interface of a network function */
    private static FrameFormat createFormat(InterfaceDescriptor descr, boolean rndis) {
        final int intfClass = descr.getInterfaceClass();
        final int subClass = descr.getInterfaceSubClass();
        if (rndis) {
            final int id = (intfClass << 16) | (subClass << 8) | descr.getInterfaceProtocol();
            for (int i = 0; i < RNDIS.length; i++) {
                if (RNDIS[i] == id) {
                    return new RndisFormat();
                }
            }
        } else if (intfClass == CLASS_COMMUNICATION) {
            if (subClass == SUBCLASS_ECM) {
                return new EcmFormat();
            }
            if (subClass == SUBCLASS_NCM) {
                return new NcmFormat();
            }
        }
        return null;
    }

    /**
     * The USBConfiguration has no class specific descriptors and no alternate settings, and both are
     * needed here: the endpoints are normally in the alternate setting 1 of the data interface.
     */
    private static CDCEthernetDriver find(USBDevice device, USBConfiguration conf, int index, boolean rndis)
        throws USBException {
        final USBPacket packet = new USBPacket(conf.getDescriptor().getTotalLength());
        final Memory data = packet.getData();
        device.readDescriptor(USB_RECIP_DEVICE, USB_DT_CONFIG, index, 0, data.size(), packet);

        FrameFormat format = null;
        int control = -1;
        int macIndex = 0;
        int wantedData = -1;
        boolean inControl = false;
        USBInterface dataIntf = null;
        USBEndPoint in = null;
        USBEndPoint out = null;
        int length;
        for (int ofs = 0; ofs + 2 <= data.size(); ofs += length) {
            length = data.get8(ofs) & 0xFF;
            final int type = data.get8(ofs + 1) & 0xFF;
            if (length < 2 || ofs + length > data.size()) {
                break;
            }
            if (type == USB_DT_INTERFACE && length >= USB_DT_INTERFACE_SIZE) {
                final InterfaceDescriptor descr = new InterfaceDescriptor(data, ofs, USB_DT_INTERFACE_SIZE);
                final int intfClass = descr.getInterfaceClass();
                inControl = false;
                if (format == null) {
                    format = createFormat(descr, rndis);
                    inControl = (format != null);
                }
                dataIntf = null;
                if (inControl) {
                    control = descr.getInterfaceNumber();
                } else if (control >= 0 && intfClass == CLASS_CDC_DATA && descr.getNumEndPoints() >= 2
                    && (wantedData < 0 || wantedData == descr.getInterfaceNumber())) {
                    dataIntf = new USBInterface(conf, descr);
                    in = null;
                    out = null;
                }
            } else if (type == DT_CLASS_INTERFACE && inControl && length >= 5) {
                final int function = data.get8(ofs + 2) & 0xFF;
                if (function == FUNCTION_ETHERNET) {
                    macIndex = data.get8(ofs + 3) & 0xFF;
                } else if (function == FUNCTION_UNION) {
                    wantedData = data.get8(ofs + 4) & 0xFF;
                }
            } else if (type == USB_DT_ENDPOINT && dataIntf != null && length >= USB_DT_ENDPOINT_SIZE) {
                final EndPointDescriptor descr = new EndPointDescriptor(data, ofs, USB_DT_ENDPOINT_SIZE);
                if (descr.isBulkTransfer()) {
                    if (descr.isDirIn()) {
                        in = new USBEndPoint(dataIntf, descr);
                    } else {
                        out = new USBEndPoint(dataIntf, descr);
                    }
                }
                if (in != null && out != null && (rndis || macIndex != 0)) {
                    return new CDCEthernetDriver(device, conf, control, dataIntf.getDescriptor(), in, out, macIndex,
                        format);
                }
            }
        }
        return null;
    }

    /**
     * Select the configuration and read the address. Frames are received after {@link #open}.
     *
     * @throws USBException
     */
    public void start() throws USBException {
        device.setConfiguration(conf);
        final int dataNumber = dataInterface.getInterfaceNumber();
        final int dataSetting = dataInterface.getAlternateSetting();
        if (dataSetting != 0) {
            // Off until the format is prepared
            control(SetupPacket.createInterfaceSetInterfacePacket(dataNumber, 0));
        }
        mac = format.init(this);
        if (mac == null) {
            mac = parseAddress(device.getString(macStringIndex, 0));
        }
        if (dataSetting != 0) {
            control(SetupPacket.createInterfaceSetInterfacePacket(dataNumber, dataSetting));
        }

        inPipe = (USBDataPipe) inEndPoint.getPipe();
        outPipe = (USBDataPipe) outEndPoint.getPipe();
        rxBuffer = rm.alloc(format.getReceiveSize());
        rxRequest = inPipe.createRequest(new USBPacket(rxBuffer));
        for (int i = 0; i < TX_SLOTS; i++) {
            // one byte more: see FrameFormat.finish
            txBuffers[i] = rm.alloc(format.getHeaderSize() + MAX_FRAME + 1);
            txRequests[i] = (AbstractUSBDataRequest) outPipe.createRequest(new USBPacket(txBuffers[i]));
        }
        inPipe.addListener(this);
        outPipe.addListener(this);
        inPipe.open();
        outPipe.open();
    }

    private void control(SetupPacket packet) throws USBException {
        final USBControlPipe pipe = device.getDefaultControlPipe();
        pipe.syncSubmit(pipe.createRequest(packet, null), SET_TIMEOUT);
    }

    String getFormatName() {
        return format.getName();
    }

    @Override
    public void send(int request, int value, Memory data, int length) throws USBException {
        final USBControlPipe pipe = device.getDefaultControlPipe();
        pipe.syncSubmit(pipe.createRequest(
            new SetupPacket(USB_DIR_OUT | USB_TYPE_CLASS | USB_RECIP_INTERFACE, request, value, controlInterface,
                length), (length > 0) ? new USBPacket(data, 0, length) : null), SET_TIMEOUT);
    }

    @Override
    public int receive(int request, int value, Memory data, int length) throws USBException {
        final USBControlPipe pipe = device.getDefaultControlPipe();
        final USBRequest control = pipe.createRequest(
            new SetupPacket(USB_DIR_IN | USB_TYPE_CLASS | USB_RECIP_INTERFACE, request, value, controlInterface,
                length), new USBPacket(data, 0, length));
        pipe.syncSubmit(control, GET_TIMEOUT);
        return control.getActualLength() - SETUP_SIZE;
    }

    @Override
    public void delay(int ms) {
        hc.delay(ms);
    }

    /**
     * The device has its address as a string of 12 hexadecimal digits.
     */
    private static byte[] parseAddress(String text) throws USBException {
        final byte[] address = new byte[6];
        boolean valid = (text != null) && (text.length() == 12);
        int sum = 0;
        for (int i = 0; valid && i < 12; i++) {
            final int digit = Character.digit(text.charAt(i), 16);
            valid = (digit >= 0);
            address[i >> 1] = (byte) ((address[i >> 1] << 4) | digit);
            sum |= digit;
        }
        if (!valid || sum == 0 || (address[0] & 1) != 0) {
            throw new USBException("Invalid Ethernet address '" + text + "'");
        }
        return address;
    }

    @Override
    public void open(DeviceConfiguration conf) {
        if (running) {
            return;
        }
        try {
            format.enableReceive(this);
        } catch (USBException ex) {
            // Optional for ECM and NCM. Devices without it receive these frames anyway.
            Debug.out.println("USB network: no packet filter: " + ex.getMessage());
        }
        running = true;
        new Thread(this, "USB-Network").start();
        irq.disableAll();
        submitReceive();
        irq.enableAll();
    }

    @Override
    public void close() {
        running = false;
        if (inPipe != null) { // null if the start has failed
            inPipe.close();
        }
        if (outPipe != null) {
            outPipe.close();
        }
        wakeService();
    }

    /**
     * Queue a copy of the frame. It is dropped if the device does not take the frames fast enough.
     */
    @Override
    public Memory transmit(Memory buf, int offset, int size) {
        if (size < HEADER || size > MAX_FRAME) {
            Debug.out.println("USB network: invalid frame size " + size);
            return buf;
        }
        int start = 0;
        boolean waiting = false;
        while (running) {
            boolean queued = false;
            irq.disableAll();
            if (txCount < TX_SLOTS) {
                final int slot = (txFirst + txCount) % TX_SLOTS;
                fill(slot, buf, offset, size);
                txCount++;
                if (!txActive && !txFailed) {
                    submitTransmit();
                }
                queued = true;
            }
            irq.enableAll();
            if (queued) {
                break;
            }
            if (!waiting) {
                waiting = true;
                start = clock.getTimeInMillis();
            } else if (clock.getTimeInMillis() - start > TX_WAIT) {
                Debug.out.println("USB network: transmit queue full, frame dropped");
                break;
            }
            cpuManager.yield();
        }
        return buf;
    }

    private void fill(int slot, Memory buf, int offset, int size) {
        final Memory dst = txBuffers[slot];
        final int header = format.getHeaderSize();
        dst.copyFromMemory(buf, offset, header, size);
        int length = size;
        while (length < MIN_FRAME) {
            dst.set8(header + length++, (byte) 0);
        }
        length = format.finish(dst, length, outEndPoint.getDescriptor().getMaxPacketSize());
        txRequests[slot].setTransferLength(length);
    }

    @Override
    public Memory transmit(Memory buf) {
        return transmit(buf, 0, buf.size());
    }

    /** Interrupts must be off. */
    private void submitTransmit() {
        try {
            txActive = true;
            outPipe.asyncSubmit(txRequests[txFirst]);
        } catch (USBException ex) {
            txActive = false;
            txFailed = true;
            wakeService();
        }
    }

    /** Interrupts must be off. */
    private void submitReceive() {
        try {
            inPipe.asyncSubmit(rxRequest);
        } catch (USBException ex) {
            rxFailed = true;
            wakeService();
        }
    }

    @Override
    public void requestCompleted(USBRequest request) {
        if (!running) {
            return;
        }
        failures = 0;
        if (request == rxRequest) {
            format.unpack(rxBuffer, request.getActualLength(), this);
            submitReceive();
        } else {
            transmitDone();
            if (txCount > 0) {
                submitTransmit();
            }
        }
    }

    @Override
    public void requestFailed(USBRequest request) {
        if (!running) {
            return;
        }
        if (request == rxRequest) {
            rxFailed = true;
        } else {
            transmitDone(); // this frame is lost
            txFailed = true;
        }
        wakeService();
    }

    @Override
    public void frameReceived(Memory transfer, int offset, int length) {
        if (length >= HEADER && length <= MAX_FRAME && consumer != null) {
            // The protocols take the size of the memory for the size of the frame
            final Memory frame = rm.alloc(length);
            frame.copyFromMemory(transfer, offset, 0, length);
            consumer.processMemory(frame, 0, length);
        }
    }

    private void transmitDone() {
        txActive = false;
        txFirst = (txFirst + 1) % TX_SLOTS;
        txCount--;
    }

    private void wakeService() {
        wakeup.atomicUpdateUnblock(SIGNAL, null);
    }

    /**
     * The service thread: restarts a pipe after an error, and does the work of the interrupt
     * handler if the controller has no interrupts.
     */
    @Override
    public void run() {
        while (running) {
            // Before the tests: a later interrupt changes it again, so blockIfEqual does not block
            wakeup.set(WAITING);
            if (rxFailed || txFailed) {
                recover();
            } else if (hc.needsPolling()) {
                hc.poll();
                cpuManager.yield();
            } else {
                wakeup.blockIfEqual(WAITING);
            }
        }
    }

    private void recover() {
        if (!device.isConnected()) {
            cpuManager.yield(); // the hotplug monitor will close this driver
            return;
        }
        if (++failures > MAX_FAILURES) {
            Debug.out.println("USB network: the adapter does not respond, stopped");
            running = false;
            return;
        }
        Debug.out.println("USB network: restart after an error" + (rxFailed ? ", receive" : "")
            + (txFailed ? ", transmit" : ""));
        if (rxFailed) {
            clearHalt(inEndPoint);
            irq.disableAll();
            rxFailed = false;
            submitReceive();
            irq.enableAll();
        }
        if (txFailed) {
            clearHalt(outEndPoint);
            irq.disableAll();
            txFailed = false;
            if (txCount > 0) {
                submitTransmit();
            }
            irq.enableAll();
        }
    }

    private void clearHalt(USBEndPoint endPoint) {
        try {
            endPoint.clearHalt();
        } catch (USBException ex) {
            // The device is gone, or it does not know the request. The next transfer shows which.
            hc.delay(100);
        }
    }

    @Override
    public void setReceiveMode(int mode) {
        // always RECEIVE_MODE_INDIVIDUAL, see open
    }

    @Override
    public byte[] getMACAddress() {
        return mac;
    }

    @Override
    public int getMTU() {
        return MTU;
    }

    @Override
    public boolean registerNonBlockingConsumer(NonBlockingMemoryConsumer consumer) {
        if (this.consumer != null) {
            throw new Error("Consumer already registered.");
        }
        this.consumer = consumer;
        return true;
    }

    @Override
    public DeviceConfigurationTemplate[] getSupportedConfigurations() {
        return new DeviceConfigurationTemplate[0];
    }

    @Override
    public int getId() {
        return device.getId();
    }
}
