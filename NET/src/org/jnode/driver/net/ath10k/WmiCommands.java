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

/** The commands for the firmware, "TLV" variant of the interface (wmi-tlv.c, wmi-tlv.h). */
final class WmiCommands {

    static final int INIT = 0x0001;
    static final int START_SCAN = 0x3001;
    static final int STOP_SCAN = 0x3002;
    static final int SCAN_CHANNELS = 0x3003;
    static final int SET_REGDOMAIN = 0x4001;
    static final int PDEV_SET_PARAM = 0x4003;
    static final int SET_BASE_ADDRESS = 0x400D;
    static final int VDEV_CREATE = 0x5001;
    static final int VDEV_DELETE = 0x5002;
    static final int VDEV_START = 0x5003;
    static final int VDEV_UP = 0x5005;
    static final int VDEV_STOP = 0x5006;
    static final int VDEV_DOWN = 0x5007;
    static final int VDEV_SET_PARAM = 0x5008;
    static final int INSTALL_KEY = 0x5009;
    static final int VDEV_SET_WMM = 0x500D;
    static final int PEER_CREATE = 0x6001;
    static final int PEER_DELETE = 0x6002;
    static final int PEER_SET_PARAM = 0x6004;
    static final int PEER_ASSOC = 0x6005;
    static final int MGMT_TX = 0x7008;
    static final int STA_PS_MODE = 0x9001;
    static final int STA_PS_PARAM = 0x9002;
    static final int STA_KEEPALIVE = 0x1C005;
    static final int ECHO = 0x1D001;

    static final int TAG_ARRAY_UINT32 = 16;
    static final int TAG_ARRAY_BYTE = 17;
    static final int TAG_ARRAY_STRUCT = 18;
    private static final int TAG_ARRAY_FIXED_STRUCT = 19;
    private static final int TAG_INIT = 74;
    private static final int TAG_RESOURCE_CONFIG = 75;
    private static final int TAG_HOST_MEMORY = 76;
    private static final int TAG_START_SCAN = 77;
    private static final int TAG_STOP_SCAN = 78;
    private static final int TAG_SCAN_CHANNELS = 79;
    private static final int TAG_CHANNEL = 80;
    private static final int TAG_SET_REGDOMAIN = 81;
    private static final int TAG_PDEV_SET_PARAM = 82;
    private static final int TAG_VDEV_CREATE = 86;
    private static final int TAG_VDEV_DELETE = 87;
    private static final int TAG_VDEV_START = 88;
    private static final int TAG_VDEV_UP = 92;
    private static final int TAG_VDEV_STOP = 93;
    private static final int TAG_VDEV_DOWN = 94;
    private static final int TAG_VDEV_SET_PARAM = 95;
    private static final int TAG_INSTALL_KEY = 96;
    private static final int TAG_PEER_CREATE = 97;
    private static final int TAG_PEER_DELETE = 98;
    private static final int TAG_PEER_SET_PARAM = 100;
    private static final int TAG_PEER_ASSOC = 101;
    private static final int TAG_VHT_RATES = 102;
    private static final int TAG_STA_PS_MODE = 108;
    private static final int TAG_STA_PS_PARAM = 109;
    private static final int TAG_STA_KEEPALIVE = 127;
    private static final int TAG_KEEPALIVE_ARP = 128;
    private static final int TAG_ECHO = 149;
    private static final int TAG_SET_BASE_ADDRESS = 172;
    private static final int TAG_VDEV_SET_WMM = 199;
    private static final int TAG_MGMT_TX = 422;

    // The version of the interface
    static final int ABI_VERSION0 = 0x01000000;
    static final int ABI_VERSION1 = 53;
    static final int ABI_NAMESPACE0 = 0x5F414351;
    static final int ABI_NAMESPACE1 = 0x00004C4D;

    // Parameters of the card, a virtual device and a peer
    static final int PDEV_TX_ANTENNAS = 1;
    static final int PDEV_RX_ANTENNAS = 2;
    static final int PDEV_TX_POWER_2G = 3;
    static final int PDEV_TX_POWER_5G = 4;
    static final int PDEV_DYNAMIC_BANDWIDTH = 10;
    static final int PDEV_PMF_QOS = 34;
    static final int PDEV_ARP_AC = 35;
    static final int PDEV_ANI = 37;
    static final int PDEV_IDLE_POWER_SAVE = 44;
    static final int PDEV_BURST = 48;
    static final int VDEV_RTS_THRESHOLD = 1;
    static final int VDEV_BEACON_INTERVAL = 3;
    static final int VDEV_SLOT_TIME = 7;
    static final int VDEV_PREAMBLE = 8;
    static final int VDEV_DTIM_PERIOD = 13;
    static final int VDEV_PROTECTION = 26;
    static final int VDEV_STREAMS = 34;
    static final int PEER_SMPS = 1;
    static final int PEER_AUTHORIZE = 3;
    static final int PEER_DUMMY = 255;
    static final int PS_RX_WAKE_POLICY = 0;
    static final int PS_TX_WAKE_THRESHOLD = 1;
    static final int PS_POLL_COUNT = 2;

