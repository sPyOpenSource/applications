package org.jnode.driver.net.usb;

import jx.zero.Memory;

import org.jnode.driver.bus.usb.USBException;

/**
 * How a USB network adapter packs Ethernet frames into bulk transfers. The methods for the frames
 * run in the interrupt handler or with the interrupts off, so they must not fail for any data.
 */
abstract class FrameFormat {

    /** The requests to the device, for the formats that need some */
    interface Control {
        /** A class request with data to the control interface */
        void send(int request, int value, Memory data, int length) throws USBException;

        /** @return the number of bytes that the device has sent */
        int receive(int request, int value, Memory data, int length) throws USBException;

        /** Wait for some milliseconds */
        void delay(int ms);
    }

    interface Receiver {
        void frameReceived(Memory transfer, int offset, int length);
    }

    abstract String getName();

    /**
     * Prepare the device. The data interface is not active yet.
     *
     * @return the address of the adapter, or null if it is in the descriptors
     */
    abstract byte[] init(Control control) throws USBException;

    /** Let the device send frames. */
    abstract void enableReceive(Control control) throws USBException;

    /** The largest transfer from the device */
    abstract int getReceiveSize();

    /** The space before a frame that is sent */
    abstract int getHeaderSize();

    /**
     * Write the header for a frame that is already at its place, after the header.
     *
     * @param transfer
     * @param length the length of the frame
     * @param maxPacketSize only a transfer with a short packet at its end is complete, so the size
     *                      of the transfer must not be a multiple of this
     * @return the size of the transfer. One byte after the frame can be used.
     */
    abstract int finish(Memory transfer, int length, int maxPacketSize);

    /** Pass all frames of a transfer to the receiver. */
    abstract void unpack(Memory transfer, int length, Receiver receiver);

    static int get16(Memory mem, int offset) {
        return mem.getLittleEndian16(offset) & 0xFFFF;
    }

    static void put16(Memory mem, int offset, int value) {
        mem.setLittleEndian16(offset, (short) value);
    }
}
