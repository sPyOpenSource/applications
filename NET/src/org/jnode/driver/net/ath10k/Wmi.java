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

/** Commands to the firmware and its events (wmi.c, wmi-tlv.c, mac.c) */
final class Wmi extends MessageHandler {

    // Events
    private static final int SERVICE_READY = 0x0001;
    private static final int READY = 0x0002;
    private static final int SCAN = 0x3001;
    private static final int VDEV_STARTED = 0x5001;
    private static final int VDEV_STOPPED = 0x5002;
    private static final int PEER_KICKOUT = 0x6001;
    private static final int MGMT_RX = 0x7001;
    private static final int MGMT_TX_COMPLETE = 0x7006;
    private static final int MGMT_TX_BUNDLE = 0x7007;
    private static final int ROAM = 0xB001;
    private static final int ECHO = 0x1D001;

    private static final int TAG_SERVICE_READY = 32;
    private static final int TAG_REG_CAPABILITIES = 33;
    private static final int TAG_MEMORY_REQUEST = 34;
    private static final int TAG_READY = 35;
    private static final int TAG_SCAN = 36;
    private static final int TAG_VDEV_STARTED = 40;
    private static final int TAG_MGMT_RX = 44;
    private static final int TAG_ROAM = 48;
    private static final int TAG_MGMT_TX_COMPLETE = 423;

    // Services
    private static final int SERVICE_KEEP_ALIVE = 29;
    private static final int SERVICE_BURST = 37;
    private static final int SERVICE_FULL_REORDER = 65;
    private static final int SERVICE_MGMT_TX = 76;

    private static final int SCAN_STARTED = 0x01;
    private static final int SCAN_COMPLETED = 0x02;
    private static final int SCAN_FAILED = 0x40;
    private static final int ROAM_BEACON_MISS = 2;
    /** Checksum, decryption, unknown key */
    private static final int RX_ERRORS = 0x01 | 0x08 | 0x20;
    private static final int NOISE = -95;
    private static final int MAX_MEMORY_REQUESTS = 16;
    private static final int TIMEOUT = 5000;
    private static final int MGMT_SIZE = 1024;

    static final int VDEV = 0;

    private final Platform platform;
    private final Htc htc;
    private final Htt htt;
    private final FrameReceiver receiver;
    private int endpoint;

    // What the firmware tells about itself and the card
    private boolean serviceReady;
    /** For the log */
    private int events;
    private int lastEvent;
    private String memory = "";
    private boolean interfaceKnown;
    private int[] services;
    private int[] memoryRequests;
    int firmwareVersion;
    int streams;
    int htCapabilities;
    private int regdomain;
    private int[] range = new int[4];
    private boolean ready;
    private int readyStatus;
    private final byte[] address = new byte[6];
    /** Memory that belongs to the firmware as long as it runs */
    private Memory[] chunks;

    private boolean scanStarted;
    private boolean scanEnded;
    private boolean scanFailed;
    private boolean started;
    private int startStatus;
    private boolean stopped;
    private int echo;
    private int nextEcho;
    /** Why the network is lost, null as long as it is there */
    private String lost;

    private final Memory mgmtBuffers;
    private static final int MGMT_SLOTS = 8;
    private final int[] mgmtStatus = new int[MGMT_SLOTS];
    private int nextMgmt;

    Wmi(Platform platform, Htc htc, Htt htt, FrameReceiver receiver) {
        this.platform = platform;
        this.htc = htc;
        this.htt = htt;
        this.receiver = receiver;
        mgmtBuffers = platform.allocate(MGMT_SLOTS * MGMT_SIZE, 64);
    }

    // ---------------------------------------------------------------- start

    void connect() {
        endpoint = htc.connect(Htc.SERVICE_WMI, 3, this);
    }

