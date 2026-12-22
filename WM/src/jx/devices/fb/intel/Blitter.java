package jx.devices.fb.intel;

/**
 * Fills and copies rectangles with the 2D engine. Every call waits until the engine is done, so
 * the processor can draw into the same picture before and after. No call lets other threads run.
 */
final class Blitter {

    static final int RING_SIZE = 32768;
    static final int STATUS_SIZE = 4096;
    /** Room for the test */
    static final int TEST_SIZE = 16384;

    private static final int TIMEOUT_MILLIS = 1000;
    private static final int TEST_PITCH = 256;
    /** In bytes, with the flush after it */
    private static final int LONGEST_COMMAND = 64;

    private final GraphicsAccess hw;
    private final int ring;
    private final int status;
    private final int test;
    private int tail;
    private boolean working;

    /** The arguments are offsets in the graphics memory, multiples of 4096 */
    Blitter(GraphicsAccess hw, int ring, int status, int test) {
        this.hw = hw;
        this.ring = ring;
        this.status = status;
        this.test = test;
    }

    boolean isWorking() {
        return working;
    }

    /** Starts the engine and compares its work with the expected result */
    void start() {
        if (!stop() && !stop()) {
            // G45: sometimes the head only goes to 0 at the second try
            hw.log("blitter: the ring does not stop");
            return;
        }
        hw.fillMemory(ring, RING_SIZE, IntelRegisters.MI_NOOP);
        hw.fillMemory(status, STATUS_SIZE, 0);
        // No status reports and no interrupts
        hw.write(IntelRegisters.HWS_PGA, status);
        hw.write(IntelRegisters.HWSTAM, -1);
        hw.read(IntelRegisters.RING_HEAD);
        hw.write(IntelRegisters.RING_START, ring);
        hw.write(IntelRegisters.RING_HEAD, 0);
        hw.write(IntelRegisters.RING_TAIL, 0);
        hw.read(IntelRegisters.RING_TAIL);
        hw.write(IntelRegisters.RING_CTL, RING_SIZE - 4096 | IntelRegisters.RING_CTL_VALID);
        hw.write(IntelRegisters.MI_MODE, IntelRegisters.MI_MODE_STOP << 16);
        tail = 0;
        working = (hw.read(IntelRegisters.RING_CTL) & IntelRegisters.RING_CTL_VALID) != 0;
        if (working && !selfTest()) {
            working = false;
        }
        if (working) {
            hw.log("blitter: fill and copy tested");
        } else {
            logState();
            stop();
        }
    }

    private boolean stop() {
        hw.write(IntelRegisters.MI_MODE, IntelRegisters.MI_MODE_STOP << 16 | IntelRegisters.MI_MODE_STOP);
        final int start = hw.millis();
        while ((hw.read(IntelRegisters.MI_MODE) & IntelRegisters.MI_MODE_IDLE) == 0) {
            if ((hw.millis() - start & 0x3FFFFFFF) > TIMEOUT_MILLIS) {
                break;
            }
        }
        hw.write(IntelRegisters.RING_HEAD, hw.read(IntelRegisters.RING_TAIL));
        hw.write(IntelRegisters.RING_HEAD, 0);
        hw.write(IntelRegisters.RING_TAIL, 0);
        hw.write(IntelRegisters.RING_CTL, 0);
        return (hw.read(IntelRegisters.RING_HEAD) & IntelRegisters.RING_HEAD_OFFSET) == 0;
    }

    /** @return false if the engine did not do it; it is not used again then */
    boolean fill(int base, int pitch, int x, int y, int width, int height, int color) {
        if (!working) {
            return false;
        }
        begin();
        emit(IntelRegisters.XY_COLOR_BLT);
        emit(IntelRegisters.BLT_32BPP | IntelRegisters.BLT_ROP_COLOR | pitch);
        emit(y << 16 | x);
        emit(y + height << 16 | x + width);
        emit(base);
        emit(color);
        return execute();
    }

    /** The rectangles may overlap: the engine chooses the direction */
    boolean copy(int base, int pitch, int fromX, int fromY, int x, int y, int width, int height) {
        if (!working) {
            return false;
        }
        begin();
        emit(IntelRegisters.XY_SRC_COPY_BLT);
        emit(IntelRegisters.BLT_32BPP | IntelRegisters.BLT_ROP_COPY | pitch);
        emit(y << 16 | x);
        emit(y + height << 16 | x + width);
        emit(base);
        emit(fromY << 16 | fromX);
        emit(pitch);
        emit(base);
        return execute();
    }

