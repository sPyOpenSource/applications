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
 * The registers of a QCA6174 (hw 3.x): waking it up, resetting it, and access to the memory of its
 * processor before that runs the firmware (pci.c).
 */
final class Hardware {

    private static final int RTC_SOC = 0x800;
    private static final int RESET_CONTROL = RTC_SOC;
    private static final int RESET_CE = 0x01;
    private static final int RESET_CPU_WARM = 0x40;
    private static final int LF_TIMER_CONTROL = RTC_SOC + 0x50;
    private static final int LF_TIMER_ENABLE = 0x04;
    private static final int CHIP_ID = RTC_SOC + 0xF0;

    private static final int CORE = 0x3A000;
    private static final int CORE_CONTROL = CORE;
    private static final int CORE_CPU_INTERRUPT = 0x2000;
    private static final int CORE_MSI = 0x800;
    private static final int INTERRUPT_ENABLE = CORE + 0x08;
    private static final int INTERRUPT_CLEAR = CORE + 0x14;
    private static final int INTERRUPT_ALL = 0x7F800 | 0x400;
    private static final int FIRMWARE_INDICATOR = CORE + 0x28;
    private static final int FIRMWARE_CRASHED = 0x01;
    private static final int FIRMWARE_INITIALIZED = 0x02;

    private static final int LOCAL = 0x80000;
    private static final int RTC_STATE = LOCAL;
    private static final int RTC_STATE_ON = 3;
    private static final int WAKE = LOCAL + 0x04;
    private static final int GLOBAL_RESET = LOCAL + 0x08;

    private static final int TARGET_TIMEOUT = 3000;
    private static final int WAKE_TIMEOUT = 50;
    private static final int DIAG_SIZE = 2048;
    private static final int DIAG_TIMEOUT = 100;

    /** Memory that the firmware and the host share for the start (targaddrs.h) */
    static final int HOST_INTEREST = 0x00400800;
    private static final int HI_OPTION_FLAG2 = HOST_INTEREST + 204;
    private static final int HI_INTERCONNECT = HOST_INTEREST + 248;
    private static final int HI_EARLY_ALLOC = HOST_INTEREST + 256;
    private static final int EARLY_ALLOC_MAGIC = 0x6D8A0000;
    private static final int IRAM_BANKS = 9;
    private static final int EARLY_CONFIG_DONE = 0x10;
    private static final int CONFIG_ENABLE_L1 = 0x01;

    /** Of the copy engines: number, direction (1 to the host, 2 to the card, 3 both), entries, size, flags, 0 */
    static final int[] TARGET_PIPES = {
        0, 2, 32, 256, 0, 0,
        1, 1, 32, 2048, 0, 0,
        2, 1, 64, 2048, 0, 0,
        3, 2, 32, 2048, 0, 0,
        4, 2, 256, 256, 0, 0,
        5, 2, 32, 2048, 0, 0, // the firmware of this chip uses it for itself
        6, 3, 32, 4096, 0, 0,
    };

    /** Service, direction (as above), copy engine */
    static final int[] SERVICE_MAP = {
        0x104, 2, 3, 0x104, 1, 2, // WMI data, voice
        0x102, 2, 3, 0x102, 1, 2, // background
        0x101, 2, 3, 0x101, 1, 2, // best effort
        0x103, 2, 3, 0x103, 1, 2, // video
        0x100, 2, 3, 0x100, 1, 2, // WMI control
        0x001, 2, 0, 0x001, 1, 1, // HTC control
        0xFE00, 2, 0, 0xFE00, 1, 1, // raw streams for tests
        0x300, 2, 4, 0x300, 1, 1, // HTT data
        0, 0, 0,
    };

    final Platform platform;
    private final Memory registers;
    /** The size of the registers in bytes is at least LOCAL + 0x100 */
    private final CopyEngine[] engines = new CopyEngine[8];
    private final Memory diagBuffer;

