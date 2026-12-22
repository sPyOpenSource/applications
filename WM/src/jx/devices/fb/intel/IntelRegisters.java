package jx.devices.fb.intel;

/**
 * Registers of the graphics in the mobile Intel 4 series chipsets (GM45, GL40, GS45), as byte
 * offsets. Names as in Intel's "G45 Programmer's Reference Manual" and the Linux driver i915.
 */
final class IntelRegisters {

    private IntelRegisters() {
    }

    /** Distance between the registers of pipe or plane A and those of B */
    static final int PIPE_STEP = 0x1000;

    // PLL; the register of B is 4 further, 8 for the dividers
    static final int DPLL = 0x6014;
    static final int DPLL_ENABLE = 1 << 31;
    /** For HDMI */
    static final int DPLL_HIGH_SPEED = 1 << 30;
    static final int DPLL_NO_VGA = 1 << 28;
    static final int DPLL_SERIAL = 1 << 26;
    static final int DPLL_P2_5 = 1 << 24;
    static final int DPLL_P1_SHIFT = 16;
    static final int DPLL_PHASE = 6 << 9;
    /** Pixel multiplier, 0 for 1 */
    static final int DPLL_MD = 0x601C;
    static final int FP0 = 0x6040;
    static final int FP1 = 0x6044;

    // Timing generator
    static final int HTOTAL = 0x60000;
    static final int HBLANK = 0x60004;
    static final int HSYNC = 0x60008;
    static final int VTOTAL = 0x6000C;
    static final int VBLANK = 0x60010;
    static final int VSYNC = 0x60014;
    static final int VSYNCSHIFT = 0x60028;
    static final int PIPESRC = 0x6001C;

    // Pipe
    static final int PIPEDSL = 0x70000;
    static final int PIPECONF = 0x70008;
    static final int PIPECONF_ENABLE = 1 << 31;
    static final int PIPECONF_ACTIVE = 1 << 30;
    static final int PIPECONF_INTERLACE = 7 << 21;
    static final int PIPESTAT = 0x70024;
    static final int PIPESTAT_UNDERRUN = 1 << 31;
    static final int PIPESTAT_ENABLE_BITS = 0x7FFF0000;
    static final int FRAME_COUNT = 0x70040;

    // Display plane
    static final int DSPCNTR = 0x70180;
    static final int DSPCNTR_ENABLE = 1 << 31;
    static final int DSPCNTR_XRGB8888 = 6 << 26;
    static final int DSPCNTR_PIPE_SHIFT = 24;
    static final int DSPCNTR_NO_TRICKLE_FEED = 1 << 14;
    static final int DSPLINOFF = 0x70184;
    static final int DSPSTRIDE = 0x70188;
    static final int DSPSURF = 0x7019C;
    static final int DSPTILEOFF = 0x701A4;

    // Cursor; here the registers of B are CURSOR_STEP further
    static final int CURSOR_STEP = 0x40;
    static final int CURCNTR = 0x70080;
    static final int CURCNTR_64_ARGB = 0x27;
    static final int CURBASE = 0x70084;
    static final int CURPOS = 0x70088;
    static final int CURPOS_SIGN = 0x8000;

    // Watermarks of the display FIFO, in lines of 64 bytes
    static final int DSPFW1 = 0x70034;
    static final int DSPFW2 = 0x70038;
    static final int DSPFW3 = 0x7003C;
    static final int DSPFW3_HPLL_OFF = 1 << 31;
    /** Lets the memory sleep between two reads for the display */
    static final int FW_BLC_SELF = 0x20E0;

    // Ports
    static final int HDMI_B = 0x61140;
    static final int HDMI_C = 0x61160;
    static final int PORT_ENABLE = 1 << 31;
    static final int PORT_PIPE_B = 1 << 30;
    static final int HDMI_ENCODING = 2 << 10;
    static final int HDMI_VSYNC_POSITIVE = 1 << 4;
    static final int HDMI_HSYNC_POSITIVE = 1 << 3;
    static final int HDMI_AUDIO = 1 << 6;
    /** Information packets, not for a DVI signal */
    static final int VIDEO_DIP_CTL = 0x61170;
    static final int VIDEO_DIP_ENABLE = 1 << 31;
    /** The analog output */
    static final int ADPA = 0x61100;
    static final int DP_B = 0x64100;
    static final int DP_STEP = 0x100;
    static final int TV_CTL = 0x68000;

