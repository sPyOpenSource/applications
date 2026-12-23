/*
 * Ported to Java from the Linux driver ath10k (drivers/net/wireless/ath/ath10k):
 *
 * Copyright (c) 2005-2011 Atheros Communications Inc.
 * Copyright (c) 2011-2017 Qualcomm Atheros, Inc.
 * Copyright (c) 2018-2019, The Linux Foundation. All rights reserved.
 * Copyright (c) Qualcomm Technologies, Inc. and/or its subsidiaries.
 *
 * SPDX-License-Identifier: ISC
 *
 * Permission to use, copy, modify, and/or distribute this software for any
 * purpose with or without fee is hereby granted, provided that the above
 * copyright notice and this permission notice appear in all copies.
 *
 * THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
 * WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
 * MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
 * ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
 * WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
 * ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
 * OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
 */
package org.jnode.driver.net.ath10k;

import jx.zero.IRQ;
import jx.zero.Memory;

/**
 * The frames of the network (htt.c, htt_tx.c, htt_rx.c): the driver posts buffers in a ring and
 * gets messages about the filled ones; a frame to send is described in a message, the card fetches
 * it from memory. The card does the encryption.
 */
final class Htt extends MessageHandler {

    /** How many frames the firmware can keep for sending */
    static final int MAX_FIRMWARE_FRAMES = 1056;

    // Messages to the firmware
    private static final int H2T_VERSION = 0;
    private static final int H2T_FRAME = 1;
    private static final int H2T_RX_RING = 2;
    private static final int H2T_AGGREGATION = 5;
    // Messages from the firmware
    private static final int T2H_VERSION = 0;
    private static final int T2H_PEER_MAP = 3;
    private static final int T2H_PEER_UNMAP = 4;
    private static final int T2H_TX_COMPLETE = 7;
    private static final int T2H_SECURITY = 0x0B;
    private static final int T2H_MGMT_TX_COMPLETE = 0x0E;
    private static final int T2H_RX_IN_ORDER = 0x12;

    // Received frames
    private static final int RX_RING = 2048;
    private static final int RX_BUFFERS = 1023;
    private static final int RX_SHIFT = 11;
    private static final int RX_SIZE = 1 << RX_SHIFT;
    /** What the card writes before the frame (rx_desc.h) */
    private static final int RX_ATTENTION = 4;
    private static final int RX_MPDU_START = 12;
    private static final int RX_MSDU_START_INFO1 = 32;
    private static final int RX_MSDU_END = 40;
    /** LAST_MSDU is bit 15 of rx_msdu_end.info0, 16 bytes into rx_msdu_end */
    private static final int RX_MSDU_END_INFO0 = RX_MSDU_END + 16;
    private static final int RX_FRAME = 300;
    /** What the card writes before a frame it has decrypted itself (htt_rx_offload_msdu, 7 bytes) */
    private static final int OFFLOAD_HEADER = 7;
    /** Places in it, in words, for the firmware */
    private static final int[] RX_OFFSETS = {59, 75, 21, 31, 3, 20, 6, 10, 1, 2};
    private static final int ATTENTION_DONE = 1 << 31;
    /** Checksum, decryption, TKIP and unknown peer */
    private static final int ATTENTION_ERRORS = 1 << 30 | 1 << 29 | 1 << 28 | 1 << 3;
    private static final int ATTENTION_MANAGEMENT = 1 << 8;
    private static final int LAST_FRAME = 1 << 15;
    private static final int ENCRYPTION_NONE = 7;
    private static final int DECAP_NATIVE_WIFI = 1;
    private static final int IN_ORDER_OFFLOAD = 0x20;
    private static final int IN_ORDER_FRAGMENT = 0x40;

    // Frames to send
    private static final int TX_SLOTS = 64;
    private static final int TX_SIZE = 2048;
    /** In a slot: the list of fragments, the message, the frame */
    private static final int TX_MESSAGE = 16;
    private static final int TX_MESSAGE_LENGTH = 24;
    private static final int TX_FRAME = 64;
    /** So much of the frame goes with the message */
    private static final int PREFETCH = 50;
    private static final int MODE_NATIVE_WIFI = 1;
    private static final int MODE_MANAGEMENT = 3;
    private static final int TID_NON_QOS = 16;
    private static final int TID_MANAGEMENT = 17;
    private static final int FREE = 0;
    private static final int FILLING = 1;
    private static final int READY = 2;
    private static final int SENT = 3;
    /** The other threads wait so long for a free slot. */
    private static final int TX_WAIT = 100;
    private static final int TX_STUCK = 8000;

