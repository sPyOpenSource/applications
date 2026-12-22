package jx.devices.fb.intel;

/** What the built-in panel and an HDMI monitor have in common: a pipe, a plane, a pointer, an EDID. */
abstract class Display {

    protected static final int PIPE_MILLIS = 200;
    private static final int FRAME_MILLIS = 200;
    private static final int I2C_MILLIS = 60;
    private static final int EDID_ADDRESS = 0x50;

    protected final GraphicsAccess hw;

    /** Register offsets: 0 for A, PIPE_STEP for B */
    protected int pipe;
    protected int plane;
    protected int cursor;

    protected int width;
    protected int height;
    protected int bytesPerLine;

    protected Display(GraphicsAccess hw) {
        this.hw = hw;
    }

    final int getWidth() {
        return width;
    }

    final int getHeight() {
        return height;
    }

    final int getBytesPerLine() {
        return bytesPerLine;
    }

    /** Offset of the cursor registers for this display */
    final int getCursor() {
        return cursor;
    }

    protected static boolean isShowing(int control, int pipeNumber) {
        return (control & IntelRegisters.DSPCNTR_ENABLE) != 0
            && (control >> IntelRegisters.DSPCNTR_PIPE_SHIFT & 3) == pipeNumber;
    }

    /** For a plane that shows 32 bits per pixel on this pipe */
    protected final int getPlaneControl() {
        return IntelRegisters.DSPCNTR_ENABLE | IntelRegisters.DSPCNTR_XRGB8888
            | (pipe != 0 ? 1 : 0) << IntelRegisters.DSPCNTR_PIPE_SHIFT
            | IntelRegisters.DSPCNTR_NO_TRICKLE_FEED;
    }

    protected void planeOff() {
        hw.write(IntelRegisters.DSPCNTR + plane,
            hw.read(IntelRegisters.DSPCNTR + plane) & ~IntelRegisters.DSPCNTR_ENABLE);
        // This write makes the change valid, at the next frame
        hw.write(IntelRegisters.DSPSURF + plane, 0);
        waitFrames(2);
    }

    protected void planeOn(int control, int stride, int linearOffset, int tileOffset, int surface) {
        hw.write(IntelRegisters.DSPSTRIDE + plane, stride);
        hw.write(IntelRegisters.DSPLINOFF + plane, linearOffset);
        hw.write(IntelRegisters.DSPTILEOFF + plane, tileOffset);
        hw.write(IntelRegisters.DSPCNTR + plane, control);
        hw.write(IntelRegisters.DSPSURF + plane, surface);
    }

    /** @return null if the pipe delivers frames */
    protected String checkRunning() {
        if (!waitFrames(2)) {
            return "no frames";
        }
        final int stat = hw.read(IntelRegisters.PIPESTAT + pipe) & IntelRegisters.PIPESTAT_ENABLE_BITS;
        hw.write(IntelRegisters.PIPESTAT + pipe, stat | IntelRegisters.PIPESTAT_UNDERRUN);
        if (!waitFrames(4)) {
            return "no more frames";
        }
        if ((hw.read(IntelRegisters.PIPESTAT + pipe) & IntelRegisters.PIPESTAT_UNDERRUN) != 0) {
            hw.log("warning: the display FIFO runs empty, the picture may flicker");
        }
        return null;
    }

    protected boolean waitFrames(int count) {
        for (int i = 0; i < count; i++) {
            final int frame = hw.read(IntelRegisters.FRAME_COUNT + pipe);
            final int start = hw.millis();
            while (hw.read(IntelRegisters.FRAME_COUNT + pipe) == frame) {
                if (since(start) > FRAME_MILLIS) {
                    return false;
                }
                hw.yield();
            }
        }
        return true;
    }

    protected boolean waitFor(int register, int mask, int value, int millis) {
        final int start = hw.millis();
        while ((hw.read(register) & mask) != value) {
            if (since(start) > millis) {
                return (hw.read(register) & mask) == value;
            }
            hw.yield();
        }
        return true;
    }

    protected void pause(int millis) {
        final int start = hw.millis();
        while (since(start) <= millis) {
            hw.yield();
        }
    }

    protected int since(int start) {
        return hw.millis() - start & 0x3FFFFFFF;
    }

    // EDID

    /** @return the first block, valid; null if there is no answer */
    protected final int[] readEDID(int pins) {
        final int[] data = new int[PanelEDID.SIZE];
        // The first access after a while may get no answer
        for (int i = 0; i < 3; i++) {
            if (readEDID(pins, 0, data)) {
                if (PanelEDID.isValid(data)) {
                    return data;
                }
                hw.log("the EDID is damaged");
            }
        }
        return null;
    }