    /** A command must not go around the end of the ring */
    private void begin() {
        if (tail + LONGEST_COMMAND > RING_SIZE) {
            while (tail < RING_SIZE) {
                emit(IntelRegisters.MI_NOOP);
            }
            tail = 0;
        }
    }

    private void emit(int command) {
        hw.writeMemory(ring + tail, command);
        tail += 4;
    }

    private boolean execute() {
        // The head goes past the flush only when everything before it is in the memory
        emit(IntelRegisters.MI_FLUSH);
        if ((tail & 4) != 0) {
            emit(IntelRegisters.MI_NOOP);
        }
        hw.write(IntelRegisters.RING_TAIL, tail);
        int start = -1;
        int tries = 0;
        while ((hw.read(IntelRegisters.RING_HEAD) & IntelRegisters.RING_HEAD_OFFSET) != tail) {
            tries++;
            if ((tries & 0xFF) == 0) {
                final int now = hw.millis();
                if (start == -1) {
                    start = now;
                } else if ((now - start & 0x3FFFFFFF) > TIMEOUT_MILLIS) {
                    working = false;
                    hw.log("blitter: no answer, drawing without it");
                    logState();
                    return false;
                }
            }
        }
        return true;
    }

    private static int pattern(int x, int y) {
        return 0x5A000000 | y << 16 | x << 4 | 9;
    }

    /** A fill, a copy, and copies that overlap in both directions, all with an untouched border */
    private boolean selfTest() {
        final int columns = TEST_PITCH / 4;
        final int rows = 32;
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < columns; x++) {
                hw.writeMemory(test + y * TEST_PITCH + x * 4, pattern(x, y));
            }
        }
        final int[] expected = new int[columns * rows];
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < columns; x++) {
                expected[y * columns + x] = pattern(x, y);
            }
        }
        if (!fill(test, TEST_PITCH, 3, 2, 10, 5, 0x00C0FFEE)) {
            return false;
        }
        for (int y = 2; y < 7; y++) {
            for (int x = 3; x < 13; x++) {
                expected[y * columns + x] = 0x00C0FFEE;
            }
        }
        if (!sameAs(expected, columns, rows, "fill")) {
            return false;
        }
        return testCopy(expected, columns, rows, 1, 1, 30, 12)
            && testCopy(expected, columns, rows, 2, 3, 3, 5)
            && testCopy(expected, columns, rows, 6, 9, 4, 6)
            && testCopy(expected, columns, rows, 5, 4, 8, 4)
            && testCopy(expected, columns, rows, 9, 4, 7, 4);
    }

    private boolean testCopy(int[] expected, int columns, int rows, int fromX, int fromY, int x, int y) {
        final int width = 20;
        final int height = 15;
        if (!copy(test, TEST_PITCH, fromX, fromY, x, y, width, height)) {
            return false;
        }
        final int[] piece = new int[width * height];
        for (int j = 0; j < height; j++) {
            for (int i = 0; i < width; i++) {
                piece[j * width + i] = expected[(fromY + j) * columns + fromX + i];
            }
        }
        for (int j = 0; j < height; j++) {
            for (int i = 0; i < width; i++) {
                expected[(y + j) * columns + x + i] = piece[j * width + i];
            }
        }
        return sameAs(expected, columns, rows, "copy");
    }

    private boolean sameAs(int[] expected, int columns, int rows, String what) {
        for (int i = 0; i < columns * rows; i++) {
            final int value = hw.readMemory(test + i * 4);
            if (value != expected[i]) {
                hw.log("blitter: wrong " + what + " at " + i % columns + "/" + i / columns + ": "
                    + PanelDisplay.hex(value) + ", not " + PanelDisplay.hex(expected[i]));
                return false;
            }
        }
        return true;
    }

    private void logState() {
        hw.log("blitter: ctl " + PanelDisplay.hex(hw.read(IntelRegisters.RING_CTL))
            + " head " + PanelDisplay.hex(hw.read(IntelRegisters.RING_HEAD))
            + " tail " + PanelDisplay.hex(hw.read(IntelRegisters.RING_TAIL))
            + " start " + PanelDisplay.hex(hw.read(IntelRegisters.RING_START))
            + " mode " + PanelDisplay.hex(hw.read(IntelRegisters.MI_MODE))
            + " ipehr " + PanelDisplay.hex(hw.read(IntelRegisters.IPEHR))
            + " eir " + PanelDisplay.hex(hw.read(IntelRegisters.EIR)));
    }
}
