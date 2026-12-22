package jx.devices.fb.intel;

/**
 * The graphics of the mobile Intel 4 series chipsets: display, mouse pointer and 2D engine.
 *
 * Everything is in the memory that the BIOS has set aside ("stolen") and mapped at the start of
 * the aperture: the picture, the pointer, the command ring. The translation table is only read.
 */
final class IntelGraphics {

    static final int CURSOR_SIZE = 64;
    private static final int CURSOR_BYTES = CURSOR_SIZE * CURSOR_SIZE * 4;
    private static final int PAGE = 4096;
    private static final int MEGABYTE = 1 << 20;

    private final GraphicsAccess hw;
    private final int stolenBase;
    private final int stolenSize;
    private final PanelDisplay display;
    private Blitter blitter;
    /** Offset of the pointer image, 0 if there is none */
    private int cursorImage;

    /**
     * @param stolenBase physical address of the stolen memory
     * @param graphicsControl the register GGC of the host bridge
     */
    IntelGraphics(GraphicsAccess hw, int stolenBase, int graphicsControl) {
        this.hw = hw;
        this.stolenBase = stolenBase & 0xFFF00000;
        this.stolenSize = stolenMegabytes(graphicsControl) * MEGABYTE;
        this.display = new PanelDisplay(hw);
    }

    /** @return 0 for a value that is not known */
    static int stolenMegabytes(int graphicsControl) {
        switch (graphicsControl >> 4 & 15) {
            case 1: return 1;
            case 2: return 4;
            case 3: return 8;
            case 4: return 16;
            case 5: return 32;
            case 6: return 48;
            case 7: return 64;
            case 8: return 128;
            case 9: return 256;
            case 10: return 96;
            case 11: return 160;
            case 12: return 224;
            case 13: return 352;
            default: return 0;
        }
    }

    /** Checks everything without a change. @return null, or why this driver leaves the display alone */
    String examine() {
        hw.log("stolen memory " + stolenSize / MEGABYTE + " MB at " + PanelDisplay.hex(stolenBase)
            + ", translation " + PanelDisplay.hex(hw.readTranslation(0)) + " "
            + PanelDisplay.hex(hw.readTranslation(1)));
        final String reason = display.examine();
        if (reason != null) {
            return reason;
        }
        if (!isUsable(0, getPictureSize())) {
            return "not enough graphics memory for " + getWidth() + "x" + getHeight();
        }
        return null;
    }

    /** Is this part of the aperture mapped to the stolen memory, and not to memory of the system? */
    private boolean isUsable(int start, int size) {
        for (int page = start / PAGE; page < (start + size + PAGE - 1) / PAGE; page++) {
            final int entry = hw.readTranslation(page);
            final int offset = (entry & 0xFFFFF000) - stolenBase;
            // Bits 4 to 7 are bits 32 to 35 of the address
            if ((entry & 1) == 0 || (entry & 0xF0) != 0 || offset != page * PAGE
                || offset < 0 || offset >= stolenSize) {
                hw.log("page " + page + " is not usable: " + PanelDisplay.hex(entry));
                return false;
            }
        }
        return true;
    }

    /** @return false if the old mode is still there, or back */
    boolean start() {
        if (!display.setNativeMode()) {
            return false;
        }
        final int extra = (getPictureSize() + PAGE - 1) & ~(PAGE - 1);
        final int ring = extra + CURSOR_BYTES;
        final int status = ring + Blitter.RING_SIZE;
        final int test = status + Blitter.STATUS_SIZE;
        if (isUsable(extra, test + Blitter.TEST_SIZE - extra)) {
            cursorImage = extra;
            blitter = new Blitter(hw, ring, status, test);
            blitter.start();
        } else {
            hw.log("no memory for the pointer and the blitter");
        }
        return true;
    }

    int getWidth() {
        return display.getWidth();
    }

    int getHeight() {
        return display.getHeight();
    }

    int getBytesPerLine() {
        return display.getBytesPerLine();
    }

    int getPictureSize() {
        return display.getBytesPerLine() * display.getHeight();
    }

    boolean fill(int x, int y, int width, int height, int color) {
        return blitter != null && blitter.fill(0, getBytesPerLine(), x, y, width, height, color);
    }

    boolean copy(int fromX, int fromY, int x, int y, int width, int height) {
        return blitter != null && blitter.copy(0, getBytesPerLine(), fromX, fromY, x, y, width, height);
    }

    boolean canDraw() {
        return blitter != null && blitter.isWorking();
    }

    boolean setCursorImage(int[] argb, int width, int height) {
        if (cursorImage == 0 || width > CURSOR_SIZE || height > CURSOR_SIZE) {
            return false;
        }
        hw.fillMemory(cursorImage, CURSOR_BYTES, 0);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                hw.writeMemory(cursorImage + (y * CURSOR_SIZE + x) * 4, argb[y * width + x]);
            }
        }
        hw.write(IntelRegisters.CURCNTR + display.getCursor(), IntelRegisters.CURCNTR_64_ARGB);
        moveCursor(0, 0);
        return hw.read(IntelRegisters.CURCNTR + display.getCursor()) == IntelRegisters.CURCNTR_64_ARGB;
    }

    void moveCursor(int x, int y) {
        hw.write(IntelRegisters.CURPOS + display.getCursor(), position(y) << 16 | position(x));
        // This write makes the change valid
        hw.write(IntelRegisters.CURBASE + display.getCursor(), cursorImage);
    }

    private static int position(int value) {
        return value < 0 ? IntelRegisters.CURPOS_SIGN | -value & 0x7FF : value & 0x7FF;
    }
}
