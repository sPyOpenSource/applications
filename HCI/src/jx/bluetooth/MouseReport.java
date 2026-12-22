package jx.bluetooth;

import java.util.Vector;

/**
 * Finds the buttons and the movement in the reports of a mouse, from its report descriptor (HID
 * 1.11, 6.2.2). Everything else that the device can do, such as keys, is ignored: a mouse that was
 * paired without a check of its identity must not be able to type.
 */
final class MouseReport {

    private static final int PAGE_DESKTOP = 0x01;
    private static final int PAGE_BUTTON = 0x09;
    private static final int USAGE_POINTER = 0x01;
    private static final int USAGE_MOUSE = 0x02;
    private static final int USAGE_X = 0x30;
    private static final int USAGE_Y = 0x31;

    /** Flags of an input item */
    private static final int CONSTANT = 1;
    private static final int VARIABLE = 2;
    private static final int RELATIVE = 4;

    private static final int BUTTONS = 3;
    private static final int MAX_FIELDS = 1024;
    /** What one event of the input queue can carry */
    private static final int MAX_DELTA = 2047;

    /** The report number, 0 if the device has only one report without a number */
    final int id;
    /** The positions in bits, without the report number; -1 if there is no such field */
    private int x = -1;
    private int y = -1;
    private int xSize;
    private int ySize;
    private final int[] button = {-1, -1, -1};

    /** Results of {@link #decode} */
    int buttons;
    int dx;
    int dy;

    private MouseReport(int id) {
        this.id = id;
    }

    /** The report of the boot protocol, which every mouse must know: buttons, x, y */
    static MouseReport boot(int id) {
        final MouseReport r = new MouseReport(id);
        for (int i = 0; i < BUTTONS; i++) {
            r.button[i] = i;
        }
        r.x = 8;
        r.y = 16;
        r.xSize = 8;
        r.ySize = 8;
        return r;
    }

    boolean moves() {
        return x >= 0 && y >= 0;
    }

    boolean hasButton() {
        return button[0] >= 0;
    }

    /**
     * @param report without the report number
     * @return false if it is too short
     */
    boolean decode(byte[] report, int offset, int length) {
        buttons = 0;
        dx = 0;
        dy = 0;
        final int bits = 8 * length;
        for (int i = 0; i < BUTTONS; i++) {
            if (button[i] >= 0) {
                if (button[i] >= bits) {
                    return false;
                }
                buttons |= bit(report, offset, button[i]) << i;
            }
        }
        if (moves()) {
            if (x + xSize > bits || y + ySize > bits) {
                return false;
            }
            dx = signed(report, offset, x, xSize);
            dy = signed(report, offset, y, ySize);
        }
        return true;
    }

    private static int bit(byte[] b, int offset, int position) {
        return (b[offset + (position >> 3)] >> (position & 7)) & 1;
    }

    private static int signed(byte[] b, int offset, int position, int size) {
        int value = 0;
        for (int i = 0; i < size; i++) {
            value |= bit(b, offset, position + i) << i;
        }
        value = (value << (32 - size)) >> (32 - size);
        return Math.max(-MAX_DELTA, Math.min(MAX_DELTA, value));
    }

    // ---------------------------------------------------------------- the report descriptor

    /** The state of the descriptor that "push" saves */
    static final class Globals {
        int page;
        int size;
        int count;
        int id;

        Globals copy() {
            final Globals g = new Globals();
            g.page = page;
            g.size = size;
            g.count = count;
            g.id = id;
            return g;
        }
    }