    Hardware(Platform platform, Memory registers) {
        this.platform = platform;
        this.registers = registers;
        engines[0] = new CopyEngine(this, 0, 16, 256, 256, 0, 0);
        engines[1] = new CopyEngine(this, 1, 0, 2048, 0, 512, 2048);
        engines[2] = new CopyEngine(this, 2, 0, 2048, 0, 128, 2048);
        engines[3] = new CopyEngine(this, 3, 32, 2048, 2048, 0, 0);
        engines[4] = new CopyEngine(this, 4, 512, 256, 64, 0, 0);
        // 5 and 6 are not used by the host
        engines[5] = new CopyEngine(this, 5, 0, 0, 0, 0, 0);
        engines[6] = new CopyEngine(this, 6, 0, 0, 0, 0, 0);
        engines[7] = new CopyEngine(this, 7, 2, DIAG_SIZE, 0, 2, 0);
        diagBuffer = platform.allocate(DIAG_SIZE, 64);
    }

    int read(int register) {
        return registers.get32(register >> 2);
    }

    void write(int register, int value) {
        registers.set32(register >> 2, value);
    }

    CopyEngine getEngine(int id) {
        return engines[id];
    }

    // ---------------------------------------------------------------- wake up and reset

    /** The card stays awake from now on. */
    void wakeUp() {
        write(WAKE, 1);
        final int start = platform.now();
        while ((read(RTC_STATE) & 7) != RTC_STATE_ON || read(RTC_STATE) == 0xFFFFFFFF) {
            if (platform.now() - start > WAKE_TIMEOUT) {
                throw new RuntimeException("the card does not wake up, state "
                    + Platform.hex(read(RTC_STATE)));
            }
            platform.pause();
        }
    }

    void disableInterrupts() {
        for (int i = 0; i < engines.length; i++) {
            if (engines[i] != null) {
                engines[i].disableInterrupts();
            }
        }
        write(INTERRUPT_ENABLE, 0);
        write(INTERRUPT_CLEAR, INTERRUPT_ALL);
        read(INTERRUPT_ENABLE);
    }

    int readChipId() {
        return read(CHIP_ID);
    }

    /** Does the firmware still run? */
    boolean isAlive() {
        final int indicator = read(FIRMWARE_INDICATOR);
        return indicator != 0xFFFFFFFF && (indicator & FIRMWARE_CRASHED) == 0;
    }

    int readIndicator() {
        return read(FIRMWARE_INDICATOR);
    }

    private void waitForTarget() {
        final int start = platform.now();
        int value;
        while (true) {
            value = read(FIRMWARE_INDICATOR);
            if (value != 0xFFFFFFFF) {
                if ((value & (FIRMWARE_CRASHED | FIRMWARE_INITIALIZED)) != 0) {
                    break;
                }
                // Written again and again, because the reset can come in between
                write(INTERRUPT_ENABLE, INTERRUPT_ALL);
                read(INTERRUPT_ENABLE);
            }
            if (platform.now() - start > TARGET_TIMEOUT) {
                break;
            }
            platform.sleep(10);
        }
        write(INTERRUPT_ENABLE, 0);
        write(INTERRUPT_CLEAR, INTERRUPT_ALL);
        read(INTERRUPT_ENABLE);
        write(CORE_CONTROL, read(CORE_CONTROL) & ~CORE_MSI);
        if (value == 0xFFFFFFFF) {
            throw new RuntimeException("the card does not answer after the reset");
        }
        if ((value & FIRMWARE_CRASHED) != 0) {
            throw new RuntimeException("the card has crashed in the reset, indicator "
                + Platform.hex(value));
        }
        if ((value & FIRMWARE_INITIALIZED) == 0) {
            throw new RuntimeException("the card is not ready after the reset, indicator "
                + Platform.hex(value));
        }
    }

    private void coldReset() {
        final int value = read(GLOBAL_RESET);
        write(GLOBAL_RESET, value | 1);
        // No access to the card before its side of the bus is stable
        platform.sleep(20);
        write(GLOBAL_RESET, value & ~1);
        platform.sleep(20);
    }

    private void resetProcessor() {
        write(FIRMWARE_INDICATOR, 0);
        write(RESET_CONTROL, read(RESET_CONTROL) | RESET_CPU_WARM);
    }

