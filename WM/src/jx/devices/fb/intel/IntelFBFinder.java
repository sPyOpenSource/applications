package jx.devices.fb.intel;

import jx.devices.Device;
import jx.devices.DeviceConfiguration;
import jx.devices.DeviceConfigurationTemplate;
import jx.devices.DeviceFinder;
import jx.devices.fb.ColorSpace;
import jx.devices.fb.DrawingMode;
import jx.devices.fb.FramebufferConfigurationTemplate;
import jx.devices.fb.FramebufferDevice;
import jx.devices.fb.HardwareCursor;
import jx.devices.fb.PixelColor;
import jx.devices.fb.PixelRect;
import jx.zero.Debug;
import jx.zero.DeviceMemory;
import jx.zero.DisplayControl;
import jx.zero.FBEmulation;
import jx.zero.MemoryManager;
import jx.zero.Naming;
import jx.zero.Ports;

/**
 * Finds the graphics of the Intel chipsets GM45, GL40 and GS45 (GMA 4500MHD, for example in the
 * Samsung R510). With any other graphics, and if anything is not as expected, the result is null
 * and the frame buffer stays as GRUB has set it up.
 */
public class IntelFBFinder implements DeviceFinder {

    /** Device and vendor, as in the PCI configuration */
    private static final int GM45 = 0x2A428086;
    private static final int VENDOR_INTEL = 0x8086;
    private static final int COMMAND_MEMORY = 2;
    /** 1024x768 with 16 bits per pixel, only used if GRUB has set no mode */
    private static final int VESA_MODE = 0x117;

    @Override
    public Device[] find(Naming naming) {
        try {
            final IntelFramebuffer fb = create(naming);
            return fb == null ? null : new Device[] {fb};
        } catch (Throwable t) {
            log("not used: " + t);
            return null;
        }
    }

    static void log(String text) {
        Debug.out.println("Intel graphics: " + text);
    }

    private static IntelFramebuffer create(Naming naming) {
        final DisplayControl control = (DisplayControl) naming.lookup("DisplayControl");
        if (control == null) {
            log("the kernel is too old");
            return null;
        }
        final int[] info = new int[DisplayControl.INFO_WORDS];
        control.getInfo(info);
        final int id = info[DisplayControl.DEVICE_VENDOR];
        if ((id & 0xFFFF) != VENDOR_INTEL) {
            return null;
        }
        log("8086:" + PanelDisplay.hex(id >> 16 & 0xFFFF) + " revision "
            + (info[DisplayControl.CLASS_REVISION] & 0xFF) + ", subsystem "
            + PanelDisplay.hex(info[DisplayControl.SUBSYSTEM]) + ", registers "
            + PanelDisplay.hex(info[DisplayControl.BAR0]) + ", aperture "
            + PanelDisplay.hex(info[DisplayControl.BAR2]) + ", GGC "
            + PanelDisplay.hex(info[DisplayControl.GRAPHICS_CONTROL]) + ", BSM "
            + PanelDisplay.hex(info[DisplayControl.STOLEN_BASE]));
        if (id != GM45) {
            log("no driver for this device, the frame buffer stays as it is");
            return null;
        }
        if (info[DisplayControl.DISABLED] != 0) {
            log("switched off with nogpu");
            return null;
        }
        final int registers = info[DisplayControl.BAR0] & 0xFFFFFFF0;
        final int aperture = info[DisplayControl.BAR2] & 0xFFFFFFF0;
        if (registers == 0 || aperture == 0 || info[DisplayControl.BAR0_HIGH] != 0
            || info[DisplayControl.BAR2_HIGH] != 0
            || (info[DisplayControl.STATUS_COMMAND] & COMMAND_MEMORY) == 0) {
            log("the BIOS has not set up its addresses");
            return null;
        }
        if (control.millis() < 0) {
            log("no clock");
            return null;
        }
        final FBEmulation emulation = (FBEmulation) naming.lookup("FBEmulation");
        if (emulation == null) {
            return null;
        }

        final MemoryManager memoryManager = (MemoryManager) naming.lookup("MemoryManager");
        final Hardware hardware = new Hardware(control, memoryManager, (Ports) naming.lookup("Ports"),
            registers, aperture);
        final IntelGraphics graphics =
            new IntelGraphics(hardware, info[DisplayControl.STOLEN_BASE], info[DisplayControl.GRAPHICS_CONTROL]);
        final String reason = graphics.examine();
        if (reason != null) {
            log("the frame buffer stays as it is: " + reason);
            return null;
        }
        // Until now the text console was drawing; its messages are still recorded
        if (!emulation.open(VESA_MODE)) {
            return null;
        }
        if (!graphics.start()) {
            return null;
        }
        control.modeChanged(aperture, graphics.getWidth(), graphics.getHeight(),
            graphics.getBytesPerLine(), 32);
        log(graphics.getWidth() + "x" + graphics.getHeight() + ", 32 bits per pixel, fill and copy "
            + (graphics.canDraw() ? "by the hardware" : "by the processor"));
        return new IntelFramebuffer(graphics,
            memoryManager.allocDeviceMemory(aperture, graphics.getPictureSize()));
    }
}

