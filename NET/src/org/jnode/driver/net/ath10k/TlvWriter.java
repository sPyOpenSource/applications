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

/**
 * A message for the firmware: elements of a length and a tag, 16 bits each, and their content,
 * which can be elements again. All numbers have 32 bits, little endian.
 */
final class TlvWriter {

    private final byte[] data;
    private int length;

    TlvWriter(int capacity) {
        data = new byte[capacity];
    }

    byte[] getData() {
        return data;
    }

    int getLength() {
        return length;
    }

    /** @return the argument for close() */
    int open(int tag) {
        final int start = length;
        Le.put16(data, start + 2, tag);
        length += 4;
        return start;
    }

    /** End an element; its length becomes a multiple of four. */
    void close(int start) {
        length = length + 3 & ~3;
        Le.put16(data, start, length - start - 4);
    }

    TlvWriter put(int value) {
        Le.put32(data, length, value);
        length += 4;
        return this;
    }

    TlvWriter put(byte[] bytes, int count) {
        if (bytes != null) {
            System.arraycopy(bytes, 0, data, length, count);
        }
        length += count;
        return this;
    }

    /** Six bytes and two of padding */
    TlvWriter putAddress(byte[] address) {
        put(address, 6);
        length += 2;
        return this;
    }

    TlvWriter skip(int count) {
        length += count;
        return this;
    }

    /** An element with numbers only */
    TlvWriter element(int tag, int[] values) {
        final int start = open(tag);
        for (int i = 0; i < values.length; i++) {
            put(values[i]);
        }
        close(start);
        return this;
    }
}