    static final int WIFI_HEADER = 24;
    private static final int LLC_HEADER = 8;
    private static final int ETHERNET_HEADER = 14;
    static final int MAX_ETHERNET_FRAME = 1514;
    static final int TYPE_EAPOL = 0x888E;

    private final Platform platform;
    private final Hardware hardware;
    private final Htc htc;
    private final IRQ irq;
    private final FrameReceiver receiver;
    private int endpoint;

    private final Memory rxRing;
    private final Memory rxIndex;
    private final Memory rxBuffers;
    private final boolean[] rxPosted = new boolean[RX_BUFFERS];
    /** The buffers of the message that is handled now */
    private final int[] rxList = new int[RX_BUFFERS];
    private final byte[] rxHeader = new byte[WIFI_HEADER + LLC_HEADER];
    private String failure;

    private final Memory txBuffers;
    private final int[] txState = new int[TX_SLOTS];
    private final int[] txLength = new int[TX_SLOTS];
    private final int[] txFrameLength = new int[TX_SLOTS];
    private final int[] txFlags = new int[TX_SLOTS];
    private final int[] txTime = new int[TX_SLOTS];
    private final int[] txResult = new int[TX_SLOTS];
    /** The slot for the next frame, and the one that goes to the card next */
    private int txHead;
    private int txNext;

    int version;
    private boolean versionKnown;
    private int peerId = -1;
    private byte[] peer;
    private int installedKeys;

    // The network that is joined
    private final byte[] bssid = new byte[6];
    private final byte[] address = new byte[6];
    private int vdev;
    private boolean qos;
    /** Only encrypted frames are good. */
    private volatile boolean encrypted;

    int receivedFrames;
    int droppedFrames;
    int sentFrames;
    int failedFrames;

    /** Diagnostics for the received data frames, so many messages at most per join */
    private static final int RX_DEBUG = 30;
    private int rxDebug;
    private int rxMessages;
    private int rxMsdus;

    /** Diagnostics for the sent frames and their completions, so many lines at most per join */
    private static final int TX_DEBUG = 40;
    private int txDebug;
    private int txSent;
    private int txCompleted;

    private boolean rxDebugEnabled() {
        return rxDebug < RX_DEBUG;
    }

    private boolean txDebugEnabled() {
        return txDebug < TX_DEBUG;
    }

    private void debug(String message) {
        if (rxDebug < RX_DEBUG) {
            rxDebug++;
            platform.log("rx: " + message);
        }
    }

    private void txDebug(String message) {
        if (txDebug < TX_DEBUG) {
            txDebug++;
            platform.log("tx: " + message);
        }
    }

    private static String hex(byte[] b, int offset, int length) {
        final StringBuffer s = new StringBuffer();
        for (int i = 0; i < length; i++) {
            s.append(Platform.hex(b[offset + i] & 0xFF));
        }
        return s.toString();
    }

    Htt(Hardware hardware, Htc htc, IRQ irq, FrameReceiver receiver) {
        this.platform = hardware.platform;
        this.hardware = hardware;
        this.htc = htc;
        this.irq = irq;
        this.receiver = receiver;
        rxRing = platform.allocate(4 * RX_RING, 4096);
        rxIndex = platform.allocate(64, 64);
        rxBuffers = platform.allocate(RX_BUFFERS * RX_SIZE, RX_SIZE);
        txBuffers = platform.allocate(TX_SLOTS * TX_SIZE, TX_SIZE);
    }

    void connect() {
        endpoint = htc.connect(Htc.SERVICE_HTT, 4, this);
    }

