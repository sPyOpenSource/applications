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

/** Goes through the elements of a message from the firmware, see TlvWriter. */
final class TlvReader {

    final byte[] data;
    private final int end;
    private int next;
    int tag;
    /** The content of the current element */
    int offset;
    int length;

    TlvReader(byte[] data, int start, int length) {
        this.data = data;
        this.next = start;
        this.end = start + length;
    }

    /** @return false at the end, also if the message is damaged there */
    boolean next() {
        if (end - next < 4) {
            return false;
        }
        length = Le.get16(data, next);
        tag = Le.get16(data, next + 2);
        offset = next + 4;
        next = offset + length;
        return next <= end;
    }

    /** Go to the first element with this tag and at least this length. */
    boolean find(int wanted, int minimum) {
        while (next()) {
            if (tag == wanted && length >= minimum) {
                return true;
            }
        }
        return false;
    }

    /** A number in the current element */
    int get(int position) {
        return Le.get32(data, offset + position);
    }
}
