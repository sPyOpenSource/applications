package org.jnode.fs.jfat;

import jx.zero.Clock;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.Naming;
import jx.zero.Ports;

/**
 * The date and time for directory entries, from the PC's real-time clock. FAT knows no time zone:
 * the clock is taken as it is set, as the task bar shows it.
 *
 * Dates and times are in the format of FAT, 16 bits each. There is no arithmetic with long here,
 * which the JX compiler can not do.
 */
final class FatClock {

    /** 1980-01-01, for a computer without a usable clock */
    static final int FIRST_DATE = 0x0021;

    private static final int SELECT = 0x70;
    private static final int DATA = 0x71;
    private static final int STATUS_A = 0x0a;
    private static final int STATUS_B = 0x0b;
    /** Second, minute, hour, day, month, year */
    private static final int[] REGISTERS = {0x00, 0x02, 0x04, 0x07, 0x08, 0x09};

    private static final int SECONDS_PER_DAY = 86400;
    /** Days from 1970-01-01 to 1980-01-01 */
    private static final int DAYS_TO_1980 = 3652;
    /** Reading the clock takes long: a few microseconds for each register */
    private static final int REUSE_MILLIS = 1000;

    private static Ports ports;
    private static IRQ irq;
    private static Clock clock;
    private static int readAt;
    private static int date;
    private static int time;

    private FatClock() {
    }

    static int date() {
        update();
        return date;
    }

    /** In steps of two seconds */
    static int time() {
        update();
        return time;
    }

    private static void update() {
        if (ports == null) {
            final Naming naming = InitialNaming.getInitialNaming();
            irq = (IRQ) naming.lookup("IRQ");
            clock = (Clock) naming.lookup("Clock");
            ports = (Ports) naming.lookup("Ports");
        }
        final int now = clock.getTimeInMillis();
        final int age = now - readAt;
        if (date != 0 && age >= 0 && age < REUSE_MILLIS) {
            return;
        }
        readAt = now;
        read();
    }

    /** The timer driver and the task bar use the same two ports */
    private static int register(int index) {
        irq.disableAll();
        ports.outb_p(SELECT, (byte) index);
        final int value = ports.inb_p(DATA) & 0xff;
        irq.enableAll();
        return value;
    }

    private static void read() {
        final int[] v = new int[REGISTERS.length];
        boolean stable = false;
        // The clock may count on between two registers: read until two passes agree
        for (int pass = 0; pass < 5 && !stable; pass++) {
            for (int wait = 0; wait < 10000 && (register(STATUS_A) & 0x80) != 0; wait++) {
                // it is counting on just now, for at most 2 ms
            }
            stable = pass > 0;
            for (int i = 0; i < v.length; i++) {
                final int value = register(REGISTERS[i]);
                if (value != v[i]) {
                    stable = false;
                }
                v[i] = value;
            }
        }
        final int status = register(STATUS_B);
        final boolean pm = (v[2] & 0x80) != 0;
        v[2] = v[2] & 0x7f;
        if ((status & 0x04) == 0) {
            for (int i = 0; i < v.length; i++) {
                v[i] = ((v[i] >> 4) & 0xf) * 10 + (v[i] & 0xf);
            }
        }
        if ((status & 0x02) == 0) { // a clock with 12 hours
            v[2] = v[2] % 12 + (pm ? 12 : 0);
        }
        if (!stable || v[0] > 59 || v[1] > 59 || v[2] > 23 || v[3] < 1 || v[3] > 31
                || v[4] < 1 || v[4] > 12 || v[5] > 99) {
            if (date == 0) {
                date = FIRST_DATE;
            }
            return; // the last good time is better than nonsense
        }
        final int yearsSince1980 = v[5] >= 80 ? v[5] - 80 : v[5] + 20;
        date = (yearsSince1980 << 9) | (v[4] << 5) | v[3];
        time = (v[2] << 11) | (v[1] << 5) | (v[0] >> 1);
    }

    // ---------------------------------------------------------------- seconds since 1970

    /** @return days from 1980-01-01 to the first day of a month; month 1 to 13 */
    private static int daysBefore(int yearsSince1980, int month) {
        // Each fourth year from 1980 on has 366 days, but not 2100
        int days = yearsSince1980 * 365 + (yearsSince1980 + 3) / 4;
        if (yearsSince1980 > 120) {
            days--;
        }
        for (int m = 1; m < month; m++) {
            days += daysOf(yearsSince1980, m);
        }
        return days;
    }

    private static int daysOf(int yearsSince1980, int month) {
        if (month == 2) {
            return yearsSince1980 % 4 == 0 && yearsSince1980 != 120 ? 29 : 28;
        }
        return month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31;
    }

    /** @return seconds since 1970-01-01 in the time zone of the clock, 0 if there is no valid date */
    static int toSeconds(int date, int time) {
        final int month = (date >> 5) & 0xf;
        final int day = date & 0x1f;
        final int years = (date >> 9) & 0x7f;
        if (month < 1 || month > 12 || day < 1 || years > 57) { // an int ends in January 2038
            return 0;
        }
        return (DAYS_TO_1980 + daysBefore(years, month) + day - 1) * SECONDS_PER_DAY
            + ((time >> 11) & 0x1f) * 3600 + ((time >> 5) & 0x3f) * 60 + (time & 0x1f) * 2;
    }

    static int dateOf(int seconds) {
        int days = seconds / SECONDS_PER_DAY - DAYS_TO_1980;
        if (seconds < 0 || days < 0) {
            return FIRST_DATE;
        }
        int years = 0;
        while (daysBefore(years + 1, 1) <= days) {
            years++;
        }
        days -= daysBefore(years, 1);
        int month = 1;
        while (days >= daysOf(years, month)) {
            days -= daysOf(years, month);
            month++;
        }
        return (years << 9) | (month << 5) | (days + 1);
    }

    static int timeOf(int seconds) {
        if (seconds < DAYS_TO_1980 * SECONDS_PER_DAY) {
            return 0;
        }
        final int rest = seconds % SECONDS_PER_DAY;
        return ((rest / 3600) << 11) | ((rest / 60 % 60) << 5) | (rest % 60 / 2);
    }
}