    /** Tell the firmware about the ring; it has buffers from now on. */
    void start() {
        for (int i = 0; i < RX_BUFFERS; i++) {
            postBuffer(i);
        }
        htc.send(endpoint, new byte[] {H2T_VERSION, 0, 0, 0}, 4);
        final int start = platform.now();
        while (!versionKnown) {
            htc.poll();
            htc.check(start, 3000, "no answer for the data path");
            platform.pause();
        }
        final int major = version >> 8;
        if (major != 2 && major != 3) {
            throw new RuntimeException("unknown version of the data path: " + major + "."
                + (version & 0xFF));
        }
        final byte[] ring = new byte[40];
        ring[0] = H2T_RX_RING;
        ring[1] = 1;
        Le.put32(ring, 4, rxIndex.getStartAddress());
        Le.put32(ring, 8, rxRing.getStartAddress());
        Le.put16(ring, 12, RX_RING);
        Le.put16(ring, 14, RX_SIZE);
        Le.put16(ring, 16, 0xFFFF);
        Le.put16(ring, 18, rxIndex.get32(0));
        for (int i = 0; i < RX_OFFSETS.length; i++) {
            Le.put16(ring, 20 + 2 * i, RX_OFFSETS[i]);
        }
        htc.send(endpoint, ring, ring.length);
        // At most 64 frames in a block, and 3 in one of the other kind
        htc.send(endpoint, new byte[] {H2T_AGGREGATION, 64, 3}, 3);
    }

    private void postBuffer(int buffer) {
        final int index = rxIndex.get32(0) & RX_RING - 1;
        final int offset = buffer << RX_SHIFT;
        rxBuffers.set32(offset + RX_ATTENTION >> 2, 0);
        rxRing.set32(index, rxBuffers.getStartAddress() + offset);
        rxPosted[buffer] = true;
        rxIndex.set32(0, index + 1 & RX_RING - 1);
    }

    // ---------------------------------------------------------------- the network

    void setNetwork(int vdev, byte[] bssid, byte[] address, boolean qos) {
        encrypted = false;
        this.vdev = vdev;
        this.qos = qos;
        System.arraycopy(bssid, 0, this.bssid, 0, 6);
        System.arraycopy(address, 0, this.address, 0, 6);
        peer = null;
        peerId = -1;
        rxDebug = 0;
        rxMessages = 0;
        rxMsdus = 0;
        txDebug = 0;
        txSent = 0;
        txCompleted = 0;
    }

    /** From now on: is everything encrypted? */
    void setEncrypted(boolean encrypted) {
        this.encrypted = encrypted;
    }

    boolean isPeerKnown() {
        return peer != null && Le.equal(peer, 0, bssid, 0, 6);
    }

    /** How often the firmware has taken a key */
    int getInstalledKeys() {
        return installedKeys;
    }

    /** For the log, when the key exchange does not get any frames */
    String describeRx() {
        return "htt rx: " + rxMessages + " messages, " + rxMsdus + " MSDUs, " + droppedFrames + " dropped";
    }

    // ---------------------------------------------------------------- messages

    void message(byte[] data, int offset, int length) {
        switch (data[offset]) {
            case T2H_VERSION:
                if (length >= 3) {
                    version = (data[offset + 2] & 0xFF) << 8 | data[offset + 1] & 0xFF;
                    versionKnown = true;
                }
                break;
            case T2H_PEER_MAP:
                // The firmware has an entry for this computer too
                if (length >= 10 && Le.equal(data, offset + 4, bssid, 0, 6)) {
                    peerId = Le.get16(data, offset + 2);
                    peer = Le.copy(data, offset + 4, 6);
                }
                break;
            case T2H_PEER_UNMAP:
                if (length >= 3 && Le.get16(data, offset + 1) == peerId) {
                    peer = null;
                    peerId = -1;
                }
                break;
            case T2H_SECURITY:
                installedKeys++;
                break;
            case T2H_TX_COMPLETE:
                complete(data, offset, length);
                break;
            case T2H_MGMT_TX_COMPLETE:
                mgmtComplete(data, offset, length);
                break;
            case T2H_RX_IN_ORDER:
                receive(data, offset, length);
                break;
            default:
                // Statistics and block ack agreements, which the firmware handles itself
        }
    }

    /** @throws RuntimeException if the messages of the firmware do not fit to the ring any more */
    void check() {
        if (failure != null) {
            throw new RuntimeException(failure);
        }
        int now = 0;
        for (int i = 0; i < TX_SLOTS; i++) {
            if (txState[i] == SENT) {
                if (now == 0) {
                    now = platform.now();
                }
                final int age = now - txTime[i];
                if (age > TX_STUCK) {
                    throw new RuntimeException("the card does not send any more (slot " + i + ", age "
                        + age + " ms, flags0=0x" + Platform.hex(txFlags[i])
                        + ", len=" + txFrameLength[i] + ", " + txSent + " sent, "
                        + txCompleted + " completed)");
                }
            }
        }
    }

