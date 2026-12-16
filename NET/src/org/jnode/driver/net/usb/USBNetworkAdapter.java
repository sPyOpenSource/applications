package org.jnode.driver.net.usb;

import java.util.Arrays;
import jx.devices.DeviceConfiguration;
import jx.devices.DeviceConfigurationTemplate;
import jx.devices.net.NetworkDevice;
import jx.fs.buffer.separator.NonBlockingMemoryConsumer;
import jx.zero.Memory;

/**
 * The network device that the protocols use. It stays the same while the USB adapter is unplugged
 * and plugged in again; frames are lost in the meantime, as with an unplugged network cable.
 */
final class USBNetworkAdapter implements NetworkDevice {

    private final byte[] mac;
    private volatile CDCEthernetDriver driver;
    private NonBlockingMemoryConsumer consumer;

    /**
     * @param driver a driver that has been started
     */
    USBNetworkAdapter(CDCEthernetDriver driver) {
        this.driver = driver;
        this.mac = driver.getMACAddress();
    }

    /**
     * Use the driver of the adapter that has been plugged in again.
     *
     * @param driver a driver that has been started
     * @return false if it is another adapter: the protocols can not change their address
     */
    boolean reconnect(CDCEthernetDriver driver) {
        if (!Arrays.equals(mac, driver.getMACAddress())) {
            return false;
        }
        driver.registerNonBlockingConsumer(consumer);
        driver.open(null);
        this.driver = driver;
        return true;
    }

    @Override
    public void open(DeviceConfiguration conf) {
        driver.open(conf);
    }

    @Override
    public void close() {
        driver.close();
    }

    @Override
    public Memory transmit(Memory buf) {
        return driver.transmit(buf);
    }

    @Override
    public Memory transmit(Memory buf, int offset, int size) {
        return driver.transmit(buf, offset, size);
    }

    @Override
    public boolean registerNonBlockingConsumer(NonBlockingMemoryConsumer consumer) {
        this.consumer = consumer;
        return driver.registerNonBlockingConsumer(consumer);
    }

    @Override
    public void setReceiveMode(int mode) {
        driver.setReceiveMode(mode);
    }

    @Override
    public byte[] getMACAddress() {
        return mac;
    }

    @Override
    public int getMTU() {
        return driver.getMTU();
    }

    @Override
    public DeviceConfigurationTemplate[] getSupportedConfigurations() {
        return driver.getSupportedConfigurations();
    }

    @Override
    public int getId() {
        return driver.getId();
    }
}
