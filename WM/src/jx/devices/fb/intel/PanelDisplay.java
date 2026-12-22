package jx.devices.fb.intel;

/**
 * The display part: gives the built-in panel its native resolution.
 *
 * An LCD panel always gets its native timing. For a lower resolution the BIOS lets the "panel
 * fitter" enlarge the picture. So the clock, the timing and the LVDS port, where a mistake could
 * do harm, are right already and are never written here. Only the size of the source picture
 * changes and the panel fitter goes off. That is allowed only while the pipe is off, and the
 * pipe may only go off after the panel, whose power sequencer keeps the delays the panel needs.
 */
final class PanelDisplay {

    private static final int POWER_OFF_MILLIS = 3000;
    private static final int POWER_ON_MILLIS = 6000;
    private static final int PIPE_MILLIS = 200;
    private static final int FRAME_MILLIS = 200;
    private static final int I2C_MILLIS = 60;
    private static final int EDID_ADDRESS = 0x50;

    private static final int SMALLEST_WIDTH = 640;
    private static final int SMALLEST_HEIGHT = 480;
    private static final int LARGEST = 4096;

    private final GraphicsAccess hw;

    /** Register offsets: 0 for A, PIPE_STEP for B */
    private int pipe;
    private int plane;
    private int cursor;

    private int width;
    private int height;
    private int bytesPerLine;

    // As the BIOS has left it
    private int oldPipeConf;
    private int oldSource;
    private int oldFitter;
    private int oldFitterRatios;
    private int oldPowerControl;
    private int oldVGA;
    private boolean oldVGAScreenOff;
    private int oldPlaneControl;
    private int oldStride;
    private int oldLinearOffset;
    private int oldTileOffset;
    private int oldSurface;

    PanelDisplay(GraphicsAccess hw) {
        this.hw = hw;
    }

    int getWidth() {
        return width;
    }

    int getHeight() {
        return height;
    }

    int getBytesPerLine() {
        return bytesPerLine;
    }

    /** Offset of the cursor registers for this display */
    int getCursor() {
        return cursor;
    }

    /**
     * Looks at what the BIOS has set up, and writes it to the log. Changes nothing except for the
     * I2C controller.
     *
     * @return null, or the reason why this driver must not touch the display
     */
    String examine() {
        final int lvds = hw.read(IntelRegisters.LVDS);
        pipe = (lvds & IntelRegisters.LVDS_PIPE_B) != 0 ? IntelRegisters.PIPE_STEP : 0;
        cursor = pipe != 0 ? IntelRegisters.CURSOR_STEP : 0;
        logState(lvds);
        if ((lvds & IntelRegisters.LVDS_ENABLE) == 0) {
            return "the built-in panel is not in use";
        }
        oldPipeConf = hw.read(IntelRegisters.PIPECONF + pipe);
        if ((oldPipeConf & IntelRegisters.PIPECONF_ENABLE) == 0) {
            return "the pipe of the panel is off";
        }
        if ((oldPipeConf & IntelRegisters.PIPECONF_INTERLACE) != 0) {
            return "interlaced timing";
        }
        final int other = IntelRegisters.PIPE_STEP - pipe;
        if ((hw.read(IntelRegisters.PIPECONF + other) & IntelRegisters.PIPECONF_ENABLE) != 0) {
            return "a second display is in use, start without it";
        }
        if ((hw.read(IntelRegisters.PP_STATUS) & IntelRegisters.PP_STATUS_ON) == 0) {
            return "the panel has no power";
        }
        oldPowerControl = hw.read(IntelRegisters.PP_CONTROL);
        oldFitter = hw.read(IntelRegisters.PFIT_CONTROL);
        oldFitterRatios = hw.read(IntelRegisters.PFIT_RATIOS);
        if ((oldFitter & IntelRegisters.PFIT_ENABLE) != 0
            && (oldFitter >> 29 & 3) != (pipe != 0 ? 1 : 0)) {
            return "the panel fitter belongs to the other pipe";
        }
        oldSource = hw.read(IntelRegisters.PIPESRC + pipe);
        oldVGA = hw.read(IntelRegisters.VGACNTRL);

        width = (hw.read(IntelRegisters.HTOTAL + pipe) & 0xFFF) + 1;
        height = (hw.read(IntelRegisters.VTOTAL + pipe) & 0xFFF) + 1;
        bytesPerLine = (width * 4 + 63) & ~63;
        if (width < SMALLEST_WIDTH || height < SMALLEST_HEIGHT || width > LARGEST || height > LARGEST) {
            return "timing for " + width + "x" + height;
        }
        final PanelEDID edid = readEDID();
        if (edid == null) {
            // Some panels have none; the timing in use is right all the same
            hw.log("no EDID, using the timing of the BIOS");
        } else {
            hw.log("panel " + edid.name + ": " + edid.width + "x" + edid.height + ", "
                + edid.pixelClock / 100 + " MHz");
            if (edid.width != width || edid.height != height) {
                return "the panel is " + edid.width + "x" + edid.height + ", but its timing is for "
                    + width + "x" + height;
            }
        }
        return findPlane();
    }