    static final int VDEV_TYPE_STATION = 2;

    // Channel modes and flags
    static final int MODE_11A = 0;
    static final int MODE_11G = 1;
    static final int MODE_11B = 2;
    static final int MODE_11NA_HT20 = 4;
    static final int MODE_11NG_HT20 = 5;
    static final int CHANNEL_PASSIVE = 0x80;
    static final int CHANNEL_ADHOC = 0x100;
    static final int CHANNEL_DFS = 0x400;
    static final int CHANNEL_HT = 0x800;

    static final int KEY_PAIRWISE = 0;
    static final int KEY_GROUP = 1;
    private static final int CIPHER_AES_CCM = 4;

    static final int PEER_AUTH = 0x0001;
    static final int PEER_QOS = 0x0002;
    static final int PEER_NEED_4_WAY = 0x0004;
    static final int PEER_HT = 0x1000;
    static final int RATE_TWO_STREAMS = 0x01;
    static final int RATE_SHORT_GUARD = 0x04;
    static final int RATE_HT = 0x08;

    private static final int NUM_VDEVS = 4;
    private static final int NUM_PEERS = 33;
    /** The frame itself in a command has at most so many bytes, the card fetches the rest */
    private static final int MGMT_INLINE = 64;
    static final int SCAN_ID = 0xA000;
    private static final int SCAN_REQUEST_ID = 0xA001;
    /** Started, completed, channel changes, dequeued */
    private static final int SCAN_EVENTS = 0x01 | 0x02 | 0x04 | 0x08 | 0x10 | 0x100;
    private static final int SCAN_CHANNEL_STATISTICS = 0x10;
    private static final int SCAN_NO_PROBE_REQUESTS = 0x20;

    private WmiCommands() {
    }

    /** One element with numbers */
    private static TlvWriter simple(int tag, int[] values) {
        return new TlvWriter(4 + 4 * values.length).element(tag, values);
    }

    /**
     * @param chunks id, address and size of each piece of memory that the firmware has asked for
     * @param reorder the firmware puts received frames in order
     */
    static TlvWriter init(int[] chunks, boolean reorder) {
        final int count = chunks.length / 3;
        final TlvWriter w = new TlvWriter(224 + 20 * count);
        w.element(TAG_INIT, new int[] {ABI_VERSION0, ABI_VERSION1, ABI_NAMESPACE0, ABI_NAMESPACE1,
            0, 0, count});
        final int offload = reorder ? NUM_VDEVS : 0;
        w.element(TAG_RESOURCE_CONFIG, new int[] {
            NUM_VDEVS,
            NUM_PEERS,
            offload, // peers
            offload, // reorder buffers
            2, // keys per peer
            NUM_PEERS * 2, // traffic ids
            0x10, // ast skid limit
            7, 7, // antennas
            0x64, 0x64, 0x64, 0x28, // rx timeouts
            1, // received frames are "native wifi"
            4, // scan requests
            NUM_VDEVS, // beacon miss offload
            NUM_VDEVS, 8, // roaming offload
            0, 0, 0, // multicast groups
            0x400, // size of the transmit log
            0x20, // wds entries
            0, 0, 0, 0,
            2, // gtk offload
            Htt.MAX_FIRMWARE_FRAMES,
            2, // fragments of a frame
            1, 0x20, // tdls
            2, // beacon offload
            5, // multicast filters
            22, // wake on wlan filters
            6, 0, // keep alive patterns
            1, 1, // sleeping tdls stations
            0, 0, 0, 0,
            0x200, // one event for many transmitted management frames
        });
        final int array = w.open(TAG_ARRAY_STRUCT);
        for (int i = 0; i < count; i++) {
            w.element(TAG_HOST_MEMORY, new int[] {chunks[3 * i], chunks[3 * i + 1],
                chunks[3 * i + 2], 0});
        }
        w.close(array);
        return w;
    }

    /** How much memory a request of the firmware means */
    static int getUnits(int info, int units) {
        // Per peer or active peer, per virtual device, with one for the card itself
        return (info & 6) != 0 ? NUM_PEERS + 1 : (info & 1) != 0 ? NUM_VDEVS + 1 : units;
    }

