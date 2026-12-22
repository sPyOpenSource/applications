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
 * The transport to the running firmware (htc.c): messages to and from endpoints through the copy
 * engines. Commands need credits, which come back when the firmware has room for more.
 */
final class Htc {

    static final int SERVICE_WMI = 0x100;
    static final int SERVICE_HTT = 0x300;

    static final int HEADER = 8;
    private static final int MESSAGE_READY = 1;
    private static final int MESSAGE_CONNECT = 2;
    private static final int MESSAGE_CONNECTED = 3;
    private static final int MESSAGE_SETUP_COMPLETE = 5;
    private static final int FLAG_CREDIT_UPDATE = 1;
    private static final int FLAG_TRAILER = 2;
    private static final int CONNECT_NO_CREDITS = 8;
    private static final int RECORD_CREDITS = 1;
    private static final int TIMEOUT = 5000;
    private static final int ENDPOINTS = 9;
    /** The copy engines with messages for the host */
    private static final int[] RECEIVE_PIPES = {1, 2};
    /** So many messages before the other threads run */
    private static final int BUDGET = 64;

    private final Platform platform;
    private final Hardware hardware;

    private final MessageHandler[] handlers = new MessageHandler[ENDPOINTS];
    private final int[] pipes = new int[ENDPOINTS];
    private final int[] credits = new int[ENDPOINTS];
    private final boolean[] creditFlow = new boolean[ENDPOINTS];
    private final int[] maxLength = new int[ENDPOINTS];
    private final int[] sequence = new int[ENDPOINTS];
    private int totalCredits;
    private int creditSize;

    /** The message that is handled now */
    private final byte[] message = new byte[2048];
    private byte[] control;

    Htc(Hardware hardware) {
        this.hardware = hardware;
        this.platform = hardware.platform;
        maxLength[0] = 256 - HEADER;
    }

    /** Wait until the firmware has started. */
    void start() {
        control = null;
        for (int i = 0; i < RECEIVE_PIPES.length; i++) {
            hardware.getEngine(RECEIVE_PIPES[i]).postAll();
        }
        final byte[] ready = waitForControl("the firmware does not start");
        if (ready.length < 8 || Le.get16(ready, 0) != MESSAGE_READY) {
            throw new RuntimeException("unexpected first message from the firmware");
        }
        totalCredits = Le.get16(ready, 2);
        creditSize = Le.get16(ready, 4);
        if (totalCredits == 0 || creditSize == 0) {
            throw new RuntimeException("the firmware gives no room for commands");
        }
    }

    /** @return the endpoint */
    int connect(int service, int pipe, MessageHandler handler) {
        final boolean flow = service == SERVICE_WMI;
        final byte[] request = new byte[8];
        Le.put16(request, 0, MESSAGE_CONNECT);
        Le.put16(request, 2, service);
        Le.put16(request, 4, flow ? totalCredits << 8 : CONNECT_NO_CREDITS);
        control = null;
        send(0, request, request.length);
        final byte[] response = waitForControl("no answer for service " + Platform.hex(service));
        if (response.length < 8 || Le.get16(response, 0) != MESSAGE_CONNECTED || response[4] != 0) {
            throw new RuntimeException("the firmware has refused service " + Platform.hex(service));
        }
        final int endpoint = response[5] & 0xFF;
        if (endpoint == 0 || endpoint >= ENDPOINTS || Le.get16(response, 6) == 0) {
            throw new RuntimeException("bad endpoint " + endpoint + " for service "
                + Platform.hex(service));
        }
        maxLength[endpoint] = Le.get16(response, 6);
        pipes[endpoint] = pipe;
        creditFlow[endpoint] = flow;
        credits[endpoint] = flow ? totalCredits : 0;
        handlers[endpoint] = handler;
        return endpoint;
    }

    void complete() {
        final byte[] request = new byte[16];
        Le.put16(request, 0, MESSAGE_SETUP_COMPLETE);
        send(0, request, request.length);
    }

    private byte[] waitForControl(String problem) {
        final int start = platform.now();
        while (control == null) {
            poll();
            check(start, TIMEOUT, problem);
            platform.pause();
        }
        return control;
    }