    private void warmReset() {
        disableInterrupts();
        platform.sleep(20);
        resetProcessor();
        initEngines();
        try {
            waitForTarget();
        } catch (RuntimeException ex) {
            platform.log("first wait of the warm reset: " + ex.getMessage());
        }
        write(LF_TIMER_CONTROL, read(LF_TIMER_CONTROL) & ~LF_TIMER_ENABLE);
        final int value = read(RESET_CONTROL);
        write(RESET_CONTROL, value | RESET_CE);
        platform.sleep(10);
        write(RESET_CONTROL, value & ~RESET_CE);
        resetProcessor();
        initEngines();
        waitForTarget();
    }

    private void initEngines() {
        for (int i = 0; i < engines.length; i++) {
            if (engines[i] != null) {
                engines[i].init();
            }
        }
    }

    /** Reset the card as a whole and prepare it for the loader (BMI). */
    void powerUp() {
        wakeUp();
        // This chip needs both
        coldReset();
        waitForTarget();
        warmReset();
        initEngines();
        configure();
        write(CORE_CONTROL, read(CORE_CONTROL) | CORE_CPU_INTERRUPT);
    }

    /** The last thing before the driver gives up: the firmware must not write into the memory any more. */
    void stop() {
        try {
            disableInterrupts();
            if (read(FIRMWARE_INDICATOR) != 0xFFFFFFFF) {
                coldReset();
            }
        } catch (RuntimeException ex) {
            platform.log("stop: " + ex.getMessage());
        }
    }

    /** What the card must know about the copy engines */
    private void configure() {
        final int state = readTarget(HI_INTERCONNECT);
        final int pipes = state == 0 ? 0 : readTarget(state);
        final int services = state == 0 ? 0 : readTarget(state + 4);
        if (pipes == 0 || services == 0) {
            throw new RuntimeException("no place for the configuration of the bus: " + Platform.hex(state)
                + ", " + Platform.hex(pipes) + ", " + Platform.hex(services));
        }
        writeTarget(pipes, TARGET_PIPES);
        writeTarget(services, SERVICE_MAP);
        writeTarget(state + 32, readTarget(state + 32) & ~CONFIG_ENABLE_L1);
        writeTarget(HI_EARLY_ALLOC, readTarget(HI_EARLY_ALLOC) | EARLY_ALLOC_MAGIC | IRAM_BANKS);
        writeTarget(HI_OPTION_FLAG2, readTarget(HI_OPTION_FLAG2) | EARLY_CONFIG_DONE);
    }

    // ---------------------------------------------------------------- memory of the card

    /** The address for the copy engine of an address of the card's processor */
    private int toEngineAddress(int address) {
        final int window = (read(CORE_CONTROL) & 0x7FF) << 21;
        return window | (address >= 0x100000 ? 0x100000 : 0) | address & 0xFFFFF;
    }

    private int readTarget(int address) {
        transfer(toEngineAddress(address), diagBuffer.getStartAddress(), 4);
        return diagBuffer.get32(0);
    }

    private void writeTarget(int address, int value) {
        diagBuffer.set32(0, value);
        transfer(diagBuffer.getStartAddress(), toEngineAddress(address), 4);
    }

    private void writeTarget(int address, int[] values) {
        for (int i = 0; i < values.length; i++) {
            diagBuffer.set32(i, values[i]);
        }
        transfer(diagBuffer.getStartAddress(), toEngineAddress(address), 4 * values.length);
    }

    private void transfer(int from, int to, int length) {
        final CopyEngine diag = engines[7];
        diag.post(to);
        diag.send(from, length, 0, false);
        final int start = platform.now();
        while (!diag.isIdle() || diag.receive() == 0) {
            if (platform.now() - start > DIAG_TIMEOUT) {
                throw new RuntimeException("no access to the memory of the card, indicator "
                    + Platform.hex(read(FIRMWARE_INDICATOR)));
            }
        }
        final int done = diag.receive();
        diag.release();
        if (done != length) {
            throw new RuntimeException("access to the memory of the card: " + done + " of "
                + length + " bytes");
        }
    }
}
