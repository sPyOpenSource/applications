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

import jx.zero.Memory;

/**
 * One of the eight copy engines (ce.c): a ring of buffers that go to the card, or one of buffers
 * that the card fills, or both. No interrupts, the driver looks at the rings.
 */
final class CopyEngine {

    private static final int BASE = 0x34400;
    private static final int SPACING = 0x400;

    private static final int SRC_BASE = 0x00;
    private static final int SRC_SIZE = 0x04;
    private static final int DST_BASE = 0x08;
    private static final int DST_SIZE = 0x0C;
    private static final int CONTROL1 = 0x10;
    private static final int HOST_INTERRUPTS = 0x2C;
    private static final int MISC_INTERRUPTS = 0x34;
    private static final int SRC_WRITE = 0x3C;
    private static final int DST_WRITE = 0x40;
    private static final int SRC_READ = 0x44;
    private static final int DST_READ = 0x48;
    private static final int SRC_WATERMARK = 0x4C;
    private static final int DST_WATERMARK = 0x50;

    private static final int FLAG_GATHER = 1;
    private static final int TRANSFER_ID_SHIFT = 2;

    private final Hardware hardware;
    private final int base;

    private final int srcMask;
    private final int srcMax;
    private final Memory srcRing;
    /** One buffer per entry, for messages that are only copied; null if the owner has its own */
    private final Memory srcBuffers;
    private final int srcBufferSize;
    private int srcWrite;
    private int srcDone;

    private final int dstMask;
    private final Memory dstRing;
    private final Memory dstBuffers;
    private final int dstBufferSize;
    private int dstWrite;
    private int dstRead;

    /**
     * @param srcEntries the size of the ring to the card, a power of two, 0 for none
     * @param srcMax the longest transfer to the card
     * @param srcBufferSize 0 if send() always gets an address
     * @param dstEntries the size of the ring from the card, a power of two, 0 for none
     * @param dstBufferSize 0 if post() always gets an address
     */
    CopyEngine(Hardware hardware, int id, int srcEntries, int srcMax, int srcBufferSize,
               int dstEntries, int dstBufferSize) {
        final Platform platform = hardware.platform;
        this.hardware = hardware;
        this.base = BASE + id * SPACING;
        this.srcMask = srcEntries - 1;
        this.srcMax = srcMax;
        this.srcBufferSize = srcBufferSize;
        this.srcRing = srcEntries > 0 ? platform.allocate(srcEntries * 8, 64) : null;
        this.srcBuffers = srcEntries * srcBufferSize > 0
            ? platform.allocate(srcEntries * srcBufferSize, 64) : null;
        this.dstMask = dstEntries - 1;
        this.dstBufferSize = dstBufferSize;
        this.dstRing = dstEntries > 0 ? platform.allocate(dstEntries * 8, 64) : null;
        this.dstBuffers = dstEntries * dstBufferSize > 0
            ? platform.allocate(dstEntries * dstBufferSize, 64) : null;
    }

    private int read(int register) {
        return hardware.read(base + register);
    }

    private void write(int register, int value) {
        hardware.write(base + register, value);
    }

    /** Tell the card where the rings are. All what was in them is lost. */
    void init() {
        if (srcRing != null) {
            srcRing.fill32(0, 0, 2 * (srcMask + 1));
            srcDone = read(SRC_READ) & srcMask;
            srcWrite = read(SRC_WRITE) & srcMask;
            write(SRC_BASE, srcRing.getStartAddress());
            write(SRC_SIZE, srcMask + 1);
            // The longest transfer; bit 16 would swap the bytes
            write(CONTROL1, read(CONTROL1) & ~0x1FFFF | srcMax);
            write(SRC_WATERMARK, srcMask + 1);
        }
        if (dstRing != null) {
            dstRing.fill32(0, 0, 2 * (dstMask + 1));
            dstRead = read(DST_READ) & dstMask;
            dstWrite = read(DST_WRITE) & dstMask;
            write(DST_BASE, dstRing.getStartAddress());
            write(DST_SIZE, dstMask + 1);
            write(CONTROL1, read(CONTROL1) & ~0x20000);
            write(DST_WATERMARK, dstMask + 1);
        }
    }

    void disableInterrupts() {
        write(HOST_INTERRUPTS, 0);
        write(MISC_INTERRUPTS, 0);
    }

    // ---------------------------------------------------------------- to the card

    /** How many entries are free; one always stays empty */
    int free() {
        srcDone = read(SRC_READ) & srcMask;
        return srcDone - srcWrite - 1 & srcMask;
    }

    /** Has the card fetched everything? */
    boolean isIdle() {
        return (read(SRC_READ) & srcMask) == srcWrite;
    }

    /** The buffers for messages: the one for the next send() starts at getSendOffset() */
    Memory getSendBuffers() {
        return srcBuffers;
    }

    int getSendOffset() {
        return srcWrite * srcBufferSize;
    }

    void sendBuffer(int length, int transferId) {
        send(srcBuffers.getStartAddress() + getSendOffset(), length, transferId, false);
    }

    /**
     * The caller has looked at free().
     * @param more the next buffer belongs to the same message
     */
    void send(int address, int length, int transferId, boolean more) {
        srcRing.set32(2 * srcWrite, address);
        srcRing.set32(2 * srcWrite + 1, length
            | (transferId << TRANSFER_ID_SHIFT | (more ? FLAG_GATHER : 0)) << 16);
        srcWrite = srcWrite + 1 & srcMask;
        if (!more) {
            write(SRC_WRITE, srcWrite);
        }
    }

    // ---------------------------------------------------------------- from the card

    /** Give the card one more buffer to fill. */
    void post() {
        post(dstBuffers.getStartAddress() + dstWrite * dstBufferSize);
    }

    void post(int address) {
        dstRing.set32(2 * dstWrite, address);
        dstRing.set32(2 * dstWrite + 1, 0);
        dstWrite = dstWrite + 1 & dstMask;
        write(DST_WRITE, dstWrite);
    }

    /** Give the card all buffers but one. */
    void postAll() {
        while ((dstWrite + 1 & dstMask) != dstRead) {
            post();
        }
    }

    /** @return the length of the next filled buffer, 0 if there is none */
    int receive() {
        return dstRing.get32(2 * dstRead + 1) & 0xFFFF;
    }

    Memory getReceiveBuffers() {
        return dstBuffers;
    }

    /** Where the buffer of receive() starts */
    int getReceiveOffset() {
        return dstRead * dstBufferSize;
    }

    /** The buffer of receive() has been read; its place in the ring is free. */
    void release() {
        dstRing.set32(2 * dstRead + 1, 0);
        dstRead = dstRead + 1 & dstMask;
    }
}