    /** Reads 128 bytes from this offset */
    protected final boolean readEDID(int pins, int offset, int[] data) {
        hw.write(IntelRegisters.GMBUS4, 0);
        hw.write(IntelRegisters.GMBUS0, pins);
        hw.write(IntelRegisters.GMBUS1, IntelRegisters.GMBUS1_READY | IntelRegisters.GMBUS1_INDEX
            | IntelRegisters.GMBUS1_WAIT | PanelEDID.SIZE << 16 | offset << 8 | EDID_ADDRESS << 1
            | IntelRegisters.GMBUS1_READ);
        boolean ok = true;
        for (int i = 0; ok && i < PanelEDID.SIZE; i += 4) {
            ok = waitForI2C(IntelRegisters.GMBUS2_READY);
            if (ok) {
                final int word = hw.read(IntelRegisters.GMBUS3);
                data[i] = word & 0xFF;
                data[i + 1] = word >> 8 & 0xFF;
                data[i + 2] = word >> 16 & 0xFF;
                data[i + 3] = word >> 24 & 0xFF;
            }
        }
        if (ok) {
            ok = waitForI2C(IntelRegisters.GMBUS2_WAIT_PHASE);
        }
        if (ok) {
            hw.write(IntelRegisters.GMBUS1, IntelRegisters.GMBUS1_STOP | IntelRegisters.GMBUS1_READY);
        }
        waitFor(IntelRegisters.GMBUS2, IntelRegisters.GMBUS2_ACTIVE, 0, I2C_MILLIS);
        if (!ok) {
            hw.write(IntelRegisters.GMBUS1, IntelRegisters.GMBUS1_CLEAR);
            hw.write(IntelRegisters.GMBUS1, 0);
        }
        hw.write(IntelRegisters.GMBUS0, 0);
        return ok;
    }

    private boolean waitForI2C(int bit) {
        final int start = hw.millis();
        while (true) {
            final int status = hw.read(IntelRegisters.GMBUS2);
            if ((status & IntelRegisters.GMBUS2_NAK) != 0) {
                return false;
            }
            if ((status & bit) != 0) {
                return true;
            }
            if (since(start) > I2C_MILLIS) {
                return false;
            }
            hw.yield();
        }
    }

    // Log, for a photo or bootlog.txt from the real machine

    protected final void logState(int lvds) {
        hw.log("LVDS " + hex(lvds) + " PP " + hex(hw.read(IntelRegisters.PP_STATUS)) + " "
            + hex(hw.read(IntelRegisters.PP_CONTROL)) + " delays " + hex(hw.read(IntelRegisters.PP_ON_DELAYS))
            + " " + hex(hw.read(IntelRegisters.PP_OFF_DELAYS)) + " " + hex(hw.read(IntelRegisters.PP_DIVISOR)));
        hw.log("PFIT " + hex(hw.read(IntelRegisters.PFIT_CONTROL)) + " "
            + hex(hw.read(IntelRegisters.PFIT_RATIOS)) + " VGA " + hex(hw.read(IntelRegisters.VGACNTRL))
            + " BLC " + hex(hw.read(IntelRegisters.BLC_PWM_CTL2)) + " " + hex(hw.read(IntelRegisters.BLC_PWM_CTL))
            + " FBC " + hex(hw.read(IntelRegisters.DPFC_CONTROL)));
        hw.log("FW " + hex(hw.read(IntelRegisters.DSPFW1)) + " " + hex(hw.read(IntelRegisters.DSPFW1 + 4)) + " "
            + hex(hw.read(IntelRegisters.DSPFW1 + 8)));
        hw.log("HDMI " + hex(hw.read(IntelRegisters.HDMI_B)) + " " + hex(hw.read(IntelRegisters.HDMI_C))
            + " VGA port " + hex(hw.read(IntelRegisters.ADPA)) + " DP " + hex(hw.read(IntelRegisters.DP_B))
            + " " + hex(hw.read(IntelRegisters.DP_B + IntelRegisters.DP_STEP))
            + " " + hex(hw.read(IntelRegisters.DP_B + 2 * IntelRegisters.DP_STEP)));
        logPipe("A", 0);
        logPipe("B", IntelRegisters.PIPE_STEP);
    }

    private void logPipe(String name, int offset) {
        hw.log("pipe " + name + " conf " + hex(hw.read(IntelRegisters.PIPECONF + offset))
            + " H " + hex(hw.read(IntelRegisters.HTOTAL + offset))
            + " V " + hex(hw.read(IntelRegisters.VTOTAL + offset))
            + " src " + hex(hw.read(IntelRegisters.PIPESRC + offset))
            + " stat " + hex(hw.read(IntelRegisters.PIPESTAT + offset))
            + " PLL " + hex(hw.read(IntelRegisters.DPLL + offset / IntelRegisters.PIPE_STEP * 4)) + " "
            + hex(hw.read(IntelRegisters.FP0 + offset / IntelRegisters.PIPE_STEP * 8)));
        hw.log("plane " + name + " cntr " + hex(hw.read(IntelRegisters.DSPCNTR + offset))
            + " stride " + hex(hw.read(IntelRegisters.DSPSTRIDE + offset))
            + " surf " + hex(hw.read(IntelRegisters.DSPSURF + offset))
            + " + " + hex(hw.read(IntelRegisters.DSPLINOFF + offset)));
    }

    static String hex(int value) {
        return Integer.toHexString(value);
    }
}
