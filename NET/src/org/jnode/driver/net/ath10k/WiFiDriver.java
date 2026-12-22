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

import jx.devices.pci.PCIDevice;
import jx.timer.TimerHandler;
import jx.timer.TimerManager;
import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;

/**
 * Driver for the wireless network cards with a Qualcomm Atheros QCA6174A, for example QCNFA344A. One
 * thread does everything: it starts the card, joins the network and looks for frames, without
 * interrupts. If the network is lost, it looks for it again.
 */
final class WiFiDriver implements Runnable {

    static final Object SIGNAL = new Object();
    private static final Object WAITING = new Object();

    private static final int VENDOR = 0x168C;
    private static final int DEVICE = 0x003E;

    // PCI configuration
    private static final int COMMAND_MEMORY = 0x002;
    private static final int COMMAND_MASTER = 0x004;
    private static final int COMMAND_NO_INTERRUPT = 0x400;
    private static final int REG_BAR = 0x10 >> 2;
    private static final int REG_SUBSYSTEM = 0x2C >> 2;
    private static final int REG_CAPABILITIES = 0x34 >> 2;
    private static final int REG_RETRY = 0x40 >> 2;
    private static final int STATUS_CAPABILITIES = 1 << 20;
    private static final int CAP_POWER = 0x01;
    private static final int CAP_EXPRESS = 0x10;
    private static final int ASPM = 3;
    private static final int REGISTERS = 0x100000;

    /** The driver gives up after so many starts without joining the network. */
    private static final int MAX_STARTS = 3;
    private static final int TICK = 10;
    /** So long the driver looks for more frames before it waits for the timer. */
    private static final int BUSY = 20;
    private static final int CHECK_INTERVAL = 1000;
    private static final int KEEP_ALIVE = 30;
    private static final int[] RETRY_DELAYS = {5000, 10000, 20000, 30000};

    private final PCIDevice device;
    private final FirmwareFiles files;
    /** What the user wants: another one is a new wish; without a name it means to leave the network */
    private volatile WiFiConfig wish;
    private volatile int scanWishes;
    /** The wish that the driver works on */
    private WiFiConfig config;
    private int scans;
    private boolean hasNetwork;
    private volatile String state = "the card has not started yet";
    private volatile boolean connected;
    private volatile String networks = "";
    private volatile int scanCount;
    private final WiFiAdapter adapter;
    private final WiFiStarter starter;
    private final TimerManager timerManager;
    private final MemoryManager memoryManager;
    private final IRQ irq;
    private final AtomicVariable wakeup;
    private final Platform platform;
    private int firstTick;
    private boolean timer;

    private Station station;
    private Hardware hardware;
    private Wmi wmi;
    private Htt htt;
    private int starts;

    WiFiDriver(PCIDevice device, FirmwareFiles files, WiFiConfig config, WiFiStarter starter) {
        final Naming naming = InitialNaming.getInitialNaming();
        final CPUManager cpuManager = (CPUManager) naming.lookup("CPUManager");
        this.device = device;
        this.files = files;
        this.wish = config;
        this.scanWishes = config.getProblem() == null ? 0 : 1;
        this.starter = starter;
        this.memoryManager = (MemoryManager) naming.lookup("MemoryManager");
        this.irq = (IRQ) naming.lookup("IRQ");
        this.timerManager = starter.getTimerManager();
        this.platform = new Platform(memoryManager, cpuManager, (Clock) naming.lookup("Clock"));
        this.wakeup = cpuManager.getAtomicVariable();
        this.wakeup.set(SIGNAL);
        this.wakeup.activateListMode();
        this.adapter = new WiFiAdapter(memoryManager, wakeup);
    }

    static boolean isSupported(PCIDevice device) {
        return (device.getVendorID() & 0xFFFF) == VENDOR && (device.getDeviceID() & 0xFFFF) == DEVICE;
    }

    WiFiAdapter getAdapter() {
        return adapter;
    }

    // ---------------------------------------------------------------- the thread

    @Override
    public void run() {
        firstTick = timerManager.getCurrentTime();
        try {
            station = new Station(platform, adapter);
            while (true) {
                acceptWish();
                starts = 0;
                while (starts < MAX_STARTS) {
                    starts++;
                    try {
                        state = "starting the card...";
                        startCard();
                        stayInNetwork();
                    } catch (Throwable t) {
                        state = "the card has stopped: " + t.getMessage();
                        platform.log("card stopped: " + t);
                        if (wmi != null) {
                            platform.log("firmware: " + wmi.describe());
                        }
                    }
                    connected = false;
                    adapter.disconnect();
                    stopCard();
                    platform.sleep(2000);
                }
                platform.log("the card stays off");
                // Until the user wants something: a scan that the card could not do is no reason to start it
                scans = scanWishes;
                while (!isWishNew() && scans == scanWishes) {
                    waitForWork();
                }
                scans = scanWishes - 1; // the list is empty or old
            }
        } catch (Throwable t) {
            connected = false;
            state = "the driver has stopped: " + t.getMessage();
            platform.log("driver stopped: " + t);
        }
    }

