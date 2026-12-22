package jx.devices.fb.intel;

/** The first 128 bytes of an EDID: what the panel says about itself. */
final class PanelEDID {

    static final int SIZE = 128;

    /** The preferred resolution */
    final int width;
    final int height;
    /** In units of 10 kHz */
    final int pixelClock;
    /** Three letters and a number */
    final String name;

    private PanelEDID(int[] data) {
        pixelClock = data[54] | data[55] << 8;
        width = data[56] | (data[58] & 0xF0) << 4;
        height = data[59] | (data[61] & 0xF0) << 4;
        final int maker = data[8] << 8 | data[9];
        final StringBuffer text = new StringBuffer();
        text.append((char) ('@' + (maker >> 10 & 31)));
        text.append((char) ('@' + (maker >> 5 & 31)));
        text.append((char) ('@' + (maker & 31)));
        text.append(' ');
        text.append(Integer.toHexString(data[10] | data[11] << 8));
        name = text.toString();
    }

    static boolean isValid(int[] data) {
        int sum = 0;
        for (int i = 0; i < SIZE; i++) {
            sum += data[i];
        }
        if ((sum & 0xFF) != 0 || data[0] != 0 || data[7] != 0) {
            return false;
        }
        for (int i = 1; i < 7; i++) {
            if (data[i] != 0xFF) {
                return false;
            }
        }
        return true;
    }

    /** @return null if there is no resolution in this valid EDID */
    static PanelEDID parse(int[] data) {
        final PanelEDID edid = new PanelEDID(data);
        return edid.pixelClock == 0 || edid.width == 0 || edid.height == 0 ? null : edid;
    }
}
