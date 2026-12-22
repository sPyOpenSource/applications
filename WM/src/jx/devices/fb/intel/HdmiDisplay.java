package jx.devices.fb.intel;

/**
 * A monitor at the HDMI connector. It gets a pipe of its own, which the built-in panel does not
 * use, so nothing changes for the panel until the monitor has its picture.
 *
 * The signal is that of DVI, which every HDMI monitor understands: no sound and no information
 * packets. Order of the steps as in the Linux driver i915 for this chipset.
 */
final class HdmiDisplay extends Display {

    private static final int REFRESH_MILLIS = 500;
    private static final int CURSOR_WATERMARK = 40;
    private static final int HIGHEST_WATERMARK = 127;

    /** Registers that are saved and restored as they are, relative to the pipe */
    private static final int[] PIPE_REGISTERS = {
        IntelRegisters.HTOTAL, IntelRegisters.HBLANK, IntelRegisters.HSYNC, IntelRegisters.VTOTAL,
        IntelRegisters.VBLANK, IntelRegisters.VSYNC, IntelRegisters.VSYNCSHIFT, IntelRegisters.PIPESRC
    };
    private static final int[] WATERMARK_REGISTERS = {
        IntelRegisters.DSPFW1, IntelRegisters.DSPFW2, IntelRegisters.DSPFW3, IntelRegisters.FW_BLC_SELF
    };
    private static final int[] PORTS = {
        IntelRegisters.HDMI_B, IntelRegisters.HDMI_C, IntelRegisters.ADPA
    };

    private int port;
    private Timing timing;
    private PixelClock pixelClock;

    // As the BIOS has left it
    private int[] oldPipe;
    private int[] oldWatermarks;
    private int[] oldPorts;
    private int oldPipeConf;
    private int oldPLL;
    private int oldMultiplier;
    private int oldDividers0;
    private int oldDividers1;
    private int oldFitter;
    private int oldPowerControl;
    private int oldVGA;
    private boolean oldVGAScreenOff;
    private int oldPlaneControl;
    private int oldStride;
    private int oldLinearOffset;
    private int oldTileOffset;
    private int oldSurface;

    HdmiDisplay(GraphicsAccess hw) {
        super(hw);
    }

    /**
     * Asks for a monitor. Changes nothing except for the I2C controller.
     *
     * @param memory bytes for the picture
     * @return null, or the reason why there is no picture on HDMI
     */
    String examine(int memory) {
        int pins = IntelRegisters.GMBUS0_HDMI_B;
        port = IntelRegisters.HDMI_B;
        int[] data = readEDID(pins);
        if (data == null) {
            pins = IntelRegisters.GMBUS0_HDMI_C;
            port = IntelRegisters.HDMI_C;
            data = readEDID(pins);
        }
        if (data == null) {
            return "no monitor";
        }
        final int[] extension = new int[PanelEDID.SIZE];
        final boolean extended = data[126] != 0 && (readExtension(pins, extension) || readExtension(pins, extension));
        final PanelEDID name = PanelEDID.parse(data);
        hw.log("HDMI port " + (port == IntelRegisters.HDMI_B ? "B" : "C") + ": "
            + (name == null ? "monitor" : name.name + ", prefers " + name.width + "x" + name.height)
            + (extended ? ", with extension" : ""));
        if ((data[20] & 0x80) == 0) {
            return "not a digital monitor";
        }
        for (int i = 0; i < 3; i++) {
            if ((hw.read(IntelRegisters.DP_B + i * IntelRegisters.DP_STEP) & IntelRegisters.PORT_ENABLE) != 0) {
                return "DisplayPort is in use";
            }
        }
        if ((hw.read(IntelRegisters.TV_CTL) & IntelRegisters.PORT_ENABLE) != 0) {
            return "the TV output is in use";
        }
        timing = MonitorModes.choose(data, extended ? extension : null, memory);
        if (timing == null) {
            return "not enough graphics memory";
        }
        pixelClock = PixelClock.find(timing.clock);
        if (pixelClock == null) {
            return "no clock for " + timing;
        }
        width = timing.width;
        height = timing.height;
        bytesPerLine = timing.getBytesPerLine();
        return findPipe();
    }

    private boolean readExtension(int pins, int[] data) {
        return readEDID(pins, PanelEDID.SIZE, data) && MonitorModes.isValidExtension(data);
    }

