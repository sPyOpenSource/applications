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
 * The way into a network as a client: look for it, authenticate, associate, exchange the keys. What
 * mac80211 and wpa_supplicant do in Linux, only for WPA2 with a password, on 20 MHz channels.
 */
final class Station extends FrameReceiver {

    private static final int TRIES = 3;
    private static final int ANSWER_TIMEOUT = 500;
    private static final int KEYS_TIMEOUT = 8000;
    private static final int HEADER = Htt.WIFI_HEADER;

    /** In units of 500 kbit/s; the first four are not for 5 GHz */
    private static final int[] RATES = {2, 4, 11, 22, 12, 18, 24, 36, 48, 72, 96, 108};
    private static final int LOW_RATES = 4;

    private final Platform platform;
    private final FrameReceiver network;
    private Wmi wmi;
    private Htt htt;
    private byte[] ssid;
    private byte[] pmk;
    private byte[] address;

    private boolean scanning;
    private AccessPoint best;
    private String bestProblem;
    private int seen;
    private String problem;

    private static final int MAX_NETWORKS = 40;
    /** All networks in the neighbourhood, null if this is not wanted */
    private AccessPoint[] found;
    private byte[][] foundNames;
    private int foundCount;

    /** The access point of the network, null if not joined */
    private AccessPoint current;
    private boolean started;
    private boolean peer;
    private boolean up;
    /** The keys are installed, data can go. */
    private boolean authorized;
    private WpaSupplicant supplicant;
    /** The last answer to an authentication or association request */
    private byte[] answer;
    private String lost;

    private final byte[][] eapol = new byte[8][];
    private final boolean[] eapolEncrypted = new boolean[eapol.length];
    private int eapolCount;
    /** All EAPOL frames received while joining, for diagnostics */
    private int eapolReceived;

    /** @param network gets the received frames */
    Station(Platform platform, FrameReceiver network) {
        this.platform = platform;
        this.network = network;
    }

    /** For the next join(), not while a network is joined */
    void setNetwork(byte[] ssid, byte[] pmk) {
        this.ssid = ssid;
        this.pmk = pmk;
    }

    void setCard(Wmi wmi, Htt htt) {
        this.wmi = wmi;
        this.htt = htt;
        current = null;
        started = false;
        peer = false;
        up = false;
        authorized = false;
        supplicant = null;
        eapolCount = 0;
        eapolReceived = 0;
        scanning = false;
        found = null;
    }

    // ---------------------------------------------------------------- look for networks

    /**
     * Look for all networks, also while one is joined.
     *
     * @return see NetworkControl.getNetworks()
     */
    String findNetworks() {
        foundNames = new byte[MAX_NETWORKS][];
        foundCount = 0;
        found = new AccessPoint[MAX_NETWORKS];
        // A probe request without a name is for all
        wmi.scan(new byte[0], createScanElements());
        final AccessPoint[] all = found;
        found = null;
        final StringBuffer s = new StringBuffer();
        for (int n = 0; n < foundCount; n++) {
            int strongest = -1;
            for (int i = 0; i < foundCount; i++) {
                if (all[i] != null && (strongest < 0 || all[i].signal > all[strongest].signal)) {
                    strongest = i;
                }
            }
            final String reason = all[strongest].getProblem();
            s.append(all[strongest].signal).append('\t').append(reason == null ? "" : reason).append('\t');
            final byte[] name = foundNames[strongest];
            for (int i = 0; i < name.length; i++) {
                s.append((char) (name[i] & 0xFF));
            }
            s.append('\n');
            all[strongest] = null;
        }
        return s.toString();
    }

