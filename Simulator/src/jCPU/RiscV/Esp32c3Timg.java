package jCPU.RiscV;

/**
 * ESP32-C3 timer group (TIMG0 at 0x6001F000, TIMG1 at 0x60020000). Register
 * layout from ESP-IDF {@code soc/timer_group_reg.h}.
 *
 * <ul>
 *   <li>Timer T0: a 54-bit up/down counter clocked by APB (80 MHz) or XTAL
 *       (40 MHz, T0_USE_XTAL) through a 16-bit divider. T0UPDATE latches it
 *       into T0LO/T0HI, T0LOAD loads T0LOADLO/HI. With T0_ALARM_EN set,
 *       reaching T0ALARMLO/HI raises INT_RAW bit 0, clears ALARM_EN and,
 *       with AUTORELOAD, reloads the counter.</li>
 *   <li>RTC slow-clock calibration: setting RTC_CALI_START in RTCCALICFG
 *       completes at once: RTC_CALI_RDY is set and RTCCALICFG1 holds the
 *       XTAL cycles that RTC_CALI_MAX cycles of the selected slow clock take.
 *       It never times out.</li>
 *   <li>The watchdog registers are kept but the watchdog never fires.</li>
 * </ul>
 * Interrupt delivery to the CPU is not modelled.
 */
public final class Esp32c3Timg implements RegisterPeripheral {
    public static final int T0CONFIG = 0x00, T0LO = 0x04, T0HI = 0x08, T0UPDATE = 0x0c;
    public static final int T0ALARMLO = 0x10, T0ALARMHI = 0x14;
    public static final int T0LOADLO = 0x18, T0LOADHI = 0x1c, T0LOAD = 0x20;
    public static final int RTCCALICFG = 0x68, RTCCALICFG1 = 0x6c, RTCCALICFG2 = 0x80;
    public static final int INT_ENA = 0x70, INT_RAW = 0x74, INT_ST = 0x78, INT_CLR = 0x7c;
    public static final int NTIMERS_DATE = 0xf8;

    public static final int T0_EN = 1 << 31, T0_INCREASE = 1 << 30, T0_AUTORELOAD = 1 << 29;
    public static final int T0_ALARM_EN = 1 << 10, T0_USE_XTAL = 1 << 9;
    public static final int RTC_CALI_START = 1 << 31, RTC_CALI_RDY = 1 << 15, RTC_CALI_START_CYCLING = 1 << 12;
    private static final long MASK54 = (1L << 54) - 1;

    private final Esp32c3Clock clock;
    private final int[] regs = new int[0x100 / 4];
    private int intRaw;

    // T0 = base + direction * (source ticks since start) / divider while enabled
    private long base;
    private long startTicks;
    private long latch;

    public Esp32c3Timg(Esp32c3Clock clock) {
        this.clock = clock;
        regs[T0CONFIG / 4] = T0_INCREASE | T0_AUTORELOAD | (1 << 13); // reset: up, autoreload, divider 1
        startTicks = sourceTicks(regs[T0CONFIG / 4]);
    }

    private long sourceTicks(int config) {
        return clock.ticks((config & T0_USE_XTAL) != 0 ? Esp32c3Clock.XTAL_HZ : Esp32c3Clock.APB_HZ);
    }

    private static int divider(int config) {
        int d = (config >>> 13) & 0xFFFF;
        return d == 0 ? 65536 : d < 2 ? 2 : d; // divider values 0 and 1 mean 65536 and 2
    }

    /** Current T0 count. */
    public long value() {
        int config = regs[T0CONFIG / 4];
        if ((config & T0_EN) == 0) {
            return base & MASK54;
        }
        long elapsed = (sourceTicks(config) - startTicks) / divider(config);
        return ((config & T0_INCREASE) != 0 ? base + elapsed : base - elapsed) & MASK54;
    }

