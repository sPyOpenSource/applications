package jx.netmanager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

import jx.net.IPAddress;
import jx.net.IPv4Address;
import jx.timer.TimerManager;
import jx.zero.CPUManager;
import jx.zero.CPUState;
import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

/**
 * Simple Network Time Protocol client (SNTP, RFC 4330). Asks a time server for the time of day
 * when the network is configured, then once an hour, and counts on with the clock of the system,
 * which only knows the milliseconds since the start.
 *
 * Only int arithmetic: the compiler of the system translates long operations into a trap (it runs
 * without -x:long). Unix seconds fit into an int until 2038.
 */
final class NTPClient implements Runnable {

    private static final int NTP_PORT = 123;
    /** Asked by name first, through DNS */
    private static final String[] SERVER_NAMES = {"pool.ntp.org", "time.google.com"};
    /** time.cloudflare.com and time.google.com, for when DNS does not answer */
    private static final byte[][] SERVER_ADDRESSES = {
        {(byte) 162, (byte) 159, (byte) 200, 1},
        {(byte) 216, (byte) 239, 35, 0},
    };
    /** 2208988800 seconds from 1900-01-01, where NTP counts from, to 1970-01-01; as an int */
    private static final int SECONDS_1900_TO_1970 = 0x83AA7E80;
    private static final int TIMEOUT_MILLIS = 2000;
    private static final int SEND_ATTEMPTS = 4;
    private static final int ARP_WAIT_MILLIS = 300;
    /** Until the first answer: the first wait, doubled after each failure up to the longest */
    private static final int RETRY_MILLIS = 30 * 1000;
    private static final int MAX_RETRY_MILLIS = 10 * 60 * 1000;
    /** After an answer */
    private static final int RESYNC_MILLIS = 60 * 60 * 1000;

    private final NetInit net;
    private final TimerManager timerManager;
    private final Clock clock;
    private final CPUManager cpu;
    private final int firstTick;

    /** The thread of this client, while it runs */
    private volatile CPUState thread;
    /**
     * The last answer: Unix seconds and milliseconds at the time syncClock of the clock and at
     * the timer tick syncTick. The clock counts processor cycles with a fixed frequency (CPU_MHZ)
     * and runs fast or slow on most machines; the timer ticks four times a second from the RTC,
     * at the real time. So the time of day counts ticks, and the clock only measures round trips.
     */
    private volatile int syncSeconds;
    private volatile int syncMillis;
    private volatile int syncClock;
    private volatile int syncTick;
    private volatile boolean synced;
    /** The network changed: ask again at the end of the current wait slice */
    private volatile boolean pending;
    /** The longest single wait: a changed network is noticed this soon */
    private static final int SLICE_MILLIS = 30 * 1000;
    private int nextPort = 50123;
    /** The wait after the next failure */
    private int retryMillis = RETRY_MILLIS;
    /** A failure was reported; the next one is not, until a server answers again */
    private boolean failureReported;

    NTPClient(NetInit net, TimerManager timerManager) {
        final Naming naming = InitialNaming.getInitialNaming();
        this.net = net;
        this.timerManager = timerManager;
        this.clock = (Clock) naming.lookup("Clock");
        this.cpu = (CPUManager) naming.lookup("CPUManager");
        this.firstTick = timerManager.getCurrentTime();
    }

    void start() {
        new Thread(this, "NTP").start();
    }

    /** The network has a new address: ask for the time now. */
    void networkChanged() {
        // No unblock from here: a timer of the timer manager could not be taken back and might
        // later wake the thread somewhere else. The waiting thread looks at the flag.
        pending = true;
    }