    private void addNetwork(byte[] name, AccessPoint ap) {
        // Hidden networks have no name, or zeros; a list of lines has no place for control characters
        for (int i = 0; i < name.length; i++) {
            if ((name[i] & 0xFF) < ' ') {
                return;
            }
        }
        if (name.length == 0 || name.length > 32) {
            return;
        }
        for (int i = 0; i < foundCount; i++) {
            if (foundNames[i].length == name.length && Le.equal(foundNames[i], 0, name, 0, name.length)) {
                // The best one that can be used counts
                final boolean usable = ap.getProblem() == null;
                final boolean before = found[i].getProblem() == null;
                if (usable != before ? usable : ap.signal > found[i].signal) {
                    found[i] = ap;
                }
                return;
            }
        }
        if (foundCount < MAX_NETWORKS) {
            found[foundCount] = ap;
            foundNames[foundCount] = name;
            foundCount++;
        }
    }

    @Override
    void whileScanning() {
        handleKeyMessages();
    }

    /** The access point, null if not joined */
    AccessPoint getAccessPoint() {
        return current;
    }

    /** Why join() has failed */
    String getProblem() {
        return problem;
    }

    // ---------------------------------------------------------------- join

    /** @return false if the network was not found or refuses this computer; the log says why */
    boolean join() {
        address = wmi.getAddress();
        best = null;
        bestProblem = null;
        seen = 0;
        scanning = true;
        wmi.scan(ssid, createScanElements());
        scanning = false;
        if (best == null) {
            problem = bestProblem != null ? bestProblem : "the network was not found";
            platform.log(bestProblem != null ? "the network cannot be used: " + bestProblem
                : "the network was not found (" + seen + " signals of other networks)");
            return false;
        }
        final AccessPoint ap = best;
        platform.log("network found, channel " + ap.channel + ", " + ap.signal + " dBm"
            + (ap.hasHt() ? ", 802.11n" : ""));
        current = ap;
        lost = null;
        wmi.clearLost();
        eapolCount = 0;
        supplicant = new WpaSupplicant(pmk, ap.bssid, address, ap.rsn);
        problem = connect(ap);
        if (problem != null) {
            platform.log("not joined: " + problem);
            leave(true);
            return false;
        }
        platform.log("joined");
        return true;
    }

    /** @return the problem, null for success */
    private String connect(AccessPoint ap) {
        wmi.startDevice(Channel.toFrequency(ap.channel), getMode(ap), ap.beaconInterval, ap.dtim);
        started = true;
        htt.setNetwork(Wmi.VDEV, ap.bssid, address, ap.wmm != null);
        wmi.createPeer(ap.bssid);
        peer = true;
        if (ap.wmm != null) {
            wmi.send(WmiCommands.VDEV_SET_WMM, WmiCommands.setWmm(Wmi.VDEV, getWmm(ap.wmm)));
        }
        wmi.setDevice(WmiCommands.VDEV_BEACON_INTERVAL, ap.beaconInterval);
        final boolean shortSlot = !ap.isLow() || (ap.capabilities & AccessPoint.CAPABILITY_SHORT_SLOT) != 0;
        wmi.setDevice(WmiCommands.VDEV_SLOT_TIME, shortSlot ? 2 : 1);
        wmi.setDevice(WmiCommands.VDEV_PREAMBLE,
            (ap.capabilities & AccessPoint.CAPABILITY_SHORT_PREAMBLE) != 0 ? 2 : 1);
        wmi.setDevice(WmiCommands.VDEV_PROTECTION, ap.protection ? 1 : 0);

        // Open system authentication: algorithm 0, step 1
        final byte[] request = new byte[HEADER + 6];
        putHeader(request, 0xB0);
        Le.put16(request, HEADER + 2, 1);
        String problem = exchange(request, request.length, 0xB0, "authentication");
        if (problem != null) {
            return problem;
        }
        if (answer.length < HEADER + 6 || Le.get16(answer, HEADER) != 0 || Le.get16(answer, HEADER + 2) != 2) {
            return "strange answer to the authentication";
        }
        if (Le.get16(answer, HEADER + 4) != 0) {
            return "authentication refused, status " + Le.get16(answer, HEADER + 4);
        }

        final byte[] association = createAssociationRequest(ap);
        problem = exchange(association, association.length, 0x10, "association");
        if (problem != null) {
            return problem;
        }
        if (answer.length < HEADER + 6) {
            return "strange answer to the association";
        }
        if (Le.get16(answer, HEADER + 2) != 0) {
            return "association refused, status " + Le.get16(answer, HEADER + 2);
        }
        associate(ap, Le.get16(answer, HEADER), Le.get16(answer, HEADER + 4) & 0x3FFF);
        up = true;

        final int start = platform.now();
        platform.log("waiting for the key exchange (" + KEYS_TIMEOUT + " ms timeout)...");
        while (!isAuthorized()) {
            if (getLost() != null) {
                return getLost() + (supplicant.isWaitingForConfirmation() ? "; is the password right?" : "");
            }
            if (supplicant.hasFailed()) {
                return supplicant.getProblem();
            }
            if (platform.now() - start > KEYS_TIMEOUT) {
                problem = supplicant.getProblem();
                platform.log("key exchange timed out after " + (platform.now() - start) + " ms"
                    + ", eapol received=" + eapolReceived + ", queued=" + eapolCount
                    + ", problem=" + (problem == null ? "none" : problem)
                    + ", waiting=" + supplicant.isWaitingForConfirmation()
                    + ", done=" + supplicant.isDone()
                    + ", authorized=" + authorized + ", " + htt.describeRx());
                return supplicant.isWaitingForConfirmation()
                    ? "the access point does not accept the key; is the password right?"
                    : "the access point does not send its key message";
            }
            step();
        }
        return null;
    }

