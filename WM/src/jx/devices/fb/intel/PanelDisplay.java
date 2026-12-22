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
final class PanelDisplay extends Display {

    private static final int POWER_OFF_MILLIS = 3000;
    private static final int POWER_ON_MILLIS = 6000;

    private static final int SMALLEST_WIDTH = 640;
    private static final int SMALLEST_HEIGHT = 480;
    private static final int LARGEST = 4096;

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
        super(hw);
    }

    /**
     * Looks at what the BIOS has set up, and writes it to the log. Changes nothing except for the
     * I2C controller.
     *
     * @param otherAllowed whether another display may be in use too
     * @return null, or the reason why this driver must not touch the display
     */
    String examine(boolean otherAllowed) {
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
        if (!otherAllowed && (hw.read(IntelRegisters.PIPECONF + other) & IntelRegisters.PIPECONF_ENABLE) != 0) {
            return "a second display is in use";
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
        final int[] data = readEDID(IntelRegisters.GMBUS0_PANEL);
        final PanelEDID edid = data == null ? null : PanelEDID.parse(data);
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

    /**
     * Shows the picture at the start of the graphics memory in the native resolution. The panel is
     * dark for about a second.
     *
     * @return false if it failed; the mode of the BIOS is back then, as far as possible
     */
    boolean setNativeMode() {
        final int source = (width - 1) << 16 | (height - 1);
        final int control = getPlaneControl();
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

    /**
     * Makes the panel dark, because the picture is on another display. {@link #examine} must have
     * found it on.
     */
    void turnOff() {
        final int power = hw.read(IntelRegisters.PP_CONTROL) & 0xFFFF & ~IntelRegisters.PP_CONTROL_ON
            | IntelRegisters.PP_CONTROL_UNLOCK;
        hw.write(IntelRegisters.PP_CONTROL, power | IntelRegisters.PP_CONTROL_ON);
        hw.write(IntelRegisters.CURCNTR + cursor, 0);
        hw.write(IntelRegisters.CURBASE + cursor, 0);
        // It may show the other display by now
        if (isShowing(hw.read(IntelRegisters.DSPCNTR + plane), pipe != 0 ? 1 : 0)) {
            planeOff();
        }
        hw.write(IntelRegisters.PP_CONTROL, power);
        if (waitFor(IntelRegisters.PP_STATUS, IntelRegisters.PP_STATUS_ON, 0, POWER_OFF_MILLIS)) {
            hw.write(IntelRegisters.PIPECONF + pipe,
                oldPipeConf & ~IntelRegisters.PIPECONF_ACTIVE & ~IntelRegisters.PIPECONF_ENABLE);
            if (waitFor(IntelRegisters.PIPECONF + pipe, IntelRegisters.PIPECONF_ACTIVE, 0, PIPE_MILLIS)) {
                hw.write(IntelRegisters.PFIT_CONTROL, 0);
            }
            hw.write(IntelRegisters.PP_CONTROL, power & 0xFFFF | oldPowerControl & 0xFFFF0000);
        } else {
            // It must not lose its signal while it has power: it stays on and shows black
            hw.log("the panel does not go off");
            lock(power);
        }
    }

    /** Locks the registers again, if they were */
    private void lock(int power) {
        hw.write(IntelRegisters.PP_CONTROL, power & 0xFFFF | oldPowerControl & 0xFFFF0000
            | IntelRegisters.PP_CONTROL_ON);
    }
}