    // ---------------------------------------------------------------- received frames

    private void receive(byte[] data, int offset, int length) {
        if (length < 8 || failure != null) {
            return;
        }
        rxMessages++;
        final int info = data[offset + 1];
        final int count = Le.get16(data, offset + 6);
        if (count > RX_BUFFERS || 8 + 8 * count > length) {
            failure = "a message about " + count + " frames has " + length + " bytes";
            return;
        }
        for (int i = 0; i < count; i++) {
            final int position = Le.get32(data, offset + 8 + 8 * i) - rxBuffers.getStartAddress();
            final int buffer = position >> RX_SHIFT;
            if ((position & RX_SIZE - 1) != 0 || position < 0 || buffer >= RX_BUFFERS || !rxPosted[buffer]) {
                failure = "the card reports a frame in an unknown buffer";
                return;
            }
            rxPosted[buffer] = false;
            rxList[i] = buffer;
        }
        if ((info & IN_ORDER_OFFLOAD) == 0) {
            if (rxDebugEnabled()) {
                debug("in-order message, info=" + Platform.hex(info) + ", count=" + count);
            }
            int first = 0;
            for (int i = 0; i < count; i++) {
                final int descriptor = rxList[i] << RX_SHIFT;
                final int attention = rxBuffers.getLittleEndian32(descriptor + RX_ATTENTION);
                if ((attention & ATTENTION_DONE) == 0) {
                    failure = "the card reports a frame that is not complete";
                    return;
                }
                final int msduEnd = rxBuffers.getLittleEndian32(descriptor + RX_MSDU_END_INFO0);
                if ((msduEnd & LAST_FRAME) != 0) {
                    receiveGroup(data, offset + 8, first, i, (info & IN_ORDER_FRAGMENT) != 0);
                    first = i + 1;
                } else if (i == count - 1 && rxDebugEnabled()) {
                    debug("message without last frame: attention=" + Platform.hex(attention)
                        + ", msdu end=" + Platform.hex(msduEnd));
                }
            }
            droppedFrames += count - first;
        } else {
            // No rx descriptor: a short header holds the length; the protected bit says
            // whether the card decrypted the frame (it has already done so if it was encrypted)
            if (rxDebugEnabled()) {
                debug("offload message, info=" + Platform.hex(info) + ", count=" + count);
            }
            for (int i = 0; i < count; i++) {
                final int descriptor = rxList[i] << RX_SHIFT;
                final int size = rxBuffers.getLittleEndian16(descriptor) & 0xFFFF;
                final boolean decrypted = (rxBuffers.get8(descriptor + OFFLOAD_HEADER + 1) & 0x40) != 0;
                rxMsdus++;
                if (size > RX_SIZE - OFFLOAD_HEADER
                    || !receiveFrame(descriptor + OFFLOAD_HEADER, size, decrypted)) {
                    droppedFrames++;
                }
            }
        }
        for (int i = 0; i < count; i++) {
            postBuffer(rxList[i]);
        }
    }

    /** The frames that came as one in the air. The first and the last have what holds for all. */
    private void receiveGroup(byte[] data, int offset, int first, int last, boolean fragment) {
        final int attention = rxBuffers.getLittleEndian32((rxList[last] << RX_SHIFT) + RX_ATTENTION);
        final int encryption = rxBuffers.getLittleEndian32((rxList[first] << RX_SHIFT) + RX_MPDU_START) >>> 28;
        final int total = last - first + 1;
        // Fragments are for old devices only and hard to check, so the network does without them
        rxMsdus += total;
        if (fragment || (attention & (ATTENTION_ERRORS | ATTENTION_MANAGEMENT)) != 0) {
            droppedFrames += total;
            if (rxDebugEnabled()) {
                debug("drop group of " + total + ", fragment=" + fragment + ", attention="
                    + Platform.hex(attention));
            }
            return;
        }
        final boolean decrypted = encryption != ENCRYPTION_NONE;
        for (int i = first; i <= last; i++) {
            final int descriptor = rxList[i] << RX_SHIFT;
            final int size = Le.get16(data, offset + 8 * i + 4);
            final int decap = rxBuffers.getLittleEndian32(descriptor + RX_MSDU_START_INFO1) >> 8 & 3;
            if (decap != DECAP_NATIVE_WIFI || size > RX_SIZE - RX_FRAME) {
                droppedFrames++;
                if (rxDebugEnabled()) {
                    debug("drop frame: decap=" + decap + ", size=" + size + ", decrypted=" + decrypted
                        + ", encryption=" + encryption);
                }
            } else if (!receiveFrame(descriptor + RX_FRAME, size, decrypted)) {
                droppedFrames++;
            }
        }
    }