    boolean isAuthorized() {
        return authorized;
    }

    /** Handle what has come; let the other threads run. */
    private void step() {
        wmi.step(platform.now(), 1000, "key exchange");
        handleKeyMessages();
    }

    /** Send a request until the answer comes. */
    private String exchange(byte[] frame, int length, int answerType, String name) {
        for (int i = 0; i < TRIES; i++) {
            answer = null;
            Le.put16(frame, 22, i + 1 << 4);
            wmi.sendManagement(frame, length);
            final int start = platform.now();
            while (platform.now() - start < ANSWER_TIMEOUT) {
                wmi.step(start, 10 * ANSWER_TIMEOUT, name);
                if (answer != null && (answer[0] & 0xFF) == answerType) {
                    return null;
                }
                if (getLost() != null) {
                    return name + ": " + getLost();
                }
            }
        }
        return "no answer to the " + name + " (last request: status " + wmi.getManagementStatus() + ")";
    }

    private static int getMode(AccessPoint ap) {
        if (ap.isLow()) {
            return ap.hasHt() ? WmiCommands.MODE_11NG_HT20 : WmiCommands.MODE_11G;
        }
        return ap.hasHt() ? WmiCommands.MODE_11NA_HT20 : WmiCommands.MODE_11A;
    }

    /** From the element of the access point: contention window, waiting time and duration */
    static int[] getWmm(byte[] element) {
        final int[] result = new int[4 * 5];
        for (int i = 0; i < 4; i++) {
            final int offset = 8 + 4 * i;
            // Best effort, background, video, voice: the number is in the element
            final int queue = element[offset] >> 5 & 3;
            result[5 * queue] = (1 << (element[offset + 1] & 0x0F)) - 1;
            result[5 * queue + 1] = (1 << (element[offset + 1] >> 4 & 0x0F)) - 1;
            result[5 * queue + 2] = element[offset] & 0x0F;
            result[5 * queue + 3] = Le.get16(element, offset + 2) * 32;
        }
        return result;
    }

    // ---------------------------------------------------------------- frames

    private void putHeader(byte[] frame, int type) {
        frame[0] = (byte) type;
        System.arraycopy(current.bssid, 0, frame, 4, 6);
        System.arraycopy(address, 0, frame, 10, 6);
        System.arraycopy(current.bssid, 0, frame, 16, 6);
    }

