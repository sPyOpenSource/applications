package jCPU.RiscV;

/**
 * ESP32-C3 SYSTEM registers (0x600C0000). Registers read back what was
 * written; SYSTEM_CPU_INTR_FROM_CPU_n (0x28 + 4n) bit 0 drives interrupt
 * source FROM_CPU_INTRn, which FreeRTOS uses to yield.
 */
public final class Esp32c3System implements RegisterPeripheral {
    public static final int CPU_INTR_FROM_CPU_0 = 0x28;

    private final int[] regs = new int[0x1000 / 4];

    /** Level of the software interrupt FROM_CPU_INTRn. */
    public boolean fromCpu(int n) {
        return (regs[(CPU_INTR_FROM_CPU_0 >> 2) + n] & 1) != 0;
    }

    @Override
    public int readWord(int offset) {
        return offset >= 0 && offset < 0x1000 ? regs[offset >> 2] : 0;
    }

    @Override
    public void writeWord(int offset, int value) {
        if (offset >= 0 && offset < 0x1000) {
            regs[offset >> 2] = value;
        }
    }
}