    /** @return false if the frame is not for the network stack */
    private boolean receiveFrame(int offset, int length, boolean decrypted) {
        if (length < WIFI_HEADER + LLC_HEADER) {
            if (rxDebugEnabled()) debug("frame too short: " + length);
            return false;
        }
        final byte[] h = rxHeader;
        rxBuffers.copyToByteArray(h, 0, offset, h.length);
        // Data without the address of a second access point, from an access point
        if ((h[0] & 0x0C) != 0x08 || (h[1] & 3) != 2 || !Le.equal(h, 10, bssid, 0, 6)) {
            if (rxDebugEnabled()) {
                debug("not from the access point: control=" + hex(h, 0, 2) + ", addr2=" + hex(h, 10, 6));
            }
            return false;
        }
        // Not what this computer has sent to all, which the access point repeats
        if (Le.equal(h, 16, address, 0, 6)) {
            if (rxDebugEnabled()) debug("repeated broadcast from this computer");
            return false;
        }
        final boolean toAll = (h[4] & 1) != 0;
        if (!toAll && !Le.equal(h, 4, address, 0, 6)) {
            if (rxDebugEnabled()) debug("for another station: addr1=" + hex(h, 4, 6));
            return false;
        }
        // Also not the start of a manipulated group of frames (CVE-2020-24588)
        if (!isSnap(h, WIFI_HEADER) || isSnap(h, 4)) {
            if (rxDebugEnabled()) debug("no SNAP header: " + hex(h, WIFI_HEADER, LLC_HEADER));
            return false;
        }
        final int type = (h[WIFI_HEADER + 6] & 0xFF) << 8 | h[WIFI_HEADER + 7] & 0xFF;
        final int payload = length - WIFI_HEADER - LLC_HEADER;
        if (type == TYPE_EAPOL) {
            if (toAll) {
                if (rxDebugEnabled()) debug("EAPOL to all, ignored");
            } else {
                if (rxDebugEnabled()) debug("EAPOL frame, " + payload + " bytes, decrypted=" + decrypted);
                final byte[] message = new byte[payload];
                rxBuffers.copyToByteArray(message, 0, offset + WIFI_HEADER + LLC_HEADER, payload);
                receiver.receiveEapol(message, decrypted);
            }
            return true;
        }
        if (!encrypted || !decrypted) {
            return false;
        }
        receivedFrames++;
        receiver.receiveFrame(h, WIFI_HEADER + 6, rxBuffers, offset + WIFI_HEADER + LLC_HEADER, payload);
        return true;
    }

    private static boolean isSnap(byte[] b, int offset) {
        return b[offset] == (byte) 0xAA && b[offset + 1] == (byte) 0xAA && b[offset + 2] == 3
            && b[offset + 3] == 0 && b[offset + 4] == 0 && b[offset + 5] == 0;
    }

    // ---------------------------------------------------------------- frames to send

    /** @return a slot that belongs to the caller now, -1 if there is none */
    private int takeSlot() {
        irq.disableAll();
        int slot = -1;
        if (txState[txHead] == FREE) {
            slot = txHead;
            txState[slot] = FILLING;
            txHead = slot + 1 & TX_SLOTS - 1;
        }
        irq.enableAll();
        return slot;
    }