    static TlvWriter echo(int value) {
        return simple(TAG_ECHO, new int[] {value});
    }

    static TlvWriter setBaseAddress(byte[] address) {
        final TlvWriter w = new TlvWriter(16);
        final int start = w.open(TAG_SET_BASE_ADDRESS);
        w.put(0).putAddress(address).close(start);
        return w;
    }

    static TlvWriter setCardParameter(int id, int value) {
        return simple(TAG_PDEV_SET_PARAM, new int[] {0, id, value});
    }

    static TlvWriter setRegdomain(int domain, int limit) {
        return simple(TAG_SET_REGDOMAIN, new int[] {0, domain, domain, domain, limit, limit});
    }

    private static void putChannel(TlvWriter w, int frequency, int mode, int flags, int power) {
        w.element(TAG_CHANNEL, new int[] {frequency, frequency, 0, mode | flags,
            // minimum, maximum and regulatory power in 0.5 dBm
            power << 8 | power << 16,
            // antenna gain in dBi and maximum power
            6 | power << 8});
    }

    /** @param power in 0.5 dBm */
    static TlvWriter scanChannels(Channel[] channels, int power) {
        final TlvWriter w = new TlvWriter(12 + 28 * channels.length);
        w.element(TAG_SCAN_CHANNELS, new int[] {channels.length});
        final int array = w.open(TAG_ARRAY_STRUCT);
        for (int i = 0; i < channels.length; i++) {
            final Channel c = channels[i];
            putChannel(w, c.frequency, c.isLow() ? MODE_11G : MODE_11A,
                CHANNEL_HT | (c.passive ? CHANNEL_PASSIVE : CHANNEL_ADHOC) | (c.radar ? CHANNEL_DFS : 0),
                power);
        }
        w.close(array);
        return w;
    }

    static TlvWriter startScan(int vdev, int[] frequencies, byte[] ssid, byte[] elements) {
        final TlvWriter w = new TlvWriter(180 + 4 * frequencies.length + elements.length);
        w.element(TAG_START_SCAN, new int[] {
            SCAN_ID, SCAN_REQUEST_ID, vdev,
            1, // low priority
            SCAN_EVENTS,
            50, 150, // milliseconds on an active and on a passive channel
            50, 500, // back on the own channel
            0, 0, 0,
            20000, // for all
            5, // before the first probe request
            SCAN_CHANNEL_STATISTICS ^ SCAN_NO_PROBE_REQUESTS,
            0,
            frequencies.length, 1, 1, elements.length,
            3, // probe requests
            0, 0, 0, 0,
        });
        w.element(TAG_ARRAY_UINT32, frequencies);
        int start = w.open(TAG_ARRAY_FIXED_STRUCT);
        w.put(ssid.length).put(ssid, ssid.length).skip(32 - ssid.length).close(start);
        start = w.open(TAG_ARRAY_FIXED_STRUCT);
        w.put(0xFFFFFFFF).put(0x0000FFFF).close(start);
        start = w.open(TAG_ARRAY_BYTE);
        w.put(elements, elements.length).close(start);
        return w;
    }

    static TlvWriter stopScan() {
        return simple(TAG_STOP_SCAN, new int[] {SCAN_REQUEST_ID, SCAN_ID, 0, 0});
    }

    static TlvWriter createDevice(int vdev, byte[] address) {
        final TlvWriter w = new TlvWriter(24);
        final int start = w.open(TAG_VDEV_CREATE);
        w.put(vdev).put(VDEV_TYPE_STATION).put(0).putAddress(address).close(start);
        return w;
    }

    static TlvWriter deleteDevice(int vdev) {
        return simple(TAG_VDEV_DELETE, new int[] {vdev});
    }

    static TlvWriter startDevice(int vdev, int frequency, int mode, int beaconInterval, int dtim, int power) {
        final TlvWriter w = new TlvWriter(108);
        final int start = w.open(TAG_VDEV_START);
        // Without a network name, that is only for access points
        w.put(vdev).put(0).put(beaconInterval).put(dtim).put(0).skip(36).skip(16).close(start);
        putChannel(w, frequency, mode, 0, power);
        w.close(w.open(TAG_ARRAY_STRUCT));
        return w;
    }

    static TlvWriter stopDevice(int vdev) {
        return simple(TAG_VDEV_STOP, new int[] {vdev});
    }

    static TlvWriter deviceUp(int vdev, int associationId, byte[] bssid) {
        final TlvWriter w = new TlvWriter(20);
        final int start = w.open(TAG_VDEV_UP);
        w.put(vdev).put(associationId).putAddress(bssid).close(start);
        return w;
    }

    static TlvWriter deviceDown(int vdev) {
        return simple(TAG_VDEV_DOWN, new int[] {vdev});
    }

