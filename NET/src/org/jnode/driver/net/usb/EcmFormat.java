package org.jnode.driver.net.usb;

import jx.zero.Memory;

import org.jnode.driver.bus.usb.USBException;

/** CDC ECM: one frame is one transfer, without a header. */
final class EcmFormat extends FrameFormat {

    static final int SET_ETHERNET_PACKET_FILTER = 0x43;
    static final int FILTER_DIRECTED_AND_BROADCAST = 0x0C;

    /** More than a frame, so that a short packet always ends the transfer */
    private static final int RX_SIZE = 1600;

    @Override
    String getName() {
        return "CDC ECM";
    }

    @Override
    byte[] init(Control control) {
        return null;
    }

    @Override
    void enableReceive(Control control) throws USBException {
        control.send(SET_ETHERNET_PACKET_FILTER, FILTER_DIRECTED_AND_BROADCAST, null, 0);
    }

    @Override
    int getReceiveSize() {
        return RX_SIZE;
    }

    @Override
    int getHeaderSize() {
        return 0;
    }

    @Override
    int finish(Memory transfer, int length, int maxPacketSize) {
        // One more byte does not harm an Ethernet frame
        if (length % maxPacketSize == 0) {
            transfer.set8(length++, (byte) 0);
        }
        return length;
    }

    @Override
    void unpack(Memory transfer, int length, Receiver receiver) {
        receiver.frameReceived(transfer, 0, length);
    }
}
