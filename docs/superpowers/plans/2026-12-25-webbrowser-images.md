# Web Browser Image Rendering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Render real PNG and PPM `<img>` bitmaps in the JX browser with background loading, attribute-aware sizing, pixel scrolling, link/htmx hit-testing, and alt placeholders for pending, failed, unsupported, or oversized images.

**Architecture:** `HtmlDocument` gains first-class `IMAGE` items and variable-height image lines; `ImageStore` owns per-document URL dedupe and `ImageResource` state. `ResourceFetcher` shares USBFS and HTTP(S) byte fetching with `PageLoader`; `ImageLoader` fetches and decodes on a background thread and posts results to `BrowserWindow`. `BrowserWindow` switches scrolling to pixel offsets via line metrics and converts decoded ARGB pixels to RGB16 `WBitmap` images on the window thread.

**Tech Stack:** Java 8 source/target (JX OS classes), Ant (`WM/build.xml`), plain host-JVM assertion tests (`WM/test/jx/browser/BrowserImageTest.java`), JX runtime for bitmap/window verification.

## Global Constraints

- Only PNG and PPM `P6` with maxval `255` are rendered. JPEG, GIF, SVG, WebP, and CSS `background-image` stay unsupported and keep the alt placeholder.
- Load only `file:` (USBFS) and `http://`/`https://` URLs, resolved relative to the current document or htmx request URL.
- Honor HTML `width` and `height` attributes: both positive means exact size; one positive preserves intrinsic aspect ratio; neither means natural size. Downscale proportionally when rendered width exceeds available content width. No horizontal scrolling.
- Each image is a block-like line at the left page margin. Pending/failed/unsupported/oversized images occupy their own normal-height line showing clickable `[alt]` or `[image]`.
- Load images in the background after text renders; redraw when each result arrives. Keep the page usable and do not reset scroll offset to the top when an image arrives. No cross-page or persistent cache; Reload retries by creating a fresh load.
- Per-document `ImageStore` dedupes resolved URLs. Full page loads and htmx `body` swaps create a new store; htmx fragment swaps reuse the current store. Ignore late results from closed/replaced stores.
- Already modified files `APP/dist/testOS.jar`, `FS/dist/testFS.jar`, `assets/dist/assets.jar`, and `ifOS/dist/ifOS.jar` are pre-existing workspace changes. Never stage, revert, or edit them in any task commit; stage only the paths named in each commit command.
- Run all verification commands from the repository root `/Users/xuyi/Source/OS/jxcore/test` unless a command says otherwise. Export `JAVA_HOME=/opt/homebrew/opt/openjdk` and put `$JAVA_HOME/bin` on `PATH` before Java/Ant commands.

## File Structure

- Modify: `WM/src/jx/awt/image/PNGParser.java` — public byte-array decode and pixel access.
- Create: `WM/src/jx/browser/DecodedImage.java` — package-private immutable decoded ARGB image.
- Create: `WM/src/jx/browser/ImageDecoder.java` — PNG/PPM magic detection and decoding.
- Create: `WM/src/jx/browser/ImageResource.java` — one URL's state and decoded/bitmap data.
- Create: `WM/src/jx/browser/ImageStore.java` — per-document resource list, URL dedupe, pending queue.
- Create: `WM/src/jx/browser/ResourceFetcher.java` — shared USBFS/HTTP(S) raw-byte fetch and helpers.
- Modify: `WM/src/jx/browser/PageLoader.java` — page/CSS loading through `ResourceFetcher`; no page-loading behavior changes.
- Modify: `WM/src/jx/browser/HtmlDocument.java` — `IMAGE` item kind, image fields, variable line heights, pixel-aware layout.
- Create: `WM/src/jx/browser/ImageLoader.java` — background fetch/decode worker posting results to `BrowserWindow`.
- Modify: `WM/src/jx/browser/BrowserWindow.java` — image store wiring, pixel scrolling/hit-testing, image conversion/painting.
- Create: `WM/test/jx/browser/BrowserImageTest.java` — host-side tests for decoders, stores, layout, and image resolution.

---

### Task 1: Expose PNG decoding and add PNG/PPM `ImageDecoder`

**Files:**
- Modify: `WM/src/jx/awt/image/PNGParser.java:43-80`, `:287-310`
- Create: `WM/src/jx/browser/DecodedImage.java`
- Create: `WM/src/jx/browser/ImageDecoder.java`
- Test: `WM/test/jx/browser/BrowserImageTest.java`

**Interfaces:**
- Consumes: existing `jx.awt.image.PNGParser.readImageFile(String)` and its field-based decoder.
- Produces: public `PNGParser.decode(byte[])` and public `PNGParser.getPixel(int,int)`, plus package-private `DecodedImage(int width, int height, int[] pixels)` and `ImageDecoder.decode(byte[] data)` (throws `Exception` on unsupported/corrupt/oversized images).

- [ ] **Step 1: Write the failing decoder test**

Create `WM/test/jx/browser/BrowserImageTest.java`:

```java
package jx.browser;

public class BrowserImageTest {
    public static void main(String[] args) throws Exception {
        testPngDecode();
        testPpmDecode();
        testRejectsUnsupportedAndTruncated();
        System.out.println("PASS");
    }

    private static void testPngDecode() throws Exception {
        byte[] png = bytes(
            -119, 80, 78, 71, 13, 10, 26, 10,
            0, 0, 0, 13, 73, 72, 68, 82, 0, 0, 0, 2, 0, 0, 0, 1, 8, 6, 0, 0, 0,
            -12, 34, 127, -118,
            0, 0, 0, 15, 73, 68, 65, 84, 120, -100, 99, -8, -49, -64, -16, 31, 8, 25, 0, 15, -9, 2, -2, 45, 71, -127, -12,
            0, 0, 0, 0, 73, 69, 78, 68, -82, 66, 96, -126);
        DecodedImage image = ImageDecoder.decode(png);
        checkEquals(2, image.width, "PNG width");
        checkEquals(1, image.height, "PNG height");
        checkEquals(0xffff0000, image.pixels[0], "PNG opaque red");
        checkEquals(0x0000ff00, image.pixels[1], "PNG transparent green");
    }

    private static void testPpmDecode() throws Exception {
        byte[] ppm = bytes(
            80, 54, 10, 50, 32, 49, 10, 50, 53, 53, 10,
            -1, 0, 0, 0, -1, 0);
        DecodedImage image = ImageDecoder.decode(ppm);
        checkEquals(2, image.width, "PPM width");
        checkEquals(1, image.height, "PPM height");
        checkEquals(0xffff0000, image.pixels[0], "PPM red");
        checkEquals(0xff00ff00, image.pixels[1], "PPM green");
    }

    private static void testRejectsUnsupportedAndTruncated() {
        expectDecodeFailure(bytes(-1, -40, -1, -32), "JPEG magic");
        expectDecodeFailure(bytes(
            80, 54, 10, 50, 32, 49, 10, 50, 53, 53, 10, -1, 0, 0),
            "truncated PPM");
        byte[] png = bytes(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82);
        expectDecodeFailure(png, "truncated PNG");
    }

    private static void expectDecodeFailure(byte[] data, String label) {
        try {
            ImageDecoder.decode(data);
            throw new AssertionError("expected decode failure for " + label);
        } catch (Exception expected) {
            // expected
        }
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void checkEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected " + expected + " but got " + actual);
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
mkdir -p WM/build/test/classes
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
```
Expected: `javac` fails with `cannot find symbol` for `ImageDecoder` and `DecodedImage` (the test is written before the classes exist).

- [ ] **Step 3: Expose `PNGParser` byte-array API**

In `WM/src/jx/awt/image/PNGParser.java`, replace the start of `decode` so state is reset and the method is public:

```java
    /** Decodes a complete PNG from bytes; pixel() accessors expose ARGB values. */
    public void decode(byte[] data) {
        file = data;
        width = height = depth = type = channels = 0;
        interlaced = false;
        palette = paletteSize = transparency = transparencySize = 0;
        pixels = null;
        if (data.length < 8 || int32(0) != 0x89504E47 || int32(4) != 0x0D0A1A0A) {
            throw new Error("not a PNG file");
        }
```

Change the existing package-private pixel accessor to public:

```java
    /** @return alpha, red, green and blue */
    public int getPixel(int x, int y) {
        return pixels[y * width + x];
    }
```

Leave `readImageFile(String)` and the existing `getRedAt`/`getGreenAt`/`getBlueAt`/`isTransparentAt` behavior intact.

- [ ] **Step 4: Create `DecodedImage` and `ImageDecoder`**

Create `WM/src/jx/browser/DecodedImage.java`:

```java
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
```

Create `WM/src/jx/browser/ImageDecoder.java`:

```java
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
```

- [ ] **Step 5: Run test to verify it passes**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
```
Expected: `PASS`.

- [ ] **Step 6: Commit**

```bash
git add WM/src/jx/awt/image/PNGParser.java \
  WM/src/jx/browser/DecodedImage.java \
  WM/src/jx/browser/ImageDecoder.java \
  WM/test/jx/browser/BrowserImageTest.java
