package org.jnode.driver.bluetooth;

import java.util.Vector;

import jx.bluetooth.BluetoothException;
import jx.bluetooth.FakeAdapter;
import jx.bluetooth.HciTransport;
import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Memory;

import org.jnode.driver.bus.usb.SetupPacket;
import org.jnode.driver.bus.usb.USBBus;
import org.jnode.driver.bus.usb.USBControlPipe;
import org.jnode.driver.bus.usb.USBDataPipe;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBEndPoint;
import org.jnode.driver.bus.usb.USBException;
import org.jnode.driver.bus.usb.USBHostControllerAPI;
import org.jnode.driver.bus.usb.USBHubAPI;
import org.jnode.driver.bus.usb.USBPacket;
import org.jnode.driver.bus.usb.USBPipe;
import org.jnode.driver.bus.usb.USBPipeListener;
import org.jnode.driver.bus.usb.USBRequest;
import org.jnode.driver.bus.usb.spi.AbstractUSBControlRequest;
import org.jnode.driver.bus.usb.spi.AbstractUSBDataRequest;

/**
 * A USB controller with one port and a simulated Bluetooth adapter: tests the driver on JX without
 * hardware. The descriptors are those of a CSR8510 adapter.
 */
final class FakeUsb implements USBHostControllerAPI, USBHubAPI {

    private static final int ROM = 0x302;
    private static final int STALL = 0x01;

    final USBBus bus = new USBBus(null, this);
    private final Clock clock = (Clock) InitialNaming.getInitialNaming().lookup("Clock");
    private final IRQ irq = (IRQ) InitialNaming.getInitialNaming().lookup("IRQ");
    private USBDevice device;
    private boolean connected;
    private boolean changed;

    private FakeAdapter adapter;
    private int start;
    private boolean qualcomm;
    private int chipState;
    private int download;
    /** What the chip has got as firmware: number of bytes, and a sum */
    int firmwareBytes;
    int firmwareSum;
    int halts;
    int longestCommand;

    private Pipe events;
    private Pipe in;
    /** Packets that are cut into pieces for the endpoints: byte[] */
    private final Vector eventPieces = new Vector();
    private final Vector inPieces = new Vector();

    void plug(FakeAdapter a, boolean qualcomm) {
        this.adapter = a;
        this.qualcomm = qualcomm;
        this.chipState = 0;
        start = clock.getTimeInMillis();
        eventPieces.removeAllElements();
        inPieces.removeAllElements();
        connected = true;
        changed = true;
    }

    void unplug() {
        connected = false;
        changed = true;
    }

    /** The next request at this endpoint fails */
    void fail(boolean event) {
        final Pipe p = event ? events : in;
        if (p != null && p.request != null) {
            final AbstractUSBDataRequest r = p.request;
            p.request = null;
            p.finish(r, 0, STALL);
        }
    }

    /** The work of the hardware: call it again and again */
    void run() throws BluetoothException {
        if (!connected || adapter == null) {
            return;
        }
        byte[] p = adapter.next(clock.getTimeInMillis() - start);
        while (p != null) {
            final boolean event = p[0] == HciTransport.EVENT;
            final int size = event ? 16 : 64;
            for (int at = 1; at < p.length; at += size) {
                final byte[] piece = new byte[Math.min(size, p.length - at)];
                System.arraycopy(p, at, piece, 0, piece.length);
                (event ? eventPieces : inPieces).addElement(piece);
            }
            // Bulk: a short packet ends the transfer, here also an empty one
            if (!event) {
                inPieces.addElement(new byte[0]);
            }
            p = adapter.next(clock.getTimeInMillis() - start);
        }
        while (events != null && events.request != null && eventPieces.size() > 0) {
            final byte[] piece = (byte[]) eventPieces.elementAt(0);
            eventPieces.removeElementAt(0);
            final AbstractUSBDataRequest r = events.request;
            r.getDataPacket().getData().copyFromByteArray(piece, 0, 0, piece.length);
            events.finish(r, piece.length, 0); // it stays active
        }
        while (in != null && in.request != null && inPieces.size() > 0) {
            final AbstractUSBDataRequest r = in.request;
            in.request = null;
            int n = 0;
            while (inPieces.size() > 0 && n + 64 <= r.getTransferLength()) {
                final byte[] piece = (byte[]) inPieces.elementAt(0);
                inPieces.removeElementAt(0);
                r.getDataPacket().getData().copyFromByteArray(piece, 0, n, piece.length);
                n += piece.length;
                if (piece.length < 64) {
                    if (piece.length > 0 && inPieces.size() > 0) {
                        inPieces.removeElementAt(0); // the end was marked by the short packet
                    }
                    break;
                }
            }
            in.finish(r, n, 0);
        }
    }