    /** For the log: has the card fetched the messages of an endpoint, and is there room for more? */
    String describe(int endpoint) {
        return credits[endpoint] + " of " + totalCredits + " credits of " + creditSize + " bytes, messages "
            + (hardware.getEngine(pipes[endpoint]).isIdle() ? "fetched" : "not fetched");
    }

    /** @throws RuntimeException if the time is over or the firmware has crashed */
    void check(int start, int timeout, String problem) {
        if (platform.now() - start > timeout) {
            throw new RuntimeException(problem + ", indicator "
                + Platform.hex(hardware.readIndicator()));
        }
        if (!hardware.isAlive()) {
            throw new RuntimeException("the firmware has crashed: " + problem);
        }
    }

    /** Send a message, wait for room before if necessary. */
    void send(int endpoint, byte[] data, int length) {
        final CopyEngine engine = hardware.getEngine(pipes[endpoint]);
        final int total = HEADER + length;
        if (length > maxLength[endpoint]) {
            throw new RuntimeException("a message of " + length + " bytes is too long for endpoint "
                + endpoint);
        }
        final int cost = creditFlow[endpoint] ? (total + creditSize - 1) / creditSize : 0;
        final int start = platform.now();
        while (credits[endpoint] < cost || engine.free() == 0) {
            poll();
            check(start, TIMEOUT, "the firmware takes no more messages");
            platform.pause();
        }
        credits[endpoint] -= cost;
        final Memory buffer = engine.getSendBuffers();
        final int offset = engine.getSendOffset();
        buffer.set8(offset, (byte) endpoint);
        buffer.set8(offset + 1, (byte) (creditFlow[endpoint] ? FLAG_CREDIT_UPDATE : 0));
        buffer.setLittleEndian16(offset + 2, (short) length);
        buffer.set8(offset + 4, (byte) 0);
        buffer.set8(offset + 5, (byte) sequence[endpoint]);
        buffer.setLittleEndian16(offset + 6, (short) 0);
        sequence[endpoint] = sequence[endpoint] + 1 & 0xFF;
        buffer.copyFromByteArray(data, 0, offset + HEADER, length);
        engine.sendBuffer(total, endpoint);
    }

    /**
     * Handle the messages that have come.
     *
     * @return false if there were none
     */
    boolean poll() {
        boolean found = false;
        for (int i = 0; i < RECEIVE_PIPES.length; i++) {
            final CopyEngine engine = hardware.getEngine(RECEIVE_PIPES[i]);
            for (int n = 0; n < BUDGET; n++) {
                final int length = engine.receive();
                if (length == 0) {
                    break;
                }
                found = true;
                final int size = Math.min(length, message.length);
                engine.getReceiveBuffers().copyToByteArray(message, 0, engine.getReceiveOffset(), size);
                engine.release();
                engine.post();
                receive(size);
            }
        }
        return found;
    }

    private void receive(int size) {
        if (size < HEADER) {
            return;
        }
        final int endpoint = message[0] & 0xFF;
        int length = Le.get16(message, 2);
        if (endpoint >= ENDPOINTS || length > size - HEADER) {
            platform.log("bad message from the firmware: endpoint " + endpoint + ", " + length + " of "
                + size + " bytes");
            return;
        }
        if ((message[1] & FLAG_TRAILER) != 0) {
            final int trailer = message[4] & 0xFF;
            if (trailer < 4 || trailer > length) {
                platform.log("bad trailer from the firmware: " + trailer + " of " + length + " bytes");
                return;
            }
            length -= trailer;
            readTrailer(HEADER + length, trailer);
        }
        if (length == 0) {
            return;
        }
        if (endpoint == 0) {
            control = Le.copy(message, HEADER, length);
        } else if (handlers[endpoint] != null) {
            handlers[endpoint].message(message, HEADER, length);
        }
    }

    private void readTrailer(int offset, int length) {
        final int end = offset + length;
        while (end - offset >= 4) {
            final int size = message[offset + 1] & 0xFF;
            final int next = offset + 4 + size;
            if (next > end) {
                return;
            }
            if (message[offset] == RECORD_CREDITS) {
                for (int i = offset + 4; i + 4 <= next; i += 4) {
                    final int endpoint = message[i] & 0xFF;
                    if (endpoint < ENDPOINTS) {
                        credits[endpoint] += message[i + 1] & 0xFF;
                    }
                }
            }
            offset = next;
        }
    }
}
