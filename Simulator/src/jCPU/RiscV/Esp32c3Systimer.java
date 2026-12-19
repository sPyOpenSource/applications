package jCPU.RiscV;

/**
 * ESP32-C3 SYSTIMER (0x60023000): two 52-bit counters at 16 MHz and three
 * comparators. Register layout from ESP-IDF {@code soc/systimer_reg.h}.
 *
 * <ul>
 *   <li>A counter runs while its WORK_EN bit in CONF is set. Writing UPDATE
 *       to UNITn_OP latches it into UNITn_VALUE_HI/LO and sets VALUE_VALID;
 *       writing UNITn_LOAD loads UNITn_LOAD_HI/LO into it.</li>
 *   <li>Writing COMPn_LOAD arms comparator n from TARGETn_HI/LO (one-shot)
 *       or TARGETn_CONF.PERIOD (periodic), on the unit TARGETn_CONF selects.
 *       When an enabled comparator is reached, its INT_RAW bit is set; a
 *       periodic one re-arms itself. INT_ST = INT_RAW &amp; INT_ENA; writing
 *       INT_CLR clears bits.</li>
 * </ul>
 * Comparators are evaluated when time is read, i.e. on register reads and
 * {@link #interruptStatus()}; the loader connects them to the interrupt matrix.
 */
public final class Esp32c3Systimer implements RegisterPeripheral {
    public static final int CONF = 0x00;
    public static final int UNIT0_OP = 0x04, UNIT1_OP = 0x08;
    public static final int UNIT0_LOAD_HI = 0x0c, UNIT0_LOAD_LO = 0x10;
    public static final int UNIT1_LOAD_HI = 0x14, UNIT1_LOAD_LO = 0x18;
    public static final int TARGET0_HI = 0x1c;              // TARGETn_HI = 0x1c + 8n, _LO = 0x20 + 8n
    public static final int TARGET0_CONF = 0x34;            // TARGETn_CONF = 0x34 + 4n
    public static final int UNIT0_VALUE_HI = 0x40, UNIT0_VALUE_LO = 0x44;
    public static final int UNIT1_VALUE_HI = 0x48, UNIT1_VALUE_LO = 0x4c;
    public static final int COMP0_LOAD = 0x50;              // COMPn_LOAD = 0x50 + 4n
    public static final int UNIT0_LOAD = 0x5c, UNIT1_LOAD = 0x60;
    public static final int INT_ENA = 0x64, INT_RAW = 0x68, INT_CLR = 0x6c, INT_ST = 0x70;
    public static final int DATE = 0xfc;

    public static final int UPDATE = 1 << 30, VALUE_VALID = 1 << 29;
    public static final int UNIT0_WORK_EN = 1 << 30, UNIT1_WORK_EN = 1 << 29;
    public static final int PERIOD_MODE = 1 << 30, TIMER_UNIT_SEL = 1 << 31;
    private static final long MASK52 = (1L << 52) - 1;

    private final Esp32c3Clock clock;
    private final int[] regs = new int[0x100 / 4];

    // Counter n = base[n] + (ticks now - start[n]) while running, else base[n].
    private final long[] base = new long[2];
    private final long[] start = new long[2];
    private final boolean[] running = new boolean[2];
    private final long[] latch = new long[2];
    private final boolean[] valid = new boolean[2];

    private final long[] alarm = new long[3];
    private final boolean[] armed = new boolean[3];
    private int intRaw;

    public Esp32c3Systimer(Esp32c3Clock clock) {
        this.clock = clock;
        // Reset value: unit 0 counting, stalled with core 0 (IDF reconfigures as needed)
        regs[CONF / 4] = UNIT0_WORK_EN | (1 << 28);
        running[0] = true;
    }

    private long now() {
        return clock.ticks(Esp32c3Clock.SYSTIMER_HZ);
    }

    /** Current value of counter {@code unit}. */
    public long value(int unit) {
        long v = running[unit] ? base[unit] + (now() - start[unit]) : base[unit];
        return v & MASK52;
    }

    private void setRunning(int unit, boolean on) {
        if (on == running[unit]) return;
        base[unit] = value(unit);
        start[unit] = now();
        running[unit] = on;
    }