    /** Takes the pipe and the plane that the panel does not use */
    private String findPipe() {
        final int lvds = hw.read(IntelRegisters.LVDS);
        final int old = hw.read(port);
        if ((lvds & IntelRegisters.LVDS_ENABLE) != 0) {
            pipe = (lvds & IntelRegisters.LVDS_PIPE_B) != 0 ? 0 : IntelRegisters.PIPE_STEP;
        } else {
            pipe = (old & IntelRegisters.PORT_ENABLE) != 0 && (old & IntelRegisters.PORT_PIPE_B) != 0
                ? IntelRegisters.PIPE_STEP : 0;
        }
        cursor = pipe != 0 ? IntelRegisters.CURSOR_STEP : 0;
        final int mine = pipe != 0 ? 1 : 0;
        final int controlA = hw.read(IntelRegisters.DSPCNTR);
        final int controlB = hw.read(IntelRegisters.DSPCNTR + IntelRegisters.PIPE_STEP);
        if (isShowing(controlA, mine) && isShowing(controlB, mine)) {
            return "both display planes are in use";
        }
        if (isShowing(controlA, mine) || isShowing(controlB, 1 - mine)) {
            plane = 0;
        } else if (isShowing(controlB, mine) || isShowing(controlA, 1 - mine)) {
            plane = IntelRegisters.PIPE_STEP;
        } else {
            plane = pipe;
        }
        return null;
    }

    /** @return false if it failed; everything is as before then, as far as possible */
    boolean start() {
        hw.log("HDMI: " + timing + ", PLL gives " + pixelClock.clock + " kHz, pipe " + (pipe != 0 ? "B" : "A")
            + ", plane " + (plane != 0 ? "B" : "A"));
        save();
        // The registers of the PLL and the pipe may be locked together with those of the panel
        hw.write(IntelRegisters.PP_CONTROL, oldPowerControl & 0xFFFF | IntelRegisters.PP_CONTROL_UNLOCK);
        String error = stop();
        if (error == null) {
            error = setMode();
        }
        if (error != null) {
            logState(hw.read(IntelRegisters.LVDS));
            hw.log("HDMI failed: " + error + "; going back");
            restore();
        }
        hw.write(IntelRegisters.PP_CONTROL, oldPowerControl);
        logState(hw.read(IntelRegisters.LVDS));
        return error == null;
    }

    private void save() {
        oldPipe = new int[PIPE_REGISTERS.length];
        for (int i = 0; i < oldPipe.length; i++) {
            oldPipe[i] = hw.read(PIPE_REGISTERS[i] + pipe);
        }
        oldWatermarks = new int[WATERMARK_REGISTERS.length];
        for (int i = 0; i < oldWatermarks.length; i++) {
            oldWatermarks[i] = hw.read(WATERMARK_REGISTERS[i]);
        }
        oldPorts = new int[PORTS.length];
        for (int i = 0; i < oldPorts.length; i++) {
            oldPorts[i] = hw.read(PORTS[i]);
        }
        oldPipeConf = hw.read(IntelRegisters.PIPECONF + pipe) & ~IntelRegisters.PIPECONF_ACTIVE;
        oldPLL = hw.read(IntelRegisters.DPLL + getPLL());
        oldMultiplier = hw.read(IntelRegisters.DPLL_MD + getPLL());
        oldDividers0 = hw.read(IntelRegisters.FP0 + 2 * getPLL());
        oldDividers1 = hw.read(IntelRegisters.FP1 + 2 * getPLL());
        oldFitter = hw.read(IntelRegisters.PFIT_CONTROL);
        oldPowerControl = hw.read(IntelRegisters.PP_CONTROL);
        oldVGA = hw.read(IntelRegisters.VGACNTRL);
        oldPlaneControl = hw.read(IntelRegisters.DSPCNTR + plane);
        oldStride = hw.read(IntelRegisters.DSPSTRIDE + plane);
        oldLinearOffset = hw.read(IntelRegisters.DSPLINOFF + plane);
        oldTileOffset = hw.read(IntelRegisters.DSPTILEOFF + plane);
        oldSurface = hw.read(IntelRegisters.DSPSURF + plane);
    }

    /** Offset of the PLL registers */
    private int getPLL() {
        return pipe != 0 ? 4 : 0;
    }

    /** Is the panel fitter used for this pipe? */
    private boolean isFitterMine() {
        return (oldFitter & IntelRegisters.PFIT_ENABLE) != 0 && (oldFitter >> 29 & 3) == (pipe != 0 ? 1 : 0);
    }

