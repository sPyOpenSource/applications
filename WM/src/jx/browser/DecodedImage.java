package jx.browser;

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
}
