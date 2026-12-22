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

/** From the reset to the start of the firmware (core.c, hw.c) */
final class Boot {

    private static final int VERSION_3_0 = 0x05020000;
    private static final int VERSION_3_2 = 0x05030000;
    private static final int LOAD_ADDRESS = 0x1234;
    private static final int GET_BOARD_ID = 0x10;
    private static final int FEATURE_IGNORE_OTP = 7;

    // Memory for the start of the firmware (targaddrs.h)
    private static final int HI = Hardware.HOST_INTEREST;
    private static final int HI_APP_HOST = HI;
    private static final int HI_OPTION_FLAG = HI + 16;
    private static final int HI_SERIAL_ENABLE = HI + 20;
    private static final int HI_BIG_ENDIAN = HI + 68;
    private static final int HI_BOARD_DATA = HI + 84;
    private static final int HI_BOARD_DATA_INITIALIZED = HI + 88;
    private static final int HI_UART_POWER = HI + 188;
    private static final int HI_FIRMWARE_SWAP = HI + 260;
    private static final int PROTOCOL_VERSION = 2;
    private static final int OPTION_FLAGS = 1 << 9 | 2 << 12 | 1 << 3;

    private static final int RTC_SOC = 0x800;
    private static final int RTC_WMAC = 0x1000;
    /** For each crystal: divider, fraction, settling time */
    private static final int[] CRYSTALS = {
        0x0E, 0x2AAA8, 2400, // 48 MHz
        0x24, 0x2AAA8, 960, // 19.2 MHz
        0x1D, 0x15551, 1200, // 24 MHz
        0x1B, 0x04EC4, 1300, // 26 MHz
        0x12, 0x34B49, 1870, // 37.4 MHz
        0x12, 0x15551, 1920, // 38.4 MHz
        0x12, 0x26665, 2000, // 40 MHz
        0x1B, 0x04EC4, 2600, // 52 MHz
    };

    private final Platform platform;
    private final Hardware hardware;
    private final FirmwareFiles files;
    private final String subsystemName;
    private final Bmi bmi;

    /** @param subsystem register 0x2C of the PCI configuration: vendor in the lower half, device in the upper one */
    Boot(Hardware hardware, FirmwareFiles files, int subsystem) {
        this.platform = hardware.platform;
        this.hardware = hardware;
        this.files = files;
        this.subsystemName = "bus=pci,vendor=168c,device=003e,subsystem-vendor=" + hex4(subsystem & 0xFFFF)
            + ",subsystem-device=" + hex4(subsystem >>> 16);
        this.bmi = new Bmi(hardware);
    }

    static String hex4(int value) {
        final String digits = "0123456789abcdef";
        final StringBuffer text = new StringBuffer();
        for (int shift = 12; shift >= 0; shift -= 4) {
            text.append(digits.charAt(value >> shift & 15));
        }
        return text.toString();
    }

    void run() {
        hardware.wakeUp();
        hardware.disableInterrupts();
        hardware.powerUp();
        final int chip = hardware.readChipId();
        final int[] info = bmi.getTargetInfo();
        platform.log("chip " + Platform.hex(chip) + ", version " + Platform.hex(info[0]));
        if (info[0] != VERSION_3_0 && info[0] != VERSION_3_2) {
            throw new RuntimeException("this version of the chip is not supported");
        }
        final Section board = findBoard();

        // The program that has read the board number must not leave anything behind
        hardware.powerUp();
        bmi.getTargetInfo();
        try {
            enableClock();
        } catch (RuntimeException ex) {
            platform.log("without the fast clock: " + ex.getMessage());
        }
        bmi.write32(HI_APP_HOST, PROTOCOL_VERSION);
        bmi.write32(HI_OPTION_FLAG, bmi.read32(HI_OPTION_FLAG) | OPTION_FLAGS);
        bmi.write32(HI_BIG_ENDIAN, 0);
        bmi.write32(HI_FIRMWARE_SWAP, 0);
        bmi.write32(HI_UART_POWER, 0x003E);

        final int address = bmi.read32(HI_BOARD_DATA);
        if (address == 0) {
            throw new RuntimeException("no place for the board data");
        }
        bmi.write(address, board);
        bmi.write32(HI_BOARD_DATA_INITIALIZED, 1);
        bmi.download(LOAD_ADDRESS, files.getOtp());
        final int result = bmi.execute(LOAD_ADDRESS, 0);
        if (result != 0) {
            if (!files.hasFeature(FEATURE_IGNORE_OTP)) {
                throw new RuntimeException("no calibration data, result " + result);
            }
            platform.log("calibration program: result " + result);
        }
        final int start = platform.now();
        bmi.download(LOAD_ADDRESS, files.getFirmware());
        bmi.write32(HI_SERIAL_ENABLE, 0);
        bmi.done();
        platform.log("firmware loaded in " + (platform.now() - start) + " ms");
    }

    /** The card knows its board number, or the computer's maker has given numbers to the card. */
    private Section findBoard() {
        bmi.download(LOAD_ADDRESS, files.getOtp());
        final int result = bmi.execute(LOAD_ADDRESS, GET_BOARD_ID);
        final int id = result >> 10 & 0x1F;
        String name = subsystemName;
        if ((result & 0xFF) == 0 && id != 0) {
            name = "bus=pci,bmi-chip-id=" + (result >> 15 & 3) + ",bmi-board-id=" + id;
        }
        final Section board = files.findBoard(name);
        if (board == null) {
            throw new RuntimeException("board-2.bin has no data for " + name);
        }
        platform.log("board " + name);
        return board;
    }

    /** Without it, loading the firmware takes longer. */
    private void enableClock() {
        final int crystal = bmi.readRegister(RTC_SOC + 0x32C) >> 8 & 7;
        final int divider = CRYSTALS[3 * crystal];
        final int fraction = CRYSTALS[3 * crystal + 1];
        final int settle = CRYSTALS[3 * crystal + 2];
        change(RTC_SOC + 0x2F4, 0x1FFFFF, fraction | 1 << 18);
        change(RTC_WMAC + 0x18, 0x7FF, settle);
        change(RTC_SOC + 0x114, 7, 1);
        bmi.write32(0x00404028, 1);
        change(RTC_WMAC + 0x14, 0, divider | 1 << 18);
        waitForClock();
        change(RTC_WMAC + 0x14, 0x10000, 0);
        waitForClock();
        change(RTC_SOC + 0x20, 3, 1);
        change(RTC_WMAC + 0x14, 0x40000, 0);
        bmi.write32(0x00404020, 1);
        bmi.write32(0x00404024, 176000000);
    }

    private void change(int register, int clear, int set) {
        bmi.writeRegister(register, bmi.readRegister(register) & ~clear | set);
    }

    private void waitForClock() {
        final int start = platform.now();
        while ((bmi.readRegister(RTC_WMAC + 0x244) & 0x20) != 0) {
            if (platform.now() - start > 1000) {
                throw new RuntimeException("the clock does not get stable");
            }
            platform.pause();
        }
    }
}