    /** Switches this pipe off with all that belongs to it. @return null, or what went wrong */
    private String stop() {
        if ((hw.read(IntelRegisters.VGACNTRL) & IntelRegisters.VGACNTRL_DISABLE) == 0) {
            oldVGAScreenOff = hw.setVGAScreenOff(true);
            pause(1);
            hw.write(IntelRegisters.VGACNTRL, IntelRegisters.VGACNTRL_DISABLE);
        }
        hw.write(IntelRegisters.CURCNTR + cursor, 0);
        hw.write(IntelRegisters.CURBASE + cursor, 0);
        if ((hw.read(IntelRegisters.DSPCNTR + plane) & IntelRegisters.DSPCNTR_ENABLE) != 0) {
            planeOff();
        }
        for (int i = 0; i < PORTS.length; i++) {
            final int value = hw.read(PORTS[i]);
            // The own port in any case: a broken one may read as off
            if ((value & IntelRegisters.PORT_ENABLE) != 0 || PORTS[i] == port) {
                hw.write(PORTS[i], value & ~IntelRegisters.PORT_ENABLE
                    & ~(PORTS[i] == IntelRegisters.ADPA ? 0 : IntelRegisters.HDMI_AUDIO));
            }
        }
        final int packets = hw.read(IntelRegisters.VIDEO_DIP_CTL);
        if ((packets & IntelRegisters.VIDEO_DIP_ENABLE) != 0) {
            hw.write(IntelRegisters.VIDEO_DIP_CTL, packets & ~IntelRegisters.VIDEO_DIP_ENABLE);
        }
        final int conf = hw.read(IntelRegisters.PIPECONF + pipe);
        if ((conf & (IntelRegisters.PIPECONF_ENABLE | IntelRegisters.PIPECONF_ACTIVE)) != 0) {
            hw.write(IntelRegisters.PIPECONF + pipe,
                conf & ~IntelRegisters.PIPECONF_ENABLE & ~IntelRegisters.PIPECONF_ACTIVE);
            if (!waitFor(IntelRegisters.PIPECONF + pipe, IntelRegisters.PIPECONF_ACTIVE, 0, PIPE_MILLIS)) {
                return "the pipe does not stop";
            }
        }
        if (isFitterMine()) {
            hw.write(IntelRegisters.PFIT_CONTROL, 0);
        }
        hw.write(IntelRegisters.DPLL + getPLL(), IntelRegisters.DPLL_NO_VGA);
        pause(1);
        return null;
    }

    /** @return null, or what went wrong */
    private String setMode() {
        hw.fillMemory(0, bytesPerLine * height, 0);
        setWatermarks();
        hw.write(IntelRegisters.FP0 + 2 * getPLL(), pixelClock.dividers);
        hw.write(IntelRegisters.FP1 + 2 * getPLL(), pixelClock.dividers);
        final int source = width - 1 << 16 | height - 1;
        hw.write(IntelRegisters.VSYNCSHIFT + pipe, 0);
        hw.write(IntelRegisters.HTOTAL + pipe, timing.hTotal - 1 << 16 | width - 1);
        hw.write(IntelRegisters.HBLANK + pipe, timing.hTotal - 1 << 16 | width - 1);
        hw.write(IntelRegisters.HSYNC + pipe, timing.hSyncEnd - 1 << 16 | timing.hSyncStart - 1);
        hw.write(IntelRegisters.VTOTAL + pipe, timing.vTotal - 1 << 16 | height - 1);
        hw.write(IntelRegisters.VBLANK + pipe, timing.vTotal - 1 << 16 | height - 1);
        hw.write(IntelRegisters.VSYNC + pipe, timing.vSyncEnd - 1 << 16 | timing.vSyncStart - 1);
        hw.write(IntelRegisters.PIPESRC + pipe, source);
        hw.write(IntelRegisters.PIPECONF + pipe, 0);
        final int signal = IntelRegisters.HDMI_ENCODING | (pipe != 0 ? IntelRegisters.PORT_PIPE_B : 0)
            | (timing.hPositive ? IntelRegisters.HDMI_HSYNC_POSITIVE : 0)
            | (timing.vPositive ? IntelRegisters.HDMI_VSYNC_POSITIVE : 0);
        hw.write(port, signal);
        startPLL(pixelClock.control, 0);
        String error = startPipe(0);
        if (error != null) {
            return error;
        }
        planeOn(getPlaneControl(), bytesPerLine, 0, 0, 0);
        hw.write(port, signal | IntelRegisters.PORT_ENABLE);
        error = checkRunning();
        if (error != null) {
            return error;
        }
        if ((hw.read(port) & IntelRegisters.PORT_ENABLE) == 0) {
            return "the port does not go on";
        }
        if (hw.read(IntelRegisters.PIPESRC + pipe) != source) {
            return "the size was not accepted";
        }
        return checkRefresh();
    }

    private void startPLL(int control, int multiplier) {
        // New dividers are only taken over with a change of this bit
        hw.write(IntelRegisters.DPLL + getPLL(), control & ~IntelRegisters.DPLL_NO_VGA);
        hw.write(IntelRegisters.DPLL + getPLL(), control);
        pause(1);
        hw.write(IntelRegisters.DPLL_MD + getPLL(), multiplier);
        for (int i = 0; i < 3; i++) {
            hw.write(IntelRegisters.DPLL + getPLL(), control);
            pause(1);
        }
    }