/** The real hardware */
final class Hardware implements GraphicsAccess {

    /** The registers are in the first half, the translation table in the second */
    private static final int REGISTER_BYTES = 4 << 20;
    private static final int TRANSLATION = 2 << 20 >> 2;
    /** Enough for a picture of 2048x1536 and the rest */
    private static final int APERTURE_BYTES = 16 << 20;

    private static final int VGA_SEQUENCER = 0x3C4;
    private static final int VGA_SEQUENCER_DATA = 0x3C5;
    private static final int SCREEN_OFF = 0x20;

    private final DisplayControl control;
    private final Ports ports;
    private final DeviceMemory registers;
    private final DeviceMemory memory;

    Hardware(DisplayControl control, MemoryManager memoryManager, Ports ports, int registers, int aperture) {
        this.control = control;
        this.ports = ports;
        this.registers = memoryManager.allocDeviceMemory(registers, REGISTER_BYTES);
        this.memory = memoryManager.allocDeviceMemory(aperture, APERTURE_BYTES);
    }

    @Override
    public int read(int register) {
        return registers.get32(register >> 2);
    }

    @Override
    public void write(int register, int value) {
        registers.set32(register >> 2, value);
    }

    @Override
    public int readTranslation(int page) {
        return registers.get32(TRANSLATION + page);
    }

    @Override
    public int readMemory(int offset) {
        return memory.get32(offset >> 2);
    }

    @Override
    public void writeMemory(int offset, int value) {
        memory.set32(offset >> 2, value);
    }

    @Override
    public void fillMemory(int offset, int bytes, int value) {
        final int end = offset + bytes >> 2;
        for (int i = offset >> 2; i < end; i++) {
            memory.set32(i, value);
        }
    }

    @Override
    public boolean setVGAScreenOff(boolean off) {
        ports.outb(VGA_SEQUENCER, (byte) 1);
        final int old = ports.inb(VGA_SEQUENCER_DATA) & 0xFF;
        ports.outb(VGA_SEQUENCER_DATA, (byte) (off ? old | SCREEN_OFF : old & ~SCREEN_OFF));
        return (old & SCREEN_OFF) != 0;
    }

    @Override
    public int millis() {
        return control.millis();
    }

    @Override
    public void yield() {
        Thread.yield();
    }

    @Override
    public void log(String text) {
        IntelFBFinder.log(text);
    }
}

final class IntelFramebuffer implements FramebufferDevice, HardwareCursor {

    /** Below this number of pixels the processor is faster */
    private static final int SMALLEST_AREA = 64;

    private final IntelGraphics graphics;
    private final DeviceMemory memory;
    private final ColorSpace colorSpace = new ColorSpace(ColorSpace.CS_RGB32);

