package org.jnode.driver.bluetooth;

import java.util.Vector;

import jx.bluetooth.BluetoothException;
import jx.bluetooth.HciTransport;
import jx.bluetooth.PacketAssembler;
import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;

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
 * A Bluetooth adapter at USB (Core Specification, volume 4, part B): commands go through the control
 * pipe, events come from an interrupt endpoint, and data uses two bulk endpoints. The endpoints for
 * voice are not used.
 *
 * <p>The listener methods run in the interrupt handler: they only copy the data to a ring buffer.
 * Everything else is done by the one thread that calls {@link #receive}. The compiler ignores
 * "synchronized", so that thread turns the interrupts off while it reads the ring buffer.
 */
final class UsbHciTransport implements HciTransport, USBPipeListener, USBConstants {

    private static final int SUBCLASS_RF = 0x01;
    private static final int PROTOCOL_BLUETOOTH = 0x01;
    private static final int TYPE_COMMAND = USB_DIR_OUT | USB_TYPE_CLASS | USB_RECIP_DEVICE;
    private static final int TYPE_VENDOR_OUT = USB_DIR_OUT | USB_TYPE_VENDOR | USB_RECIP_DEVICE;
    private static final int TYPE_VENDOR_IN = USB_DIR_IN | USB_TYPE_VENDOR | USB_RECIP_DEVICE;
    private static final int SETUP_SIZE = 8;

    /** The largest data packet of the controllers is 1021 bytes and 4 bytes for the header */
    private static final int ACL_SIZE = 1028;
    private static final int COMMAND_SIZE = 258;
    /** Each entry of the ring buffer has the packet type and two bytes for the length */
    private static final int RING = 16384;
    private static final int ENTRY = 3;
    private static final int MAX_FAILURES = 5;
    private static final int BULK_TIMEOUT = 3000;

    private static final Object WAITING = new Object();
    private static final Object SIGNAL = new Object();

    private final USBDevice device;
    private final USBEndPoint eventEndPoint;
    private final USBEndPoint inEndPoint;
    private final USBEndPoint outEndPoint;
    private final USBHostControllerAPI hc;
    private final MemoryManager rm;
    private final CPUManager cpuManager;
    private final Clock clock;
    private final IRQ irq;
    private final AtomicVariable wakeup;

    private USBDataPipe eventPipe;
    private USBDataPipe inPipe;
    private USBDataPipe outPipe;
    private USBRequest eventRequest;
    private USBRequest inRequest;
    private AbstractUSBDataRequest outRequest;
    private Memory eventData;
    private Memory inData;
    private Memory outData;
    private Memory commandData;

    // Shared with the interrupt handler
    private final byte[] ring = new byte[RING];
    private int ringFirst;
    private int ringCount;
    private boolean lost;
    /** The buffer was nearly full, so nothing more is requested until it is read */
    private boolean inPaused;
    private volatile boolean eventFailed;
    private volatile boolean inFailed;

    private int failures;
    private volatile boolean closed;
    private volatile boolean woken;
    /** Does somebody call {@link #tick}? Without it a time limit needs the CPU all the time */
    private volatile boolean ticking;

    private final Vector packets = new Vector();
    private final PacketAssembler events = new PacketAssembler(EVENT, packets);
    private final PacketAssembler data = new PacketAssembler(ACL, packets);
    private final byte[] chunk = new byte[ACL_SIZE];

    private UsbHciTransport(USBDevice device, USBEndPoint event, USBEndPoint in, USBEndPoint out) {
        this.device = device;
        this.eventEndPoint = event;
        this.inEndPoint = in;
        this.outEndPoint = out;
        this.hc = device.getUSBBus().getHcApi();
        final Naming naming = InitialNaming.getInitialNaming();
        this.rm = (MemoryManager) naming.lookup("MemoryManager");
        this.cpuManager = (CPUManager) naming.lookup("CPUManager");
        this.clock = (Clock) naming.lookup("Clock");
        this.irq = (IRQ) naming.lookup("IRQ");
        this.wakeup = cpuManager.getAtomicVariable();
        this.wakeup.set(SIGNAL);
        this.wakeup.activateListMode();
    }

    /** @return the transport, not started yet, or null if the device is no Bluetooth adapter */
    static UsbHciTransport find(USBDevice device) {
        final USBConfiguration conf = device.getConfiguration();
        final int count = conf.getDescriptor().getNumInterfaces();
        for (int i = 0; i < count; i++) {
            final USBInterface intf = conf.getInterface(i);
            final InterfaceDescriptor descr = intf.getDescriptor();
            if ((descr.getInterfaceClass() & 0xFF) != USB_CLASS_WIRELESS || descr.getInterfaceSubClass() != SUBCLASS_RF
                || descr.getInterfaceProtocol() != PROTOCOL_BLUETOOTH) {
                continue;
            }
            USBEndPoint event = null;
            USBEndPoint in = null;
            USBEndPoint out = null;
            for (int j = 0; j < descr.getNumEndPoints(); j++) {
                final USBEndPoint ep = intf.getEndPoint(j);
                if (ep.getDescriptor().isIntTransfer() && ep.getDescriptor().isDirIn()) {
                    event = ep;
                } else if (ep.getDescriptor().isBulkTransfer()) {
                    if (ep.getDescriptor().isDirIn()) {
                        in = ep;
                    } else {
                        out = ep;
                    }
                }
            }
            if (event != null && in != null && out != null) {
                return new UsbHciTransport(device, event, in, out);
            }
        }
        return null;
    }

    boolean belongsTo(USBDevice device) {
        return this.device == device;
    }

    USBDevice getDevice() {
        return device;
    }

    void start() throws USBException {
        commandData = rm.alloc(COMMAND_SIZE);
        // One packet per request: the end of an event is only marked by its length
        eventData = rm.alloc(Math.max(16, eventEndPoint.getDescriptor().getMaxPacketSize()));
        inData = rm.alloc(ACL_SIZE);
        outData = rm.alloc(ACL_SIZE);
        eventPipe = (USBDataPipe) eventEndPoint.getPipe();
        inPipe = (USBDataPipe) inEndPoint.getPipe();
        outPipe = (USBDataPipe) outEndPoint.getPipe();
        eventRequest = eventPipe.createRequest(
            new USBPacket(eventData, 0, eventEndPoint.getDescriptor().getMaxPacketSize()));
        // A multiple of the packet size, so that the adapter can never send more than there is room for
        final int packet = inEndPoint.getDescriptor().getMaxPacketSize();
        inRequest = inPipe.createRequest(new USBPacket(inData, 0, Math.max(packet, ACL_SIZE / packet * packet)));
        outRequest = (AbstractUSBDataRequest) outPipe.createRequest(new USBPacket(outData));
        eventPipe.addListener(this);
        inPipe.addListener(this);
        eventPipe.open();
        inPipe.open();
        outPipe.open();
        irq.disableAll();
        submit(true);
        submit(false);
        irq.enableAll();
    }

    /** For the thread of the driver or another one. {@link #receive} fails from now on. */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (eventPipe != null) {
            eventPipe.close();
        }
        if (inPipe != null) {
            inPipe.close();
        }
        if (outPipe != null) {
            outPipe.close();
        }
        signal();
    }

    // ---------------------------------------------------------------- the interrupt handler

    /** Interrupts must be off. */
    private void submit(boolean event) {
        try {
            if (event) {
                eventPipe.asyncSubmit(eventRequest);
            } else {
                inPipe.asyncSubmit(inRequest);
            }
        } catch (USBException ex) {
            if (event) {
                eventFailed = true;
            } else {
                inFailed = true;
            }
            signal();
        }
    }

    @Override
    public void requestCompleted(USBRequest request) {
        if (closed) {
            return;
        }
        if (request == eventRequest) {
            store(EVENT, eventData, request.getActualLength()); // the pipe goes on by itself
        } else if (request == inRequest) {
            store(ACL, inData, request.getActualLength());
            if (RING - ringCount < ACL_SIZE + ENTRY + RING / 4) {
                inPaused = true;
            } else {
                submit(false);
            }
        }
        signal();
    }

    @Override
    public void requestFailed(USBRequest request) {
        if (request == eventRequest) {
            eventFailed = true;
        } else if (request == inRequest) {
            inFailed = true;
        }
        signal();
    }

    private void store(int type, Memory from, int length) {
        if (length <= 0) {
            return;
        }
        if (ringCount + ENTRY + length > RING) {
            lost = true;
            return;
        }
        put(type);
        put(length);
        put(length >> 8);
        for (int i = 0; i < length; i++) {
            put(from.get8(i));
        }
    }

    private void put(int value) {
        ring[(ringFirst + ringCount) % RING] = (byte) value;
        ringCount++;
    }

    private void signal() {
        wakeup.atomicUpdateUnblock(SIGNAL, null);
    }

    // ---------------------------------------------------------------- the thread of the driver

    /** Called again and again by the timer, so that {@link #receive} can look at the clock */
    void tick() {
        ticking = true;
        signal();
    }

    @Override
    public void wake() {
        woken = true;
        signal();
    }

    @Override
    public int now() {
        return clock.getTimeInMillis();
    }

    void delay(int ms) {
        hc.delay(ms);
    }

    @Override
    public byte[] receive(int millis) throws BluetoothException {
        final int start = now();
        while (true) {
            // Before the tests: a later interrupt changes it again, so blockIfEqual does not block
            wakeup.set(WAITING);
            if (closed) {
                throw new BluetoothException("the adapter is gone");
            }
            drain();
            if (packets.size() > 0) {
                failures = 0;
                final byte[] p = (byte[]) packets.elementAt(0);
                packets.removeElementAt(0);
                return p;
            }
            if (eventFailed || inFailed) {
                recover();
                continue;
            }
            if (woken || now() - start >= millis) {
                woken = false;
                return null;
            }
            if (hc.needsPolling()) {
                hc.poll();
                cpuManager.yield();
            } else if (!ticking) {
                cpuManager.yield();
            } else {
                wakeup.blockIfEqual(WAITING);
            }
        }
    }

    /** Takes everything out of the ring buffer */
    private void drain() {
        while (true) {
            int type = 0;
            int length = 0;
            irq.disableAll();
            final boolean damaged = lost;
            if (ringCount > 0) {
                type = ring[ringFirst];
                length = (ring[(ringFirst + 1) % RING] & 0xFF) | (ring[(ringFirst + 2) % RING] & 0xFF) << 8;
                final int from = (ringFirst + ENTRY) % RING;
                for (int i = 0; i < length; i++) {
                    chunk[i] = ring[(from + i) % RING];
                }
                ringFirst = (from + length) % RING;
                ringCount -= ENTRY + length;
            } else {
                lost = false;
                if (inPaused && !closed) {
                    inPaused = false;
                    submit(false);
                }
            }
            irq.enableAll();
            if (type == 0) {
                if (damaged) {
                    events.reset();
                    data.reset();
                }
                return;
            }
            if (type == EVENT) {
                events.add(chunk, 0, length);
            } else {
                data.add(chunk, 0, length);
            }
        }
    }

    private void recover() throws BluetoothException {
        failures++;
        if (!device.isConnected() || failures > MAX_FAILURES) {
            throw new BluetoothException(device.isConnected() ? "the adapter does not respond" : "the adapter is gone");
        }
        if (eventFailed) {
            events.reset();
            clearHalt(eventEndPoint);
            irq.disableAll();
            eventFailed = false;
            submit(true);
            irq.enableAll();
        }
        if (inFailed) {
            data.reset();
            clearHalt(inEndPoint);
            irq.disableAll();
            inFailed = false;
            submit(false);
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
    public void sendCommand(byte[] packet) throws BluetoothException {
        control(TYPE_COMMAND, 0, packet);
    }

    @Override
    public void sendAcl(byte[] packet) throws BluetoothException {
        if (closed) {
            throw new BluetoothException("the adapter is gone");
        }
        outData.copyFromByteArray(packet, 0, 0, packet.length);
        outRequest.setTransferLength(packet.length);
        bulk(outRequest);
    }

    private void bulk(USBRequest request) throws BluetoothException {
        try {
            outPipe.syncSubmit(request, BULK_TIMEOUT);
        } catch (USBException ex) {
            clearHalt(outEndPoint);
            throw new BluetoothException("data to the adapter: " + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- for firmware

    private void control(int type, int request, byte[] bytes) throws BluetoothException {
        if (closed) {
            throw new BluetoothException("the adapter is gone");
        }
        commandData.copyFromByteArray(bytes, 0, 0, bytes.length);
        try {
            final USBControlPipe pipe = device.getDefaultControlPipe();
            pipe.syncSubmit(pipe.createRequest(new SetupPacket(type, request, 0, 0, bytes.length),
                new USBPacket(commandData, 0, bytes.length)), SET_TIMEOUT);
        } catch (USBException ex) {
            throw new BluetoothException("command to the adapter: " + ex.getMessage());
        }
    }

    /** A request that only the maker of the chip has defined */
    void vendorOut(int request, byte[] bytes) throws BluetoothException {
        control(TYPE_VENDOR_OUT, request, bytes);
    }

    /** @return what the device sends, not more than length bytes */
    byte[] vendorIn(int request, int length) throws BluetoothException {
        try {
            final USBControlPipe pipe = device.getDefaultControlPipe();
            final USBRequest r = pipe.createRequest(new SetupPacket(TYPE_VENDOR_IN, request, 0, 0, length),
                new USBPacket(commandData, 0, length));
            pipe.syncSubmit(r, GET_TIMEOUT);
            final byte[] result = new byte[Math.max(0, Math.min(length, r.getActualLength() - SETUP_SIZE))];
            commandData.copyToByteArray(result, 0, 0, result.length);
            return result;
        } catch (USBException ex) {
            throw new BluetoothException("request to the adapter: " + ex.getMessage());
        }
    }

    /** Sends a part of a file through the bulk endpoint, in transfers of this size */
    void bulkOut(byte[] bytes, int offset, int size) throws BluetoothException {
        final Memory memory = rm.alloc(size);
        final AbstractUSBDataRequest request = (AbstractUSBDataRequest) outPipe.createRequest(new USBPacket(memory));
        for (int at = offset; at < bytes.length; at += size) {
            final int n = Math.min(size, bytes.length - at);
            memory.copyFromByteArray(bytes, at, 0, n);
            request.setTransferLength(n);
            bulk(request);
        }
    }
}
