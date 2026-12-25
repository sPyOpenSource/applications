package jx.browser;

import jx.devices.fb.PixelColor;

/** A decoded image: non-premultiplied ARGB pixels, row-major, width*height long. */
final class DecodedImage {
    final int width;
    final int height;
    final int[] pixels;

    DecodedImage(int width, int height, int[] pixels) {
        this.width = width;
        this.height = height;
        this.pixels = pixels;
    }

    /** Composite one non-premultiplied ARGB pixel over white and convert to RGB16. */
    static short rgb16OverWhite(int argb) {
        final int a = (argb >>> 24) & 0xff;
        if (a == 255) {
            return PixelColor.RGB32toRGB16(argb);
        }
        if (a == 0) {
            return PixelColor.RGB32toRGB16(0xffffff);
        }
        final int r = ((argb >> 16) & 0xff) * a + 255 * (255 - a);
        final int g = ((argb >> 8) & 0xff) * a + 255 * (255 - a);
        final int b = (argb & 0xff) * a + 255 * (255 - a);
        final int rgb = (((r + 127) / 255) << 16)
            | (((g + 127) / 255) << 8)
            | ((b + 127) / 255);
        return PixelColor.RGB32toRGB16(rgb);
    }
}