    IntelFramebuffer(IntelGraphics graphics, DeviceMemory memory) {
        this.graphics = graphics;
        this.memory = memory;
    }

    @Override
    public int getWidth() {
        return graphics.getWidth();
    }

    @Override
    public int getHeight() {
        return graphics.getHeight();
    }

    @Override
    public int setMode(int nWidth, int nHeight, ColorSpace eColorSpace) {
        return 0;
    }

    @Override
    public void startFrameBufferUpdate() {
    }

    @Override
    public void endFrameBufferUpdate() {
    }

    @Override
    public void startUpdate() {
    }

    @Override
    public void endUpdate() {
    }

    @Override
    public DeviceMemory getFrameBuffer() {
        return memory;
    }

    @Override
    public int getFrameBufferOffset() {
        return 0;
    }

    @Override
    public int getBytesPerLine() {
        return graphics.getBytesPerLine();
    }

    @Override
    public ColorSpace getColorSpace() {
        return colorSpace;
    }

    @Override
    public int drawLine(PixelRect cDraw, PixelRect cClipped, PixelColor cColor, DrawingMode nDrawingMode) {
        return -1;
    }

    /** @return 0 if done, -1 if the caller has to draw */
    @Override
    public int fillRect(PixelRect[] cRect, int nCount, PixelColor cColor, DrawingMode nDrawingMode) {
        if (!graphics.canDraw() || nDrawingMode.getValue() != DrawingMode.DM_COPY) {
            return -1;
        }
        int area = 0;
        for (int i = 0; i < nCount; i++) {
            if (!isOnScreen(cRect[i])) {
                return -1;
            }
            area += (cRect[i].width() + 1) * (cRect[i].height() + 1);
        }
        if (area < SMALLEST_AREA) {
            return -1;
        }
        final int color = cColor.toRGB32();
        for (int i = 0; i < nCount; i++) {
            final PixelRect r = cRect[i];
            if (!graphics.fill(r.m_nX0, r.m_nY0, r.width() + 1, r.height() + 1, color)) {
                // The caller fills all of them again, which does no harm
                return -1;
            }
        }
        return 0;
    }

    @Override
    public int bitBlt(PixelRect[] acOldPos, PixelRect[] acNewPos, int nCount) {
        if (!graphics.canDraw()) {
            return -1;
        }
        for (int i = 0; i < nCount; i++) {
            if (!isOnScreen(acOldPos[i]) || !isOnScreen(acNewPos[i])) {
                return -1;
            }
        }
        for (int i = 0; i < nCount; i++) {
            final PixelRect from = acOldPos[i];
            final PixelRect to = acNewPos[i];
            if (!graphics.copy(from.m_nX0, from.m_nY0, to.m_nX0, to.m_nY0, to.width() + 1, to.height() + 1)) {
                return -1;
            }
        }
        return 0;
    }

    private boolean isOnScreen(PixelRect r) {
        return r.m_nX0 >= 0 && r.m_nY0 >= 0 && r.m_nX1 >= r.m_nX0 && r.m_nY1 >= r.m_nY0
            && r.m_nX1 < graphics.getWidth() && r.m_nY1 < graphics.getHeight();
    }

    @Override
    public boolean setCursorImage(int[] argb, int width, int height) {
        return graphics.setCursorImage(argb, width, height);
    }

    @Override
    public void moveCursor(int x, int y) {
        graphics.moveCursor(x, y);
    }

    @Override
    public void open(DeviceConfiguration conf) {
    }

    @Override
    public DeviceConfigurationTemplate[] getSupportedConfigurations() {
        return new DeviceConfigurationTemplate[] {
            new FramebufferConfigurationTemplate(getWidth(), getHeight(), colorSpace)
        };
    }

    @Override
    public void close() {
    }

    @Override
    public int getId() {
        return 0;
    }
}