    /** All rates of this computer, in one or two elements */
    private static int putRates(byte[] b, int position, boolean low) {
        final int first = low ? 0 : LOW_RATES;
        final int count = RATES.length - first;
        b[position] = 1;
        b[position + 1] = 8;
        for (int i = 0; i < 8; i++) {
            b[position + 2 + i] = (byte) RATES[first + i];
        }
        position += 10;
        if (count > 8) {
            b[position] = 50;
            b[position + 1] = (byte) (count - 8);
            for (int i = 8; i < count; i++) {
                b[position + 2 + i - 8] = (byte) RATES[first + i];
            }
            position += 2 + count - 8;
        }
        return position;
    }

    /** Frames of 20 MHz, all antennas always on */
    private int getHtCapabilities() {
        return 0x0C | ((wmi.htCapabilities & 2) != 0 ? 0x20 : 0);
    }

    private int putHt(byte[] b, int position) {
        b[position] = 45;
        b[position + 1] = 26;
        Le.put16(b, position + 2, getHtCapabilities());
        b[position + 4] = 0x03 | 6 << 2; // blocks of 64 kB, 8 us between frames
        b[position + 5] = (byte) 0xFF;
        b[position + 6] = (byte) (wmi.streams > 1 ? 0xFF : 0);
        b[position + 17] = 1;
        return position + 28;
    }

    private byte[] createScanElements() {
        final byte[] elements = new byte[16 + 28];
        final int length = putHt(elements, putRates(elements, 0, true));
        return Le.copy(elements, 0, length);
    }

    private byte[] createAssociationRequest(AccessPoint ap) {
        final byte[] b = new byte[256];
        final boolean spectrum = (ap.capabilities & AccessPoint.CAPABILITY_SPECTRUM) != 0 && !ap.isLow();
        putHeader(b, 0x00);
        Le.put16(b, HEADER, AccessPoint.CAPABILITY_ESS | AccessPoint.CAPABILITY_PRIVACY
            | (ap.isLow() ? AccessPoint.CAPABILITY_SHORT_PREAMBLE | AccessPoint.CAPABILITY_SHORT_SLOT : 0)
            | (spectrum ? AccessPoint.CAPABILITY_SPECTRUM : 0));
        Le.put16(b, HEADER + 2, 5);
        int n = HEADER + 4;
        b[n + 1] = (byte) ssid.length;
        System.arraycopy(ssid, 0, b, n + 2, ssid.length);
        n = putRates(b, n + 2 + ssid.length, ap.isLow());
        if (spectrum) {
            // Lowest and highest power in dBm, and the channels: first, count
            final byte[] elements = {33, 2, 0, (byte) (Channel.MAX_POWER / 2),
                36, 6, 36, 8, 100, 12, (byte) 149, 5};
            System.arraycopy(elements, 0, b, n, elements.length);
            n += elements.length;
        }
        System.arraycopy(WpaSupplicant.RSN_ELEMENT, 0, b, n, WpaSupplicant.RSN_ELEMENT.length);
        n += WpaSupplicant.RSN_ELEMENT.length;
        if (ap.hasHt()) {
            n = putHt(b, n);
        }
        if (ap.wmm != null) {
            final byte[] wmm = {(byte) 221, 7, 0x00, 0x50, (byte) 0xF2, 2, 0, 1, 0};
            System.arraycopy(wmm, 0, b, n, wmm.length);
            n += wmm.length;
        }
        return Le.copy(b, 0, n);
    }

