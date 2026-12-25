package jx.browser;

import jx.zero.InitialNaming;
import jx.zero.Naming;

/** Fetches and decodes queued images for one store, off the window thread. */
final class ImageLoader implements Runnable {
    private final BrowserWindow window;
    private final ImageStore store;
    private final Naming naming = InitialNaming.getInitialNaming();

    ImageLoader(BrowserWindow window, ImageStore store) {
        this.window = window;
        this.store = store;
    }

    void start() {
        new Thread(this, "Browser-ImageLoader").start();
    }

    @Override
    public void run() {
        while (!store.isClosed()) {
            final ImageResource resource = store.nextPending();
            if (resource == null) {
                return;
            }
            DecodedImage decoded;
            try {
                final byte[] bytes = ResourceFetcher.fetchBytes(naming, resource.url);
                decoded = ImageDecoder.decode(bytes);
            } catch (Throwable t) {
                decoded = null;
            }
            if (store.isClosed()) {
                return;
            }
            window.imageResult(store, resource, decoded);
        }
    }
}
