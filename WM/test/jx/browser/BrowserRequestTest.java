package jx.browser;

public class BrowserRequestTest {
    public static void main(String[] args) {
        testRequestHeadersUseBrowserUserAgent();
        testPostRequestHeaders();
        testRedirectMethodSwitch();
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
        check(!request.contains("Content-Type"), "GET has no content type");
        check(!request.contains("Content-Length"), "GET has no content length");

        String defaultPort = ResourceFetcher.requestHeaders(
            "example.com", 80, "/image.png", "*/*", true);
        check(defaultPort.contains("\r\nHost: example.com:80\r\n"),
            "non-default port included in Host");
        check(defaultPort.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "image request uses same user agent");
    }

    private static void testPostRequestHeaders() {
        String post = ResourceFetcher.requestHeaders("POST", "example.com", 80, "/submit",
            "text/html", false, "application/x-www-form-urlencoded", "q=a+b");
        check(post.startsWith("POST /submit HTTP/1.0\r\n"), "POST request line");
        check(post.contains("\r\nHost: example.com\r\n"), "POST Host header");
        check(post.contains("\r\nContent-Type: application/x-www-form-urlencoded\r\n"),
            "POST content type");
        check(post.contains("\r\nContent-Length: 5\r\n"), "POST content length");
        check(post.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "POST user agent");
        check(post.endsWith("Connection: close\r\n\r\n"), "POST connection close");

        String empty = ResourceFetcher.requestHeaders("POST", "example.com", 8080, "/empty",
            "*/*", false, "application/x-www-form-urlencoded", "");
        check(empty.contains("\r\nHost: example.com:8080\r\n"), "POST custom port");
        check(empty.contains("\r\nContent-Length: 0\r\n"), "empty POST still has length");
    }

    private static void testRedirectMethodSwitch() {
        check(ResourceFetcher.switchesToGet(303, "POST"), "303 switches POST to GET");
        check(ResourceFetcher.switchesToGet(302, "POST"), "302 switches POST to GET");
        check(ResourceFetcher.switchesToGet(301, "POST"), "301 switches POST to GET");
        check(!ResourceFetcher.switchesToGet(307, "POST"), "307 keeps POST");
        check(!ResourceFetcher.switchesToGet(308, "POST"), "308 keeps POST");
        check(!ResourceFetcher.switchesToGet(302, "GET"), "GET stays GET");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