    /** Re-bases the counter so a configuration change takes effect from now. */
    private void rebase(int newConfig) {
        base = value();
        startTicks = sourceTicks(newConfig);
    }

    private void checkAlarm() {
        int config = regs[T0CONFIG / 4];
        if ((config & T0_ALARM_EN) == 0) return;
        long alarm = ((long) (regs[T0ALARMHI / 4] & 0x3FFFFF) << 32) | (regs[T0ALARMLO / 4] & 0xFFFFFFFFL);
        long v = value();
        boolean up = (config & T0_INCREASE) != 0;
        if (up ? v >= alarm : v <= alarm) {
            intRaw |= 1;
            regs[T0CONFIG / 4] = config & ~T0_ALARM_EN;
            if ((config & T0_AUTORELOAD) != 0) {
                base = loadValue();
                startTicks = sourceTicks(config);
            }
        }
    }

    private long loadValue() {
        return ((long) (regs[T0LOADHI / 4] & 0x3FFFFF) << 32) | (regs[T0LOADLO / 4] & 0xFFFFFFFFL);
    }

    /** True if an enabled timer interrupt is raised. */
    public boolean interruptPending() {
        checkAlarm();
        return (intRaw & regs[INT_ENA / 4]) != 0;
    }

    @Override
    public int readWord(int offset) {
        switch (offset) {
        case T0CONFIG:
            checkAlarm();
            return regs[T0CONFIG / 4];
        case T0LO: return (int) latch;
        case T0HI: return (int) (latch >>> 32);
        case T0UPDATE: case T0LOAD: case INT_CLR:
            return 0;
        case RTCCALICFG1: case RTCCALICFG:
            return regs[offset / 4];
        case RTCCALICFG2:
            return regs[offset / 4] & ~1; // RTC_CALI_TIMEOUT never set
        case INT_RAW:
            checkAlarm();
            return intRaw;
        case INT_ST:
            checkAlarm();
            return intRaw & regs[INT_ENA / 4];
        case NTIMERS_DATE:
            return 0x2006191;
        default:
            return offset >= 0 && offset < 0x100 ? regs[offset / 4] : 0;
        }
    }

    @Override
    public void writeWord(int offset, int value) {
        switch (offset) {
        case T0CONFIG:
            rebase(value);
            regs[T0CONFIG / 4] = value;
            return;
        case T0UPDATE:
            latch = value();
            return;
        case T0LOAD:
            base = loadValue();
            startTicks = sourceTicks(regs[T0CONFIG / 4]);
            return;
        case RTCCALICFG:
            if ((value & (RTC_CALI_START | RTC_CALI_START_CYCLING)) != 0) {
                value |= RTC_CALI_RDY;
                regs[RTCCALICFG1 / 4] = (int) (calibrate(value) << 7) | 1; // CALI_VALUE, CYCLING_DATA_VLD
            } else {
                value &= ~RTC_CALI_RDY;
            }
            regs[RTCCALICFG / 4] = value;
            return;
        case RTCCALICFG1:
            return; // read-only result
        case INT_CLR:
            checkAlarm();
            intRaw &= ~value;
            return;
        case INT_RAW: case INT_ST: case NTIMERS_DATE:
            return;
        default:
            if (offset >= 0 && offset < 0x100) {
                regs[offset / 4] = value;
            }
        }
    }

    /** XTAL cycles taken by RTC_CALI_MAX cycles of the selected slow clock. */
    private static long calibrate(int cfg) {
        long slowCycles = (cfg >>> 16) & 0x7FFF;
        long hz;
        switch ((cfg >>> 13) & 3) {
        case 1: hz = Esp32c3Clock.RC_FAST_D256_HZ; break;
        case 2: hz = Esp32c3Clock.XTAL32K_HZ; break;
        default: hz = Esp32c3Clock.RC_SLOW_HZ; break;
        }
        return Math.min(slowCycles * Esp32c3Clock.XTAL_HZ / hz, (1L << 25) - 1);
    }
}
