package jx.browser;

public class BrowserRequestTest {
    public static void main(String[] args) {
        testRequestHeadersUseBrowserUserAgent();
        System.out.println("PASS");
    }

    private static void testRequestHeadersUseBrowserUserAgent() {
        String request = ResourceFetcher.requestHeaders(
            "example.com", 80, "/index.html", "text/html", false);
        check(request.startsWith("GET /index.html HTTP/1.0\r\n"), "request line");
        check(request.contains("\r\nHost: example.com\r\n"), "default port omitted from Host");
        check(request.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "configured user agent");
        check(request.contains("Mozilla/5.0"), "user agent looks like a browser");
        check(request.contains("\r\nAccept: text/html\r\n"), "accept header");
        check(request.endsWith("\r\nConnection: close\r\n\r\n"), "connection close");

        String defaultPort = ResourceFetcher.requestHeaders(
            "example.com", 80, "/image.png", "*/*", true);
        check(defaultPort.contains("\r\nHost: example.com:80\r\n"),
            "non-default port included in Host");
        check(defaultPort.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "image request uses same user agent");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