    /** From the first event to the point where the firmware takes commands */
    void start(boolean initialize) {
        if (!initialize) {
            final int start = platform.now();
            while (!serviceReady) {
                step(start, TIMEOUT, "the firmware does not tell what it can do");
            }
            if (!interfaceKnown || services == null || memoryRequests == null) {
                throw new RuntimeException("the firmware has another interface than expected");
            }
            return;
        }
        if (!hasService(SERVICE_FULL_REORDER)) {
            throw new RuntimeException("the firmware does not put received frames in order");
        }
        final int count = memoryRequests.length / 4;
        final int[] description = new int[3 * count];
        chunks = new Memory[count];
        for (int i = 0; i < count; i++) {
            final int units = WmiCommands.getUnits(memoryRequests[4 * i + 2], memoryRequests[4 * i + 3]);
            final int unit = memoryRequests[4 * i + 1] + 3 & ~3;
            if (unit <= 0 || unit > 0x100000 || units <= 0 || units > 0x1000 || unit * units > 0x800000) {
                throw new RuntimeException("the firmware wants " + units + " times " + unit
                    + " bytes of memory");
            }
            chunks[i] = platform.allocate(unit * units, 4096);
            memory += " " + units + "*" + unit;
            description[3 * i] = memoryRequests[4 * i];
            description[3 * i + 1] = chunks[i].getStartAddress();
            description[3 * i + 2] = unit * units;
        }
        send(WmiCommands.INIT, WmiCommands.init(description, true));
        final int start = platform.now();
        while (!ready) {
            step(start, TIMEOUT, "the firmware does not get ready");
        }
        if (readyStatus != 0) {
            throw new RuntimeException("the firmware does not accept its settings: " + readyStatus);
        }
        send(WmiCommands.SET_BASE_ADDRESS, WmiCommands.setBaseAddress(address));
        // A device that is created and deleted sets the filter for received frames
        send(WmiCommands.VDEV_CREATE, WmiCommands.createDevice(VDEV, address));
        send(WmiCommands.VDEV_DELETE, WmiCommands.deleteDevice(VDEV));
        barrier();
    }

    /** What holds for all networks, after the data path has started */
    void configure() {
        setCard(WmiCommands.PDEV_PMF_QOS, 1);
        setCard(WmiCommands.PDEV_DYNAMIC_BANDWIDTH, 1);
        if (hasService(SERVICE_BURST)) {
            setCard(WmiCommands.PDEV_BURST, 0);
        }
        setCard(WmiCommands.PDEV_IDLE_POWER_SAVE, 1);
        setCard(WmiCommands.PDEV_TX_ANTENNAS, (1 << streams) - 1);
        setCard(WmiCommands.PDEV_RX_ANTENNAS, (1 << streams) - 1);
        setCard(WmiCommands.PDEV_ARP_AC, 0);
        setCard(WmiCommands.PDEV_ANI, 1);
        // Without a country, the card's own regulatory domain; a country code means the world
        final int domain = (regdomain & 0x8000) != 0 ? 0x64 : regdomain & ~0x4000;
        send(WmiCommands.SET_REGDOMAIN, WmiCommands.setRegdomain(domain, (domain & 0xFFF0) == 0x60 ? 0xFF : 0x30));
        send(WmiCommands.SCAN_CHANNELS, WmiCommands.scanChannels(getChannels(), Channel.MAX_POWER));

        send(WmiCommands.VDEV_CREATE, WmiCommands.createDevice(VDEV, address));
        if (hasService(SERVICE_KEEP_ALIVE)) {
            send(WmiCommands.STA_KEEPALIVE, WmiCommands.setKeepAlive(VDEV, 0));
        }
        setDevice(WmiCommands.VDEV_STREAMS, streams);
        setPowerSave(WmiCommands.PS_RX_WAKE_POLICY, 0);
        setPowerSave(WmiCommands.PS_TX_WAKE_THRESHOLD, 1);
        setPowerSave(WmiCommands.PS_POLL_COUNT, 0);
        send(WmiCommands.STA_PS_MODE, WmiCommands.setPowerSave(VDEV, 0));
        setDevice(WmiCommands.VDEV_RTS_THRESHOLD, 0xFFFFFFFF);
        setCard(WmiCommands.PDEV_TX_POWER_2G, Channel.MAX_POWER);
        setCard(WmiCommands.PDEV_TX_POWER_5G, Channel.MAX_POWER);
        barrier();
    }

