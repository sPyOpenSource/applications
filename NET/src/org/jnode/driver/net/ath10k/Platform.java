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

import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.Memory;
import jx.zero.MemoryManager;

/** What the driver needs from the system: memory for the card, time, and the console. */
class Platform {

    private final MemoryManager memoryManager;
    private final CPUManager cpuManager;
    private final Clock clock;

    Platform(MemoryManager memoryManager, CPUManager cpuManager, Clock clock) {
        this.memoryManager = memoryManager;
        this.cpuManager = cpuManager;
        this.clock = clock;
    }

    /** The memory of the system is mapped 1:1, so the start address is also the one for the card. */
    Memory allocate(int size, int alignment) {
        final int rounded = size + 3 & ~3;
        final Memory memory = memoryManager.allocAligned(rounded, alignment);
        memory.fill32(0, 0, rounded >> 2);
        return memory;
    }

    int now() {
        return clock.getTimeInMillis();
    }

    /** Let the other threads run. */
    void pause() {
        cpuManager.yield();
    }

    /** At least so many milliseconds; the other threads run meanwhile. */
    void sleep(int millis) {
        final int start = now();
        while (now() - start <= millis) {
            pause();
        }
    }

    void log(String message) {
        //Debug.out.println("WiFi: " + message);
    }

    static String hex(int value) {
        return "0x" + Integer.toHexString(value);
    }
}