git commit -m "browser: decode PNG/PPM images from byte arrays"
```

---

### Task 2: Add per-document `ImageResource` and `ImageStore`

**Files:**
- Create: `WM/src/jx/browser/ImageResource.java`
- Create: `WM/src/jx/browser/ImageStore.java`
- Test: `WM/test/jx/browser/BrowserImageTest.java`

**Interfaces:**
- Consumes: `Url.resolve(String, String)`, `Url.isFile(String)`, `Url.isHttp(String)`, `DecodedImage`.
- Produces: `ImageResource` with `PENDING`/`LOADED`/`FAILED`, `url`, `state`, `width`, `height`, `pixels`, `bitmap`; `ImageStore.resourceFor(String src, String baseUrl)`, `nextPending()`, `close()`, `isClosed()`. Later tasks add `resolveDocument`/`resolveItems` and use the fields directly in package `jx.browser`.

- [ ] **Step 1: Extend the failing test with store behavior**

In `WM/test/jx/browser/BrowserImageTest.java`, add `testImageResourceStore();` after `testRejectsUnsupportedAndTruncated();` in `main`, and add this method before `expectDecodeFailure`:

```java
    private static void testImageResourceStore() {
        ImageStore store = new ImageStore();
        ImageResource a = store.resourceFor("a.png", "file:/dir/page.html");
        check(a != null, "first resource");
        checkEquals(ImageResource.PENDING, a.state, "initial state");
        check(a == store.resourceFor("./a.png", "file:/dir/page.html"), "same resolved URL shares resource");

        ImageResource b = store.resourceFor("http://example.com/b.png", "file:/dir/page.html");
        check(b != a, "different URL gets another resource");

        ImageResource failed = store.resourceFor("javascript:void(0)", "file:/dir/page.html");
        checkEquals(ImageResource.FAILED, failed.state, "unsupported URL is failed");
        checkEquals(ImageResource.FAILED,
            store.resourceFor("", "file:/dir/page.html").state, "empty URL is failed");

        check(store.nextPending() == a, "first queued image");
        check(store.nextPending() == b, "second queued image");
        check(store.nextPending() == null, "invalid URLs are not queued");
        store.close();
        check(store.isClosed(), "close flag");
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
```
Expected: `javac` fails with `cannot find symbol` for `ImageStore` and `ImageResource`.

- [ ] **Step 3: Create `ImageResource` and `ImageStore`**

Create `WM/src/jx/browser/ImageResource.java`:

```java
package jx.browser;

import jx.wm.WBitmap;

/** State for one resolved image URL in a single document. */
final class ImageResource {
    static final int PENDING = 0;
    static final int LOADED = 1;
    static final int FAILED = 2;

    final String url;
    volatile int state = PENDING;
    int width;
    int height;
    int[] pixels;
    WBitmap bitmap;

    ImageResource(String url) {
        this.url = url;
    }
}
```

Create `WM/src/jx/browser/ImageStore.java`:

```java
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

    synchronized ImageResource nextPending() {
        if (next >= resources.size()) {
            return null;
        }
        return (ImageResource) resources.get(next++);
    }

    void close() {
        closed = true;
    }

    boolean isClosed() {
        return closed;
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
```
Expected: `PASS`.

- [ ] **Step 5: Commit**

```bash
git add WM/src/jx/browser/ImageResource.java \
  WM/src/jx/browser/ImageStore.java \
  WM/test/jx/browser/BrowserImageTest.java
git commit -m "browser: add per-document image store and resource state"
```

---

### Task 3: Extract `ResourceFetcher` and move `PageLoader` onto it

**Files:**
- Create: `WM/src/jx/browser/ResourceFetcher.java`
- Modify: `WM/src/jx/browser/PageLoader.java` (replace the file with the implementation below)
- Test: run existing `BrowserImageTest` plus `ant -q compile`

**Interfaces:**
- Consumes: existing `Url`, `BrowserWindow.status(int, String)`, `HtmlDocument`, `CssParser`, and JX networking/USBFS classes.
- Produces: `ResourceFetcher.MAX_SIZE = 2 * 1024 * 1024`; `ResourceFetcher.fetch(Naming, String url, String accept, BrowserWindow window, int generation, boolean reportStatus)` returning `Response { url, security, status, contentType, body }` or throwing `FetchException { title }`; `ResourceFetcher.fetchBytes(Naming, String url)` returning raw body bytes; `ResourceFetcher.decode(byte[], int, int)`.

- [ ] **Step 1: Create `ResourceFetcher`**

Create `WM/src/jx/browser/ResourceFetcher.java`:

```java
package jx.browser;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;

import jx.fs.FS;
import jx.fs.Node;
import jx.net.IPAddress;
import jx.net.IPv4Address;
import jx.net.NetInit;
import jx.net.tls.Bytes;
import jx.net.tls.Entropy;
import jx.net.tls.TlsClient;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.LookupHelper;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;
import jx.zero.Debug;

/**
 * Raw byte fetching shared by page/CSS loading and image loading.
 * File URLs read the USB stick; http(s) URLs speak HTTP/1.0 (TLS 1.3 for https).
 */
final class ResourceFetcher {
    static final String FS_PORTAL = "USBFS";
    static final int MAX_SIZE = 2 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final int QUIET_MILLIS = 3000;
    private static final int ANSWER_MILLIS = 20000;

    static final class FetchException extends Exception {
        final String title;

        FetchException(String title, String message) {
            super(message);
            this.title = title;
        }
    }

    static final class Response {
        String url;
        String security;
        int status;
        String contentType;
        byte[] body;
    }

    private ResourceFetcher() {
    }

    /** Fetch raw bytes for an image or stylesheet; failures throw. */
    static byte[] fetchBytes(Naming naming, String url) throws Exception {
        return fetch(naming, url, "*/*", null, 0, false).body;
    }

    /**
     * Fetch a URL and return metadata plus the raw body. reportStatus is true
     * for page loads (existing status-line messages) and false for images/CSS.
     */
    static Response fetch(Naming naming, String url, String accept, BrowserWindow window,
            int generation, boolean reportStatus) throws Exception {
        if (Url.isFile(url)) {
            final Response r = new Response();
            r.url = url;
            r.status = 200;
            r.body = readFile(naming, Url.path(url), window, generation, reportStatus);
            return r;
        }
        if (!Url.isHttp(url)) {
            throw new FetchException("Not supported",
                "This browser opens file: (the USB stick), http:// and https:// addresses, not " + url);
        }
        String current = url;
        for (int redirects = 0; ; redirects++) {
            final String root = Url.root(current);
            final boolean secure = Url.isHttps(current);
            String hostPort = root.substring(Url.schemeLength(current));
            String host = hostPort;
            int port = secure ? 443 : 80;
            final int colon = hostPort.indexOf(':');
            if (colon >= 0) {
                host = hostPort.substring(0, colon);
                port = toInt(hostPort.substring(colon + 1));
            }
            if (port <= 0 || port > 65535) {
                throw new FetchException("Bad address", "The port in " + current + " is not valid.");
            }
            final NetInit net = (NetInit) naming.lookup("NET");
            if (net == null) {
                throw new FetchException("No network", "There is no network to reach " + host + ".");
            }
            IPAddress address;
            if (isIPv4(host)) {
                address = new IPv4Address(host);
            } else {
                if (reportStatus) {
                    window.status(generation, "Looking up " + host + " ...");
                }
                address = net.resolve(host);
                if (address == null) {
                    throw new FetchException("Server not found",
                        "The name servers know no address for " + host + ".");
                }
            }
            if (reportStatus) {
                window.status(generation, "Connecting to " + host + " (" + address + "):" + port + " ...");
            }
            final Receiver receiver = request(naming, address, host, port, Url.path(current), accept,
                secure, window, generation, reportStatus);
            final byte[] answer = receiver.answer();
            if (receiver.error != null && answer.length == 0) {
                throw new FetchException("Connection failed",
                    "The connection to " + host + ":" + port + " failed: " + receiver.error);
            }
            final int headerEnd = headerEnd(answer, answer.length);
            if (headerEnd < 0) {
                throw new FetchException("No answer",
                    host + ":" + port + " sent no HTTP answer (" + answer.length + " bytes).");
            }
            final String header = decode(answer, 0, headerEnd);
            final int status = statusCode(header);
            final String location = headerValue(header, "location");
            if (status >= 300 && status < 400 && location != null) {
                if (redirects >= MAX_REDIRECTS) {
                    throw new FetchException("Too many redirects", "The page redirected too many times.");
                }
                current = Url.resolve(current, location);
                if (!Url.isHttp(current)) {
                    throw new FetchException("Not supported", "The server sent the browser to " + current);
                }
                continue;
            }
            int bodyLength = answer.length - headerEnd;
            final String contentLength = headerValue(header, "content-length");
            if (contentLength != null) {
                bodyLength = Math.min(bodyLength, toInt(contentLength));
            }
            if (bodyLength < 0) {
                bodyLength = 0;
            }
            final Response r = new Response();
            r.url = current;
            r.security = secure ? "encrypted (TLS 1.3), certificate not verified" : null;
            r.status = status;
            r.contentType = headerValue(header, "content-type");
            r.body = new byte[bodyLength];
            System.arraycopy(answer, headerEnd, r.body, 0, bodyLength);
            return r;
        }
    }

    // ---------------------------------------------------------------- file:

    private static byte[] readFile(Naming naming, String path, BrowserWindow window,
            int generation, boolean reportStatus) throws Exception {
        String name = path;
        final int q = name.indexOf('?');
        if (q >= 0) {
            name = name.substring(0, q);
        }
        while (name.startsWith("/")) {
            name = name.substring(1);
        }
        if (name.length() == 0 || name.endsWith("/")) {
            name = name + "index.html";
        }
        FS fs = (FS) naming.lookup(FS_PORTAL);
        if (fs == null) {
            if (!reportStatus) {
                throw new FetchException("USB stick not available", "There is no USB stick file system.");
            }
            window.status(generation, "Waiting for the USB stick ...");
            fs = (FS) LookupHelper.waitUntilPortalAvailable(naming, FS_PORTAL);
        }
        if (reportStatus) {
            window.status(generation, "Reading " + name + " ...");
        }
        Node node = lookup(fs, name);
        if (node != null && node.isDirectory()) {
            name = name + "/index.html";
            node = lookup(fs, name);
        }
        if (node == null) {
            throw new FetchException("File not found", "There is no " + name + " on the USB stick.");
        }
        final int length = node.getLength();
        if (length < 0 || length > MAX_SIZE) {
            throw new FetchException("File too large", name + " has " + length + " bytes.");
        }
        final MemoryManager mm = (MemoryManager) naming.lookup("MemoryManager");
        final Memory buffer = mm.alloc(4096);
        final byte[] data = new byte[length];
        int pos = 0;
        while (pos < length) {
            final int n = node.read(buffer, pos, Math.min(length - pos, buffer.size()));
            if (n <= 0) {
                throw new FetchException("Cannot read the file",
                    name + ": read " + pos + " of " + length + " bytes. Is the USB stick still there?");
            }
            buffer.copyToByteArray(data, pos, 0, n);
            pos += n;
        }
        return data;
    }

    private static Node lookup(FS fs, String name) {
        try {
            return fs.lookup(name);
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- network

    private static Receiver request(Naming naming, IPAddress address, String host, int port,
            String path, String accept, boolean secure, BrowserWindow window, int generation,
            boolean reportStatus) throws Exception {
        final Socket socket = new Socket(address.toString(), port);
        final String request = "GET " + path + " HTTP/1.0\r\n"
            + "Host: " + host + (port != (secure ? 443 : 80) ? ":" + port : "") + "\r\n"
            + "User-Agent: JavaOS-Browser\r\n"
            + "Accept: " + accept + "\r\n"
            + "Connection: close\r\n\r\n";
        final Clock clock = (Clock) naming.lookup("Clock");
        final CPUManager cpu0 = (CPUManager) naming.lookup("CPUManager");
        final Receiver receiver;
        if (secure) {
            if (reportStatus) {
                window.status(generation, "Secure connection to " + host + " (TLS 1.3) ...");
            }
            final TlsClient tls = new TlsClient(socket.getInputStream(), socket.getOutputStream(),
                host, seed(clock, cpu0));
            receiver = new Receiver(tls, toBytes(request));
        } else {
            final OutputStream out = socket.getOutputStream();
            out.write(toBytes(request));
            out.flush();
            if (reportStatus) {
                window.status(generation, "Waiting for " + host + ":" + port + " ...");
            }
            receiver = new Receiver(socket.getInputStream());
        }
        new Thread(receiver, "Browser-Receiver").start();
        final CPUManager cpu = cpu0;
        int lastCount = 0;
        int lastChange = clock.getTimeInMillis();
        while (!receiver.done) {
            final int count = receiver.count;
            final int now = clock.getTimeInMillis();
            if (count != lastCount) {
                lastCount = count;
                lastChange = now;
                if (complete(receiver.data, count)) {
                    break;
                }
            } else if (now - lastChange > (count == 0 ? ANSWER_MILLIS : QUIET_MILLIS)) {
                break;
            }
            if (count >= MAX_SIZE) {
                break;
            }
            cpu.yield();
        }
        new Thread(new Closer(socket), "Browser-Close").start();
        return receiver;
    }

    private static int connections;

    private static byte[] seed(Clock clock, CPUManager cpu) {
        final byte[] seed = new byte[4 * 40];
        connections++;
        int at = 0;
        Bytes.put32(seed, at, connections);
        at += 4;
        Bytes.put32(seed, at, clock.getTimeInMillis());
        at += 4;
        while (at < seed.length) {
            cpu.yield();
            Bytes.put32(seed, at, clock.getTicks_low() ^ (clock.getTicks_high() << 13));
            at += 4;
        }
        Entropy.add(seed);
        return Entropy.next();
    }

    private static boolean complete(byte[] data, int count) {
        final int end = headerEnd(data, count);
        if (end < 0) {
            return false;
        }
        final String length = headerValue(decode(data, 0, end), "content-length");
        return length != null && count - end >= toInt(length);
    }

    private static final class Closer implements Runnable {
        private final Socket socket;

        Closer(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try {
                socket.close();
            } catch (Throwable t) {
                // closed already
            }
        }
    }

    private static final class Receiver implements Runnable {
        private final InputStream in;
        private final TlsClient tls;
        private final byte[] tlsRequest;
        volatile byte[] data = new byte[8192];
        volatile int count;
        volatile boolean done;
        volatile String error;

        Receiver(InputStream in) {
            this.in = in;
            this.tls = null;
            this.tlsRequest = null;
        }

        Receiver(TlsClient tls, byte[] request) {
            this.in = null;
            this.tls = tls;
            this.tlsRequest = request;
        }

        byte[] answer() {
            final int n = count;
            final byte[] answer = new byte[n];
            System.arraycopy(data, 0, answer, 0, n);
            return answer;
        }

        @Override
        public void run() {
            try {
                if (tls != null) {
                    tls.handshake();
                    tls.write(tlsRequest);
                }
                while (count < MAX_SIZE) {
                    final int b = tls != null ? tls.read() : in.read();
                    if (b < 0) {
                        break;
                    }
                    if (count == data.length) {
                        final byte[] more = new byte[data.length * 2];
                        System.arraycopy(data, 0, more, 0, count);
                        data = more;
                    }
                    data[count] = (byte) b;
                    count++;
                }
            } catch (Throwable t) {
                if (count == 0) {
                    error = t.getMessage() != null ? t.getMessage() : t.getClass().getName();
                }
            }
            done = true;
        }
    }

    // ---------------------------------------------------------------- parsing helpers

    private static int headerEnd(byte[] d, int count) {
        for (int i = 0; i + 1 < count; i++) {
            if (d[i] == '\n' && d[i + 1] == '\n') {
                return i + 2;
            }
            if (i + 3 < count && d[i] == '\r' && d[i + 1] == '\n' && d[i + 2] == '\r' && d[i + 3] == '\n') {
                return i + 4;
            }
        }
        return -1;
    }

    private static int statusCode(String header) {
        final int space = header.indexOf(' ');
        return space < 0 ? 0 : toInt(header.substring(space + 1));
    }

    private static String headerValue(String header, String name) {
        int i = 0;
        while (i < header.length()) {
            int end = header.indexOf('\n', i);
            if (end < 0) {
                end = header.length();
            }
            final String line = header.substring(i, end);
            final int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
            i = end + 1;
        }
        return null;
    }

    private static boolean isIPv4(String host) {
        int dots = 0;
        int digits = 0;
        for (int i = 0; i < host.length(); i++) {
            final char c = host.charAt(i);
            if (c == '.') {
                if (digits == 0) {
                    return false;
                }
                dots++;
                digits = 0;
            } else if (c >= '0' && c <= '9') {
                digits++;
                if (digits > 3) {
                    return false;
                }
            } else {
                return false;
            }
        }
        return dots == 3 && digits > 0;
    }

    private static int toInt(String s) {
        int v = 0;
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        boolean any = false;
        for (; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            v = v * 10 + (c - '0');
            any = true;
            if (v > 100000000) {
                break;
            }
        }
        return any ? v : -1;
    }

    private static byte[] toBytes(String s) {
        final byte[] b = new byte[s.length()];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) s.charAt(i);
        }
        return b;
    }

    /** UTF-8 if valid, else Latin-1; characters the font lacks become '?'. */
    static String decode(byte[] d, int off, int len) {
        final StringBuffer b = new StringBuffer(len);
        final int end = off + len;
        final boolean utf8 = isUtf8(d, off, end);
        int i = off;
        while (i < end) {
            final int c = d[i] & 0xff;
            if (!utf8 || c < 0x80) {
                if (c == '\t' || c == '\n' || c == '\r' || (c >= 32 && c != 0x7f && (c < 0x80 || c >= 0xa0))) {
                    b.append((char) c);
                } else {
                    b.append('?');
                }
                i++;
                continue;
            }
            int n;
            int v;
            if (c >= 0xf0) {
                n = 3;
                v = c & 0x07;
            } else if (c >= 0xe0) {
                n = 2;
                v = c & 0x0f;
            } else {
                n = 1;
                v = c & 0x1f;
            }
            for (int k = 1; k <= n && i + k < end; k++) {
                v = (v << 6) | (d[i + k] & 0x3f);
            }
            b.append(HtmlDocument.toLatin1(v));
            i += n + 1;
        }
        return b.toString();
    }

    private static boolean isUtf8(byte[] d, int off, int end) {
        int i = off;
        while (i < end) {
            final int c = d[i] & 0xff;
            if (c < 0x80) {
                i++;
                continue;
            }
            final int n = c >= 0xc2 && c < 0xe0 ? 1 : c >= 0xe0 && c < 0xf0 ? 2 : c >= 0xf0 && c < 0xf5 ? 3 : -1;
            if (n < 0) {
                return false;
            }
            for (int k = 1; k <= n; k++) {
                if (i + k >= end) {
                    return true;
                }
                if ((d[i + k] & 0xc0) != 0x80) {
                    return false;
                }
            }
            i += n + 1;
        }
        return true;
    }
}
```

- [ ] **Step 2: Compile after adding `ResourceFetcher`**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
```
Expected: compile succeeds (existing `PageLoader` still has duplicate private helpers; that is temporary until Step 3).

- [ ] **Step 3: Replace `PageLoader` with the shared-fetcher version**

Replace `WM/src/jx/browser/PageLoader.java` with:

```java
package jx.browser;

import java.util.ArrayList;

import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

/**
 * Fetches a page in its own thread and hands it to the window as a message.
 * Raw file/HTTP fetching lives in ResourceFetcher so images and CSS share it.
 */
final class PageLoader implements Runnable {
    /** Kept for callers that name the USB stick portal. */
    static final String FS_PORTAL = ResourceFetcher.FS_PORTAL;
    private static final boolean debug = true;
    private static final String ACCEPT_PAGE = "text/html, text/plain";

    /** A fetched page */
    static final class Page {
        String url;
        HtmlDocument document;
        /** For the status line: how safe the connection was, or null */
        String security;
        /** Htmx: if non-null, this load was triggered by an htmx element */
        String hmxTarget;
        /** Htmx: swap method for the htmx load */
        String hmxSwap;
    }

    private final BrowserWindow window;
    private final String url;
    private final int generation;
    private final Naming naming = InitialNaming.getInitialNaming();
    private final String hmxTarget;
    private final String hmxSwap;

    PageLoader(BrowserWindow window, String url, int generation) {
        this(window, url, generation, null, null);
    }

    PageLoader(BrowserWindow window, String url, int generation, String hmxTarget, String hmxSwap) {
        this.window = window;
        this.url = url;
        this.generation = generation;
        this.hmxTarget = hmxTarget;
        this.hmxSwap = hmxSwap;
    }

    void start() {
        new Thread(this, "Browser-Loader").start();
    }

    @Override
    public void run() {
        final Page page = new Page();
        page.url = url;
        page.hmxTarget = hmxTarget;
        page.hmxSwap = hmxSwap;
        if (debug) {
            Debug.out.println("PageLoader: start loading " + url + " (generation " + generation + ")");
        }
        try {
            if (Url.isFile(url)) {
                page.document = loadFile(page);
            } else if (Url.isHttp(url)) {
                loadHttp(page);
            } else {
                page.document = HtmlDocument.message("Not supported",
                    "This browser opens file: (the USB stick), http:// and https:// addresses, not " + url);
            }
        } catch (Throwable t) {
            if (debug) {
                Debug.out.println("PageLoader: failed loading " + url + ": " + t.getClass().getName()
                    + ": " + (t.getMessage() != null ? t.getMessage() : ""));
            }
            final String cause = describe(t);
            page.document = HtmlDocument.message("Cannot open the page",
                url + ": " + t.getClass().getName() + " — " + cause);
        }
        if (debug) {
            Debug.out.println("PageLoader: done loading " + url + " (generation " + generation + ")");
        }
        window.pageLoaded(generation, page);
    }

    private static String describe(Throwable t) {
        final String m = t.getMessage();
        return m != null && m.length() > 0 ? m : t.getClass().getName();
    }

    // ---------------------------------------------------------------- file:

    private HtmlDocument loadFile(Page page) throws Exception {
        try {
            final ResourceFetcher.Response response = ResourceFetcher.fetch(
                naming, page.url, ACCEPT_PAGE, window, generation, true);
            page.url = response.url;
            final String name = Url.path(page.url);
            final String bodyText = ResourceFetcher.decode(response.body, 0, response.body.length);
            final CssRule[] cssRules = loadStyleSheets(bodyText, page.url);
            return HtmlDocument.parse(bodyText, !isHtmlName(name), cssRules);
        } catch (ResourceFetcher.FetchException e) {
            return HtmlDocument.message(e.title, e.getMessage());
        }
    }

    private static boolean isHtmlName(String name) {
        final String n = name.toLowerCase();
        return n.endsWith(".html") || n.endsWith(".htm") || n.indexOf('.') < 0;
    }

    // ---------------------------------------------------------------- http://

    private void loadHttp(Page page) throws Exception {
        try {
            final ResourceFetcher.Response response = ResourceFetcher.fetch(
                naming, page.url, ACCEPT_PAGE, window, generation, true);
            page.url = response.url;
            page.security = response.security;
            final String type = response.contentType;
            if (type != null && !type.toLowerCase().startsWith("text/")) {
                page.document = HtmlDocument.message("Cannot show this page",
                    page.url + " is " + type + ", not text.");
                return;
            }
            final boolean plain = type != null && !type.toLowerCase().startsWith("text/html");
            final String bodyText = ResourceFetcher.decode(response.body, 0, response.body.length);
            final CssRule[] cssRules = loadStyleSheets(bodyText, page.url);
            page.document = HtmlDocument.parse(bodyText, plain, cssRules);
        } catch (ResourceFetcher.FetchException e) {
            page.document = HtmlDocument.message(e.title, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- stylesheets

    /** Fetch every linked stylesheet, resolved relative to base. */
    private CssRule[] loadStyleSheets(String html, String base) {
        final ArrayList urls = extractStyleSheetUrls(html, base);
        if (debug) {
            Debug.out.println("PageLoader: found " + urls.size() + " stylesheet(s) for " + base);
        }
        final StringBuffer allCss = new StringBuffer();
        for (int k = 0; k < urls.size(); k++) {
            final String cssUrl = (String) urls.get(k);
            if (debug) {
                Debug.out.println("PageLoader: fetching stylesheet " + cssUrl);
            }
            try {
                final String cssText = fetchCssText(cssUrl);
                if (cssText != null && cssText.length() > 0) {
                    if (allCss.length() > 0) {
                        allCss.append('\n');
                    }
                    allCss.append(cssText);
                } else if (debug) {
                    Debug.out.println("PageLoader: stylesheet " + cssUrl + " returned no content");
                }
            } catch (Throwable t) {
                if (debug) {
                    Debug.out.println("PageLoader: stylesheet " + cssUrl + " failed: "
                        + t.getClass().getName() + ": " + (t.getMessage() != null ? t.getMessage() : ""));
                }
            }
        }
        if (allCss.length() == 0) {
            return new CssRule[0];
        }
        final CssRule[] rules = CssParser.parse(allCss.toString());
        if (debug) {
            Debug.out.println("PageLoader: parsed " + rules.length + " CSS rules for " + base);
        }
        return rules;
    }

    private static ArrayList extractStyleSheetUrls(String html, String base) {
        final ArrayList urls = new ArrayList();
        int i = 0;
        while (i < html.length()) {
            final int link = html.indexOf("<link", i);
            if (link < 0) {
                break;
            }
            final int end = html.indexOf('>', link);
            if (end < 0) {
                break;
            }
            final String tag = html.substring(link, end + 1);
            final String rel = HtmlDocument.attribute(tag, "rel");
            if ("stylesheet".equalsIgnoreCase(rel)) {
                final String href = HtmlDocument.attribute(tag, "href");
                if (href != null && href.length() > 0) {
                    urls.add(Url.resolve(base, href));
                }
            }
            i = end + 1;
        }
        return urls;
    }

    /** Fetch a stylesheet URL as text, or null on failure. */
    private String fetchCssText(String urlString) {
        try {
            final byte[] body = ResourceFetcher.fetchBytes(naming, urlString);
            return ResourceFetcher.decode(body, 0, body.length);
        } catch (Throwable t) {
            if (debug) {
                Debug.out.println("PageLoader: stylesheet " + urlString + " failed: "
                    + t.getClass().getName() + ": " + (t.getMessage() != null ? t.getMessage() : ""));
            }
            return null;
        }
    }
}
```

- [ ] **Step 4: Compile and run the host tests**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
```
Expected: compile succeeds and tests print `PASS`. The page/CSS fetch paths still send the same headers, follow the same redirects, enforce `MAX_SIZE`, and produce the same error page titles/messages; image/CSS fetching now uses `ResourceFetcher.fetchBytes`.

- [ ] **Step 5: Commit**

```bash
git add WM/src/jx/browser/ResourceFetcher.java WM/src/jx/browser/PageLoader.java
git commit -m "browser: extract shared resource fetcher from page loader"
```

---

### Task 4: Add `IMAGE` items, resolution, variable line heights, and image layout

**Files:**
- Modify: `WM/src/jx/browser/HtmlDocument.java`
- Modify: `WM/src/jx/browser/ImageStore.java`
- Test: `WM/test/jx/browser/BrowserImageTest.java`

**Interfaces:**
- Consumes: `ImageResource` fields (`state`, `width`, `height`, `url`), `ImageStore.resourceFor`.
- Produces: package-private `HtmlDocument.IMAGE == 6`; `Item` fields `imageSrc`, `imageAlt`, `imageWidth`, `imageHeight`, `image`; `Line` fields `height`, `width`, `image`, `href`, `isHmx`, `hmxTarget`, `hmxSwap`, `hmxTrigger`; `HtmlDocument.layout(int cols, int contentWidthPx)`; `HtmlDocument.invalidateLayout()`; `ImageStore.resolveDocument(HtmlDocument, String)` and `ImageStore.resolveItems(ArrayList, String)`.

- [ ] **Step 1: Extend the failing layout/resolution tests**

In `WM/test/jx/browser/BrowserImageTest.java`, add `import java.util.ArrayList;` after the package line, add these calls in `main` after `testImageResourceStore();`:

```java
        testHtmlDocumentImageModel();
        testImageLayoutAndSizing();
        testImageStoreResolvesDocumentItems();
```

Then add these methods before `expectDecodeFailure`:

```java
    private static void testHtmlDocumentImageModel() {
        HtmlDocument doc = HtmlDocument.parse(
            "<p>before <a href=\"/next\"><img src=\"pic.png\" alt=\"My &amp; Pic\" width=\"20\" height=\"10\"></a> after</p>",
            false, new CssRule[0]);
        HtmlDocument.Item item = onlyImageItem(doc);
        checkEquals(HtmlDocument.IMAGE, item.kind, "img item kind");
        check("[My & Pic]".equals(item.text), "alt placeholder text: " + item.text);
        check("pic.png".equals(item.imageSrc), "src stored");
        check("My & Pic".equals(item.imageAlt), "alt stored");
        checkEquals(20, item.imageWidth, "width attribute");
        checkEquals(10, item.imageHeight, "height attribute");
        check("/next".equals(item.href), "link inherited by image");
        check((item.style & HtmlDocument.LINK) != 0, "link style inherited");

        HtmlDocument hmxDoc = HtmlDocument.parse(
            "<img src=\"x.png\" hx-get=\"/frag\" hx-target=\"#box\" hx-swap=\"innerHTML\">",
            false, new CssRule[0]);
        HtmlDocument.Item hmx = onlyImageItem(hmxDoc);
        check(hmx.isHmx, "image inherits htmx flag");
        check("/frag".equals(hmx.href), "image inherits htmx href");
        check("#box".equals(hmx.hmxTarget), "image inherits htmx target");
        check("innerHTML".equals(hmx.hmxSwap), "image inherits htmx swap");
    }

    private static void testImageLayoutAndSizing() {
        HtmlDocument doc = HtmlDocument.parse(
            "<p>before <a href=\"/next\"><img src=\"pic.png\" alt=\"Pic\" width=\"20\"> after</p>",
            false, new CssRule[0]);
        HtmlDocument.Item item = onlyImageItem(doc);
        ImageResource res = new ImageResource("file:/pic.png");
        item.image = res;

        HtmlDocument.Line[] lines = doc.layout(40, 400);
        HtmlDocument.Line placeholder = findRunLine(lines, "[Pic]");
        check(placeholder != null, "pending image shows alt placeholder line");
        checkEquals(16, placeholder.height, "placeholder line height");
        check("/next".equals(placeholder.runs[0].href), "placeholder keeps link");

        res.state = ImageResource.LOADED;
        res.width = 100;
        res.height = 50;
        doc.invalidateLayout();
        lines = doc.layout(40, 400);
        HtmlDocument.Line imageLine = findImageLine(lines, res);
        check(imageLine != null, "loaded image line");
        checkEquals(20, imageLine.width, "width-only attribute keeps aspect width");
        checkEquals(10, imageLine.height, "width-only attribute keeps aspect height");
        checkEquals(0, imageLine.runs.length, "image line draws no text");
        check("/next".equals(imageLine.href), "image line keeps link");

        item.imageWidth = 0;
        item.imageHeight = 0;
        doc.invalidateLayout();
        lines = doc.layout(40, 40);
        imageLine = findImageLine(lines, res);
        checkEquals(40, imageLine.width, "natural width downscaled to viewport");
        checkEquals(20, imageLine.height, "downscale preserves aspect ratio");

        lines = doc.layout(40, 400);
        imageLine = findImageLine(lines, res);
        checkEquals(100, imageLine.width, "resize back uses natural width");
        checkEquals(50, imageLine.height, "resize back uses natural height");

        HtmlDocument both = HtmlDocument.parse(
            "<img src=\"x.png\" width=\"30\" height=\"12\">", false, new CssRule[0]);
        HtmlDocument.Item bothItem = onlyImageItem(both);
        ImageResource bothRes = new ImageResource("file:/x.png");
        bothRes.state = ImageResource.LOADED;
        bothRes.width = 100;
        bothRes.height = 50;
        bothItem.image = bothRes;
        HtmlDocument.Line bothLine = findImageLine(both.layout(40, 400), bothRes);
        checkEquals(30, bothLine.width, "both attributes width");
        checkEquals(12, bothLine.height, "both attributes height");

        HtmlDocument tall = HtmlDocument.parse(
            "<img src=\"y.png\" height=\"25\">", false, new CssRule[0]);
        HtmlDocument.Item tallItem = onlyImageItem(tall);
        ImageResource tallRes = new ImageResource("file:/y.png");
        tallRes.state = ImageResource.LOADED;
        tallRes.width = 100;
        tallRes.height = 50;
        tallItem.image = tallRes;
        HtmlDocument.Line tallLine = findImageLine(tall.layout(40, 400), tallRes);
        checkEquals(50, tallLine.width, "height-only attribute preserves aspect width");
        checkEquals(25, tallLine.height, "height-only attribute height");
    }

    private static void testImageStoreResolvesDocumentItems() {
        HtmlDocument doc = HtmlDocument.parse(
            "<img src=\"a.png\"><img src=\"./a.png\"><img src=\"javascript:bad\">",
            false, new CssRule[0]);
        ImageStore store = new ImageStore();
        store.resolveDocument(doc, "file:/dir/page.html");
        ArrayList items = doc.getItems();
        HtmlDocument.Item first = (HtmlDocument.Item) items.get(0);
        HtmlDocument.Item second = (HtmlDocument.Item) items.get(1);
        HtmlDocument.Item failed = (HtmlDocument.Item) items.get(2);
        check(first.image != null && first.image.state == ImageResource.PENDING, "first image pending");
        check(first.image == second.image, "same resolved URL shares resource");
        checkEquals(ImageResource.FAILED, failed.image.state, "unsupported src marked failed");
        check(store.nextPending() == first.image, "resolved image queued once");
        check(store.nextPending() == null, "duplicate and failed URLs not queued");
    }

    private static HtmlDocument.Item onlyImageItem(HtmlDocument doc) {
        ArrayList items = doc.getItems();
        for (int i = 0; i < items.size(); i++) {
            HtmlDocument.Item item = (HtmlDocument.Item) items.get(i);
            if (item.kind == HtmlDocument.IMAGE) {
                return item;
            }
        }
        throw new AssertionError("no IMAGE item");
    }

    private static HtmlDocument.Line findImageLine(HtmlDocument.Line[] lines, ImageResource image) {
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].image == image) {
                return lines[i];
            }
        }
        return null;
    }

    private static HtmlDocument.Line findRunLine(HtmlDocument.Line[] lines, String text) {
        for (int i = 0; i < lines.length; i++) {
            for (int r = 0; r < lines[i].runs.length; r++) {
                if (text.equals(lines[i].runs[r].text)) {
                    return lines[i];
                }
            }
        }
        return null;
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
```
Expected: `javac` fails because `HtmlDocument.IMAGE`, `Item.imageSrc`, `Line.image`, and the two-argument `layout` method do not exist yet.

- [ ] **Step 3: Update `HtmlDocument` data structures and parser**

In `WM/src/jx/browser/HtmlDocument.java` make these exact edits:

1. Add the image kind after `RULE`:

```java
    private static final int RULE = 5;
    static final int IMAGE = 6;
```

2. Add image fields to `Item` after `String hmxTrigger;`:

```java
        String imageSrc;
        String imageAlt;
        int imageWidth;
        int imageHeight;
        ImageResource image;
```

3. Replace `Line` with:

```java
    /** A line of the laid out page */
    static final class Line {
        Run[] runs;
        boolean rule;
        int height = 16;
        int width;
        ImageResource image;
        String href;
        boolean isHmx;
        String hmxTarget;
        String hmxSwap;
        String hmxTrigger;
    }
```

4. Replace the layout cache fields and `layout(int)` with:

```java
    private String title = "";
    private boolean error;
    private final ArrayList items = new ArrayList();
    private Line[] lines = new Line[0];
    private int columns = -1;
    private int contentWidth = -1;
    private boolean layoutDirty = true;
```

```java
    /** Lines for a column count and available pixel width inside the page margins. */
    Line[] layout(int cols, int contentWidthPx) {
        if (cols < 10) {
            cols = 10;
        }
        if (contentWidthPx < 1) {
            contentWidthPx = 1;
        }
        if (layoutDirty || cols != columns || contentWidthPx != contentWidth) {
            lines = wrap(cols, contentWidthPx);
            columns = cols;
            contentWidth = contentWidthPx;
            layoutDirty = false;
        }
        return lines;
    }

    /** Force the next layout() to recompute lines (image state or content changes). */
    void invalidateLayout() {
        layoutDirty = true;
    }
```

5. Replace the `<img>` branch in `startTag` (currently calling `word(...)`) with:

```java
        } else if (name.equals("img")) {
            final String altAttr = attribute(tag, "alt");
            final String src = attribute(tag, "src");
            final String alt = altAttr != null ? collapse(decodeEntities(altAttr)) : "";
            add(IMAGE, alt.length() > 0 ? "[" + alt + "]" : "[image]");
            final Item item = (Item) items.get(items.size() - 1);
            item.imageSrc = src != null ? decodeEntities(src).trim() : "";
            item.imageAlt = alt;
            item.imageWidth = parseDimension(attribute(tag, "width"));
            item.imageHeight = parseDimension(attribute(tag, "height"));
```

6. Add `parseDimension` next to the existing `toInt` helper in `HtmlDocument`:

```java
    private static int parseDimension(String s) {
        if (s == null) {
            return 0;
        }
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        int v = 0;
        boolean any = false;
        while (i < s.length()) {
            final char c = s.charAt(i);
            if (c < '0' || c > '9') {
                break;
            }
            v = v * 10 + (c - '0');
            any = true;
            if (v > 1000000) {
                return 1000000;
            }
            i++;
        }
        return any && v > 0 ? v : 0;
    }
```

7. In `replaceRange`, set invalidation at the end:

```java
    void replaceRange(int first, int last, ArrayList newItems) {
        for (int k = last; k >= first; k--) {
            items.remove(k);
        }
        for (int k = 0; k < newItems.size(); k++) {
            items.add(first + k, newItems.get(k));
        }
        layoutDirty = true;
    }
```

- [ ] **Step 4: Update `HtmlDocument` wrapping and image layout**

1. Change the wrap method signature from `private Line[] wrap(int cols)` to:

```java
    private Line[] wrap(int cols, int contentWidthPx) {
```

2. Update `isEmpty` to treat image lines as non-empty, and add the `IMAGE` case after `case RULE` in `wrap`:

```java
    private static boolean isEmpty(Line line) {
        return !line.rule && line.image == null && (line.runs == null || line.runs.length == 0);
    }
```

```java
                case IMAGE: {
                    if (blank) {
                        if (!result.isEmpty() && !isEmpty((Line) result.get(result.size() - 1))) {
                            result.add(new Line());
                        }
                        blank = false;
                    }
                    if (!atStart) {
                        endLine(result, runs);
                        atStart = true;
                    }
                    space = false;
                    final ImageResource image = item.image;
                    if (image != null && image.state == ImageResource.LOADED
                            && image.width > 0 && image.height > 0) {
                        final int[] size = imageSize(image, item, contentWidthPx);
                        final Line line = new Line();
                        line.runs = new Run[0];
                        line.image = image;
                        line.width = size[0];
                        line.height = size[1];
                        line.href = item.href;
                        line.isHmx = item.isHmx;
                        line.hmxTarget = item.hmxTarget;
                        line.hmxSwap = item.hmxSwap;
                        line.hmxTrigger = item.hmxTrigger;
                        result.add(line);
                    } else {
                        addPlaceholderLines(result, item, cols);
                    }
                    atStart = true;
                    break;
                }
```

3. Add these helpers before `sameCss` in `HtmlDocument`:

```java
    private static void addPlaceholderLines(ArrayList result, Item item, int cols) {
        final String text = item.text != null ? item.text : "[image]";
        final int width = Math.max(1, cols);
        int off = 0;
        do {
            final int end = Math.min(text.length(), off + width);
            final Line line = new Line();
            final Run run = new Run();
            run.col = 0;
            run.text = text.substring(off, end);
            run.style = item.style;
            run.href = item.href;
            run.css = item.css;
            run.isHmx = item.isHmx;
            run.hmxTarget = item.hmxTarget;
            run.hmxSwap = item.hmxSwap;
            run.hmxTrigger = item.hmxTrigger;
            line.runs = new Run[]{run};
            result.add(line);
            off = end;
        } while (off < text.length());
    }

    private static int[] imageSize(ImageResource image, Item item, int contentWidthPx) {
        int width = image.width;
        int height = image.height;
        if (item.imageWidth > 0 && item.imageHeight > 0) {
            width = item.imageWidth;
            height = item.imageHeight;
        } else if (item.imageWidth > 0) {
            width = item.imageWidth;
            height = scale(image.height, width, image.width);
        } else if (item.imageHeight > 0) {
            height = item.imageHeight;
            width = scale(image.width, height, image.height);
        }
        final int maxWidth = Math.max(1, contentWidthPx);
        if (width > maxWidth) {
            height = scale(height, maxWidth, width);
            width = maxWidth;
        }
        if (width < 1) {
            width = 1;
        }
        if (height < 1) {
            height = 1;
        }
        return new int[]{width, height};
    }

    private static int scale(int value, int numerator, int denominator) {
        if (denominator <= 0) {
            return 1;
        }
        final long scaled = (long) value * numerator / denominator;
        if (scaled < 1) {
            return 1;
        }
        if (scaled > 1000000) {
            return 1000000;
        }
        return (int) scaled;
    }
```

- [ ] **Step 5: Add `ImageStore` resolution methods**

In `WM/src/jx/browser/ImageStore.java`, add these methods after `failed`:

```java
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
```

- [ ] **Step 6: Run tests to verify they pass**

Run:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
```
Expected: `PASS`.

- [ ] **Step 7: Commit**

```bash
git add WM/src/jx/browser/HtmlDocument.java \
  WM/src/jx/browser/ImageStore.java \
  WM/test/jx/browser/BrowserImageTest.java
git commit -m "browser: model and lay out image items"
```

---

### Task 5: Add `ImageLoader`, claim pending resources, and convert ARGB pixels

**Files:**
- Modify: `WM/src/jx/browser/ImageResource.java`
- Modify: `WM/src/jx/browser/ImageStore.java`
- Modify: `WM/src/jx/browser/DecodedImage.java`
- Create: `WM/src/jx/browser/ImageLoader.java`
- Modify: `WM/src/jx/browser/BrowserWindow.java` (temporary result hook only)
- Test: `WM/test/jx/browser/BrowserImageTest.java`

**Interfaces:**
- Consumes: `ResourceFetcher.fetchBytes(Naming, String)`, `ImageDecoder.decode(byte[])`, `ImageStore`, `ImageResource`.
- Produces: `ImageResource.claimed`; `ImageStore.nextPending()` claiming pending resources and finding resources appended after a previous drain; `DecodedImage.rgb16OverWhite(int)`; `ImageLoader(BrowserWindow, ImageStore)`; `BrowserWindow.imageResult(ImageStore, ImageResource, DecodedImage)`.

- [ ] **Step 1: Extend the failing tests for claims and RGB16 conversion**

In `WM/test/jx/browser/BrowserImageTest.java`, add these calls in `main` after `testImageResourceStore();`:

```java
        testImageStoreClaimsAndQueuesNewResources();
        testDecodedImageAlphaConversion();
```

Add these methods before `expectDecodeFailure`:

```java
    private static void testImageStoreClaimsAndQueuesNewResources() {
        ImageStore store = new ImageStore();
        ImageResource a = store.resourceFor("a.png", "file:/dir/page.html");
        ImageResource b = store.resourceFor("b.png", "file:/dir/page.html");
        check(store.nextPending() == a, "claims first pending resource");
        check(store.nextPending() == b, "claims second pending resource");
        check(store.nextPending() == null, "claimed resources are not returned twice");
        ImageResource c = store.resourceFor("c.png", "file:/dir/page.html");
        check(store.nextPending() == c, "resource added after a drain is found");
        check(store.nextPending() == null, "queue is drained again");
        store.close();
    }

    private static void testDecodedImageAlphaConversion() {
        checkEquals(0xf800, DecodedImage.rgb16OverWhite(0xffff0000) & 0xffff, "opaque red");
        checkEquals(0xffff, DecodedImage.rgb16OverWhite(0x0000ff00) & 0xffff,
            "transparent pixels composite over white");
        checkEquals(0x8410, DecodedImage.rgb16OverWhite(0x7f000000) & 0xffff,
            "semi-transparent black composites over white");
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
```

Expected: `javac` fails with `cannot find symbol` for `DecodedImage.rgb16OverWhite`.

- [ ] **Step 3: Add claim tracking to `ImageResource` and `ImageStore`**

In `WM/src/jx/browser/ImageResource.java`, add the field after `volatile int state = PENDING;`:

```java
    boolean claimed;
```

In `WM/src/jx/browser/ImageStore.java`, replace `nextPending()` with:

```java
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
```

- [ ] **Step 4: Add RGB16 alpha conversion to `DecodedImage`**

In `WM/src/jx/browser/DecodedImage.java`, add the import:

```java
import jx.devices.fb.PixelColor;
```

Add the method inside `DecodedImage`:

```java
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
```

- [ ] **Step 5: Create `ImageLoader` and wire the result callback**

Create `WM/src/jx/browser/ImageLoader.java`:

```java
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
```

In `WM/src/jx/browser/BrowserWindow.java`, add this temporary hook after `status(int gen, String text)`:

```java
    /** From the image loader thread; replaced by message posting in Task 6. */
    void imageResult(ImageStore store, ImageResource resource, DecodedImage decoded) {
    }
```

- [ ] **Step 6: Run tests to verify they pass**

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
```

Expected: `PASS`.

- [ ] **Step 7: Commit**

```bash
git add WM/src/jx/browser/ImageResource.java \
  WM/src/jx/browser/ImageStore.java \
  WM/src/jx/browser/DecodedImage.java \
  WM/src/jx/browser/ImageLoader.java \
  WM/src/jx/browser/BrowserWindow.java \
  WM/test/jx/browser/BrowserImageTest.java
git commit -m "browser: load and convert images off the window thread"
```

---

### Task 6: Wire image stores, background results, pixel scrolling, and image painting into `BrowserWindow`

**Files:**
- Modify: `WM/src/jx/browser/BrowserWindow.java`

**Interfaces:**
- Consumes: `ImageStore.resolveDocument`, `ImageStore.resolveItems`, `ImageStore.close`, `ImageLoader`, `DecodedImage.rgb16OverWhite`, `WBitmap.set16`, `WWindow.drawBitmap`.
- Produces: pixel `scrollY`, `relayout()` line offsets, image-aware paint/hit-testing, and Htmx/body/full-page store lifecycle.

- [ ] **Step 1: Add imports, image message, pixel fields, and result posting**

In `WM/src/jx/browser/BrowserWindow.java`, add imports for:

```java
import jx.devices.fb.ColorSpace;
import jx.devices.fb.DrawingMode;
import jx.wm.WBitmap;
```

Add the message code after `MSG_START`:

```java
    private static final int MSG_IMAGE = 0x1004;
```

Add the message class after `BrowserMessage`:

```java
    private static final class ImageMessage extends WMessage {
        final ImageStore store;
        final ImageResource resource;
        final DecodedImage decoded;

        ImageMessage(ImageStore store, ImageResource resource, DecodedImage decoded) {
            super(MSG_IMAGE);
            this.store = store;
            this.resource = resource;
            this.decoded = decoded;
        }
    }
```

Replace the `lines`/`top` fields with:

```java
    private HtmlDocument.Line[] lines = new HtmlDocument.Line[0];
    private int[] lineTops = new int[0];
    private int contentHeight = 4;
    private int scrollY;
    private ImageStore imageStore = new ImageStore();
```

Replace the temporary `imageResult` hook with:

```java
    /** From the image loader thread */
    void imageResult(ImageStore store, ImageResource resource, DecodedImage decoded) {
        postMessage(new ImageMessage(store, resource, decoded));
    }
```

- [ ] **Step 2: Connect image store lifecycle and result handling**

Add these helpers after `imageResult`:

```java
    /** Start a fresh image store for a whole document and resolve its images. */
    private void useDocumentImages(HtmlDocument doc, String baseUrl) {
        imageStore.close();
        imageStore = new ImageStore();
        imageStore.resolveDocument(doc, baseUrl);
    }

    private void startImageLoader() {
        new ImageLoader(this, imageStore).start();
    }

    private void handleImage(ImageStore store, ImageResource resource, DecodedImage decoded) {
        if (store != imageStore || store.isClosed() || resource == null
                || resource.state != ImageResource.PENDING) {
            return;
        }
        if (decoded != null) {
            try {
                resource.bitmap = createBitmap(decoded);
                resource.width = decoded.width;
                resource.height = decoded.height;
                resource.pixels = null;
                resource.state = ImageResource.LOADED;
            } catch (Throwable t) {
                resource.bitmap = null;
                resource.state = ImageResource.FAILED;
            }
        } else {
            resource.state = ImageResource.FAILED;
        }
        document.invalidateLayout();
        relayout();
        redrawPage();
    }

    private static WBitmap createBitmap(DecodedImage image) {
        final WBitmap bitmap = WBitmap.createWBitmap(image.width, image.height,
            new ColorSpace(ColorSpace.CS_RGB16));
        final int bpl = bitmap.bytesPerLine();
        for (int y = 0; y < image.height; y++) {
            final int row = y * image.width;
            final int off = y * bpl;
            for (int x = 0; x < image.width; x++) {
                bitmap.set16(off + x * 2,
                    DecodedImage.rgb16OverWhite(image.pixels[row + x]));
            }
        }
        return bitmap;
    }
```

In `handleMessage`, replace the body-layout lines in the `MSG_LOADED` case:

```java
                current = page.url;
                if (!editing) {
                    address = current;
                    cursor = address.length();
                }
                useDocumentImages(document, page.url);
                scrollY = 0;
                relayout();
```

After `redrawAll();` in that same branch, add:

```java
                startImageLoader();
```

Add the `MSG_IMAGE` case after `MSG_STATUS`:

```java
            case MSG_IMAGE: {
                final ImageMessage image = (ImageMessage) msg;
                handleImage(image.store, image.resource, image.decoded);
                break;
            }
```

- [ ] **Step 3: Update Htmx swaps to resolve and reuse/create image stores**

In `handleHtmxLoaded`, replace the `"body"` branch body with:

```java
        if ("body".equals(target)) {
            // Replace the entire document and image store
            document = incoming;
            useDocumentImages(document, page.url);
            scrollY = 0;
            relayout();
            redrawAll();
            startImageLoader();
            status = "Done";
            redrawStatus();
            processNextHtmxAutoLoad();
            return;
        }
```

In the `#id` fragment branch, right after `ArrayList newItems = incoming.getItems();`, add:

```java
                imageStore.resolveItems(newItems, page.url);
```

Then replace `lines = document.layout(columns());` in that branch with:

```java
                relayout();
```

and add after `redrawPage();` in that branch:

```java
                startImageLoader();
```

In `closeRequested()`, add `imageStore.close();` after `generation++;`.

- [ ] **Step 4: Replace line-index geometry with pixel layout and scroll metrics**

Add these constants at the top with the other constants:

```java
    private static final int CONTENT_MARGIN_TOP = 4;
```

Replace the block from `private int columns()` through `private int maxTop()` with:

```java
    private int contentWidth() {
        return Math.max(1, scrollX() - 2 * MARGIN);
    }

    private int columns() {
        return Math.max(10, contentWidth() / CHAR_W);
    }

    private int viewportHeight() {
        return Math.max(1, contentBottom() - contentTop());
    }

    private int maxScroll() {
        return Math.max(0, contentHeight - viewportHeight());
    }

    /** Lay out lines for the current width and recompute cumulative pixel tops. */
    private void relayout() {
        lines = document.layout(columns(), contentWidth());
        lineTops = new int[lines.length];
        int y = CONTENT_MARGIN_TOP;
        for (int i = 0; i < lines.length; i++) {
            lineTops[i] = y;
            y += Math.max(1, lines[i].height);
        }
        contentHeight = y;
        if (scrollY > maxScroll()) {
            scrollY = maxScroll();
        }
        if (scrollY < 0) {
            scrollY = 0;
        }
    }
```

- [ ] **Step 5: Paint variable-height lines with cropped bitmaps and clipping**

Replace `paint(PixelRect)` and `windowResized(PixelRect)` with:

```java
    @Override
    public void paint(PixelRect update) {
        relayout();
        paintToolbar();
        paintContent();
        paintScrollbar();
        paintStatus();
    }

    @Override
    public void windowResized(PixelRect frame) {
        relayout();
    }
```

Replace `paintContent()` with:

```java
    private void paintContent() {
        final int y0 = contentTop();
        final int y1 = contentBottom();
        final int w = scrollX();
        if (y1 <= y0 || w <= 0) {
            return;
        }
        setClip(0, y0, w, y1 - y0);
        try {
            fill(0, y0, w, y1 - y0, 255, 255, 255);
            for (int i = 0; i < lines.length; i++) {
                final HtmlDocument.Line line = lines[i];
                final int top = y0 + lineTops[i] - scrollY;
                final int bottom = top + Math.max(1, line.height);
                if (bottom <= y0) {
                    continue;
                }
                if (top >= y1) {
                    break;
                }
                if (line.image != null && line.image.bitmap != null) {
                    drawImage(line, top);
                } else if (line.rule) {
                    fill(MARGIN, top + line.height / 2, w - 2 * MARGIN, 1, SEPARATOR);
                } else {
                    for (HtmlDocument.Run run : line.runs) {
                        drawRun(run, top);
                    }
                }
            }
        } finally {
            setClip(0, 0, width(), height());
        }
    }

    private void drawImage(HtmlDocument.Line line, int top) {
        final WBitmap bitmap = line.image.bitmap;
        final int destX = MARGIN;
        final int destW = line.width;
        final int destH = line.height;
        final int vx0 = Math.max(destX, 0);
        final int vx1 = Math.min(destX + destW, scrollX());
        final int vy0 = Math.max(top, contentTop());
        final int vy1 = Math.min(top + destH, contentBottom());
        if (vx1 <= vx0 || vy1 <= vy0) {
            return;
        }
        final boolean sameSize = bitmap.width() == destW && bitmap.height() == destH;
        if (sameSize && vx0 == destX && vx1 == destX + destW
                && vy0 == top && vy1 == top + destH) {
            drawBitmap(bitmap, destX, top);
            return;
        }
        final int srcX0 = sameSize ? vx0 - destX
            : (int) ((long) (vx0 - destX) * bitmap.width() / destW);
        final int srcX1 = sameSize ? vx1 - 1 - destX
            : (int) ((long) (vx1 - destX) * bitmap.width() / destW) - 1;
        final int srcY0 = sameSize ? vy0 - top
            : (int) ((long) (vy0 - top) * bitmap.height() / destH);
        final int srcY1 = sameSize ? vy1 - 1 - top
            : (int) ((long) (vy1 - top) * bitmap.height() / destH) - 1;
        final int cx0 = Math.max(0, Math.min(bitmap.width() - 1, srcX0));
        final int cy0 = Math.max(0, Math.min(bitmap.height() - 1, srcY0));
        final int cx1 = Math.max(cx0, Math.min(bitmap.width() - 1, srcX1));
        final int cy1 = Math.max(cy0, Math.min(bitmap.height() - 1, srcY1));
        final PixelRect src = new PixelRect(cx0, cy0, cx1, cy1);
        final PixelRect dst = new PixelRect(vx0, vy0, vx1 - 1, vy1 - 1);
        drawBitmap(bitmap, src, dst,
            sameSize ? DrawingMode.COPY : DrawingMode.SCALEDCOPY);
    }
```

- [ ] **Step 6: Replace line-index scrolling, scrollbar, hit-testing, and key scrolling**

Replace `paintScrollbar()` and `thumb()` with:

```java
    private void paintScrollbar() {
        final int x = scrollX();
        final int y0 = contentTop();
        final int h = contentBottom() - y0;
        fill(x, y0, SCROLL_W, h, TRACK);
        if (contentHeight <= viewportHeight()) {
            return;
        }
        final int[] thumb = thumb();
        box(x + 3, thumb[0], SCROLL_W - 6, thumb[1], THUMB, THUMB);
    }

    /** {y, height} of the scroll bar's thumb */
    private int[] thumb() {
        final int y0 = contentTop() + 1;
        final int h = contentBottom() - contentTop() - 2;
        final int total = Math.max(contentHeight, 1);
        final int visible = Math.min(viewportHeight(), total);
        final int th = Math.max(20, h * visible / total);
        final int range = Math.max(1, maxScroll());
        final int ty = y0 + (h - th) * scrollY / range;
        return new int[]{ty, th};
    }
```

Replace `scrollTo(int line)` with:

```java
    private void scrollTo(int y) {
        final int t = Math.max(0, Math.min(y, maxScroll()));
        if (t != scrollY) {
            scrollY = t;
            redrawPage();
        }
    }
```

In `mouseDown`, replace the scrollbar page calls with:

```java
                if (y < t[0]) {
                    scrollTo(scrollY - viewportHeight());
                } else if (y >= t[0] + t[1]) {
                    scrollTo(scrollY + viewportHeight());
                } else {
                    draggingThumb = true;
                    dragOffset = y - t[0];
                }
```

In `mouseMoved`, replace the dragging branch with:

```java
        if (draggingThumb) {
            final int y0 = contentTop() + 1;
            final int h = contentBottom() - contentTop() - 2;
            final int th = thumb()[1];
            final int range = Math.max(1, h - th);
            scrollTo((pos.m_nY - dragOffset - y0) * maxScroll() / range);
            return;
        }
```

Replace `linkAt(int x, int y)` with:

```java
    private String linkAt(int x, int y) {
        hoverIsHmx = false;
        hoverHmxTarget = null;
        hoverHmxSwap = null;
        hoverIsButton = false;
        if (y < contentTop() || y >= contentBottom() || x >= scrollX() || x < MARGIN) {
            return null;
        }
        final int index = lineAt(y);
        if (index < 0) {
            return null;
        }
        final HtmlDocument.Line line = lines[index];
        if (line.image != null) {
            final int top = contentTop() + lineTops[index] - scrollY;
            if (line.href != null && x >= MARGIN && x < MARGIN + line.width
                    && y >= top && y < top + line.height) {
                hoverIsHmx = line.isHmx;
                hoverHmxTarget = line.hmxTarget;
                hoverHmxSwap = line.hmxSwap;
                return line.href;
            }
            return null;
        }
        final int col = (x - MARGIN) / CHAR_W;
        final HtmlDocument.Run[] runs = line.runs;
        for (HtmlDocument.Run run : runs) {
            if ((run.style & HtmlDocument.BUTTON) != 0
                    && col >= run.col && col < run.col + run.text.length()) {
                hoverIsButton = true;
                hoverIsHmx = run.isHmx;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                return run.href;
            }
            if (run.href != null && col >= run.col && col < run.col + run.text.length()) {
                hoverIsHmx = run.isHmx;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                return run.href;
            }
        }
        return null;
    }

    private int lineAt(int y) {
        final int rel = y - contentTop() + scrollY;
        int lo = 0;
        int hi = lines.length - 1;
        while (lo <= hi) {
            final int mid = (lo + hi) >>> 1;
            final int top = lineTops[mid];
            final int bottom = top + Math.max(1, lines[mid].height);
            if (rel < top) {
                hi = mid - 1;
            } else if (rel >= bottom) {
                lo = mid + 1;
            } else {
                return mid;
            }
        }
        return -1;
    }
```

Replace the scroll key cases in `keyDown` with:

```java
            case Keycode.VK_UP_ARROW:
                scrollTo(scrollY - LINE_H);
                break;
            case Keycode.VK_DOWN_ARROW:
                scrollTo(scrollY + LINE_H);
                break;
            case Keycode.VK_PAGE_UP:
                scrollTo(scrollY - viewportHeight());
                break;
            case Keycode.VK_PAGE_DOWN:
            case Keycode.VK_SPACE:
                scrollTo(scrollY + viewportHeight());
                break;
            case Keycode.VK_HOME:
                scrollTo(0);
                break;
            case Keycode.VK_END:
                scrollTo(maxScroll());
                break;
```

- [ ] **Step 7: Compile, run all host tests, and check for stale line-scroll references**

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
grep -n "visibleLines\|maxTop\|scrollTo(top" WM/src/jx/browser/BrowserWindow.java
```

Expected: compile succeeds, test prints `PASS`, and `grep` prints nothing (exit status 1 from no matches is expected).

- [ ] **Step 8: Commit**

```bash
git add WM/src/jx/browser/BrowserWindow.java
git commit -m "browser: render images with pixel scrolling and hit-testing"
```

---

### Task 7: Final verification and manual JX browser checks

**Files:**
- Verify only; no source changes expected.

- [ ] **Step 1: Run the automated verification from the repository root**

Run:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk
export PATH="$JAVA_HOME/bin:$PATH"
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  -d WM/build/test/classes WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:../OS/dist/OS.jar:../Zero/dist/Zero.jar \
  jx.browser.BrowserImageTest
git status --short
```

Expected: `BUILD SUCCESSFUL`, test prints `PASS`, and the only unrelated modified entries remain the pre-existing `APP/dist/testOS.jar`, `FS/dist/testFS.jar`, `assets/dist/assets.jar`, and `ifOS/dist/ifOS.jar`. Do not stage those jars.

- [ ] **Step 2: Run the JX browser image checks**

Against pages served from the USB `file:` source and a local HTTP server, verify:

1. Opaque and transparent PNG files render; transparent pixels show the white page background.
2. A P6 PPM with maxval 255 renders.
3. An `<img>` inside `<a>` shows its URL on hover and navigates when clicked; the same works for an htmx-enabled image.
4. HTML `width` only, `height` only, and both attributes produce the expected rendered rectangle with aspect ratio preserved where one dimension is supplied.
5. An image wider than the viewport downscales to the content width and re-downscales after widening/narrowing the window; no horizontal scrolling appears.
6. A tall image or image page scrolls with Up/Down, Page Up/Page Down, Space, Home, End, scrollbar track clicks, and thumb dragging; page content and images are clipped to the content viewport outside the toolbar/status area.
7. A broken URL, JPEG/GIF file, and truncated PNG leave clickable `[alt]`/`[image]` placeholders and leave the page usable.
8. A slow image page shows text before bitmaps and does not jump back to the top when an image arrives.
9. An htmx fragment swap containing an image and a link-wrapped image reuses the image store and inserts working images without resetting scroll.
10. Navigating away while an image is still loading ignores the late result; pressing Reload on a failed image retries it with a fresh store.

- [ ] **Step 3: Review final diff before handoff**

Run:

```bash
git log --oneline -8
git diff --stat 88230227..HEAD -- WM/src/jx/browser WM/src/jx/awt/image WM/test/jx/browser
```

Expected: only the planned browser/image files and test file changed; no changes to unrelated jars or OS loader APIs beyond the public `PNGParser` entry points.

---



