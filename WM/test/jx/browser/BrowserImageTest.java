package jx.browser;

import java.util.ArrayList;

public class BrowserImageTest {
    public static void main(String[] args) throws Exception {
        testPngDecode();
        testPpmDecode();
        testSvgDecode();
        testRejectsUnsupportedAndTruncated();
        testImageResourceStore();
        testImageStoreClaimsAndQueuesNewResources();
        testDecodedImageAlphaConversion();
        testHtmlDocumentImageModel();
        testImageLayoutAndSizing();
        testImageStoreResolvesDocumentItems();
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

    private static void testSvgDecode() throws Exception {
        // Simple red square SVG
        byte[] svg = bytes(
            60, 115, 118, 103, 32, 119, 105, 100, 116, 104, 61, 34, 50, 34, 32, 104,
            101, 105, 103, 104, 116, 61, 34, 50, 34, 62, 60, 114, 101, 99, 116, 32,
            120, 61, 34, 48, 34, 32, 121, 61, 34, 48, 34, 32, 119, 105, 100, 116,
            104, 61, 34, 50, 34, 32, 104, 101, 105, 103, 104, 116, 61, 34, 50, 34,
            32, 102, 105, 108, 108, 61, 34, 35, 102, 102, 48, 48, 48, 48, 34, 62,
            60, 47, 115, 118, 103, 62);
        DecodedImage image = ImageDecoder.decode(svg);
        checkEquals(2, image.width, "SVG width");
        checkEquals(2, image.height, "SVG height");
        checkEquals(0xffffff00, image.pixels[0], "SVG yellow pixel");

        // SVG with XML declaration
        byte[] svgXml = bytes(
            60, 63, 120, 109, 108, 32, 118, 101, 114, 115, 105, 111, 110, 61, 34,
            49, 46, 48, 34, 63, 62, 60, 115, 118, 103, 32, 119, 105, 100, 116, 104,
            61, 34, 49, 34, 32, 104, 101, 105, 103, 104, 116, 61, 34, 49, 34, 62,
            60, 99, 105, 114, 99, 108, 101, 32, 99, 120, 61, 34, 48, 46, 50, 34,
            32, 99, 121, 61, 34, 48, 46, 50, 34, 32, 114, 61, 34, 48, 46, 50, 34,
            32, 102, 105, 108, 108, 61, 34, 35, 102, 102, 48, 48, 48, 48, 34, 62,
            60, 47, 115, 118, 103, 62);
        DecodedImage image2 = ImageDecoder.decode(svgXml);
        checkEquals(1, image2.width, "SVG with XML decl width");
        checkEquals(1, image2.height, "SVG with XML decl height");
    }

    private static void testRejectsUnsupportedAndTruncated() {
        expectDecodeFailure(bytes(-1, -40, -1, -32), "JPEG magic");
        expectDecodeFailure(bytes(
            80, 54, 10, 50, 32, 49, 10, 50, 53, 53, 10, -1, 0, 0),
            "truncated PPM");
        byte[] png = bytes(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82);
        expectDecodeFailure(png, "truncated PNG");
    }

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