    /** Called by any thread: send an Ethernet frame. It is lost if the card has no room for long. */
    boolean transmit(Memory frame, int offset, int length) {
        if (length < ETHERNET_HEADER || length > MAX_ETHERNET_FRAME || !encrypted) {
            return false;
        }
        int slot = takeSlot();
        final int start = platform.now();
        while (slot < 0) {
            if (platform.now() - start > TX_WAIT || !encrypted) {
                failedFrames++;
                return false;
            }
            platform.pause();
            slot = takeSlot();
        }
        final int target = slot * TX_SIZE + TX_FRAME;
        putDataHeader(target, frame, offset);
        putLlc(target + WIFI_HEADER, frame.get8(offset + 12), frame.get8(offset + 13));
        final int payload = length - ETHERNET_HEADER;
        if (payload > 0) {
            txBuffers.copyFromMemory(frame, offset + ETHERNET_HEADER, target + WIFI_HEADER + LLC_HEADER, payload);
        }
        finish(slot, WIFI_HEADER + LLC_HEADER + payload, MODE_NATIVE_WIFI, qos ? 0 : TID_NON_QOS, true);
        return true;
    }

    /** From the driver's own thread: a message for the access point about keys. @return the slot */
    int sendEapol(byte[] data, boolean encrypt) {
        final int slot = waitForSlot();
        final int target = slot * TX_SIZE + TX_FRAME;
        putHeader(target, encrypt ? 0x4108 : 0x0108);
        putLlc(target + WIFI_HEADER, (byte) (TYPE_EAPOL >> 8), (byte) TYPE_EAPOL);
        txBuffers.copyFromByteArray(data, 0, target + WIFI_HEADER + LLC_HEADER, data.length);
        finish(slot, WIFI_HEADER + LLC_HEADER + data.length, MODE_NATIVE_WIFI, qos ? 0 : TID_NON_QOS, encrypt);
        poll();
        return slot;
    }

    /** An empty frame, so that the access point does not forget this computer */
    void sendNull() {
        // Best effort: a keepalive must not block or restart the card when TX is busy.
        final int slot = takeSlot();
        if (slot < 0) {
            return;
        }
        final int target = slot * TX_SIZE + TX_FRAME;
        putHeader(target, 0x0148);
        finish(slot, WIFI_HEADER, MODE_NATIVE_WIFI, TID_NON_QOS, false);
        poll();
    }

    /** A complete management frame. @return the slot */
    int sendManagement(byte[] frame, int length) {
        final int slot = waitForSlot();
        txBuffers.copyFromByteArray(frame, 0, slot * TX_SIZE + TX_FRAME, length);
        finish(slot, length, MODE_MANAGEMENT, TID_MANAGEMENT, false);
        poll();
        return slot;
    }

    private int waitForSlot() {
        final int start = platform.now();
        int slot = takeSlot();
        while (slot < 0) {
            htc.poll();
            poll();
            htc.check(start, TX_STUCK, "the card does not send any more");
            platform.pause();
            slot = takeSlot();
        }
        return slot;
    }

    private void putHeader(int target, int control) {
        txBuffers.setLittleEndian16(target, (short) control);
        txBuffers.setLittleEndian16(target + 2, (short) 0);
        txBuffers.copyFromByteArray(bssid, 0, target + 4, 6);
        txBuffers.copyFromByteArray(address, 0, target + 10, 6);
        txBuffers.copyFromByteArray(bssid, 0, target + 16, 6);
        txBuffers.setLittleEndian16(target + 22, (short) 0);
    }

    private void putDataHeader(int target, Memory frame, int offset) {
        txBuffers.setLittleEndian16(target, (short) 0x4108);
        txBuffers.setLittleEndian16(target + 2, (short) 0);
        txBuffers.copyFromByteArray(bssid, 0, target + 4, 6);
        txBuffers.copyFromByteArray(address, 0, target + 10, 6);
        txBuffers.copyFromMemory(frame, offset, target + 16, 6);
        txBuffers.setLittleEndian16(target + 22, (short) 0);
    }

    private void putLlc(int target, byte typeHigh, byte typeLow) {
        txBuffers.setLittleEndian32(target, 0x0003AAAA);
        txBuffers.setLittleEndian16(target + 4, (short) 0);
        txBuffers.set8(target + 6, typeHigh);
        txBuffers.set8(target + 7, typeLow);
    }

