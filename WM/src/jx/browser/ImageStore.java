package jx.browser;

import java.util.ArrayList;

/**
 * Image resources for one document. URLs are resolved and deduplicated here;
 * the window thread owns states and the image loader claims pending entries.
 */
final class ImageStore {
    private final ArrayList resources = new ArrayList();
    private int next;
    private volatile boolean closed;

    ImageResource resourceFor(String src, String baseUrl) {
        if (src == null || src.trim().length() == 0) {
            return failed("");
        }
        final String resolved = Url.resolve(baseUrl, src);
        if (!Url.isFile(resolved) && !Url.isHttp(resolved)) {
            return failed(resolved);
        }
        synchronized (this) {
            for (int i = 0; i < resources.size(); i++) {
                final ImageResource existing = (ImageResource) resources.get(i);
                if (existing.url.equals(resolved)) {
                    return existing;
                }
            }
            final ImageResource resource = new ImageResource(resolved);
            resources.add(resource);
            return resource;
        }
    }

    private static ImageResource failed(String url) {
        final ImageResource resource = new ImageResource(url);
        resource.state = ImageResource.FAILED;
        return resource;
    }

    void resolveDocument(HtmlDocument doc, String baseUrl) {
        resolveItems(doc.getItems(), baseUrl);
    }

    void resolveItems(ArrayList items, String baseUrl) {
        for (int i = 0; i < items.size(); i++) {
            final HtmlDocument.Item item = (HtmlDocument.Item) items.get(i);
            if (item.kind == HtmlDocument.IMAGE) {
                item.image = resourceFor(item.imageSrc, baseUrl);
            }
        }
    }

    synchronized ImageResource nextPending() {
        while (next < resources.size()) {
            final ImageResource resource = (ImageResource) resources.get(next++);
            if (!resource.claimed && resource.state == ImageResource.PENDING) {
                resource.claimed = true;
                return resource;
            }
        }
        return null;
    }

    void close() {
        closed = true;
    }

    boolean isClosed() {
        return closed;
    }
}
