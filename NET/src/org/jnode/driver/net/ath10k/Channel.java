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
 * The channels that may be used without knowing the country: on most of them, the card only listens
 * until it has heard an access point there.
 */
final class Channel {

    /** The highest power, in 0.5 dBm */
    static final int MAX_POWER = 40;

    final int number;
    final int frequency;
    final boolean passive;
    /** Radar has the right of way */
    final boolean radar;

    private Channel(int number, boolean passive, boolean radar) {
        this.number = number;
        this.frequency = toFrequency(number);
        this.passive = passive;
        this.radar = radar;
    }

    boolean isLow() {
        return number <= 14;
    }

    static int toFrequency(int number) {
        return number <= 13 ? 2407 + 5 * number : number == 14 ? 2484 : 5000 + 5 * number;
    }

    static Channel[] getAll() {
        final Channel[] all = new Channel[13 + 4 + 4 + 12 + 5];
        int n = 0;
        for (int i = 1; i <= 13; i++) {
            all[n++] = new Channel(i, i > 11, false);
        }
        for (int i = 36; i <= 64; i += 4) {
            all[n++] = new Channel(i, true, i >= 52);
        }
        for (int i = 100; i <= 144; i += 4) {
            all[n++] = new Channel(i, true, true);
        }
        for (int i = 149; i <= 165; i += 4) {
            all[n++] = new Channel(i, true, false);
        }
        return all;
    }
}