    private void finish(int slot, int length, int mode, int tid, boolean encrypt) {
        final int base = slot * TX_SIZE;
        final int message = base + TX_MESSAGE;
        final int address = txBuffers.getStartAddress() + base;
        final int flags0 = 1 | mode << 5 | (encrypt ? 0 : 4);
        final int flags1 = vdev | tid << 6 | 0x800;
        final int prefetch = Math.min(PREFETCH, length) + 3 & ~3;
        txBuffers.setLittleEndian32(base, address + TX_FRAME);
        txBuffers.setLittleEndian32(base + 4, length);
        txBuffers.setLittleEndian32(base + 8, 0);
        txBuffers.setLittleEndian32(base + 12, 0);
        txBuffers.set8(message, (byte) endpoint);
        txBuffers.set8(message + 1, (byte) 0);
        txBuffers.setLittleEndian16(message + 2, (short) (16 + prefetch));
        txBuffers.setLittleEndian32(message + 4, 0);
        txBuffers.set8(message + 8, (byte) H2T_FRAME);
        txBuffers.set8(message + 9, (byte) flags0);
        txBuffers.setLittleEndian16(message + 10, (short) flags1);
        txBuffers.setLittleEndian16(message + 12, (short) length);
        txBuffers.setLittleEndian16(message + 14, (short) slot);
        txBuffers.setLittleEndian32(message + 16, mode == MODE_MANAGEMENT ? address + TX_FRAME : address);
        txBuffers.setLittleEndian32(message + 20, 0xFFFF);
        txLength[slot] = prefetch;
        txFrameLength[slot] = length;
        txFlags[slot] = flags0;
        txResult[slot] = -1;
        txState[slot] = READY;
    }

    /** Give the prepared frames to the card. @return false if there were none */
    boolean poll() {
        boolean found = false;
        final CopyEngine engine = hardware.getEngine(4);
        while (txState[txNext] == READY && engine.free() >= 2) {
            final int slot = txNext;
            final int base = slot * TX_SIZE;
            final int address = txBuffers.getStartAddress() + base;
            txTime[slot] = platform.now();
            txState[slot] = SENT;
            txSent++;
            if (txDebugEnabled()) {
                txDebug("send slot " + slot + ", id=" + txBuffers.getLittleEndian16(base + TX_MESSAGE + 14)
                    + ", flags0=0x" + Platform.hex(txBuffers.get8(base + TX_MESSAGE + 9))
                    + ", flags1=0x" + Platform.hex(txBuffers.getLittleEndian16(base + TX_MESSAGE + 10))
                    + ", len=" + txBuffers.getLittleEndian32(base + 4)
                    + ", prefetch=" + txLength[slot]);
            }
            engine.send(address + TX_MESSAGE, TX_MESSAGE_LENGTH, 0, true);
            engine.send(address + TX_FRAME, txLength[slot], 0, false);
            txNext = slot + 1 & TX_SLOTS - 1;
            found = true;
        }
        return found;
    }

    /** @return -1 if the card has not sent the frame yet, 0 for success */
    int getResult(int slot) {
        return txResult[slot];
    }

    private void complete(byte[] data, int offset, int length) {
        final int status = data[offset + 1] & 7;
        final int count = data[offset + 2] & 0xFF;
        final StringBuffer slots = txDebugEnabled() ? new StringBuffer() : null;
        for (int i = 0; i < count && 6 + 2 * i <= length; i++) {
            final int slot = Le.get16(data, offset + 4 + 2 * i);
            if (slots != null) slots.append(' ').append(slot);
            if (slot < TX_SLOTS && txState[slot] == SENT) {
                if (status == 0) {
                    sentFrames++;
                } else {
                    failedFrames++;
                }
                txResult[slot] = status;
                txState[slot] = FREE;
                txCompleted++;
            }
        }
        if (slots != null) {
            txDebug("complete status=" + status + ", count=" + count + ", slots=" + slots);
        }
    }

    /** Management frames are acknowledged by a separate message (htt_mgmt_tx_completion) */
    private void mgmtComplete(byte[] data, int offset, int length) {
        if (length < 12) {
            return;
        }
        final int slot = Le.get32(data, offset + 4);
        final int status = Le.get32(data, offset + 8);
        if (txDebugEnabled()) {
            txDebug("mgmt complete slot " + slot + ", status=" + status);
        }
        if (slot >= 0 && slot < TX_SLOTS && txState[slot] == SENT) {
            if (status == 0) {
                sentFrames++;
            } else {
                failedFrames++;
            }
            txResult[slot] = status;
            txState[slot] = FREE;
            txCompleted++;
        }
    }
}