    /** Tell the firmware what the access point can do. */
    private void associate(AccessPoint ap, int capabilities, int associationId) {
        final byte[] rates = new byte[RATES.length];
        int count = 0;
        for (int i = ap.isLow() ? 0 : LOW_RATES; i < RATES.length; i++) {
            for (int k = 0; k < ap.rates.length; k++) {
                if ((ap.rates[k] & 0x7F) == RATES[i]) {
                    // Rates of 802.11b are marked
                    rates[count++] = (byte) (RATES[i] | (i < LOW_RATES ? 0x80 : 0));
                    break;
                }
            }
        }
        int flags = WmiCommands.PEER_AUTH | WmiCommands.PEER_NEED_4_WAY;
        if (ap.wmm != null) {
            flags |= WmiCommands.PEER_QOS;
        }
        int htCapabilities = 0;
        int maxAmpdu = 0;
        int density = 0;
        int rateFlags = 0;
        int streams = 1;
        byte[] htRates = null;
        if (ap.hasHt()) {
            flags |= WmiCommands.PEER_HT;
            final int own = getHtCapabilities();
            htCapabilities = Le.get16(ap.ht, 0) & own;
            maxAmpdu = (1 << 13 + (ap.ht[2] & 3)) - 1;
            density = getDensity(ap.ht[2] >> 2 & 7);
            rateFlags = WmiCommands.RATE_HT | ((htCapabilities & 0x20) != 0 ? WmiCommands.RATE_SHORT_GUARD : 0);
            htRates = getHtRates(ap.ht, wmi.streams);
            if (htRates[htRates.length - 1] >= 8) {
                streams = 2;
                rateFlags |= WmiCommands.RATE_TWO_STREAMS;
            }
        }
        wmi.send(WmiCommands.PEER_ASSOC, WmiCommands.associatePeer(Wmi.VDEV, ap.bssid, associationId, flags,
            capabilities, htCapabilities, maxAmpdu, density, rateFlags, streams, getMode(ap),
            Le.copy(rates, 0, count), htRates));
        if (ap.hasHt()) {
            wmi.setPeer(ap.bssid, WmiCommands.PEER_SMPS, 0);
        }
        wmi.send(WmiCommands.VDEV_UP, WmiCommands.deviceUp(Wmi.VDEV, associationId, ap.bssid));
        // Some firmware saves power wrongly without this
        wmi.setPeer(ap.bssid, WmiCommands.PEER_DUMMY, 1);
    }

    /** The time between frames, in us */
    static int getDensity(int code) {
        return code == 0 ? 0 : code <= 3 ? 1 : 1 << code - 3;
    }

    /** The firmware stops if this list is empty; the first eight rates are mandatory. */
    static byte[] getHtRates(byte[] element, int streams) {
        final byte[] all = new byte[16];
        int count = 0;
        for (int i = 0; i < 8 * streams; i++) {
            if ((element[3 + i / 8] >> i % 8 & 1) != 0) {
                all[count++] = (byte) i;
            }
        }
        if (count == 0) {
            for (count = 0; count < 8; count++) {
                all[count] = (byte) count;
            }
        }
        return Le.copy(all, 0, count);
    }

    // ---------------------------------------------------------------- keys

    /** Handle the messages about keys, also later when the access point changes the group key. */
    void handleKeyMessages() {
        while (eapolCount > 0 && supplicant != null && up) {
            final byte[] message = eapol[0];
            final boolean encrypted = eapolEncrypted[0];
            eapolCount--;
            for (int i = 0; i < eapolCount; i++) {
                eapol[i] = eapol[i + 1];
                eapolEncrypted[i] = eapolEncrypted[i + 1];
            }
            platform.log("key exchange: processing message (encrypted=" + encrypted + ")");
            supplicant.receive(message);
            final String problem = supplicant.getProblem();
            if (problem != null) {
                platform.log("key exchange: " + problem);
                continue;
            }
            if (supplicant.getReply() != null) {
                platform.log("key exchange: sending reply");
                final int slot = htt.sendEapol(supplicant.getReply(), encrypted);
                if (supplicant.getPairwiseKey() != null) {
                    // The access point must get the last message without encryption
                    final int start = platform.now();
                    while (htt.getResult(slot) < 0 && platform.now() - start < 200) {
                        wmi.step(start, 1000, "key exchange");
                    }
                }
            }
            if (supplicant.getPairwiseKey() != null) {
                platform.log("key exchange: pairwise key installed");
                wmi.installKey(current.bssid, 0, false, supplicant.getPairwiseKey());
            }
            if (supplicant.getGroupKey() != null) {
                platform.log("key exchange: group key installed");
                wmi.installKey(current.bssid, supplicant.getGroupIndex(), true, supplicant.getGroupKey());
            }
            if (supplicant.isDone() && !authorized) {
                platform.log("key exchange: done, authorizing peer");
                wmi.setPeer(current.bssid, WmiCommands.PEER_AUTHORIZE, 1);
                wmi.barrier();
                htt.setEncrypted(true);
                authorized = true;
            }
        }
    }