    /**
     * @return the reports with the movement or the buttons of a mouse; empty if the device is no
     *         mouse with relative movements, or if the descriptor is damaged
     */
    static MouseReport[] parse(byte[] d) {
        final Vector reports = new Vector();
        final int[] bits = new int[256];
        final Vector stack = new Vector();
        final int[] usages = new int[64];
        Globals g = new Globals();
        int usageCount = 0;
        int usageMin = -1;
        int usageMax = -1;
        int depth = 0;
        /** The depth of the collection of the mouse, 0 outside of it */
        int mouse = 0;
        int at = 0;
        while (at < d.length) {
            final int prefix = d[at] & 0xff;
            if (prefix == 0xfe) { // a long item: nobody uses them
                if (at + 1 >= d.length) {
                    break;
                }
                at += 3 + (d[at + 1] & 0xff);
                continue;
            }
            final int size = (prefix & 3) == 3 ? 4 : prefix & 3;
            if (at + 1 + size > d.length) {
                break;
            }
            int value = 0;
            for (int i = 0; i < size; i++) {
                value |= (d[at + 1 + i] & 0xff) << (8 * i);
            }
            at += 1 + size;
            boolean main = false;
            switch (prefix & 0xfc) {
                case 0x04: // usage page
                    g.page = value & 0xffff;
                    break;
                case 0x74: // report size
                    g.size = value;
                    break;
                case 0x94: // report count
                    g.count = value;
                    break;
                case 0x84: // report ID
                    g.id = value & 0xff;
                    break;
                case 0xa4: // push
                    stack.addElement(g.copy());
                    break;
                case 0xb4: // pop
                    if (stack.size() > 0) {
                        g = (Globals) stack.elementAt(stack.size() - 1);
                        stack.removeElementAt(stack.size() - 1);
                    }
                    break;
                case 0x08: // usage
                    if (usageCount < usages.length) {
                        usages[usageCount] = size == 4 ? value : (g.page << 16) | value;
                        usageCount++;
                    }
                    break;
                case 0x18: // usage minimum
                    usageMin = size == 4 ? value : (g.page << 16) | value;
                    break;
                case 0x28: // usage maximum
                    usageMax = size == 4 ? value : (g.page << 16) | value;
                    break;
                case 0xa0: // collection
                    depth++;
                    if (mouse == 0 && usageCount > 0 && value == 1
                        && (usages[0] == ((PAGE_DESKTOP << 16) | USAGE_MOUSE)
                        || usages[0] == ((PAGE_DESKTOP << 16) | USAGE_POINTER))) {
                        mouse = depth;
                    }
                    main = true;
                    break;
                case 0xc0: // end of the collection
                    if (depth == mouse) {
                        mouse = 0;
                    }
                    depth--;
                    main = true;
                    break;
                case 0x80: // input
                    if (g.size < 0 || g.size > 32 && (value & CONSTANT) == 0 || g.size > 4096
                        || g.count < 0 || g.count > MAX_FIELDS) {
                        return new MouseReport[0];
                    }
                    if (mouse != 0 && (value & CONSTANT) == 0 && (value & VARIABLE) != 0) {
                        final MouseReport r = find(reports, g.id);
                        for (int i = 0; i < g.count; i++) {
                            int usage = 0;
                            if (usageCount > 0) {
                                usage = usages[Math.min(i, usageCount - 1)];
                            } else if (usageMin >= 0 && usageMin + i <= usageMax) {
                                usage = usageMin + i;
                            }
                            r.add(usage, bits[g.id] + i * g.size, g.size, (value & RELATIVE) != 0);
                        }
                    }
                    bits[g.id] += g.size * g.count;
                    main = true;
                    break;
                case 0x90: // output
                case 0xb0: // feature
                    main = true;
                    break;
                default:
                    break;
            }
            if (main) {
                usageCount = 0;
                usageMin = -1;
                usageMax = -1;
            }
        }
        return usable(reports);
    }

    private static MouseReport find(Vector reports, int id) {
        for (int i = 0; i < reports.size(); i++) {
            final MouseReport r = (MouseReport) reports.elementAt(i);
            if (r.id == id) {
                return r;
            }
        }
        final MouseReport r = new MouseReport(id);
        reports.addElement(r);
        return r;
    }

    private void add(int usage, int position, int size, boolean relative) {
        final int number = usage & 0xffff;
        final int page = usage >>> 16;
        if (page == PAGE_BUTTON && number >= 1 && number <= BUTTONS && button[number - 1] < 0) {
            button[number - 1] = position;
        } else if (page == PAGE_DESKTOP && relative && size > 0 && number == USAGE_X && x < 0) {
            x = position;
            xSize = size;
        } else if (page == PAGE_DESKTOP && relative && size > 0 && number == USAGE_Y && y < 0) {
            y = position;
            ySize = size;
        }
    }

    private static MouseReport[] usable(Vector reports) {
        boolean moves = false;
        int count = 0;
        for (int i = 0; i < reports.size(); i++) {
            final MouseReport r = (MouseReport) reports.elementAt(i);
            moves |= r.moves();
            if (r.moves() || r.hasButton()) {
                count++;
            }
        }
        final MouseReport[] result = new MouseReport[moves ? count : 0];
        int n = 0;
        for (int i = 0; i < reports.size() && n < result.length; i++) {
            final MouseReport r = (MouseReport) reports.elementAt(i);
            if (r.moves() || r.hasButton()) {
                result[n] = r;
                n++;
            }
        }
        return result;
    }
}
