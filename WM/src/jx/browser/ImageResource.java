package jx.browser;

import jx.wm.WBitmap;

/** State for one resolved image URL in a single document. */
final class ImageResource {
    static final int PENDING = 0;
    static final int LOADED = 1;
    static final int FAILED = 2;

    final String url;
    volatile int state = PENDING;
    boolean claimed;
    int width;
    int height;
    int[] pixels;
    WBitmap bitmap;

    ImageResource(String url) {
        this.url = url;
    }
}
