package jx.awt;

import jx.awt.peer.TaskStrip;
import jx.timer.AlarmClock;
import jx.zero.IRQ;
import jx.zero.InitialNaming;
import jx.zero.LookupHelper;
import jx.zero.Naming;
import jx.zero.Ports;

/**
 * Shows the date and time of the PC's real-time clock in the task bar. The clock
 * is shown as it is set: there is no time zone.
 */
final class ClockThread extends Thread {

    private static final int INTERVAL_MILLIS = 5000;

    private static final int SELECT = 0x70;
    private static final int DATA = 0x71;
    private static final int MINUTE = 0x02;
    private static final int HOUR = 0x04;
    private static final int DAY = 0x07;
    private static final int MONTH = 0x08;
    private static final int STATUS_A = 0x0a;
    private static final int STATUS_B = 0x0b;

    private static final String[] MONTHS = {
	"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    };

    private final TaskStrip strip;
    private final Naming naming = InitialNaming.getInitialNaming();
    private final Ports ports = (Ports) naming.lookup("Ports");
    private final IRQ irq = (IRQ) naming.lookup("IRQ");

    ClockThread(TaskStrip strip) {
	super("Clock");
	this.strip = strip;
    }

    @Override
    public void run() {
	final AlarmClock timer = (AlarmClock) LookupHelper.waitUntilPortalAvailable(naming, AlarmClock.PORTAL_NAME);
	while (true) {
	    final String now = read();
	    if (now != null)
		strip.setTime(now);
	    timer.sleep(INTERVAL_MILLIS);
	}
    }

    /** The driver of the timer uses the same two ports in its interrupt handler. */
    private int register(int index) {
	irq.disableAll();
	ports.outb_p(SELECT, (byte) index);
	final int value = ports.inb_p(DATA) & 0xff;
	irq.enableAll();
	return value;
    }

    /** @return such as "22 Dec 08:13", or null if the clock gives no sense */
    private String read() {
	int minute = 0;
	int hour = 0;
	int day = 0;
	int month = 0;
	boolean stable = false;
	// the clock may count on between two registers: read until two passes agree
	for (int i = 0; i < 5 && !stable; i++) {
	    for (int wait = 0; wait < 10000 && (register(STATUS_A) & 0x80) != 0; wait++) {
	    }
	    final int m = register(MINUTE);
	    final int h = register(HOUR);
	    final int d = register(DAY);
	    final int mo = register(MONTH);
	    stable = i > 0 && m == minute && h == hour && d == day && mo == month;
	    minute = m;
	    hour = h;
	    day = d;
	    month = mo;
	}
	final int status = register(STATUS_B);
	final boolean pm = (hour & 0x80) != 0;
	hour &= 0x7f;
	if ((status & 0x04) == 0) {
	    minute = fromBCD(minute);
	    hour = fromBCD(hour);
	    day = fromBCD(day);
	    month = fromBCD(month);
	}
	if ((status & 0x02) == 0) // a clock with 12 hours
	    hour = hour % 12 + (pm ? 12 : 0);
	if (!stable || minute > 59 || hour > 23 || day < 1 || day > 31 || month < 1 || month > 12)
	    return null;
	return day + " " + MONTHS[month - 1] + " " + twoDigits(hour) + ":" + twoDigits(minute);
    }

    private static int fromBCD(int bcd) {
	return ((bcd >> 4) & 0xf) * 10 + (bcd & 0xf);
    }

    private static String twoDigits(int n) {
	return n < 10 ? "0" + n : "" + n;
    }
}
