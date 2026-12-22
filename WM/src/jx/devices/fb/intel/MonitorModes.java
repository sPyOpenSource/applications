package jx.devices.fb.intel;

/** Chooses the picture format for a monitor from its EDID. */
final class MonitorModes {

    private static final int BLOCK = PanelEDID.SIZE;
    /** Limits of this graphics for HDMI */
    private static final int LOWEST_CLOCK = 25000;
    private static final int HIGHEST_CLOCK = 165000;
    /** The place of the mouse pointer has 11 bits */
    private static final int LARGEST = 2048;
    private static final int LOWEST_REFRESH = 49;

    private static final int VIDEO_BLOCK = 2;
    private static final int FORMAT_1080P = 16;
    private static final int FORMAT_720P = 4;

    private final int memory;
    private Timing best;

    private MonitorModes(int memory) {
        this.memory = memory;
    }

    /**
     * @param edid the first block, valid
     * @param extension the second block, null if there is none
     * @param memory bytes for the picture
     * @return what the monitor prefers if that is possible, else the largest possible format;
     *     null if there is not enough memory
     */
    static Timing choose(int[] edid, int[] extension, int memory) {
        final MonitorModes modes = new MonitorModes(memory);
        final Timing preferred = Timing.parse(edid, 54);
        if (preferred != null && modes.isPossible(preferred)) {
            return preferred;
        }
        for (int at = 72; at <= 108; at += 18) {
            modes.offer(Timing.parse(edid, at));
        }
        if (extension != null) {
            modes.offerExtension(extension);
        }
        if ((edid[36] & 0x08) != 0) {
            modes.offer(Timing.xga());
        }
        modes.offer(Timing.vga());
        return modes.best;
    }

    static boolean isValidExtension(int[] data) {
        int sum = 0;
        for (int i = 0; i < BLOCK; i++) {
            sum += data[i];
        }
        return (sum & 0xFF) == 0 && data[0] == 2;
    }

    private void offerExtension(int[] data) {
        final int details = data[2];
        if (details < 4 || details > BLOCK - 1) {
            return;
        }
        int at = 4;
        while (at < details) {
            final int length = data[at] & 0x1F;
            if (data[at] >> 5 == VIDEO_BLOCK) {
                for (int i = at + 1; i <= at + length && i < details; i++) {
                    // Numbers from 129 to 192 are 1 to 64, marked as native
                    final int format = data[i] >= 129 && data[i] <= 192 ? data[i] - 128 : data[i];
                    if (format == FORMAT_1080P) {
                        offer(Timing.hd1080());
                    } else if (format == FORMAT_720P) {
                        offer(Timing.hd720());
                    }
                }
            }
            at = at + length + 1;
        }
        for (int i = details; i + 18 < BLOCK; i += 18) {
            offer(Timing.parse(data, i));
        }
    }

    private boolean isPossible(Timing timing) {
        return timing.clock >= LOWEST_CLOCK && timing.clock <= HIGHEST_CLOCK
            && timing.width <= LARGEST && timing.height <= LARGEST && timing.getPictureSize() <= memory;
    }

    private void offer(Timing timing) {
        if (timing != null && isPossible(timing) && timing.getRefresh() >= LOWEST_REFRESH
            && (best == null || timing.width * timing.height > best.width * best.height)) {
            best = timing;
        }
    }
}