    // ---------------------------------------------------------------- pipes

    private final class Pipe implements USBDataPipe, USBControlPipe {
        private final USBEndPoint endPoint;
        private final Vector listeners = new Vector();
        private boolean open;
        AbstractUSBDataRequest request;

        Pipe(USBEndPoint endPoint) {
            this.endPoint = endPoint;
        }

        @Override
        public USBRequest createRequest(USBPacket data) {
            return new AbstractUSBDataRequest(data);
        }

        @Override
        public USBRequest createRequest(SetupPacket setup, USBPacket data) {
            return new AbstractUSBControlRequest(setup, data);
        }

        @Override
        public boolean isControlPipe() {
            return endPoint == null;
        }

        @Override
        public boolean isInterruptPipe() {
            return endPoint != null && endPoint.getDescriptor().isIntTransfer();
        }

        @Override
        public boolean isIsochronousPipe() {
            return false;
        }

        @Override
        public boolean isBulkPipe() {
            return endPoint != null && endPoint.getDescriptor().isBulkTransfer();
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void open() {
            open = true;
        }

        @Override
        public void close() {
            open = false;
            request = null;
        }

        @Override
        public void asyncSubmit(USBRequest r) throws USBException {
            if (!open || request != null) {
                throw new USBException(open ? "two requests" : "not open");
            }
            request = (AbstractUSBDataRequest) r;
        }

        @Override
        public void syncSubmit(USBRequest r, int timeout) throws USBException {
            if (!open || !connected) {
                throw new USBException("not open");
            }
            final AbstractUSBDataRequest d = (AbstractUSBDataRequest) r;
            if (endPoint == null) {
                control((AbstractUSBControlRequest) d);
            } else {
                bulk(bytes(d.getDataPacket(), d.getTransferLength()));
            }
        }

        void finish(AbstractUSBDataRequest r, int length, int status) {
            r.setActualLength(length);
            r.setStatus(status);
            r.setCompleted(true);
            irq.disableAll(); // as in an interrupt handler
            for (int i = 0; i < listeners.size(); i++) {
                final USBPipeListener l = (USBPipeListener) listeners.elementAt(i);
                if (status == 0) {
                    l.requestCompleted(r);
                } else {
                    l.requestFailed(r);
                }
            }
            irq.enableAll();
        }

        @Override
        public void addListener(USBPipeListener listener) {
            listeners.addElement(listener);
        }

        @Override
        public void removeListener(USBPipeListener listener) {
            listeners.removeElement(listener);
        }
    }

    private static byte[] bytes(USBPacket p, int length) {
        final byte[] b = new byte[length];
        p.getData().copyToByteArray(b, 0, p.getOffset(), length);
        return b;
    }

    private void bulk(byte[] data) throws USBException {
        if (download > 0) {
            count(data);
            return;
        }
        try {
            adapter.data(data);
        } catch (BluetoothException e) {
            throw new USBException(e.getMessage());
        }
    }

    private void count(byte[] data) {
        firmwareBytes += data.length;
        for (int i = 0; i < data.length; i++) {
            firmwareSum += data[i] & 0xFF;
        }
    }

    private void control(AbstractUSBControlRequest r) throws USBException {
        final SetupPacket s = r.getSetupPacket();
        final int length = s.getLength();
        byte[] answer = new byte[0];
        if (s.getRequestType() == 0x20) {
            download = 0;
            longestCommand = Math.max(longestCommand, length);
            try {
                adapter.command(bytes(r.getDataPacket(), length));
            } catch (BluetoothException e) {
                throw new USBException(e.getMessage());
            }
        } else if (s.getRequestType() == 0x80 && s.getRequest() == 6) {
            final int type = (s.getValue() >> 8) & 0xFF;
            if (type == 1) {
                answer = deviceDescriptor();
            } else if (type == 2) {
                answer = configuration();
            } else {
                throw new USBException("stall");
            }
        } else if (s.getRequestType() == 0x02 && s.getRequest() == 1) {
            halts++;
        } else if (qualcomm && s.getRequestType() == 0xC0 && s.getRequest() == 9) {
            answer = new byte[22];
            answer[0] = (byte) ROM;
            answer[1] = (byte) (ROM >> 8);
            answer[4] = (byte) ((chipState & 0x80) != 0 ? 5 : 1);
        } else if (qualcomm && s.getRequestType() == 0xC0 && s.getRequest() == 5) {
            answer = new byte[]{(byte) chipState};
        } else if (qualcomm && s.getRequestType() == 0x40 && s.getRequest() == 1) {
            download = length;
            chipState |= length == 28 ? 0x80 : 0x40;
            count(bytes(r.getDataPacket(), length));
        } else if ((s.getRequestType() & 0x60) != 0) {
            throw new USBException("stall");
        }
        final int n = Math.min(length, answer.length);
        if (n > 0) {
            final USBPacket p = r.getDataPacket();
            p.getData().copyFromByteArray(answer, 0, p.getOffset(), n);
        }
        r.setActualLength(8 + ((s.getRequestType() & 0x80) != 0 ? n : length));
        r.setCompleted(true);
    }

