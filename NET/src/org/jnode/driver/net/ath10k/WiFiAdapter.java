package org.jnode.driver.net.ath10k;

import jx.devices.DeviceConfiguration;
import jx.devices.DeviceConfigurationTemplate;
import jx.devices.net.NetworkDevice;
import jx.fs.buffer.separator.NonBlockingMemoryConsumer;
import jx.zero.AtomicVariable;
import jx.zero.Memory;
import jx.zero.MemoryManager;

/**
 * The network device that the protocols use. It exists as soon as the card has been found; until the
 * computer is in the wireless network, it is like a network card without a cable.
 */
final class WiFiAdapter extends FrameReceiver implements NetworkDevice {

    private static final int MTU = 1500;
    private static final int ETHERNET_HEADER = 14;

    private final MemoryManager memoryManager;
    private final AtomicVariable wakeup;
    /** The protocols keep this array, so the address is written into it later */
    private final byte[] mac = new byte[6];
    private volatile Htt htt;
    private NonBlockingMemoryConsumer consumer;
    private volatile boolean opened;

    WiFiAdapter(MemoryManager memoryManager, AtomicVariable wakeup) {
        this.memoryManager = memoryManager;
        this.wakeup = wakeup;
    }

    void connect(Htt htt, byte[] address) {
        System.arraycopy(address, 0, mac, 0, mac.length);
        this.htt = htt;
    }

    void disconnect() {
        htt = null;
    }

    void receiveFrame(byte[] header, int type, Memory buffer, int offset, int length) {
        final NonBlockingMemoryConsumer target = consumer;
        if (target == null || !opened || length > MTU) {
            return;
        }
        final Memory frame = memoryManager.alloc(ETHERNET_HEADER + length);
        frame.copyFromByteArray(header, 4, 0, 6);
        frame.copyFromByteArray(header, 16, 6, 6);
        frame.copyFromByteArray(header, type, 12, 2);
        if (length > 0) {
            frame.copyFromMemory(buffer, offset, ETHERNET_HEADER, length);
        }
        target.processMemory(frame, 0, ETHERNET_HEADER + length);
    }

    void receiveEapol(byte[] message, boolean encrypted) {
        // for the driver only
    }

    void receiveManagement(byte[] data, int offset, int length, int channel, int signal) {
        // for the driver only
    }

    @Override
    public void open(DeviceConfiguration conf) {
        opened = true;
    }

    @Override
    public void close() {
        opened = false;
    }

    @Override
    public Memory transmit(Memory buf) {
        return transmit(buf, 0, buf.size());
    }

    @Override
    public Memory transmit(Memory buf, int offset, int size) {
        final Htt current = htt;
        if (current != null && current.transmit(buf, offset, size)) {
            wakeup.atomicUpdateUnblock(WiFiDriver.SIGNAL, null);
        }
        return buf;
    }

    @Override
    public boolean registerNonBlockingConsumer(NonBlockingMemoryConsumer consumer) {
        this.consumer = consumer;
        return true;
    }

    @Override
    public void setReceiveMode(int mode) {
        // always RECEIVE_MODE_INDIVIDUAL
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
    public DeviceConfigurationTemplate[] getSupportedConfigurations() {
        return new DeviceConfigurationTemplate[0];
    }

    @Override
    public int getId() {
        return 0;
    }
}
