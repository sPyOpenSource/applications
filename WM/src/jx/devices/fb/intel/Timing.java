package jx.devices.fb.intel;

/** A picture format as it goes over the cable, for example 1920x1080 at 60 Hz. */
final class Timing {

    /** In kHz */
    final int clock;
    final int width;
    final int hSyncStart;
    final int hSyncEnd;
    final int hTotal;
    final int height;
    final int vSyncStart;
    final int vSyncEnd;
    final int vTotal;
    final boolean hPositive;
    final boolean vPositive;

    private Timing(int clock, int width, int hSyncStart, int hSyncEnd, int hTotal,
        int height, int vSyncStart, int vSyncEnd, int vTotal, boolean hPositive, boolean vPositive) {
        this.clock = clock;
        this.width = width;
        this.hSyncStart = hSyncStart;
        this.hSyncEnd = hSyncEnd;
        this.hTotal = hTotal;
        this.height = height;
        this.vSyncStart = vSyncStart;
        this.vSyncEnd = vSyncEnd;
        this.vTotal = vTotal;
        this.hPositive = hPositive;
        this.vPositive = vPositive;
    }

    /** CTA-861, format 16 */
    static Timing hd1080() {
        return new Timing(148500, 1920, 2008, 2052, 2200, 1080, 1084, 1089, 1125, true, true);
    }

    /** CTA-861, format 4 */
    static Timing hd720() {
        return new Timing(74250, 1280, 1390, 1430, 1650, 720, 725, 730, 750, true, true);
    }

    /** VESA */
    static Timing xga() {
        return new Timing(65000, 1024, 1048, 1184, 1344, 768, 771, 777, 806, false, false);
    }

    /** Every HDMI and DVI monitor must be able to show this one */
    static Timing vga() {
        return new Timing(25175, 640, 656, 752, 800, 480, 490, 492, 525, false, false);
    }

    /** @return null if there is no format at this place of the EDID, or an interlaced or odd one */
    static Timing parse(int[] data, int at) {
        final int clock = (data[at] | data[at + 1] << 8) * 10;
        final int flags = data[at + 17];
        if (clock == 0 || (flags & 0x80) != 0) {
            return null;
        }
        final int width = data[at + 2] | (data[at + 4] & 0xF0) << 4;
        final int hBlank = data[at + 3] | (data[at + 4] & 0x0F) << 8;
        final int height = data[at + 5] | (data[at + 7] & 0xF0) << 4;
        final int vBlank = data[at + 6] | (data[at + 7] & 0x0F) << 8;
        final int hStart = width + (data[at + 8] | (data[at + 11] & 0xC0) << 2);
        final int hEnd = hStart + (data[at + 9] | (data[at + 11] & 0x30) << 4);
        final int vStart = height + (data[at + 10] >> 4 | (data[at + 11] & 0x0C) << 2);
        final int vEnd = vStart + (data[at + 10] & 0x0F | (data[at + 11] & 0x03) << 4);
        if (width < 640 || height < 480 || hStart <= width || hEnd <= hStart || hEnd > width + hBlank
            || vStart <= height || vEnd <= vStart || vEnd > height + vBlank) {
            return null;
        }
        final boolean separate = (flags & 0x18) == 0x18;
        return new Timing(clock, width, hStart, hEnd, width + hBlank, height, vStart, vEnd,
            height + vBlank, separate && (flags & 2) != 0, separate && (flags & 4) != 0);
    }

    /** Frames per second */
    int getRefresh() {
        return clock * 1000 / (hTotal * vTotal);
    }

    int getBytesPerLine() {
        return width * 4 + 63 & ~63;
    }

    int getPictureSize() {
        return getBytesPerLine() * height;
    }

    @Override
    public String toString() {
        return width + "x" + height + ", " + getRefresh() + " Hz, " + clock + " kHz";
    }
}
