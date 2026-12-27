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
    private final String postBody;

    PageLoader(BrowserWindow window, String url, int generation) {
        this(window, url, generation, null, null, null);
    }

    PageLoader(BrowserWindow window, String url, int generation, String postBody) {
        this(window, url, generation, null, null, postBody);
    }

    PageLoader(BrowserWindow window, String url, int generation, String hmxTarget, String hmxSwap) {
        this(window, url, generation, hmxTarget, hmxSwap, null);
    }

    private PageLoader(BrowserWindow window, String url, int generation, String hmxTarget,
            String hmxSwap, String postBody) {
        this.window = window;
        this.url = url;
        this.generation = generation;
        this.hmxTarget = hmxTarget;
        this.hmxSwap = hmxSwap;
        this.postBody = postBody;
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
        if (postBody != null) {
            return HtmlDocument.message("Not supported",
                "This browser cannot send a form with POST to " + page.url);
        }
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
            final ResourceFetcher.Response response = postBody != null
                ? ResourceFetcher.fetch(naming, page.url, ACCEPT_PAGE, window, generation, true,
                    "POST", "application/x-www-form-urlencoded", postBody)
                : ResourceFetcher.fetch(naming, page.url, ACCEPT_PAGE, window, generation, true);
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
