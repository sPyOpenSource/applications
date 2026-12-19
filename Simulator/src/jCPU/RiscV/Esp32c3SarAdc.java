package jCPU.RiscV;

import java.util.Random;

/**
 * ESP32-C3 SAR ADC controller (APB_SARADC, 0x60040000), one-shot mode only,
 * per ESP-IDF's {@code apb_saradc_reg.h}.
 * <ul>
 *   <li>0x20 ONETIME_SAMPLE: bit 31 selects ADC1, bit 30 ADC2, bits 28:25 the
 *       channel; setting bit 29 (start) converts at once.</li>
 *   <li>0x2C / 0x30 ADC1 / ADC2 data: the 12-bit result.</li>
 *   <li>0x40 INT_ENA, 0x44 INT_RAW, 0x48 INT_ST, 0x4C INT_CLR: bit 31 ADC1
 *       done, bit 30 ADC2 done.</li>
 *   <li>Every other register reads back the last value written.</li>
 * </ul>
 * Each channel reads a set value (mid-scale by default) plus a few LSBs of
 * noise from a fixed-seed generator, so runs repeat but values vary, as
 * firmware seeding its random generator from ADC noise expects.
 */
public final class Esp32c3SarAdc implements RegisterPeripheral {
    public static final int ONETIME_SAMPLE = 0x20, ADC1_DATA = 0x2C, ADC2_DATA = 0x30;
    public static final int INT_ENA = 0x40, INT_RAW = 0x44, INT_ST = 0x48, INT_CLR = 0x4C;
    public static final int ADC1_ONETIME = 1 << 31, ADC2_ONETIME = 1 << 30, ONETIME_START = 1 << 29;
    public static final int ADC1_DONE = 1 << 31, ADC2_DONE = 1 << 30;
    public static final int NOISE = 8; // +/- LSBs

    private final int[] regs = new int[0x400 / 4];
    private final int[][] input = new int[2][16];
    private final int[] data = new int[2];
    private final Random noise = new Random(0x5A4ADCL);
    private int intRaw;

    public Esp32c3SarAdc() {
        for (int[] unit : input) {
            java.util.Arrays.fill(unit, 2048);
        }
    }

    /** Sets the value (0-4095) channel {@code channel} of ADC{@code unit + 1} reads, before noise. */
    public void setInput(int unit, int channel, int value) {
        input[unit][channel] = value;
    }

    public boolean interruptPending() {
        return (intRaw & regs[INT_ENA >> 2]) != 0;
    }

    private int sample(int unit, int channel) {
        int v = input[unit][channel] + noise.nextInt(2 * NOISE + 1) - NOISE;
        return Math.max(0, Math.min(4095, v));
    }

    @Override
    public int readWord(int offset) {
        switch (offset) {
        case ADC1_DATA: return data[0];
        case ADC2_DATA: return data[1];
        case INT_RAW: return intRaw;
        case INT_ST: return intRaw & regs[INT_ENA >> 2];
        case INT_CLR: return 0;
        default: return offset >= 0 && offset < 0x400 ? regs[offset >> 2] : 0;
        }
    }

    @Override
    public void writeWord(int offset, int value) {
        switch (offset) {
        case ONETIME_SAMPLE: {
            boolean start = (value & ONETIME_START) != 0 && (regs[offset >> 2] & ONETIME_START) == 0;
            regs[offset >> 2] = value;
            if (start) {
                int channel = (value >>> 25) & 0xF;
                if ((value & ADC1_ONETIME) != 0) {
                    data[0] = sample(0, channel);
                    intRaw |= ADC1_DONE;
                }
                if ((value & ADC2_ONETIME) != 0) {
                    data[1] = sample(1, channel);
                    intRaw |= ADC2_DONE;
                }
            }
            break;
        }
        case INT_CLR: intRaw &= ~value; break;
        case INT_RAW: case INT_ST: case ADC1_DATA: case ADC2_DATA: break; // read-only
        default:
            if (offset >= 0 && offset < 0x400) {
                regs[offset >> 2] = value;
            }
        }
    }
}