    byte[] getAddress() {
        return address;
    }

    boolean hasService(int id) {
        // Only four services in each word
        return id < 4 * services.length && (services[id >> 2] >> (id & 3) & 1) != 0;
    }

    /** The channels that are allowed and that the card has */
    private Channel[] getChannels() {
        final Channel[] all = Channel.getAll();
        int count = 0;
        for (int i = 0; i < all.length; i++) {
            if (isInRange(all[i])) {
                all[count++] = all[i];
            }
        }
        final Channel[] result = new Channel[count];
        System.arraycopy(all, 0, result, 0, count);
        return result;
    }

    private boolean isInRange(Channel channel) {
        final int low = channel.isLow() ? range[0] : range[2];
        final int high = channel.isLow() ? range[1] : range[3];
        return high == 0 || channel.frequency >= low && channel.frequency <= high;
    }

    // ---------------------------------------------------------------- commands

    void send(int command, TlvWriter content) {
        final byte[] message = new byte[4 + content.getLength()];
        Le.put32(message, 0, command);
        System.arraycopy(content.getData(), 0, message, 4, content.getLength());
        htc.send(endpoint, message, message.length);
    }

    private void setCard(int id, int value) {
        send(WmiCommands.PDEV_SET_PARAM, WmiCommands.setCardParameter(id, value));
    }

    void setDevice(int id, int value) {
        send(WmiCommands.VDEV_SET_PARAM, WmiCommands.setDeviceParameter(VDEV, id, value));
    }

    private void setPowerSave(int id, int value) {
        send(WmiCommands.STA_PS_PARAM, WmiCommands.setPowerSaveParameter(VDEV, id, value));
    }

    /** Handle events, look for problems, and let the other threads run. */
    void step(int start, int timeout, String problem) {
        poll();
        htc.check(start, timeout, problem);
        platform.pause();
    }

    boolean poll() {
        // Both, also if the first one has found something
        final boolean received = htc.poll();
        return htt.poll() | received;
    }

    /** Wait until the firmware has handled all commands. */
    void barrier() {
        final int value = ++nextEcho;
        send(WmiCommands.ECHO, WmiCommands.echo(value));
        final int start = platform.now();
        while (echo != value) {
            step(start, TIMEOUT, "the firmware does not finish its commands");
        }
    }

    /** Look for a network on all channels. The receiver gets the answers and the beacons. */
    void scan(byte[] ssid, byte[] elements) {
        scanStarted = false;
        scanEnded = false;
        scanFailed = false;
        final Channel[] channels = getChannels();
        final int[] frequencies = new int[channels.length];
        for (int i = 0; i < channels.length; i++) {
            frequencies[i] = channels[i].frequency;
        }
        send(WmiCommands.START_SCAN, WmiCommands.startScan(VDEV, frequencies, ssid, elements));
        final int start = platform.now();
        while (!scanEnded) {
            if (platform.now() - start > (scanStarted ? 25000 : 2000)) {
                platform.log("the scan does not " + (scanStarted ? "end" : "start") + ", stopped");
                send(WmiCommands.STOP_SCAN, WmiCommands.stopScan());
                final int stop = platform.now();
                while (!scanEnded) {
                    step(stop, 3000, "the scan cannot be stopped");
                }
                return;
            }
            step(start, 60000, "scan");
            receiver.whileScanning();
        }
        if (scanFailed) {
            platform.log("the firmware has refused to scan");
        }
    }

    void startDevice(int frequency, int mode, int beaconInterval, int dtim) {
        started = false;
        send(WmiCommands.VDEV_START, WmiCommands.startDevice(VDEV, frequency, mode, beaconInterval, dtim,
            Channel.MAX_POWER));
        final int start = platform.now();
        while (!started) {
            step(start, TIMEOUT, "the firmware does not go to the channel");
        }
        if (startStatus != 0) {
            throw new RuntimeException("the firmware cannot use the channel, status " + startStatus);
        }
    }