    /** The plane that shows the picture now, else a free one */
    private String findPlane() {
        final int wanted = pipe != 0 ? 1 : 0;
        final int controlA = hw.read(IntelRegisters.DSPCNTR);
        final int controlB = hw.read(IntelRegisters.DSPCNTR + IntelRegisters.PIPE_STEP);
        final boolean shownByA = isShowing(controlA, wanted);
        final boolean shownByB = isShowing(controlB, wanted);
        if (shownByA && shownByB) {
            return "both display planes are in use";
        }
        if (shownByA) {
            plane = 0;
        } else if (shownByB) {
            plane = IntelRegisters.PIPE_STEP;
        } else {
            plane = pipe;
        }
        oldPlaneControl = hw.read(IntelRegisters.DSPCNTR + plane);
        oldStride = hw.read(IntelRegisters.DSPSTRIDE + plane);
        oldLinearOffset = hw.read(IntelRegisters.DSPLINOFF + plane);
        oldTileOffset = hw.read(IntelRegisters.DSPTILEOFF + plane);
        oldSurface = hw.read(IntelRegisters.DSPSURF + plane);
        return null;
    }

    private static boolean isShowing(int control, int pipeNumber) {
        return (control & IntelRegisters.DSPCNTR_ENABLE) != 0
            && (control >> IntelRegisters.DSPCNTR_PIPE_SHIFT & 3) == pipeNumber;
    }

    /**
     * Shows the picture at the start of the graphics memory in the native resolution. The panel is
     * dark for about a second.
     *
     * @return false if it failed; the mode of the BIOS is back then, as far as possible
     */
    boolean setNativeMode() {
        final int source = (width - 1) << 16 | (height - 1);
        final int control = IntelRegisters.DSPCNTR_ENABLE | IntelRegisters.DSPCNTR_XRGB8888
            | (pipe != 0 ? 1 : 0) << IntelRegisters.DSPCNTR_PIPE_SHIFT
            | IntelRegisters.DSPCNTR_NO_TRICKLE_FEED;
        String error;
        if (oldSource == source && (oldFitter & IntelRegisters.PFIT_ENABLE) == 0
            && (oldVGA & IntelRegisters.VGACNTRL_DISABLE) != 0) {
            hw.log("the panel has its native resolution already");
            planeOff();
            hw.fillMemory(0, bytesPerLine * height, 0);
            planeOn(control, bytesPerLine, 0, 0, 0);
            error = checkRunning();
            if (error != null) {
                hw.log("failed: " + error + "; going back");
                planeOff();
                planeOn(oldPlaneControl, oldStride, oldLinearOffset, oldTileOffset, oldSurface);
            }
        } else {
            error = change(source, 0, 0, false, control);
            if (error != null) {
                hw.log("failed: " + error + "; going back to the mode of the BIOS");
                final String second = change(oldSource, oldFitter, oldFitterRatios, true, 0);
                if (second != null) {
                    hw.log("going back failed too: " + second);
                }
            }
        }
        logState(hw.read(IntelRegisters.LVDS));
        return error == null;
    }