    // ---------------------------------------------------------------- leave

    /** Why the network is lost, null as long as it is there */
    String getLost() {
        return lost != null ? lost : wmi.getLost();
    }

    /** @param tell say goodbye to the access point */
    void leave(boolean tell) {
        authorized = false;
        htt.setEncrypted(false);
        if (current == null) {
            return;
        }
        if (tell && peer && lost == null) {
            final byte[] frame = new byte[HEADER + 2];
            putHeader(frame, 0xC0);
            Le.put16(frame, HEADER, 3);
            wmi.sendManagement(frame, frame.length);
            final int start = platform.now();
            while (platform.now() - start < 50) {
                wmi.step(start, 1000, "leave");
            }
        }
        if (up) {
            up = false;
            wmi.send(WmiCommands.VDEV_DOWN, WmiCommands.deviceDown(Wmi.VDEV));
        }
        if (peer) {
            peer = false;
            wmi.deletePeer(current.bssid);
        }
        if (started) {
            started = false;
            wmi.stopDevice();
        }
        supplicant = null;
        eapolCount = 0;
        current = null;
    }

    // ---------------------------------------------------------------- received

    void receiveFrame(byte[] header, int type, Memory buffer, int offset, int length) {
        network.receiveFrame(header, type, buffer, offset, length);
    }

    void receiveEapol(byte[] message, boolean encrypted) {
        eapolReceived++;
        if (eapolCount < eapol.length) {
            eapol[eapolCount] = message;
            eapolEncrypted[eapolCount] = encrypted;
            eapolCount++;
        }
    }

    void receiveManagement(byte[] data, int offset, int length, int channel, int signal) {
        if (found != null) {
            final byte[] name = AccessPoint.getName(data, offset, length);
            if (name != null) {
                addNetwork(name, new AccessPoint(data, offset, length, channel, signal));
            }
        }
        if (scanning) {
            if (AccessPoint.hasName(data, offset, length, ssid)) {
                final AccessPoint ap = new AccessPoint(data, offset, length, channel, signal);
                final String problem = ap.leaving ? "it changes its channel" : ap.getProblem();
                if (problem != null) {
                    bestProblem = problem;
                } else if (best == null || ap.signal > best.signal) {
                    best = ap;
                }
            } else {
                seen++;
            }
            return;
        }
        if (current == null || !Le.equal(data, offset + 16, current.bssid, 0, 6)
            || !Le.equal(data, offset + 10, current.bssid, 0, 6)) {
            return;
        }
        final int type = data[offset] & 0xFF;
        if (type == 0x80) {
            if (up && AccessPoint.hasName(data, offset, length, ssid)
                && new AccessPoint(data, offset, length, channel, signal).leaving) {
                lost = "the access point changes its channel";
            }
            return;
        }
        final boolean toAll = (data[offset + 4] & 1) != 0;
        if (!toAll && !Le.equal(data, offset + 4, address, 0, 6)) {
            return;
        }
        if (type == 0xC0 || type == 0xA0) {
            final int reason = length >= HEADER + 2 ? Le.get16(data, offset + HEADER) : 0;
            lost = "the access point has ended the connection, reason " + reason;
        } else if (type == 0xD0) {
            // Spectrum management: change of the channel
            if (length >= HEADER + 2 && data[offset + HEADER] == 0 && data[offset + HEADER + 1] == 4) {
                lost = "the access point changes its channel";
            }
        } else if (!toAll && (type == 0xB0 || type == 0x10) && (data[offset + 1] & 0x40) == 0) {
            answer = Le.copy(data, offset, length);
        }
    }
}
