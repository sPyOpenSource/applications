package org.jnode.driver.net.usb;

import jx.zero.Memory;

import org.jnode.driver.bus.usb.USBException;
import org.jnode.driver.bus.usb.USBPacket;

/**
 * CDC NCM, which newer Android phones use: a transfer is a block with a header, a table and one or
 * more frames. Only the 16-bit format is used, which each device has.
 */
final class NcmFormat extends FrameFormat {

    private static final int GET_NTB_PARAMETERS = 0x80;
    private static final int SET_NTB_INPUT_SIZE = 0x86;
    private static final int NTB_PARAMETERS_SIZE = 28;

    private static final int BLOCK_SIGNATURE = 0x484D434E; // "NCMH"
    private static final int TABLE_SIGNATURE = 0x304D434E; // "NCM0", without checksums
    private static final int TABLE_SIGNATURE_CRC = 0x314D434E; // "NCM1"
    private static final int BLOCK_HEADER = 12;
    private static final int TABLE_HEADER = 8;
    private static final int ENTRY = 4;
    /** The header of the table, one frame and the end */
    private static final int TABLE_SIZE = TABLE_HEADER + 2 * ENTRY;

    /** The smallest size that each device must accept */
    private static final int RX_SIZE = 2048;
    private static final int RX_SIZE_MAX = 32768;

    private int receiveSize = RX_SIZE;
    private int tableOffset = BLOCK_HEADER;
    private int headerSize = BLOCK_HEADER + TABLE_SIZE;
    private int sequence;

    @Override
    String getName() {
        return "CDC NCM";
    }

    @Override
    byte[] init(Control control) throws USBException {
        final Memory param = new USBPacket(NTB_PARAMETERS_SIZE).getData();
        if (control.receive(GET_NTB_PARAMETERS, 0, param, NTB_PARAMETERS_SIZE) < NTB_PARAMETERS_SIZE) {
            throw new USBException("NCM: no parameters");
        }
        final int largest = param.getLittleEndian32(4);
        setAlignment(get16(param, 20), get16(param, 22), get16(param, 24));

        param.setLittleEndian32(0, RX_SIZE);
        try {
            control.send(SET_NTB_INPUT_SIZE, 0, param, 4);
            receiveSize = RX_SIZE;
        } catch (USBException ex) {
            if (largest < RX_SIZE || largest > RX_SIZE_MAX) {
                throw new USBException("NCM: blocks of " + largest + " bytes are not supported");
            }
            receiveSize = largest;
        }
        return null;
    }

    /** The places that the device wants for the table and the frame */
    void setAlignment(int divisor, int remainder, int tableAlignment) throws USBException {
        int table = BLOCK_HEADER;
        while (tableAlignment > 1 && table % tableAlignment != 0) {
            table++;
        }
        int frame = table + TABLE_SIZE;
        // The remainder is for the payload, which follows the Ethernet header of 14 bytes
        while (divisor > 1 && (frame + 14) % divisor != remainder % divisor) {
            frame++;
        }
        if (frame > 256) {
            throw new USBException("NCM: alignment not supported");
        }
        tableOffset = table;
        headerSize = frame;
    }

    @Override
    void enableReceive(Control control) throws USBException {
        control.send(EcmFormat.SET_ETHERNET_PACKET_FILTER, EcmFormat.FILTER_DIRECTED_AND_BROADCAST, null, 0);
    }

    @Override
    int getReceiveSize() {
        return receiveSize;
    }

    @Override
    int getHeaderSize() {
        return headerSize;
    }

    @Override
    int finish(Memory transfer, int length, int maxPacketSize) {
        int size = headerSize + length;
        if (size % maxPacketSize == 0) {
            transfer.set8(size++, (byte) 0); // belongs to the block, but not to the frame
        }
        for (int i = 0; i < headerSize; i++) {
            transfer.set8(i, (byte) 0);
        }
        transfer.setLittleEndian32(0, BLOCK_SIGNATURE);
        put16(transfer, 4, BLOCK_HEADER);
        put16(transfer, 6, sequence++);
        put16(transfer, 8, size);
        put16(transfer, 10, tableOffset);
        transfer.setLittleEndian32(tableOffset, TABLE_SIGNATURE);
        put16(transfer, tableOffset + 4, TABLE_SIZE);
        // no other table
        put16(transfer, tableOffset + TABLE_HEADER, headerSize);
        put16(transfer, tableOffset + TABLE_HEADER + 2, length);
        // the entry of zeros is the end
        return size;
    }

    @Override
    void unpack(Memory transfer, int length, Receiver receiver) {
        if (length < BLOCK_HEADER || transfer.getLittleEndian32(0) != BLOCK_SIGNATURE) {
            return;
        }
        int table = get16(transfer, 10);
        // Each table is behind the last one, so this ends. Others are not sent by any known device.
        while (table >= BLOCK_HEADER && table + TABLE_SIZE <= length) {
            final int signature = transfer.getLittleEndian32(table);
            final int crc = (signature == TABLE_SIGNATURE_CRC) ? 4 : 0;
            if (signature != TABLE_SIGNATURE && signature != TABLE_SIGNATURE_CRC) {
                return;
            }
            final int end = Math.min(table + get16(transfer, table + 4), length);
            for (int entry = table + TABLE_HEADER; entry + ENTRY <= end; entry += ENTRY) {
                final int offset = get16(transfer, entry);
                final int size = get16(transfer, entry + 2);
                if (offset == 0 || size == 0) {
                    break;
                }
                if (offset + size <= length && size > crc) {
                    receiver.frameReceived(transfer, offset, size - crc);
                }
            }
            final int next = get16(transfer, table + 6);
            if (next <= table) {
                return;
            }
            table = next;
        }
    }
}