    private void updateComparators() {
        int conf = regs[CONF / 4];
        for (int n = 0; n < 3; n++) {
            boolean workEn = (conf & (1 << (24 - n))) != 0;
            if (!armed[n] || !workEn) continue;
            int tconf = regs[(TARGET0_CONF + 4 * n) / 4];
            long v = value((tconf & TIMER_UNIT_SEL) != 0 ? 1 : 0);
            if (v >= alarm[n]) {
                intRaw |= 1 << n;
                long period = tconf & 0x03FFFFFF;
                if ((tconf & PERIOD_MODE) != 0 && period > 0) {
                    alarm[n] += ((v - alarm[n]) / period + 1) * period;
                } else {
                    armed[n] = false;
                }
            }
        }
    }

    /** INT_ST: bit n set while comparator n's interrupt is raised and enabled. */
    public int interruptStatus() {
        updateComparators();
        return intRaw & regs[INT_ENA / 4];
    }

    /** True if any enabled comparator interrupt is raised. */
    public boolean interruptPending() {
        updateComparators();
        return (intRaw & regs[INT_ENA / 4]) != 0;
    }

    @Override
    public int readWord(int offset) {
        switch (offset) {
        case UNIT0_OP: return valid[0] ? VALUE_VALID : 0;
        case UNIT1_OP: return valid[1] ? VALUE_VALID : 0;
        case UNIT0_VALUE_HI: return (int) (latch[0] >>> 32);
        case UNIT0_VALUE_LO: return (int) latch[0];
        case UNIT1_VALUE_HI: return (int) (latch[1] >>> 32);
        case UNIT1_VALUE_LO: return (int) latch[1];
        case UNIT0_LOAD: case UNIT1_LOAD: case INT_CLR:
            return 0;
        case INT_RAW:
            updateComparators();
            return intRaw;
        case INT_ST:
            updateComparators();
            return intRaw & regs[INT_ENA / 4];
        case DATE: return 0x2006171;
        default:
            if (offset >= COMP0_LOAD && offset < COMP0_LOAD + 12) return 0;
            return offset >= 0 && offset < 0x100 ? regs[offset / 4] : 0;
        }
    }

    @Override
    public void writeWord(int offset, int value) {
        switch (offset) {
        case CONF:
            regs[CONF / 4] = value;
            setRunning(0, (value & UNIT0_WORK_EN) != 0);
            setRunning(1, (value & UNIT1_WORK_EN) != 0);
            return;
        case UNIT0_OP: case UNIT1_OP: {
            int unit = offset == UNIT0_OP ? 0 : 1;
            if ((value & UPDATE) != 0) {
                latch[unit] = value(unit);
                valid[unit] = true;
            }
            return;
        }
        case UNIT0_LOAD: case UNIT1_LOAD: {
            int unit = offset == UNIT0_LOAD ? 0 : 1;
            if ((value & 1) != 0) {
                int hiReg = unit == 0 ? UNIT0_LOAD_HI : UNIT1_LOAD_HI;
                long load = ((long) (regs[hiReg / 4] & 0xFFFFF) << 32) | (regs[(hiReg + 4) / 4] & 0xFFFFFFFFL);
                base[unit] = load;
                start[unit] = now();
            }
            return;
        }
        case INT_CLR:
            updateComparators();
            intRaw &= ~value;
            return;
        case INT_RAW:
            intRaw |= value & 7; // software can set raw bits
            return;
        case INT_ST: case DATE: case UNIT0_VALUE_HI: case UNIT0_VALUE_LO: case UNIT1_VALUE_HI: case UNIT1_VALUE_LO:
            return; // read-only
        default:
            if (offset >= COMP0_LOAD && offset < COMP0_LOAD + 12) {
                if ((value & 1) != 0) {
                    arm((offset - COMP0_LOAD) / 4);
                }
                return;
            }
            if (offset >= 0 && offset < 0x100) {
                regs[offset / 4] = value;
            }
        }
    }

    private void arm(int n) {
        int tconf = regs[(TARGET0_CONF + 4 * n) / 4];
        if ((tconf & PERIOD_MODE) != 0) {
            long v = value((tconf & TIMER_UNIT_SEL) != 0 ? 1 : 0);
            alarm[n] = v + (tconf & 0x03FFFFFF);
        } else {
            long hi = regs[(TARGET0_HI + 8 * n) / 4] & 0xFFFFF;
            long lo = regs[(TARGET0_HI + 8 * n + 4) / 4] & 0xFFFFFFFFL;
            alarm[n] = (hi << 32) | lo;
        }
        armed[n] = true;
    }
}