    /** @return null, or what went wrong */
    private String change(int source, int fitter, int ratios, boolean back, int control) {
        // While the panel is on, some registers are locked without the key
        final int power = hw.read(IntelRegisters.PP_CONTROL) & 0xFFFF & ~IntelRegisters.PP_CONTROL_ON
            | IntelRegisters.PP_CONTROL_UNLOCK;
        hw.write(IntelRegisters.PP_CONTROL, power | IntelRegisters.PP_CONTROL_ON);
        hw.write(IntelRegisters.CURCNTR + cursor, 0);
        hw.write(IntelRegisters.CURBASE + cursor, 0);
        final int compression = hw.read(IntelRegisters.DPFC_CONTROL);
        if ((compression & IntelRegisters.DPFC_ENABLE) != 0) {
            hw.write(IntelRegisters.DPFC_CONTROL, compression & ~IntelRegisters.DPFC_ENABLE);
        }
        planeOff();

        hw.write(IntelRegisters.PP_CONTROL, power);
        if (!waitFor(IntelRegisters.PP_STATUS, IntelRegisters.PP_STATUS_ON, 0, POWER_OFF_MILLIS)) {
            // The pipe must go on as long as the panel is on: undo what was done
            hw.write(IntelRegisters.PP_CONTROL, power | IntelRegisters.PP_CONTROL_ON);
            planeOn(oldPlaneControl, oldStride, oldLinearOffset, oldTileOffset, oldSurface);
            lock(power);
            return "the panel does not go off";
        }
        String error = null;
        final int conf = oldPipeConf & ~IntelRegisters.PIPECONF_ACTIVE;
        hw.write(IntelRegisters.PIPECONF + pipe, conf & ~IntelRegisters.PIPECONF_ENABLE);
        if (waitFor(IntelRegisters.PIPECONF + pipe, IntelRegisters.PIPECONF_ACTIVE, 0, PIPE_MILLIS)) {
            if ((oldVGA & IntelRegisters.VGACNTRL_DISABLE) == 0) {
                if (back) {
                    hw.write(IntelRegisters.VGACNTRL, oldVGA);
                    hw.setVGAScreenOff(oldVGAScreenOff);
                } else {
                    oldVGAScreenOff = hw.setVGAScreenOff(true);
                    pause(1);
                    hw.write(IntelRegisters.VGACNTRL, IntelRegisters.VGACNTRL_DISABLE);
                }
            }
            hw.write(IntelRegisters.PFIT_CONTROL, 0);
            if (fitter != 0) {
                hw.write(IntelRegisters.PFIT_RATIOS, ratios);
                hw.write(IntelRegisters.PFIT_CONTROL, fitter);
            }
            hw.write(IntelRegisters.PIPESRC + pipe, source);
        } else {
            error = "the pipe does not stop";
        }
        if (!back && error == null) {
            hw.fillMemory(0, bytesPerLine * height, 0);
        }
        hw.write(IntelRegisters.PIPECONF + pipe, conf | IntelRegisters.PIPECONF_ENABLE);
        final boolean started = waitFor(IntelRegisters.PIPECONF + pipe, IntelRegisters.PIPECONF_ACTIVE,
            IntelRegisters.PIPECONF_ACTIVE, PIPE_MILLIS);
        if (!started && error == null) {
            error = "the pipe does not start";
        }
        if (!started && !back) {
            // No picture without a pipe; going back tries again
            hw.log("pipe " + hex(hw.read(IntelRegisters.PIPECONF + pipe)));
        } else if (back || error != null) {
            planeOn(oldPlaneControl, oldStride, oldLinearOffset, oldTileOffset, oldSurface);
        } else {
            planeOn(control, bytesPerLine, 0, 0, 0);
        }
        hw.write(IntelRegisters.PP_CONTROL, power | IntelRegisters.PP_CONTROL_ON);
        if (!waitFor(IntelRegisters.PP_STATUS, IntelRegisters.PP_STATUS_ON,
            IntelRegisters.PP_STATUS_ON, POWER_ON_MILLIS) && error == null) {
            error = "the panel does not go on";
        }
        if (error == null) {
            error = checkRunning();
        }
        if (error == null && hw.read(IntelRegisters.PIPESRC + pipe) != source) {
            error = "the new size was not accepted";
        }
        if (error == null && (hw.read(IntelRegisters.PFIT_CONTROL) & IntelRegisters.PFIT_ENABLE)
            != (fitter & IntelRegisters.PFIT_ENABLE)) {
            error = "the panel fitter was not changed";
        }
        lock(power);
        return error;
    }

    /** Locks the registers again, if they were */
    private void lock(int power) {
        hw.write(IntelRegisters.PP_CONTROL, power & 0xFFFF | oldPowerControl & 0xFFFF0000
            | IntelRegisters.PP_CONTROL_ON);
    }

    private void planeOff() {
        hw.write(IntelRegisters.DSPCNTR + plane,
            hw.read(IntelRegisters.DSPCNTR + plane) & ~IntelRegisters.DSPCNTR_ENABLE);
        // This write makes the change valid, at the next frame
        hw.write(IntelRegisters.DSPSURF + plane, 0);
        waitFrames(2);
    }