    void stopDevice() {
        stopped = false;
        send(WmiCommands.VDEV_STOP, WmiCommands.stopDevice(VDEV));
        final int start = platform.now();
        while (!stopped) {
            step(start, TIMEOUT, "the firmware does not leave the channel");
        }
    }

    void createPeer(byte[] bssid) {
        send(WmiCommands.PEER_CREATE, WmiCommands.createPeer(VDEV, bssid));
        final int start = platform.now();
        while (!htt.isPeerKnown()) {
            step(start, 3000, "the firmware does not take the access point");
        }
    }

    void deletePeer(byte[] bssid) {
        send(WmiCommands.PEER_DELETE, WmiCommands.deletePeer(VDEV, bssid));
        final int start = platform.now();
        while (htt.isPeerKnown()) {
            try {
                step(start, 3000, "the firmware does not forget the access point");
            } catch (RuntimeException t) {
                platform.log("the firmware does not forget the access point; continuing anyway: "
                    + t.getMessage());
                break;
            }
        }
    }

    void setPeer(byte[] bssid, int id, int value) {
        send(WmiCommands.PEER_SET_PARAM, WmiCommands.setPeerParameter(VDEV, bssid, id, value));
    }

    void installKey(byte[] bssid, int index, boolean group, byte[] key) {
        final int before = htt.getInstalledKeys();
        send(WmiCommands.INSTALL_KEY, WmiCommands.installKey(VDEV, bssid, index,
            group ? WmiCommands.KEY_GROUP : WmiCommands.KEY_PAIRWISE, key));
        final int start = platform.now();
        while (htt.getInstalledKeys() == before) {
            step(start, 3000, "the firmware does not take the key");
        }
    }

    /** Send a management frame, without waiting for the result. */
    void sendManagement(byte[] frame, int length) {
        if (!hasService(SERVICE_MGMT_TX)) {
            htt.sendManagement(frame, length);
            return;
        }
        final int slot = nextMgmt;
        nextMgmt = (slot + 1) % MGMT_SLOTS;
        mgmtBuffers.copyFromByteArray(frame, 0, slot * MGMT_SIZE, length);
        mgmtStatus[slot] = -1;
        send(WmiCommands.MGMT_TX, WmiCommands.sendManagement(VDEV, slot, frame, length,
            mgmtBuffers.getStartAddress() + slot * MGMT_SIZE));
    }

    /** For the log, when the card has stopped */
    String describe() {
        return events + " events, the last one " + Platform.hex(lastEvent) + "; " + htc.describe(endpoint)
            + "; memory" + memory;
    }

    void clearLost() {
        lost = null;
    }

    String getLost() {
        return lost;
    }

    // ---------------------------------------------------------------- events

    void message(byte[] data, int offset, int length) {
        if (length < 4) {
            return;
        }
        final int id = Le.get32(data, offset) & 0xFFFFFF;
        events++;
        lastEvent = id;
        final TlvReader reader = new TlvReader(data, offset + 4, length - 4);
        switch (id) {
            case SERVICE_READY:
                readServiceReady(reader);
                break;
            case READY:
                if (reader.find(TAG_READY, 36)) {
                    System.arraycopy(data, reader.offset + 24, address, 0, 6);
                    readyStatus = reader.get(32);
                    ready = true;
                }
                break;
            case SCAN:
                if (reader.find(TAG_SCAN, 24)) {
                    final int type = reader.get(0);
                    if (type == SCAN_STARTED) {
                        scanStarted = true;
                    } else if (type == SCAN_COMPLETED || type == SCAN_FAILED) {
                        scanFailed = type == SCAN_FAILED;
                        scanEnded = true;
                    }
                }
                break;
            case VDEV_STARTED:
                if (reader.find(TAG_VDEV_STARTED, 16)) {
                    startStatus = reader.get(12);
                    started = true;
                }
                break;
            case VDEV_STOPPED:
                stopped = true;
                break;
            case PEER_KICKOUT:
                lost = "the access point does not answer any more";
                break;
            case ROAM:
                if (reader.find(TAG_ROAM, 12) && reader.get(4) == ROAM_BEACON_MISS) {
                    lost = "no more beacons from the access point";
                }
                break;
            case MGMT_RX:
                readManagement(reader);
                break;
            case MGMT_TX_COMPLETE:
                if (reader.find(TAG_MGMT_TX_COMPLETE, 8)) {
                    setManagementStatus(reader.get(0), reader.get(4));
                }
                break;
            case MGMT_TX_BUNDLE:
                readManagementBundle(reader);
                break;
            case ECHO:
                if (reader.next() && reader.length >= 4) {
                    echo = reader.get(0);
                }
                break;
            default:
                // Statistics and messages for debugging
        }
    }

