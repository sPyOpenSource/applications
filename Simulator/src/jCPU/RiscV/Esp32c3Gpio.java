package jCPU.RiscV;

/**
 * ESP32-C3 GPIO (0x60004000) and IO_MUX (0x60009000) for GPIO0..21, per
 * ESP-IDF {@code soc/gpio_reg.h} and {@code soc/io_mux_reg.h}.
 * <ul>
 *   <li>GPIO 0x04 OUT and 0x20 ENABLE, each with W1TS/W1TC at +4/+8;
 *       0x44 STATUS with W1TS/W1TC at 0x48/0x4C.</li>
 *   <li>GPIO 0x3C IN: a pin driven from outside ({@link #setInput}) reads
 *       that level; else an output-enabled pin reads its OUT bit; else its
 *       IO_MUX pull: pull-up reads 1, pull-down or none reads 0.</li>
 *   <li>IO_MUX 0x04 + 4n is GPIOn's pad register: FUN_WPD bit 7, FUN_WPU
 *       bit 8, FUN_IE bit 9.</li>
 *   <li>Every other register (pin config, GPIO matrix, strapping) reads
 *       back the last value written.</li>
 * </ul>
 * GPIO interrupts are not raised.
 */
public final class Esp32c3Gpio implements RegisterPeripheral {
    public static final int PINS = 22, PIN_MASK = (1 << PINS) - 1;
    public static final int OUT = 0x04, OUT_W1TS = 0x08, OUT_W1TC = 0x0C;
    public static final int ENABLE = 0x20, ENABLE_W1TS = 0x24, ENABLE_W1TC = 0x28;
    public static final int IN = 0x3C, STATUS = 0x44, STATUS_W1TS = 0x48, STATUS_W1TC = 0x4C;
    public static final int IO_MUX_GPIO0 = 0x04;  // IO_MUX_GPIOn_REG = 0x04 + 4n
    public static final int FUN_WPD = 1 << 7, FUN_WPU = 1 << 8, FUN_IE = 1 << 9;

    private final int[] regs = new int[0x1000 / 4];
    private final int[] mux = new int[0x100 / 4];
    private int driven;     // pins driven from outside
    private int drivenHigh; // their levels

    /** Drives {@code pin} from outside the chip ({@code true} high, {@code false} low), or releases it ({@code null}). */
    public void setInput(int pin, Boolean level) {
        int bit = 1 << pin;
        if (level == null) {
            driven &= ~bit;
        } else {
            driven |= bit;
            drivenHigh = level ? drivenHigh | bit : drivenHigh & ~bit;
        }
    }

    /** The level each pin reads, one bit per pin. */
    public int levels() {
        int enabled = regs[ENABLE >> 2];
        int pullUp = 0;
        for (int n = 0; n < PINS; n++) {
            if ((mux[(IO_MUX_GPIO0 >> 2) + n] & FUN_WPU) != 0) {
                pullUp |= 1 << n;
            }
        }
        int level = (driven & drivenHigh) | (~driven & enabled & regs[OUT >> 2]) | (~driven & ~enabled & pullUp);
        return level & PIN_MASK;
    }

    /** OUT: the level each pin drives when output-enabled. */
    public int output() {
        return regs[OUT >> 2];
    }

    /** ENABLE: which pins are outputs. */
    public int enabled() {
        return regs[ENABLE >> 2];
    }

    @Override
    public int readWord(int offset) {
        if (offset == IN) {
            return levels();
        }
        if (offset == OUT_W1TS || offset == OUT_W1TC || offset == ENABLE_W1TS || offset == ENABLE_W1TC
                || offset == STATUS_W1TS || offset == STATUS_W1TC) {
            return 0;
        }
        return offset >= 0 && offset < 0x1000 ? regs[offset >> 2] : 0;
    }

    @Override
    public void writeWord(int offset, int value) {
        switch (offset) {
        case OUT: case ENABLE: case STATUS:
            regs[offset >> 2] = value & PIN_MASK; break;
        case OUT_W1TS: case ENABLE_W1TS: case STATUS_W1TS:
            regs[(offset - 4) >> 2] |= value & PIN_MASK; break;
        case OUT_W1TC: case ENABLE_W1TC: case STATUS_W1TC:
            regs[(offset - 8) >> 2] &= ~value; break;
        case IN:
            break; // read-only
        default:
            if (offset >= 0 && offset < 0x1000) {
                regs[offset >> 2] = value;
            }
        }
    }

    /** The IO_MUX registers, to map at 0x60009000. */
    public RegisterPeripheral ioMux() {
        return new RegisterPeripheral() {
            @Override
            public int readWord(int offset) {
                return offset >= 0 && offset < 0x100 ? mux[offset >> 2] : 0;
            }

            @Override
            public void writeWord(int offset, int value) {
                if (offset >= 0 && offset < 0x100) {
                    mux[offset >> 2] = value;
                }
            }
        };
    }
}