    private void planeOn(int control, int stride, int linearOffset, int tileOffset, int surface) {
        hw.write(IntelRegisters.DSPSTRIDE + plane, stride);
        hw.write(IntelRegisters.DSPLINOFF + plane, linearOffset);
        hw.write(IntelRegisters.DSPTILEOFF + plane, tileOffset);
        hw.write(IntelRegisters.DSPCNTR + plane, control);
        hw.write(IntelRegisters.DSPSURF + plane, surface);
    }

    /** @return null if the pipe delivers frames */
    private String checkRunning() {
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

    private boolean waitFrames(int count) {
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

    private boolean waitFor(int register, int mask, int value, int millis) {
        final int start = hw.millis();
        while ((hw.read(register) & mask) != value) {
            if (since(start) > millis) {
                return (hw.read(register) & mask) == value;
            }
            hw.yield();
        }
        return true;
    }

    private void pause(int millis) {
        final int start = hw.millis();
        while (since(start) <= millis) {
            hw.yield();
        }
    }

    private int since(int start) {
        return hw.millis() - start & 0x3FFFFFFF;
    }

    // EDID

    private PanelEDID readEDID() {
        final int[] data = new int[PanelEDID.SIZE];
        // The first access after a while may get no answer
        for (int i = 0; i < 3; i++) {
            if (readEDID(data)) {
                final PanelEDID edid = PanelEDID.parse(data);
                if (edid != null) {
                    return edid;
                }
                hw.log("the EDID is damaged");
            }
        }
        return null;
    }

    private boolean readEDID(int[] data) {
        hw.write(IntelRegisters.GMBUS4, 0);
        hw.write(IntelRegisters.GMBUS0, IntelRegisters.GMBUS0_PANEL);
        hw.write(IntelRegisters.GMBUS1, IntelRegisters.GMBUS1_READY | IntelRegisters.GMBUS1_INDEX
            | IntelRegisters.GMBUS1_WAIT | PanelEDID.SIZE << 16 | EDID_ADDRESS << 1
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

    private void logState(int lvds) {
        hw.log("LVDS " + hex(lvds) + " PP " + hex(hw.read(IntelRegisters.PP_STATUS)) + " "
            + hex(hw.read(IntelRegisters.PP_CONTROL)) + " delays " + hex(hw.read(IntelRegisters.PP_ON_DELAYS))
            + " " + hex(hw.read(IntelRegisters.PP_OFF_DELAYS)) + " " + hex(hw.read(IntelRegisters.PP_DIVISOR)));
        hw.log("PFIT " + hex(hw.read(IntelRegisters.PFIT_CONTROL)) + " "
            + hex(hw.read(IntelRegisters.PFIT_RATIOS)) + " VGA " + hex(hw.read(IntelRegisters.VGACNTRL))
            + " BLC " + hex(hw.read(IntelRegisters.BLC_PWM_CTL2)) + " " + hex(hw.read(IntelRegisters.BLC_PWM_CTL))
            + " FBC " + hex(hw.read(IntelRegisters.DPFC_CONTROL)));
        hw.log("FW " + hex(hw.read(IntelRegisters.DSPFW1)) + " " + hex(hw.read(IntelRegisters.DSPFW1 + 4)) + " "
            + hex(hw.read(IntelRegisters.DSPFW1 + 8)));
        logPipe("A", 0);
        logPipe("B", IntelRegisters.PIPE_STEP);
    }

    private void logPipe(String name, int offset) {
        hw.log("pipe " + name + " conf " + hex(hw.read(IntelRegisters.PIPECONF + offset))
            + " H " + hex(hw.read(IntelRegisters.HTOTAL + offset))
            + " V " + hex(hw.read(IntelRegisters.VTOTAL + offset))
            + " src " + hex(hw.read(IntelRegisters.PIPESRC + offset))
            + " stat " + hex(hw.read(IntelRegisters.PIPESTAT + offset)));
        hw.log("plane " + name + " cntr " + hex(hw.read(IntelRegisters.DSPCNTR + offset))
            + " stride " + hex(hw.read(IntelRegisters.DSPSTRIDE + offset))
            + " surf " + hex(hw.read(IntelRegisters.DSPSURF + offset))
            + " + " + hex(hw.read(IntelRegisters.DSPLINOFF + offset)));
    }

    static String hex(int value) {
        return Integer.toHexString(value);
    }
}
