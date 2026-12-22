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
 * The loader in the card's boot ROM (bmi.c): it writes into the memory of the card, unpacks and
 * starts programs, until done() starts the firmware.
 */
final class Bmi {

    private static final int DONE = 1;
    private static final int READ_MEMORY = 2;
    private static final int WRITE_MEMORY = 3;
    private static final int EXECUTE = 4;
    private static final int READ_REGISTER = 6;
    private static final int WRITE_REGISTER = 7;
    private static final int TARGET_INFO = 8;
    private static final int LZ_START = 13;
    private static final int LZ_DATA = 14;

    private static final int MAX_MESSAGE = 256;
    private static final int TIMEOUT = 3000;
    private static final int TRANSFER_ID = 0x3FFF;
    /** So many looks at the rings before the other threads run */
    private static final int SPIN = 200;

    private final Platform platform;
    private final Hardware hardware;
    private final Memory request;
    private Memory response;
    private int responseOffset;

    Bmi(Hardware hardware) {
        this.hardware = hardware;
        this.platform = hardware.platform;
        this.request = platform.allocate(MAX_MESSAGE, 64);
    }

    /** @param responseLength 0 if the command has no response */
    private void exchange(int length, int responseLength) {
        final CopyEngine out = hardware.getEngine(0);
        final CopyEngine in = hardware.getEngine(1);
        if (responseLength > 0) {
            in.post();
        }
        out.send(request.getStartAddress(), length, TRANSFER_ID, false);
        final int start = platform.now();
        int looks = 0;
        while (!out.isIdle() || (responseLength > 0 && in.receive() == 0)) {
            if (++looks % SPIN == 0) {
                if (platform.now() - start > TIMEOUT) {
                    throw new RuntimeException("no answer to loader command " + request.get32(0)
                        + ", indicator " + Platform.hex(hardware.readIndicator()));
                }
                platform.pause();
            }
        }
        if (responseLength > 0) {
            final int received = in.receive();
            response = in.getReceiveBuffers();
            responseOffset = in.getReceiveOffset();
            in.release();
            if (received < responseLength) {
                throw new RuntimeException("loader command " + request.get32(0) + ": answer has "
                    + received + " bytes");
            }
        }
    }

    private int command(int id, int a, int b, int length, int responseLength) {
        request.set32(0, id);
        request.set32(1, a);
        request.set32(2, b);
        exchange(length, responseLength);
        return responseLength > 0 ? response.getLittleEndian32(responseOffset) : 0;
    }

    /** @return version and type of the chip */
    int[] getTargetInfo() {
        // The first word is the length of the answer
        final int length = command(TARGET_INFO, 0, 0, 4, 12);
        if (length != 12) {
            throw new RuntimeException("unexpected length of the version: " + length);
        }
        return new int[] {response.getLittleEndian32(responseOffset + 4),
            response.getLittleEndian32(responseOffset + 8)};
    }

    int read32(int address) {
        return command(READ_MEMORY, address, 4, 12, 4);
    }

    void write32(int address, int value) {
        request.set32(3, value);
        command(WRITE_MEMORY, address, 4, 16, 0);
    }

    int readRegister(int address) {
        return command(READ_REGISTER, address, 0, 8, 4);
    }

    void writeRegister(int address, int value) {
        command(WRITE_REGISTER, address, value, 12, 0);
    }

    /** Start a program and wait for its result. */
    int execute(int address, int parameter) {
        return command(EXECUTE, address, parameter, 12, 4);
    }

    /** Write to the memory of the card. The rest of the last word is zero. */
    void write(int address, Section data) {
        for (int done = 0; done < data.length; ) {
            final int n = Math.min(data.length - done, MAX_MESSAGE - 12);
            fill(12, data, done, n);
            command(WRITE_MEMORY, address + done, n + 3 & ~3, 12 + (n + 3 & ~3), 0);
            done += n;
        }
    }

    /** Write a compressed program to the memory of the card. */
    void download(int address, Section data) {
        command(LZ_START, address, 0, 8, 0);
        int count = 0;
        for (int done = 0; done < data.length; ) {
            final int n = Math.min(data.length - done, MAX_MESSAGE - 8);
            fill(8, data, done, n);
            request.set32(0, LZ_DATA);
            request.set32(1, n + 3 & ~3);
            exchange(8 + (n + 3 & ~3), 0);
            done += n;
            if (++count % 16 == 0) {
                platform.pause();
            }
        }
        // Another start closes the stream and flushes the caches of the card
        command(LZ_START, 0, 0, 8, 0);
    }

    private void fill(int offset, Section data, int position, int length) {
        request.set32(offset + length - 1 >> 2, 0);
        request.copyFromMemory(data.file, data.offset + position, offset, length);
    }

    /** The end of the loader: the firmware starts. */
    void done() {
        command(DONE, 0, 0, 4, 0);
    }
}