    private void readServiceReady(TlvReader r) {
        boolean capabilities = false;
        while (r.next()) {
            if (r.tag == TAG_SERVICE_READY && r.length >= 76) {
                interfaceKnown = r.get(4) == WmiCommands.ABI_VERSION0
                    && r.get(12) == WmiCommands.ABI_NAMESPACE0 && r.get(16) == WmiCommands.ABI_NAMESPACE1
                    && r.get(20) == 0 && r.get(24) == 0;
                firmwareVersion = r.get(0);
                streams = Math.max(1, Math.min(2, r.get(36)));
                htCapabilities = r.get(40);
                capabilities = true;
            } else if (r.tag == TAG_REG_CAPABILITIES && r.length >= 36) {
                regdomain = r.get(0);
                for (int i = 0; i < 4; i++) {
                    range[i] = r.get(20 + 4 * i);
                }
            } else if (r.tag == WmiCommands.TAG_ARRAY_UINT32 && services == null) {
                services = new int[r.length / 4];
                for (int i = 0; i < services.length; i++) {
                    services[i] = r.get(4 * i);
                }
            } else if (r.tag == WmiCommands.TAG_ARRAY_STRUCT) {
                final int[] all = new int[4 * MAX_MEMORY_REQUESTS];
                int count = 0;
                final TlvReader inner = new TlvReader(r.data, r.offset, r.length);
                while (count < all.length && inner.find(TAG_MEMORY_REQUEST, 16)) {
                    for (int i = 0; i < 4; i++) {
                        all[count++] = inner.get(4 * i);
                    }
                }
                if (count > 0 || memoryRequests == null) {
                    memoryRequests = new int[count];
                    System.arraycopy(all, 0, memoryRequests, 0, count);
                }
            }
        }
        serviceReady = capabilities;
    }

    private void readManagement(TlvReader r) {
        if (!r.find(TAG_MGMT_RX, 24)) {
            return;
        }
        final int channel = r.get(0);
        final int signal = r.get(4) + NOISE;
        final int size = r.get(16);
        if ((r.get(20) & RX_ERRORS) == 0 && r.find(WmiCommands.TAG_ARRAY_BYTE, 24) && size >= 24
            && size <= r.length) {
            receiver.receiveManagement(r.data, r.offset, size, channel, signal);
        }
    }

    private void readManagementBundle(TlvReader r) {
        if (!r.find(WmiCommands.TAG_ARRAY_UINT32, 4)) {
            return;
        }
        final int ids = r.offset;
        final int count = r.length / 4;
        if (r.find(WmiCommands.TAG_ARRAY_UINT32, 4 * count)) {
            for (int i = 0; i < count; i++) {
                setManagementStatus(Le.get32(r.data, ids + 4 * i), r.get(4 * i));
            }
        }
    }

    private void setManagementStatus(int slot, int status) {
        if (slot >= 0 && slot < MGMT_SLOTS) {
            mgmtStatus[slot] = status;
        }
    }

    /** Of the last management frame: -1 if it is not sent yet, 0 if somebody has got it */
    int getManagementStatus() {
        return mgmtStatus[(nextMgmt + MGMT_SLOTS - 1) % MGMT_SLOTS];
    }
}
