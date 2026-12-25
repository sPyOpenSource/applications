package jx.browser;

import jx.awt.image.PNGParser;

/** Detect and decode browser-supported images: PNG and binary PPM (P6, maxval 255). */
final class ImageDecoder {
    static final int MAX_PIXELS = 16 * 1024 * 1024;

    private ImageDecoder() {
    }

    static DecodedImage decode(byte[] data) throws Exception {
        if (data == null || data.length < 2) {
            throw new Exception("empty image");
        }
        if (isPng(data)) {
            return decodePng(data);
        }
        if (data[0] == 'P' && data[1] == '6') {
            return decodePpm(data);
        }
        throw new Exception("unsupported image format");
    }

    private static boolean isPng(byte[] data) {
        if (data.length < 8) {
            return false;
        }
        return (data[0] & 0xff) == 0x89 && data[1] == 'P' && data[2] == 'N'
            && data[3] == 'G' && data[4] == 13 && data[5] == 10
            && data[6] == 26 && data[7] == 10;
    }

    private static DecodedImage decodePng(byte[] data) throws Exception {
        try {
            PNGParser parser = new PNGParser();
            parser.decode(data);
            int w = parser.getImageWidth();
            int h = parser.getImageHeight();
            if (w <= 0 || h <= 0 || (long) w * h > MAX_PIXELS) {
                throw new Exception("PNG dimensions not supported");
            }
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    pixels[y * w + x] = parser.getPixel(x, y);
                }
            }
            return new DecodedImage(w, h, pixels);
        } catch (Throwable t) {
            throw new Exception("damaged PNG: "
                + (t.getMessage() != null ? t.getMessage() : t.getClass().getName()));
        }
    }

    private static DecodedImage decodePpm(byte[] data) throws Exception {
        int[] pos = new int[]{2};
        int w = readNumber(data, pos);
        int h = readNumber(data, pos);
        int max = readNumber(data, pos);
        if (max != 255) {
            throw new Exception("PPM maxval must be 255");
        }
        if (w <= 0 || h <= 0 || (long) w * h > MAX_PIXELS) {
            throw new Exception("PPM dimensions not supported");
        }
        int i = pos[0];
        if (i >= data.length || !isSpace(data[i])) {
            throw new Exception("damaged PPM header");
        }
        if (data[i] == '\r' && i + 1 < data.length && data[i + 1] == '\n') {
            i += 2;
        } else {
            i++;
        }
        long need = (long) w * h * 3;
        if (need > data.length - i) {
            throw new Exception("truncated PPM");
        }
        int[] pixels = new int[w * h];
        for (int p = 0; p < pixels.length; p++) {
            int r = data[i] & 0xff;
            int g = data[i + 1] & 0xff;
            int b = data[i + 2] & 0xff;
            i += 3;
            pixels[p] = 0xff000000 | (r << 16) | (g << 8) | b;
        }
        return new DecodedImage(w, h, pixels);
    }

    private static int readNumber(byte[] data, int[] pos) throws Exception {
        int i = skipHeader(data, pos[0]);
        final int start = i;
        int v = 0;
        while (i < data.length && data[i] >= '0' && data[i] <= '9') {
            v = v * 10 + (data[i] - '0');
            if (v > 100000000) {
                throw new Exception("PPM number too large");
            }
            i++;
        }
        if (i == start) {
            throw new Exception("damaged PPM header");
        }
        pos[0] = i;
        return v;
    }

    private static int skipHeader(byte[] data, int i) {
        while (i < data.length) {
            if (isSpace(data[i])) {
                i++;
                continue;
            }
            if (data[i] == '#') {
                while (i < data.length && data[i] != '\n' && data[i] != '\r') {
                    i++;
                }
                continue;
            }
            break;
        }
        return i;
    }

    private static boolean isSpace(byte b) {
        return b == ' ' || b == '\t' || b == '\n' || b == '\r' || b == '\f';
    }
}