    // ---------------------------------------------------------------- what the user wants

    /** @param config without a name to leave the network */
    void setWish(WiFiConfig config) {
        wish = config;
        wakeup.atomicUpdateUnblock(SIGNAL, null);
    }

    void scan() {
        scanWishes++;
        wakeup.atomicUpdateUnblock(SIGNAL, null);
    }

    String getState() {
        return state;
    }

    boolean isConnected() {
        return connected;
    }

    String getNetworks() {
        return networks;
    }

    int getScanCount() {
        return scanCount;
    }

    private boolean isWishNew() {
        return wish != config;
    }

    /** @return is there a new one? */
    private boolean acceptWish() {
        final WiFiConfig next = wish;
        if (next == config) {
            return false;
        }
        config = next;
        hasNetwork = next.getProblem() == null;
        if (hasNetwork) {
            state = "preparing the key...";
            final int start = platform.now();
            final byte[] pmk = next.createPmk(platform);
            platform.log("key derived in " + (platform.now() - start) + " ms");
            station.setNetwork(next.getSsid(), pmk);
        } else {
            platform.log("no network: " + next.getProblem());
        }
        return true;
    }

    private void findNetworks() {
        final String before = state;
        state = connected ? before + ", looking for networks..." : "looking for networks...";
        scans = scanWishes;
        networks = station.findNetworks();
        state = before;
        scanCount++;
    }

    // ---------------------------------------------------------------- start and join

    private void startCard() {
        hardware = new Hardware(platform, enableDevice());
        final Boot boot = new Boot(hardware, files, device.readConfig(REG_SUBSYSTEM));
        boot.run();
        final Htc htc = new Htc(hardware);
        htc.start();
        htt = new Htt(hardware, htc, irq, station);
        wmi = new Wmi(platform, htc, htt, station);
        htt.connect();
        wmi.connect();
        htc.complete();
        wmi.start(false);
        platform.log("firmware runs, build " + Platform.hex(wmi.firmwareVersion) + ", " + wmi.streams + " streams");
        wmi.start(true);
        htt.start();
        wmi.configure();
        station.setCard(wmi, htt);
        platform.log("card ready, address " + getAddressText(wmi.getAddress()) + ", data path "
            + (htt.version >> 8) + "." + (htt.version & 0xFF));
    }

    /** The first half is the same for all cards of this maker */
    private static String getAddressText(byte[] address) {
        return Boot.hex4((address[0] & 0xFF) << 8 | address[1] & 0xFF) + Boot.hex4(address[2] & 0xFF).substring(2)
            + "......";
    }

    private void stayInNetwork() {
        int failures = 0;
        while (true) {
            if (acceptWish()) {
                failures = 0;
                starts = 1;
            }
            if (scans != scanWishes) {
                findNetworks();
            }
            if (!hasNetwork) {
                state = "not connected; " + config.getProblem();
                while (!isWishNew() && scans == scanWishes) {
                    idle();
                }
                continue;
            }
            state = "connecting to " + config.getName() + "...";
            if (station.join()) {
                failures = 0;
                starts = 0;
                final AccessPoint ap = station.getAccessPoint();
                state = "connected to " + config.getName() + ", " + ap.signal + " dBm, channel " + ap.channel;
                connected = true;
                adapter.connect(htt, wmi.getAddress());
                starter.networkJoined(config);
                serve();
                connected = false;
                adapter.disconnect();
                platform.log("network left: " + (station.getLost() == null ? "the user wants it" : station.getLost()) + "; received " + htt.receivedFrames
                    + ", dropped " + htt.droppedFrames + ", sent " + htt.sentFrames + ", not sent "
                    + htt.failedFrames);
                state = "connection lost: " + station.getLost();
                station.leave(station.getLost() == null);
            } else {
                state = "not connected to " + config.getName() + ": " + station.getProblem();
            }
            final int delay = RETRY_DELAYS[Math.min(failures, RETRY_DELAYS.length - 1)];
            failures++;
            final int start = platform.now();
            while (platform.now() - start < delay && !isWishNew() && scans == scanWishes) {
                idle();
            }
        }
    }