    static TlvWriter setDeviceParameter(int vdev, int id, int value) {
        return simple(TAG_VDEV_SET_PARAM, new int[] {vdev, id, value});
    }

    /** @param parameters cwmin, cwmax, aifs, txop, acm for best effort, background, video and voice */
    static TlvWriter setWmm(int vdev, int[] parameters) {
        final TlvWriter w = new TlvWriter(120);
        final int start = w.open(TAG_VDEV_SET_WMM);
        w.put(vdev);
        for (int i = 0; i < 4; i++) {
            w.put(0);
            for (int k = 0; k < 5; k++) {
                w.put(parameters[5 * i + k]);
            }
            w.put(0);
        }
        w.close(start);
        return w;
    }

    static TlvWriter installKey(int vdev, byte[] peer, int index, int flags, byte[] key) {
        final TlvWriter w = new TlvWriter(100 + key.length);
        final int start = w.open(TAG_INSTALL_KEY);
        w.put(vdev).putAddress(peer).put(index).put(flags).put(CIPHER_AES_CCM);
        w.skip(56).put(key.length).put(0).put(0).close(start);
        final int array = w.open(TAG_ARRAY_BYTE);
        w.put(key, key.length).close(array);
        return w;
    }

    static TlvWriter createPeer(int vdev, byte[] address) {
        final TlvWriter w = new TlvWriter(20);
        final int start = w.open(TAG_PEER_CREATE);
        w.put(vdev).putAddress(address).put(0).close(start);
        return w;
    }

    static TlvWriter deletePeer(int vdev, byte[] address) {
        final TlvWriter w = new TlvWriter(16);
        final int start = w.open(TAG_PEER_DELETE);
        w.put(vdev).putAddress(address).close(start);
        return w;
    }

    static TlvWriter setPeerParameter(int vdev, byte[] address, int id, int value) {
        final TlvWriter w = new TlvWriter(24);
        final int start = w.open(TAG_PEER_SET_PARAM);
        w.put(vdev).putAddress(address).put(id).put(value).close(start);
        return w;
    }

    /**
     * What the access point can do, after the association
     *
     * @param htRates MCS numbers, null without 802.11n
     */
    static TlvWriter associatePeer(int vdev, byte[] address, int associationId, int flags, int capabilities,
                                   int htCapabilities, int maxAmpdu, int density, int rateFlags, int streams,
                                   int mode, byte[] legacyRates, byte[] htRates) {
        final int htCount = htRates == null ? 0 : htRates.length;
        final TlvWriter w = new TlvWriter(118 + legacyRates.length + htCount);
        int start = w.open(TAG_PEER_ASSOC);
        w.putAddress(address).put(vdev).put(1).put(associationId).put(flags).put(capabilities);
        w.put(1); // listen interval, more is not stable
        w.put(htCapabilities).put(maxAmpdu).put(density).put(rateFlags).put(streams);
        w.put(0); // no 802.11ac
        w.put(mode).skip(8).put(legacyRates.length).put(htCount).close(start);
        start = w.open(TAG_ARRAY_BYTE);
        w.put(legacyRates, legacyRates.length).close(start);
        start = w.open(TAG_ARRAY_BYTE);
        w.put(htRates, htCount).close(start);
        w.element(TAG_VHT_RATES, new int[] {0, 0, 0, 0});
        return w;
    }

    static TlvWriter setPowerSave(int vdev, int mode) {
        return simple(TAG_STA_PS_MODE, new int[] {vdev, mode});
    }

    static TlvWriter setPowerSaveParameter(int vdev, int id, int value) {
        return simple(TAG_STA_PS_PARAM, new int[] {vdev, id, value});
    }

    /** Send an empty frame after so many seconds without another one. */
    static TlvWriter setKeepAlive(int vdev, int seconds) {
        final TlvWriter w = new TlvWriter(40);
        w.element(TAG_STA_KEEPALIVE, new int[] {vdev, 1, 1, seconds});
        w.element(TAG_KEEPALIVE_ARP, new int[] {0, 0, 0, 0});
        return w;
    }

    /** @param address where the whole frame is in the memory of the computer */
    static TlvWriter sendManagement(int vdev, int id, byte[] frame, int length, int address) {
        final int inline = Math.min(length, MGMT_INLINE);
        final int padded = inline + 3 & ~3;
        final TlvWriter w = new TlvWriter(36 + padded);
        w.element(TAG_MGMT_TX, new int[] {vdev, id, 0, address, 0, length, padded});
        final int start = w.open(TAG_ARRAY_BYTE);
        w.put(frame, inline).close(start);
        return w;
    }
}
