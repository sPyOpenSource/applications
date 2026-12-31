package jx.awt.image;

import jx.zero.BootFS;
import jx.zero.InitialNaming;
import jx.zero.ReadOnlyMemory;

/**
 * A picture parser for PNG: all color types and depths, interlaced or not. A color of 16 bits is
 * cut to 8. The checksums are not checked.
 */
public class PNGParser implements JXImageParser {

    private static final int IHDR = 0x49484452;
    private static final int PLTE = 0x504C5445;
    private static final int TRNS = 0x74524E53;
    private static final int IDAT = 0x49444154;
    private static final int IEND = 0x49454E44;

    private static final int GRAY = 0;
    private static final int RGB = 2;
    private static final int PALETTE = 3;
    private static final int GRAY_ALPHA = 4;
    private static final int RGB_ALPHA = 6;

    /** From this opacity on, of 255, a pixel is drawn */
    private static final int OPAQUE = 128;
    private static final int MAX_PIXELS = 16 * 1024 * 1024;

    private byte[] file;
    private int width;
    private int height;
    private int depth;
    private int type;
    private int channels;
    private boolean interlaced;
    /** Offsets in the file, or 0 */
    private int palette;
    private int paletteSize;
    private int transparency;
    private int transparencySize;
    private int[] pixels;

    @Override
    public void readImageFile(String name) {
        final BootFS bootFS = (BootFS) InitialNaming.getInitialNaming().lookup("BootFS");
        if (bootFS == null) {
            throw new Error("No BootFS found!");
        }
        final ReadOnlyMemory memory = bootFS.getFile(name);
        if (memory == null) {
            throw new Error(name + " not found");
        }
        final byte[] data = new byte[memory.size()];
        memory.copyToByteArray(data, 0, 0, data.length);
        decode(data);
    }

    /** Decodes a complete PNG from bytes; pixel() accessors expose ARGB values.
     * @param data */
    public void decode(byte[] data) {
        file = data;
        width = height = depth = type = channels = 0;
        interlaced = false;
        palette = paletteSize = transparency = transparencySize = 0;
        pixels = null;
        if (data.length < 8 || int32(0) != 0x89504E47 || int32(4) != 0x0D0A1A0A) {
            throw new Error("not a PNG file");
        }
        final byte[] packed = new byte[data.length];
        int packedSize = 0;
        int position = 8;
        OUTER:
        while (position <= data.length - 12) {
            final int size = int32(position);
            final int chunk = int32(position + 4);
            final int start = position + 8;
            if (size < 0 || size > data.length - start - 4) {
                throw new Error("damaged PNG file");
            }
            switch (chunk) {
                case IHDR:
                    readHeader(start, size);
                    break;
                case PLTE:
                    palette = start;
                    paletteSize = size / 3;
                    break;
                case TRNS:
                    transparency = start;
                    transparencySize = size;
                    break;
                case IDAT:
                    System.arraycopy(data, start, packed, packedSize, size);
                    packedSize += size;
                    break;
                case IEND:
                    break OUTER;
                default:
                    break;
            }
            position = start + size + 4;
        }
        if (width == 0 || type == PALETTE && palette == 0) {
            throw new Error("damaged PNG file");
        }
        pixels = new int[width * height];
        unpack(packed, packedSize);
        file = null;
    }

    private void readHeader(int start, int size) {
        if (size < 13) {
            throw new Error("damaged PNG file");
        }
        width = int32(start);
        height = int32(start + 4);
        depth = file[start + 8];
        type = file[start + 9];
        interlaced = file[start + 12] == 1;
        if (width <= 0 || height <= 0 || width > MAX_PIXELS / height) {
            throw new Error("PNG size " + width + "x" + height + " not supported");
        }
        channels = type == RGB ? 3 : type == GRAY_ALPHA ? 2 : type == RGB_ALPHA ? 4 : 1;
        final boolean small = depth == 1 || depth == 2 || depth == 4;
        final boolean valid = type == GRAY ? small || depth == 8 || depth == 16
            : type == PALETTE ? small || depth == 8
            : (type == RGB || type == GRAY_ALPHA || type == RGB_ALPHA) && (depth == 8 || depth == 16);
        if (!valid || file[start + 10] != 0 || file[start + 11] != 0 || (file[start + 12] & 0xFE) != 0) {
            throw new Error("PNG color type " + type + " with " + depth + " bits not supported");
        }
    }

    private void unpack(byte[] packed, int packedSize) {
        final int passes = interlaced ? 7 : 1;
        int size = 0;
        for (int i = 0; i < passes; i++) {
            size += passSize(i);
        }
        final byte[] raw = Inflater.inflate(packed, packedSize, size);
        int start = 0;
        for (int i = 0; i < passes; i++) {
            if (passSize(i) > 0) {
                unfilter(raw, start, lineSize(columns(i)), rows(i));
                store(raw, start, i);
            }
            start += passSize(i);
        }
    }

    // The passes of an interlaced picture: every stepX-th pixel from startX on, the same for the rows

    private int startX(int pass) {
        return !interlaced ? 0 : pass == 1 ? 4 : pass == 3 ? 2 : pass == 5 ? 1 : 0;
    }

    private int startY(int pass) {
        return !interlaced ? 0 : pass == 2 ? 4 : pass == 4 ? 2 : pass == 6 ? 1 : 0;
    }

    private int stepX(int pass) {
        return !interlaced ? 1 : pass < 2 ? 8 : pass < 4 ? 4 : pass < 6 ? 2 : 1;
    }

