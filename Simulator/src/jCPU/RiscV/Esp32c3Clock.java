package jCPU.RiscV;

import java.util.function.LongSupplier;

/**
 * Simulated time for the ESP32-C3 peripherals, derived from the CPU cycle
 * count: one executed instruction is one cycle of a 160 MHz CPU clock (the
 * ESP-IDF default for this chip). Timers ask it how many ticks of their own
 * clock have elapsed.
 */
public final class Esp32c3Clock {
    public static final long CPU_HZ = 160_000_000L;
    public static final long XTAL_HZ = 40_000_000L;
    public static final long APB_HZ = 80_000_000L;
    public static final long SYSTIMER_HZ = 16_000_000L;   // XTAL / 2.5
    public static final long RC_SLOW_HZ = 136_000L;
    public static final long RC_FAST_D256_HZ = 17_500_000L / 256;
    public static final long XTAL32K_HZ = 32_768L;

    private final LongSupplier cpuCycles;

    public Esp32c3Clock(LongSupplier cpuCycles) {
        this.cpuCycles = cpuCycles;
    }

    public long cpuCycles() {
        return cpuCycles.getAsLong();
    }

    /** Ticks of a clock running at {@code hz} since time zero. */
    public long ticks(long hz) {
        long c = cpuCycles();
        // c * hz overflows only after ~10^11 cycles at 80 MHz; split to be safe
        return (c / CPU_HZ) * hz + (c % CPU_HZ) * hz / CPU_HZ;
    }
}
