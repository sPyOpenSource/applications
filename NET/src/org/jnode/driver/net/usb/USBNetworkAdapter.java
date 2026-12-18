package org.jnode.driver.net.usb;

import jx.devices.DeviceConfiguration;
import jx.devices.DeviceConfigurationTemplate;
import jx.devices.net.NetworkDevice;
import jx.fs.buffer.separator.NonBlockingMemoryConsumer;
import jx.zero.Memory;

/**
 * The network device that the protocols use. It exists all the time; without a USB adapter or phone it
 * is like a network card without a cable.
 */
final class USBNetworkAdapter implements NetworkDevice {

    private static final int MTU = 1500;

    /** The protocols keep this array, so a new address is written into it */
    private final byte[] mac = new byte[6];
    private volatile CDCEthernetDriver driver;
    private NonBlockingMemoryConsumer consumer;
    private boolean opened;

    /**
     * @param driver a driver that has been started
     */
    void connect(CDCEthernetDriver driver) {
        System.arraycopy(driver.getMACAddress(), 0, mac, 0, mac.length);
        if (consumer != null) {
            driver.registerNonBlockingConsumer(consumer);
        }
        this.driver = driver;
        if (opened) {
            driver.open(null);
        }
    }

    void disconnect() {
        final CDCEthernetDriver old = driver;
        driver = null;
        if (old != null) {
            old.close();
        }
    }

    @Override
    public void open(DeviceConfiguration conf) {
        opened = true;
        final CDCEthernetDriver current = driver;
        if (current != null) {
            current.open(conf);
        }
    }

    @Override
    public void close() {
        opened = false;
        disconnect();
    }

    @Override
    public Memory transmit(Memory buf) {
        return transmit(buf, 0, buf.size());
    }

    @Override
    public Memory transmit(Memory buf, int offset, int size) {
        final CDCEthernetDriver current = driver;
        return (current != null) ? current.transmit(buf, offset, size) : buf;
    }

    @Override
    public boolean registerNonBlockingConsumer(NonBlockingMemoryConsumer consumer) {
        this.consumer = consumer;
        final CDCEthernetDriver current = driver;
        return current == null || current.registerNonBlockingConsumer(consumer);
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