    private byte[] deviceDescriptor() {
        final int vendor = qualcomm ? 0x0CF3 : 0x0A12;
        final int product = qualcomm ? 0xE300 : 0x0001;
        return new byte[]{18, 1, 0, 2, (byte) 0xE0, 1, 1, 64, (byte) vendor, (byte) (vendor >> 8), (byte) product,
            (byte) (product >> 8), (byte) 0x91, (byte) 0x88, 0, 0, 0, 1};
    }

    private static byte[] configuration() {
        final byte[] c = new byte[177];
        int at = put(c, 0, new int[]{9, 2, 177, 0, 2, 1, 0, 0xE0, 50});
        at = put(c, at, new int[]{9, 4, 0, 0, 3, 0xE0, 1, 1, 0});
        at = put(c, at, new int[]{7, 5, 0x81, 3, 16, 0, 1, 7, 5, 0x02, 2, 64, 0, 0, 7, 5, 0x82, 2, 64, 0, 0});
        final int[] sizes = {0, 9, 17, 25, 33, 49};
        for (int i = 0; i < sizes.length; i++) {
            at = put(c, at, new int[]{9, 4, 1, i, 2, 0xE0, 1, 1, 0});
            at = put(c, at, new int[]{7, 5, 0x03, 1, sizes[i], 0, 1, 7, 5, 0x83, 1, sizes[i], 0, 1});
        }
        return c;
    }

    private static int put(byte[] to, int at, int[] values) {
        for (int i = 0; i < values.length; i++) {
            to[at + i] = (byte) values[i];
        }
        return at + values.length;
    }

    // ---------------------------------------------------------------- controller and hub

    @Override
    public USBControlPipe createDefaultControlPipe(USBDevice device) {
        return new Pipe(null);
    }

    @Override
    public USBPipe createPipe(USBEndPoint endPoint) {
        final Pipe p = new Pipe(endPoint);
        if (p.isInterruptPipe()) {
            events = p;
        } else if (p.isBulkPipe() && endPoint.getDescriptor().isDirIn()) {
            in = p;
        }
        return p;
    }

    @Override
    public void closePipes(USBDevice device) {
        events = null;
        in = null;
    }

    @Override
    public USBHubAPI getRootHUB() {
        return this;
    }

    @Override
    public boolean needsPolling() {
        return false;
    }

    @Override
    public void poll() {
    }

    @Override
    public void delay(int ms) {
        final int from = clock.getTimeInMillis();
        while (clock.getTimeInMillis() - from < ms) {
            Thread.yield();
        }
    }

    @Override
    public USBBus getUSBBus() {
        return bus;
    }

    @Override
    public USBDevice getDevice(int port) {
        return device;
    }

    @Override
    public void setDevice(USBDevice dev, int port) {
        device = dev;
    }

    @Override
    public void unsetDevice(int port) {
        device = null;
    }

    @Override
    public int getNumPorts() {
        return 1;
    }

    @Override
    public boolean isPortEnabled(int port) {
        return connected;
    }

    @Override
    public void setPortEnabled(int port, boolean enabled) {
    }

    @Override
    public void resetPort(int port) {
    }

    @Override
    public boolean isPortConnected(int port) {
        return connected;
    }

    @Override
    public boolean isPortConnectionStatusChanged(int port) {
        return changed;
    }

    @Override
    public void clearPortConnectionStatusChanged(int port) {
        changed = false;
    }

    @Override
    public boolean isPortConnectedToLowSpeed(int port) {
        return false;
    }

    @Override
    public boolean isPortConnectedToHighSpeed(int port) {
        return false;
    }

    @Override
    public int getPortStatus(int port) {
        return 0;
    }
}
