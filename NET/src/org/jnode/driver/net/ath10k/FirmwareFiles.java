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
 * The two files from linux-firmware (ath10k/QCA6174/hw3.0): firmware-6.bin has the firmware and a
 * program for the calibration data, board-2.bin the board data for many modules (core.c).
 */
final class FirmwareFiles {

    private static final String FIRMWARE_MAGIC = "QCA-ATH10K";
    private static final String BOARD_MAGIC = "QCA-ATH10K-BOARD";

    private static final int IE_FEATURES = 2;
    private static final int IE_FIRMWARE = 3;
    private static final int IE_OTP = 4;
    private static final int IE_WMI_VERSION = 5;
    private static final int IE_HTT_VERSION = 6;
    private static final int VERSION_WMI_TLV = 4;
    private static final int VERSION_HTT_TLV = 3;

    private static final int IE_BOARD = 0;
    private static final int IE_BOARD_NAME = 0;
    private static final int IE_BOARD_DATA = 1;

    private final Memory board;
    private final int boardLength;
    private Section otp;
    private Section firmware;
    private int features;

    /** @throws RuntimeException if one of the files is damaged or for another chip */
    FirmwareFiles(Memory file, int length, Memory board, int boardLength) {
        this.board = board;
        this.boardLength = boardLength;
        int position = checkMagic(file, length, FIRMWARE_MAGIC);
        int wmi = 0;
        int htt = 0;
        while (position <= length - 8) {
            final int id = file.getLittleEndian32(position);
            final int size = file.getLittleEndian32(position + 4);
            position += 8;
            checkSize(position, size, length);
            if (id == IE_OTP) {
                otp = new Section(file, position, size);
            } else if (id == IE_FIRMWARE) {
                firmware = new Section(file, position, size);
            } else if (id == IE_FEATURES && size > 0) {
                features = file.get8(position) & 0xFF;
            } else if (id == IE_WMI_VERSION && size >= 4) {
                wmi = file.getLittleEndian32(position);
            } else if (id == IE_HTT_VERSION && size >= 4) {
                htt = file.getLittleEndian32(position);
            }
            position += size + 3 & ~3;
        }
        if (otp == null || firmware == null) {
            throw new RuntimeException("the firmware file is not complete");
        }
        if (wmi != VERSION_WMI_TLV || htt != VERSION_HTT_TLV) {
            throw new RuntimeException("the firmware file is not for QCA6174: interfaces " + wmi
                + ", " + htt);
        }
        checkMagic(board, boardLength, BOARD_MAGIC);
    }

    private static int checkMagic(Memory file, int length, String magic) {
        boolean same = length > magic.length() + 4;
        for (int i = 0; same && i <= magic.length(); i++) {
            same = file.get8(i) == (i < magic.length() ? magic.charAt(i) : 0);
        }
        if (!same) {
            throw new RuntimeException("not a file that starts with " + magic);
        }
        return magic.length() + 1 + 3 & ~3;
    }

    private static void checkSize(int position, int size, int length) {
        if (size < 0 || size > length - position) {
            throw new RuntimeException("a firmware file is damaged or cut off at " + position);
        }
    }

    Section getOtp() {
        return otp;
    }

    Section getFirmware() {
        return firmware;
    }

    boolean hasFeature(int bit) {
        return (features >> bit & 1) != 0;
    }

    /** @return the board data with this name, null if there is none */
    Section findBoard(String name) {
        int position = BOARD_MAGIC.length() + 1 + 3 & ~3;
        while (position <= boardLength - 8) {
            final int id = board.getLittleEndian32(position);
            final int size = board.getLittleEndian32(position + 4);
            position += 8;
            checkSize(position, size, boardLength);
            if (id == IE_BOARD) {
                final Section found = findInEntry(position, position + size, name);
                if (found != null) {
                    return found;
                }
            }
            position += size + 3 & ~3;
        }
        return null;
    }

    private Section findInEntry(int start, int end, String name) {
        int position = start;
        boolean matches = false;
        while (position <= end - 8) {
            final int id = board.getLittleEndian32(position);
            final int size = board.getLittleEndian32(position + 4);
            position += 8;
            checkSize(position, size, end);
            if (id == IE_BOARD_NAME) {
                matches |= isName(position, size, name);
            } else if (id == IE_BOARD_DATA && matches) {
                return new Section(board, position, size);
            }
            position += size + 3 & ~3;
        }
        return null;
    }

    private boolean isName(int position, int size, String name) {
        if (size != name.length()) {
            return false;
        }
        for (int i = 0; i < size; i++) {
            if (board.get8(position + i) != name.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