    static final int VGACNTRL = 0x71400;
    static final int VGACNTRL_DISABLE = 1 << 31;

    // Panel
    static final int LVDS = 0x61180;
    static final int LVDS_ENABLE = 1 << 31;
    static final int LVDS_PIPE_B = 1 << 30;
    static final int PP_STATUS = 0x61200;
    static final int PP_STATUS_ON = 1 << 31;
    static final int PP_CONTROL = 0x61204;
    static final int PP_CONTROL_ON = 1;
    /** Without this key in the upper half some registers cannot be written while the panel is on */
    static final int PP_CONTROL_UNLOCK = 0xABCD0000;
    static final int PP_ON_DELAYS = 0x61208;
    static final int PP_OFF_DELAYS = 0x6120C;
    static final int PP_DIVISOR = 0x61210;
    static final int PFIT_CONTROL = 0x61230;
    static final int PFIT_ENABLE = 1 << 31;
    static final int PFIT_RATIOS = 0x61234;
    static final int BLC_PWM_CTL2 = 0x61250;
    static final int BLC_PWM_CTL = 0x61254;

    /** Frame buffer compression */
    static final int DPFC_CONTROL = 0x3208;
    static final int DPFC_ENABLE = 1 << 31;

    // I2C controller for the EDID
    static final int GMBUS0 = 0x5100;
    /** 100 kHz, the pins of the LVDS panel */
    static final int GMBUS0_PANEL = 3;
    static final int GMBUS0_HDMI_B = 5;
    static final int GMBUS0_HDMI_C = 4;
    static final int GMBUS1 = 0x5104;
    static final int GMBUS1_CLEAR = 1 << 31;
    static final int GMBUS1_READY = 1 << 30;
    static final int GMBUS1_STOP = 4 << 25;
    static final int GMBUS1_INDEX = 2 << 25;
    static final int GMBUS1_WAIT = 1 << 25;
    static final int GMBUS1_READ = 1;
    static final int GMBUS2 = 0x5108;
    static final int GMBUS2_WAIT_PHASE = 1 << 14;
    static final int GMBUS2_READY = 1 << 11;
    static final int GMBUS2_NAK = 1 << 10;
    static final int GMBUS2_ACTIVE = 1 << 9;
    static final int GMBUS3 = 0x510C;
    static final int GMBUS4 = 0x5110;

    // Command ring
    static final int RING_TAIL = 0x2030;
    static final int RING_HEAD = 0x2034;
    static final int RING_HEAD_OFFSET = 0x1FFFFC;
    static final int RING_START = 0x2038;
    static final int RING_CTL = 0x203C;
    static final int RING_CTL_VALID = 1;
    static final int HWS_PGA = 0x2080;
    static final int HWSTAM = 0x2098;
    static final int MI_MODE = 0x209C;
    static final int MI_MODE_IDLE = 1 << 9;
    /** The upper half of MI_MODE selects the bits that are written */
    static final int MI_MODE_STOP = 1 << 8;
    static final int IPEHR = 0x2068;
    static final int EIR = 0x20B0;

    // Commands
    static final int MI_NOOP = 0;
    static final int MI_FLUSH = 4 << 23;
    /** 2D, with colour and alpha, and the length in dwords less 2 */
    static final int XY_COLOR_BLT = 2 << 29 | 0x50 << 22 | 3 << 20 | 4;
    static final int XY_SRC_COPY_BLT = 2 << 29 | 0x53 << 22 | 3 << 20 | 6;
    static final int BLT_32BPP = 3 << 24;
    static final int BLT_ROP_COLOR = 0xF0 << 16;
    static final int BLT_ROP_COPY = 0xCC << 16;
}