    /** @return seconds since 1970-01-01 00:00 UTC, or 0 while no server has answered */
    int currentTimeSeconds() {
        if (!synced) {
            return 0;
        }
        final int ticks = timerManager.getCurrentTime() - syncTick;
        if (timerManager.getCurrentTime() == firstTick) {
            // No timer interrupts: the clock is all there is
            return syncSeconds + (syncMillis + (clock.getTimeInMillis() - syncClock)) / 1000;
        }
        final int perSecond = 1000000 / timerManager.getTimeBaseInMicros();
        return syncSeconds + ticks / perSecond
            + (syncMillis + (ticks % perSecond) * 1000 / perSecond) / 1000;
    }

    @Override
    public void run() {
        thread = cpu.getCPUState();
        while (true) {
            pending = false;
            final boolean ok = net.getLocalAddress() != null && sync();
            if (ok) {
                retryMillis = RETRY_MILLIS;
                failureReported = false;
            }
            if (!pending) {
                if (ok) {
                    waitMillis(RESYNC_MILLIS);
                } else {
                    waitMillis(retryMillis);
                    retryMillis = retryMillis >= MAX_RETRY_MILLIS / 2 ? MAX_RETRY_MILLIS : retryMillis * 2;
                }
            } else {
                // a new network: ask soon again if it does not answer either
                retryMillis = RETRY_MILLIS;
            }
        }
    }

    /** Asks the servers one after the other until one answers. */
    private boolean sync() {
        for (int i = 0; i < SERVER_NAMES.length; i++) {
            // Quietly: without a network this runs every few minutes and would fill the screen
            final IPAddress address = net.resolveQuietly(SERVER_NAMES[i]);
            if (address != null && ask(address.getBytes())) {
                return true;
            }
        }
        for (int i = 0; i < SERVER_ADDRESSES.length; i++) {
            if (ask(SERVER_ADDRESSES[i])) {
                return true;
            }
        }
        if (!failureReported) {
            failureReported = true;
            Debug.out.println("NTP: no time server answered; trying again in the background");
        }
        return false;
    }