    private void idle() {
        wmi.poll();
        check();
        waitForWork();
    }

    /** @throws RuntimeException if the card must be started again */
    private void check() {
        if (!hardware.isAlive()) {
            throw new RuntimeException("the firmware has crashed, indicator "
                + Platform.hex(hardware.readIndicator()));
        }
        htt.check();
    }

    private void serve() {
        int lastWork = platform.now();
        int lastCheck = lastWork;
        int seconds = 0;
        while (station.getLost() == null && !isWishNew()) {
            if (scans != scanWishes) {
                findNetworks();
            }
            final boolean busy = wmi.poll();
            station.handleKeyMessages();
            final int now = platform.now();
            if (now - lastCheck >= CHECK_INTERVAL) {
                lastCheck = now;
                check();
                if (++seconds % KEEP_ALIVE == 0) {
                    htt.sendNull();
                }
            }
            if (busy) {
                lastWork = now;
            }
            if (now - lastWork <= BUSY) {
                platform.pause();
            } else {
                waitForWork();
            }
        }
    }

    /** Until the next tick of the timer, or until there is something to send */
    private void waitForWork() {
        // The timer interrupt may not run yet early in the boot
        if (!timer && timerManager.getCurrentTime() != firstTick) {
            timerManager.addMillisIntervalTimer(TICK, TICK, new Ticker(wakeup), null);
            timer = true;
        }
        if (!timer) {
            platform.pause();
            return;
        }
        wakeup.set(WAITING);
        if (wmi != null && wmi.poll() || isWishNew() || scans != scanWishes) {
            wakeup.set(SIGNAL);
        } else {
            wakeup.blockIfEqual(WAITING);
        }
    }

    private static final class Ticker implements TimerHandler {

        private final AtomicVariable wakeup;

        Ticker(AtomicVariable wakeup) {
            this.wakeup = wakeup;
        }

        @Override
        public void timer(Object arg) {
            wakeup.atomicUpdateUnblock(SIGNAL, null);
        }
    }

    // ---------------------------------------------------------------- the PCI device

    /** @return the registers */
    private Memory enableDevice() {
        final int bar = device.getBaseAddress(0);
        final int high = (bar & 6) == 4 ? device.getBaseAddress(1) : 0;
        if ((bar & 0xFFFFFFF0) == 0 || (bar & 1) != 0 || high != 0) {
            throw new RuntimeException("the BIOS has given no address below 4 GB to the card: "
                + Platform.hex(high) + ", " + Platform.hex(bar));
        }
        int express = 0;
        if ((device.readConfig(1) & STATUS_CAPABILITIES) != 0) {
            int cap = device.readConfig(REG_CAPABILITIES) & 0xFC;
            for (int i = 0; i < 48 && cap != 0; i++) {
                final int header = device.readConfig(cap >> 2);
                if ((header & 0xFF) == CAP_POWER) {
                    final int state = device.readConfig((cap >> 2) + 1);
                    if ((state & 3) != 0) {
                        device.writeConfig((cap >> 2) + 1, state & 0x7FFC);
                        platform.sleep(20);
                        // The card may have forgotten its address
                        device.writeConfig(REG_BAR, bar);
                        if ((bar & 6) == 4) {
                            device.writeConfig(REG_BAR + 1, 0);
                        }
                    }
                } else if ((header & 0xFF) == CAP_EXPRESS) {
                    express = cap;
                }
                cap = header >> 8 & 0xFC;
            }
        }
        if (express != 0) {
            // No power saving on the bus: the chip does not come back from it reliably in a reset
            final int link = device.readConfig((express >> 2) + 4);
            device.writeConfig((express >> 2) + 4, link & 0xFFFF & ~ASPM);
        }
        final int retry = device.readConfig(REG_RETRY);
        if ((retry & 0xFF00) != 0) {
            device.writeConfig(REG_RETRY, retry & 0xFFFF00FF);
        }
        device.setCommand((short) (device.getCommand() | COMMAND_MEMORY | COMMAND_MASTER | COMMAND_NO_INTERRUPT));
        return memoryManager.allocDeviceMemory(bar & 0xFFFFFFF0, REGISTERS);
    }

    /** The card must not touch the memory any more, before that is used for something else. */
    private void stopCard() {
        if (hardware != null) {
            hardware.stop();
        }
        device.setCommand((short) (device.getCommand() & ~COMMAND_MASTER));
        hardware = null;
        htt = null;
        wmi = null;
    }
}
