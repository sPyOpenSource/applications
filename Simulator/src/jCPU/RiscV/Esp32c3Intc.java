package jCPU.RiscV;

import java.util.function.BooleanSupplier;

/**
 * ESP32-C3 interrupt matrix and CPU interrupt controller (INTERRUPT_CORE0,
 * 0x600C2000), per ESP-IDF's {@code interrupt_core0_reg.h}.
 * <ul>
 *   <li>0x000-0x0F4 source map: source n's register (4n) holds the CPU
 *       interrupt (1-31) it drives; 0 means not routed.</li>
 *   <li>0x0F8/0x0FC INTR_STATUS_0/1: raw level of every source.</li>
 *   <li>0x104 CPU_INT_ENABLE, 0x108 CPU_INT_TYPE (1 = edge), 0x10C CPU_INT_CLEAR
 *       (clears latched edges), 0x110 CPU_INT_EIP_STATUS (pending),
 *       0x114 + 4n CPU_INT_PRI_n (1-15), 0x194 CPU_INT_THRESH.</li>
 * </ul>
 * A CPU interrupt is taken when it is enabled, pending, and its priority is
 * nonzero and at least the threshold (ESP-IDF: "interrupts with priority
 * levels lower than the threshold are masked"); the highest priority wins. Level interrupts are
 * pending while a routed source is high; edge interrupts latch a rising
 * edge until cleared. Peripherals {@link #connect} their interrupt lines.
 */
public final class Esp32c3Intc implements RegisterPeripheral, CPU.InterruptController {
    public static final int SOURCES = 62;
    public static final int INTR_STATUS_0 = 0xF8, INTR_STATUS_1 = 0xFC, CLOCK_GATE = 0x100;
    public static final int CPU_INT_ENABLE = 0x104, CPU_INT_TYPE = 0x108, CPU_INT_CLEAR = 0x10C;
    public static final int CPU_INT_EIP_STATUS = 0x110, CPU_INT_PRI_0 = 0x114, CPU_INT_THRESH = 0x194;

    // interrupt sources (soc/interrupts.h)
    public static final int SRC_UART0 = 21, SRC_USB_SERIAL_JTAG = 26, SRC_TG0_T0 = 32, SRC_TG1_T0 = 34;
    public static final int SRC_SYSTIMER_TARGET0 = 37, SRC_APB_ADC = 43, SRC_FROM_CPU_INTR0 = 50;

    private final int[] map = new int[SOURCES];
    private final BooleanSupplier[] lines = new BooleanSupplier[SOURCES];
    private final int[] priority = new int[32];
    private int enable, type, threshold, clockGate;
    private int edgeLatched, previousLevels;
    private int[] active = new int[0];   // connected sources routed to an enabled interrupt
    private boolean dirty = true;

    /** Connects the interrupt line of {@code source}. */
    public void connect(int source, BooleanSupplier line) {
        lines[source] = line;
        dirty = true;
    }

    private void rebuild() {
        int n = 0;
        int[] list = new int[SOURCES];
        for (int s = 0; s < SOURCES; s++) {
            if (lines[s] != null && map[s] != 0 && (enable & (1 << map[s])) != 0) {
                list[n++] = s;
            }
        }
        active = java.util.Arrays.copyOf(list, n);
        dirty = false;
    }

    /** Bit n set when CPU interrupt n is driven high by a routed, enabled source. */
    private int levels() {
        if (dirty) {
            rebuild();
        }
        int lv = 0;
        for (int s : active) {
            if (lines[s].getAsBoolean()) {
                lv |= 1 << map[s];
            }
        }
        return lv;
    }

    /** Pending CPU interrupts (bit n = interrupt n). */
    public int pending() {
        int lv = levels();
        edgeLatched |= lv & ~previousLevels & type;
        previousLevels = lv;
        return ((lv & ~type) | edgeLatched) & ~1; // interrupt 0 does not exist
    }

    @Override
    public int nextInterrupt() {
        if (enable == 0) {
            return 0;
        }
        int p = pending() & enable;
        int best = 0, bestPri = Math.max(threshold, 1) - 1;
        while (p != 0) {
            int n = Integer.numberOfTrailingZeros(p);
            p &= p - 1;
            if (priority[n] > bestPri) {
                best = n;
                bestPri = priority[n];
            }
        }
        return best;
    }

    public int priority(int n) { return priority[n]; }
    public int threshold() { return threshold; }
    public int enabled() { return enable; }
    public int routing(int source) { return map[source]; }

    @Override
    public int readWord(int offset) {
        if (offset >= 0 && offset < SOURCES * 4) {
            return map[offset >> 2];
        }
        if (offset >= CPU_INT_PRI_0 && offset < CPU_INT_PRI_0 + 32 * 4) {
            return priority[(offset - CPU_INT_PRI_0) >> 2];
        }
        switch (offset) {
        case INTR_STATUS_0: return sourceLevels(0);
        case INTR_STATUS_1: return sourceLevels(32);
        case CLOCK_GATE: return clockGate;
        case CPU_INT_ENABLE: return enable;
        case CPU_INT_TYPE: return type;
        case CPU_INT_EIP_STATUS: return pending();
        case CPU_INT_THRESH: return threshold;
        default: return 0;
        }
    }

    private int sourceLevels(int first) {
        int v = 0;
        for (int i = 0; i < 32 && first + i < SOURCES; i++) {
            BooleanSupplier l = lines[first + i];
            if (l != null && l.getAsBoolean()) {
                v |= 1 << i;
            }
        }
        return v;
    }

    @Override
    public void writeWord(int offset, int value) {
        if (offset >= 0 && offset < SOURCES * 4) {
            map[offset >> 2] = value & 0x1F;
            dirty = true;
            return;
        }
        if (offset >= CPU_INT_PRI_0 && offset < CPU_INT_PRI_0 + 32 * 4) {
            priority[(offset - CPU_INT_PRI_0) >> 2] = value & 0xF;
            return;
        }
        switch (offset) {
        case CLOCK_GATE: clockGate = value; break;
        case CPU_INT_ENABLE: enable = value; dirty = true; break;
        case CPU_INT_TYPE: type = value; break;
        case CPU_INT_CLEAR: edgeLatched &= ~value; break;
        case CPU_INT_THRESH: threshold = value & 0xF; break;
        default: break;
        }
    }
}
