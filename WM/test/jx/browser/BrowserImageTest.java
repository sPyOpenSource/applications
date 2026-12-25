package jx.browser;

public class BrowserImageTest {
    public static void main(String[] args) throws Exception {
        testPngDecode();
        testPpmDecode();
        testRejectsUnsupportedAndTruncated();
        testImageResourceStore();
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