    private int stepY(int pass) {
        return !interlaced ? 1 : pass < 3 ? 8 : pass < 5 ? 4 : 2;
    }

    private int columns(int pass) {
        return (width - startX(pass) + stepX(pass) - 1) / stepX(pass);
    }

    private int rows(int pass) {
        return (height - startY(pass) + stepY(pass) - 1) / stepY(pass);
    }

    /** Bytes of a line, without the one for the filter */
    private int lineSize(int columns) {
        return (columns * channels * depth + 7) / 8;
    }

    private int passSize(int pass) {
        final int columns = columns(pass);
        return columns <= 0 || rows(pass) <= 0 ? 0 : (lineSize(columns) + 1) * rows(pass);
    }

    private void unfilter(byte[] raw, int start, int lineSize, int rows) {
        final int distance = Math.max(1, channels * depth / 8);
        for (int y = 0; y < rows; y++) {
            final int line = start + y * (lineSize + 1) + 1;
            final int filter = raw[line - 1];
            if (filter < 0 || filter > 4) {
                throw new Error("damaged PNG file");
            }
            for (int i = 0; i < lineSize && filter != 0; i++) {
                final int left = i < distance ? 0 : raw[line + i - distance] & 0xFF;
                final int up = y == 0 ? 0 : raw[line + i - lineSize - 1] & 0xFF;
                int add;
                switch (filter) {
                    case 1:
                        add = left;
                        break;
                    case 2:
                        add = up;
                        break;
                    case 3:
                        add = (left + up) >> 1;
                        break;
                    default:
                        add = paeth(left, up,
                                i < distance || y == 0 ? 0 : raw[line + i - lineSize - 1 - distance] & 0xFF);
                        break;
                }
                raw[line + i] = (byte) ((raw[line + i] & 0xFF) + add);
            }
        }
    }

    private static int paeth(int left, int up, int corner) {
        final int a = Math.abs(up - corner);
        final int b = Math.abs(left - corner);
        final int c = Math.abs(left + up - 2 * corner);
        return a <= b && a <= c ? left : b <= c ? up : corner;
    }

    private void store(byte[] raw, int start, int pass) {
        final int columns = columns(pass);
        final int rows = rows(pass);
        final int lineSize = lineSize(columns) + 1;
        for (int y = 0; y < rows; y++) {
            final int line = start + y * lineSize + 1;
            int target = (startY(pass) + y * stepY(pass)) * width + startX(pass);
            for (int x = 0; x < columns; x++) {
                pixels[target] = pixel(raw, line, x);
                target += stepX(pass);
            }
        }
    }

    /** @return alpha, red, green and blue */
    private int pixel(byte[] raw, int line, int x) {
        final int first = sample(raw, line, x * channels);
        if (type == PALETTE) {
            if (first >= paletteSize) {
                throw new Error("damaged PNG file");
            }
            final int color = palette + 3 * first;
            final int alpha = first < transparencySize ? file[transparency + first] & 0xFF : 255;
            return alpha << 24 | (file[color] & 0xFF) << 16 | (file[color + 1] & 0xFF) << 8
                | file[color + 2] & 0xFF;
        }
        int green = first;
        int blue = first;
        if (channels >= 3) {
            green = sample(raw, line, x * channels + 1);
            blue = sample(raw, line, x * channels + 2);
        }
        int alpha = 255;
        if (type == GRAY_ALPHA || type == RGB_ALPHA) {
            alpha = to8(sample(raw, line, x * channels + channels - 1));
        } else if (transparencySize >= 2 * channels && first == int16(transparency)
            && (type == GRAY || green == int16(transparency + 2) && blue == int16(transparency + 4))) {
            alpha = 0;
        }
        return alpha << 24 | to8(first) << 16 | to8(green) << 8 | to8(blue);
    }

    private int sample(byte[] raw, int line, int index) {
        if (depth == 8) {
            return raw[line + index] & 0xFF;
        }
        if (depth == 16) {
            return (raw[line + 2 * index] & 0xFF) << 8 | raw[line + 2 * index + 1] & 0xFF;
        }
        final int bit = index * depth;
        return (raw[line + (bit >> 3)] & 0xFF) >> 8 - depth - (bit & 7) & (1 << depth) - 1;
    }

    private int to8(int sample) {
        return depth == 16 ? sample >> 8 : depth == 8 ? sample : sample * 255 / ((1 << depth) - 1);
    }

    private int int16(int offset) {
        return (file[offset] & 0xFF) << 8 | file[offset + 1] & 0xFF;
    }

    private int int32(int offset) {
        return int16(offset) << 16 | int16(offset + 2);
    }

    /**
     * @param x *  
     * @return alpha, red, green and blue
     * @param y */
    public int getPixel(int x, int y) {
        return pixels[y * width + x];
    }

    @Override
    public int getImageWidth() {
        return width;
    }

    @Override
    public int getImageHeight() {
        return height;
    }

    @Override
    public int getRedAt(int x, int y) {
        return getPixel(x, y) >> 16 & 0xFF;
    }

    @Override
    public int getGreenAt(int x, int y) {
        return getPixel(x, y) >> 8 & 0xFF;
    }

    @Override
    public int getBlueAt(int x, int y) {
        return getPixel(x, y) & 0xFF;
    }

    /** The screen knows no half transparent pixels
     * @param x
     * @param y
     * @return  */
    public boolean isTransparentAt(int x, int y) {
        return getPixel(x, y) >>> 24 < OPAQUE;
    }
}
