package jx.devices.fb.intel;

/** Settings of a PLL for HDMI: clock = 96 MHz * m / (n + 2) / (p1 * p2). */
final class PixelClock {

    private static final int REFERENCE = 96000;
    private static final int LOWEST_VCO = 1750000;
    private static final int HIGHEST_VCO = 3500000;
    private static final int FAST = 165000;

    /** For the registers FP0 and FP1 */
    final int dividers;
    /** For the register DPLL */
    final int control;
    /** What comes out, in kHz */
    final int clock;

    private PixelClock(int n, int m1, int m2, int p1, int p2, int clock) {
        this.dividers = n << 16 | m1 << 8 | m2;
        this.control = IntelRegisters.DPLL_ENABLE | IntelRegisters.DPLL_HIGH_SPEED
            | IntelRegisters.DPLL_NO_VGA | IntelRegisters.DPLL_SERIAL
            | (p2 == 5 ? IntelRegisters.DPLL_P2_5 : 0)
            | 1 << p1 - 1 << IntelRegisters.DPLL_P1_SHIFT | IntelRegisters.DPLL_PHASE;
        this.clock = clock;
    }

    /** @return the settings that come closest, null if none is within 0.6 percent */
    static PixelClock find(int wanted) {
        final int p2 = wanted < FAST ? 10 : 5;
        int smallest = (wanted >> 8) + (wanted >> 9);
        int lastN = 4;
        PixelClock best = null;
        // A small n and a large m1 are better for the hardware
        for (int n = 1; n <= lastN; n++) {
            for (int m1 = 23; m1 >= 16; m1--) {
                for (int m2 = 11; m2 >= 5; m2--) {
                    final int m = 5 * (m1 + 2) + m2 + 2;
                    final int vco = divide(REFERENCE * m, n + 2);
                    if (m < 104 || m > 138 || vco < LOWEST_VCO || vco > HIGHEST_VCO) {
                        continue;
                    }
                    for (int p1 = 8; p1 >= 1; p1--) {
                        final int clock = divide(vco, p1 * p2);
                        final int error = clock > wanted ? clock - wanted : wanted - clock;
                        if (error < smallest) {
                            smallest = error;
                            lastN = n;
                            best = new PixelClock(n, m1, m2, p1, p2, clock);
                        }
                    }
                }
            }
        }
        return best;
    }

    private static int divide(int a, int b) {
        return (a + b / 2) / b;
    }
}