    private String startPipe(int conf) {
        hw.write(IntelRegisters.PIPECONF + pipe, conf | IntelRegisters.PIPECONF_ENABLE);
        return waitFor(IntelRegisters.PIPECONF + pipe, IntelRegisters.PIPECONF_ACTIVE,
            IntelRegisters.PIPECONF_ACTIVE, PIPE_MILLIS) ? null : "the pipe does not start";
    }

    /** With a wrong clock the monitor stays black, although all registers look right */
    private String checkRefresh() {
        final int start = hw.millis();
        final int first = hw.read(IntelRegisters.FRAME_COUNT + pipe);
        pause(REFRESH_MILLIS);
        final int frames = hw.read(IntelRegisters.FRAME_COUNT + pipe) - first;
        final int millis = hw.millis() - start & 0x3FFFFFFF;
        final int refresh = (frames * 1000 + millis / 2) / millis;
        hw.log("HDMI: measured " + refresh + " Hz");
        final int difference = refresh - timing.getRefresh();
        return difference > 4 || difference < -4 ? "wrong clock" : null;
    }

    /** The FIFO must hold enough for 5 microseconds, the time until the memory answers */
    private void setWatermarks() {
        int lines = (timing.clock * 4 / 200 + 63) / 64 + 2;
        if (lines > HIGHEST_WATERMARK) {
            lines = HIGHEST_WATERMARK;
        }
        // No sleep for the memory: that needs other limits
        hw.write(IntelRegisters.FW_BLC_SELF, 0);
        hw.write(IntelRegisters.DSPFW3, oldWatermarks[2] & ~IntelRegisters.DSPFW3_HPLL_OFF);
        final int first = oldWatermarks[0];
        hw.write(IntelRegisters.DSPFW1, first & 0xFF808080 & ~(0x3F << 16)
            | larger(first >> 16 & 0x3F, CURSOR_WATERMARK) << 16
            | larger(first >> 8 & 0x7F, lines) << 8 | larger(first & 0x7F, lines));
        final int second = oldWatermarks[1];
        hw.write(IntelRegisters.DSPFW2, second & ~(0x3F << 8)
            | larger(second >> 8 & 0x3F, CURSOR_WATERMARK) << 8);
    }

    private static int larger(int a, int b) {
        return a > b ? a : b;
    }

    private void restore() {
        final String error = stop();
        if (error != null) {
            hw.log(error);
        }
        if (oldPorts[port == IntelRegisters.HDMI_B ? 0 : 1] != hw.read(port)) {
            hw.write(port, oldPorts[port == IntelRegisters.HDMI_B ? 0 : 1] & ~IntelRegisters.PORT_ENABLE);
        }
        hw.write(IntelRegisters.FP0 + 2 * getPLL(), oldDividers0);
        hw.write(IntelRegisters.FP1 + 2 * getPLL(), oldDividers1);
        for (int i = 0; i < PIPE_REGISTERS.length; i++) {
            hw.write(PIPE_REGISTERS[i] + pipe, oldPipe[i]);
        }
        if (isFitterMine()) {
            hw.write(IntelRegisters.PFIT_CONTROL, oldFitter);
        }
        if ((oldPLL & IntelRegisters.DPLL_ENABLE) != 0) {
            startPLL(oldPLL, oldMultiplier);
        } else {
            hw.write(IntelRegisters.DPLL + getPLL(), oldPLL);
        }
        boolean running = false;
        if ((oldPipeConf & IntelRegisters.PIPECONF_ENABLE) != 0) {
            running = startPipe(oldPipeConf) == null;
        } else {
            hw.write(IntelRegisters.PIPECONF + pipe, oldPipeConf);
        }
        final boolean shown = (oldPlaneControl & IntelRegisters.DSPCNTR_ENABLE) != 0;
        planeOn(shown && !running ? oldPlaneControl & ~IntelRegisters.DSPCNTR_ENABLE : oldPlaneControl,
            oldStride, oldLinearOffset, oldTileOffset, oldSurface);
        for (int i = 0; i < PORTS.length; i++) {
            if ((oldPorts[i] & IntelRegisters.PORT_ENABLE) != 0) {
                hw.write(PORTS[i], oldPorts[i]);
            }
        }
        for (int i = 0; i < WATERMARK_REGISTERS.length; i++) {
            hw.write(WATERMARK_REGISTERS[i], oldWatermarks[i]);
        }
        if ((oldVGA & IntelRegisters.VGACNTRL_DISABLE) == 0) {
            hw.write(IntelRegisters.VGACNTRL, oldVGA);
            hw.setVGAScreenOff(oldVGAScreenOff);
        }
    }
}