    /** One question to one server; keeps the time from its answer. */
    private boolean ask(byte[] server) {
        final int port = nextPort++;
        if (nextPort > 50999) {
            nextPort = 50123;
        }
        // Client request, version 4. The transmit time comes back as the originate time and
        // tells this answer from a late one to an older question.
        final byte[] request = new byte[48];
        request[0] = 0x23;
        final int nonce = clock.getTimeInMillis() ^ (port << 16);
        put32(request, 40, nonce);
        put32(request, 44, port);
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket(port);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            final DatagramPacket packet =
                new DatagramPacket(request, request.length, InetAddress.getByAddress(server), NTP_PORT);
            // The first try asks ARP for the hardware address of the gateway and fails
            for (int i = 0; ; i++) {
                try {
                    socket.send(packet);
                    break;
                } catch (Throwable t) {
                    if (i == SEND_ATTEMPTS - 1) {
                        return false;
                    }
                    pause(ARP_WAIT_MILLIS);
                }
            }
            final int sent = clock.getTimeInMillis();
            while (clock.getTimeInMillis() - sent < TIMEOUT_MILLIS) {
                // The system's DatagramSocket gives the UDP data without its header
                final byte[] answer = new byte[1024];
                socket.receive(new DatagramPacket(answer, answer.length));
                final int received = clock.getTimeInMillis();
                if (get32(answer, 24) != nonce || get32(answer, 28) != port) {
                    continue; // not the answer to this question
                }
                final int leap = (answer[0] >> 6) & 3;
                final int mode = answer[0] & 7;
                final int stratum = answer[1] & 0xff;
                final int seconds1900 = get32(answer, 40);
                if (mode != 4 || stratum < 1 || stratum > 15 || leap == 3 || seconds1900 == 0) {
                    return false; // not a server, or one without the time ("kiss of death")
                }
                // Unsigned 32-bit arithmetic: the difference is right also past the sign bit
                final int seconds = seconds1900 - SECONDS_1900_TO_1970;
                // The top 10 bits of the fraction of a second, in milliseconds
                final int millis = ((get32(answer, 44) >>> 22) * 1000) >>> 10;
                // The answer took about half the round trip to arrive
                synced = false;
                syncSeconds = seconds;
                syncMillis = millis;
                syncClock = received - (received - sent) / 2;
                syncTick = timerManager.getCurrentTime();
                synced = true;
                Debug.out.println("NTP: " + format(currentTimeSeconds()) + " UTC from "
                    + new IPv4Address(server) + " (round trip " + (received - sent) + " ms)");
                return true;
            }
        } catch (Throwable t) {
            // a timeout: no answer from this server
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable t) {
                    // closed
                }
            }
        }
        return false;
    }

    /** Waits for the time or for {@link #networkChanged()}, without using the CPU. */
    private void waitMillis(int millis) {
        // The timer ticks at the real time; the clock runs fast or slow on most machines
        final int micros = timerManager.getTimeBaseInMicros();
        final int perSecond = micros > 0 && micros <= 1000000 ? 1000000 / micros : 4;
        final int startTick = timerManager.getCurrentTime();
        final int start = clock.getTimeInMillis();
        while (!pending) {
            final int elapsed = timerManager.getCurrentTime() != firstTick
                ? (timerManager.getCurrentTime() - startTick) * 1000 / perSecond
                : clock.getTimeInMillis() - start;
            final int left = millis - elapsed;
            if (left <= 0) {
                return;
            }
            final int slice = left < SLICE_MILLIS ? left : SLICE_MILLIS;
            if (slice < 1000 || timerManager.getCurrentTime() == firstTick) {
                // A short rest, which the timer might end before the block below; or the timer
                // interrupts have not been seen yet and may not arrive
                final int sliceStart = clock.getTimeInMillis();
                while (clock.getTimeInMillis() - sliceStart < slice) {
                    cpu.yield();
                }
                continue;
            }
            // Only the CPUState goes to the timer manager, which is in another domain. The return
            // from that portal call marks this thread as unblocked: clear the mark after it. Only
            // this timer unblocks the thread, and it fires long after the block.
            timerManager.unblockInMillis(thread, slice);
            cpu.clearUnblockFlag();
            cpu.blockIfNotUnblocked();
        }
    }

    /** Waits without Thread.sleep, which the system does not have */
    private void pause(int millis) {
        final int start = clock.getTimeInMillis();
        while (clock.getTimeInMillis() - start < millis) {
            cpu.yield();
        }
    }

    private static void put32(byte[] b, int at, int value) {
        b[at] = (byte) (value >> 24);
        b[at + 1] = (byte) (value >> 16);
        b[at + 2] = (byte) (value >> 8);
        b[at + 3] = (byte) value;
    }

    private static int get32(byte[] b, int at) {
        return ((b[at] & 0xff) << 24) | ((b[at + 1] & 0xff) << 16) | ((b[at + 2] & 0xff) << 8)
            | (b[at + 3] & 0xff);
    }

    /** "2026-12-19 06:38:20" from Unix seconds (until 2038), without the calendar classes */
    static String format(int unixSeconds) {
        final int inDay = unixSeconds % 86400;
        final int[] date = civil(unixSeconds / 86400);
        return date[0] + "-" + two(date[1]) + "-" + two(date[2]) + " " + two(inDay / 3600) + ":"
            + two(inDay / 60 % 60) + ":" + two(inDay % 60);
    }

    /** Year, month and day of a day since 1970-01-01 (H. Hinnant's algorithm) */
    static int[] civil(int days) {
        days += 719468; // from 0000-03-01: the leap day is at the end of the year
        final int era = days / 146097;
        final int doe = days - era * 146097;
        final int yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        final int doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        final int mp = (5 * doy + 2) / 153;
        final int day = doy - (153 * mp + 2) / 5 + 1;
        final int month = mp < 10 ? mp + 3 : mp - 9;
        final int year = yoe + era * 400 + (month <= 2 ? 1 : 0);
        return new int[] {year, month, day};
    }

    private static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }
}
