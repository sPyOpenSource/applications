package jx.browser;

import java.util.ArrayList;

import jx.devices.fb.ColorSpace;
import jx.devices.fb.DrawingMode;
import jx.devices.fb.PixelPoint;
import jx.devices.fb.PixelRect;
import jx.sound.SoundSystem;
import jx.sound.SystemSounds;

import jx.wm.Keycode;
import jx.wm.Qualifiers;
import jx.wm.WBitmap;
import jx.wm.WWindow;
import jx.wm.WindowFlags;
import jx.wm.message.WMessage;
import jx.zero.Debug;

/**
 * The browser window: a tool bar with Back, Reload and the address, the page,
 * a scroll bar and a status line.
 *
 * Mouse: click a link to follow it, click the address to type one, click the
 * scroll bar to page. Keys: Up, Down, Page Up, Page Down, Home, End and Space
 * scroll; Backspace goes back; Tab or Escape moves into and out of the address.
 *
 * Pages load in a PageLoader thread; the result comes back as a message, so
 * all drawing happens in the window's own thread.
 */
final class BrowserWindow extends WWindow {

    private static final boolean debug = false;

    private static final int CHAR_W = 9;
    private static final int CHAR_H = 14;
    private static final int LINE_H = 16;
    private static final int TOOLBAR_H = 26;
    private static final int STATUS_H = 18;
    private static final int SCROLL_W = 14;
    private static final int MARGIN = 8;
    private static final int CONTENT_MARGIN_TOP = 4;
    private static final int BUTTON_W = 26;

    // the flat look's colors (FlatLaf light), as 0xRRGGBB
    private static final int PANEL = 0xF2F2F2;
    private static final int WHITE = 0xFFFFFF;
    private static final int BORDER = 0xC2C2C2;
    private static final int FOCUS = 0x89B0D4;
    private static final int ACCENT = 0x2675BF;
    private static final int SEPARATOR = 0xD1D1D1;
    private static final int TRACK = 0xF5F5F5;
    private static final int THUMB = 0xDBDBDB;

    /** Messages from the loader thread */
    private static final int MSG_LOADED = 0x1001;
    private static final int MSG_STATUS = 0x1002;
    private static final int MSG_START = 0x1003;
    private static final int MSG_IMAGE = 0x1004;

    private static final class BrowserMessage extends WMessage {
        BrowserMessage(int code) {
            super(code);
        }
    }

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

    private final String home;
    private final ArrayList history = new ArrayList();
    private String current;
    private HtmlDocument document = HtmlDocument.message("", "");
    private HtmlDocument.Line[] lines = new HtmlDocument.Line[0];
    private int[] lineTops = new int[0];
    private int contentHeight = 4;
    private int scrollY;
    private ImageStore imageStore = new ImageStore();

    private String address = "";
    private int cursor;
    private boolean editing;
    /** The whole address is selected: typing replaces it */
    private boolean selectAll;
    private FormField focusedField;
    private int fieldCursor;
    private String status = "";

    /** Which load is the current one; older loads are ignored when they finish */
    private volatile int generation;
    private volatile PageLoader.Page loadedPage;
    private volatile int loadedGeneration = -1;
    private volatile String loaderStatus;
    private volatile int loaderStatusGeneration = -1;

    // Mouse
    private String pressedLink;
    private int pressedButton = -1;
    private boolean draggingThumb;
    private int dragOffset;
    private String hoverLink;
    /** Htmx info for the link currently under the mouse */
    private boolean hoverIsHmx;
    private String hoverHmxTarget;
    private String hoverHmxSwap;
    /** Whether the item under the mouse is a <button> */
    private boolean hoverIsButton;
    /** Button rect for hit testing (set during drawRun) */
    private int hoverButtonX, hoverButtonY, hoverButtonW, hoverButtonH;
    private FormField hitField;
    private int hitFieldPos;
    private FormField hitSubmit;
    private FormField hoverSubmit;
    private FormField pressedSubmit;
    /** Htmx auto-load queue: String[]{url, target, swap} */
    private final ArrayList hmxAutoLoadQueue = new ArrayList();
    private int hmxAutoLoadIndex;

    BrowserWindow(PixelRect frame, String home) {
        super("Browser", frame, new WindowFlags(WindowFlags.WND_FULL_UPDATE_ON_RESIZE));
        this.home = home;
        setTitle("Browser");
    }

    /** Opens the first page, in the window's thread: call after show() */
    void start() {
        postMessage(new BrowserMessage(MSG_START));
    }

    private void blurField() {
        focusedField = null;
        fieldCursor = 0;
    }

    // ---------------------------------------------------------------- loading

    private void open(String url, boolean addToHistory) {
        if (addToHistory && current != null && !current.equals(url)) {
            history.add(current);
        }
        current = url;
        address = url;
        cursor = address.length();
        editing = false;
        selectAll = false;
        blurField();
        pressedSubmit = null;
        generation++;
        status = "Loading " + url + " ...";
        redrawToolbar();
        redrawStatus();
        if (debug) {
            Debug.out.println("BrowserWindow: open " + url + " (generation " + generation + ")");
        }
        new PageLoader(this, url, generation).start();
    }

    /** From the loader thread */
    void pageLoaded(int gen, PageLoader.Page page) {
        if (gen != generation) {
            return;
        }
        loadedPage = page;
        loadedGeneration = gen;
        postMessage(new BrowserMessage(MSG_LOADED));
    }

    /** From the loader thread */
    void status(int gen, String text) {
        if (gen != generation) {
            return;
        }
        loaderStatus = text;
        loaderStatusGeneration = gen;
        postMessage(new BrowserMessage(MSG_STATUS));
    }

    /** From the image loader thread */
    void imageResult(ImageStore store, ImageResource resource, DecodedImage decoded) {
        postMessage(new ImageMessage(store, resource, decoded));
    }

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

    @Override
    public void handleMessage(WMessage msg) {
        switch (msg.getCode()) {
            case MSG_START:
                open(home, true);
                break;
            case MSG_LOADED:
                final PageLoader.Page page = loadedPage;
                if (page == null || loadedGeneration != generation) {
                    return;
                }   loadedPage = null;
                if (page.hmxTarget != null) {
                    // Htmx load: swap content into current page instead of replacing it
                    handleHtmxLoaded(page);
                    break;
                }
                document = page.document;
                blurField();
                if (document.isError()) {
                    SystemSounds.play(SoundSystem.ERROR);
                }
                current = page.url;
                if (!editing) {
                    address = current;
                    cursor = address.length();
                }
                useDocumentImages(document, page.url);
                scrollY = 0;
                relayout();
                final String title = document.getTitle();
                status = title.length() > 0 ? title : "Done";
                if (page.security != null) {
                    status = status + "  [https: " + page.security + "]";
                }
                setTitle(title.length() > 0 ? title + " - Browser" : "Browser");
                redrawAll();
                startImageLoader();
                if (debug) {
                    Debug.out.println("BrowserWindow: page loaded " + page.url + " title=\""
                        + title + "\" lines=" + lines.length + " security=" + page.security);
                }
                // Process hx-trigger="load" auto-fetch elements
                processHtmxAutoLoad();
                break;
            case MSG_STATUS:
                final String text = loaderStatus;
                if (text != null && loaderStatusGeneration == generation) {
                    status = text;
                    redrawStatus();
                }   break;
            case MSG_IMAGE: {
                final ImageMessage image = (ImageMessage) msg;
                handleImage(image.store, image.resource, image.decoded);
                break;
            }
            default:
                break;
        }
    }

    private void back() {
        if (!history.isEmpty()) {
            final String url = (String) history.get(history.size() - 1);
            history.remove(history.size() - 1);
            if (debug) {
                Debug.out.println("BrowserWindow: back to " + url);
            }
            open(url, false);
        } else {
            status = "No page to go back to";
            redrawStatus();
        }
    }

    private void follow(String href) {
        follow(href, false, null, null);
    }

    /** Follow a link; if hmx is true, do an htmx swap instead of full navigation. */
    private void follow(String href, boolean hmx, String hmxTarget, String hmxSwap) {
        final String url = Url.resolve(current, href);
        if (!Url.isFile(url) && !Url.isHttp(url)) {
            status = "Cannot open " + url + ": only file:, http:// and https:// links";
            redrawStatus();
            return;
        }
        if (hmx) {
            if (debug) {
                Debug.out.println("BrowserWindow: htmx follow " + href + " -> " + url
                    + " target=" + hmxTarget + " swap=" + hmxSwap);
            }
            htmxLoad(url, hmxTarget, hmxSwap);
            return;
        }
        if (debug) {
            Debug.out.println("BrowserWindow: follow link " + href + " -> " + url);
        }
        open(url, true);
    }

    private void submitForm(Form form, FormField submit) {
        if (form == null) {
            return;
        }
        if (form.isPost()) {
            final String url = form.targetUrl(current);
            openPost(url, form.encode(submit));
        } else {
            open(form.getUrl(current, submit), true);
        }
    }

    private void openPost(String url, String body) {
        if (current != null && !current.equals(url)) {
            history.add(current);
        }
        current = url;
        address = url;
        cursor = address.length();
        editing = false;
        selectAll = false;
        blurField();
        pressedSubmit = null;
        generation++;
        status = "Loading " + url + " ...";
        redrawToolbar();
        redrawStatus();
        new PageLoader(this, url, generation, body).start();
    }

    // ---------------------------------------------------------------- htmx

    /** Load a URL and swap its content into the current page (htmx). */
    private void htmxLoad(String url, String target, String swap) {
        generation++;
        status = "HTMX loading " + url + " ...";
        redrawStatus();
        new PageLoader(this, url, generation, target, swap).start();
    }

    /** Process an htmx-loaded page: swap its content into the current document. */
    private void handleHtmxLoaded(PageLoader.Page page) {
        if (page == null || page.document == null) {
            status = "HTMX load failed";
            redrawStatus();
            return;
        }
        String target = page.hmxTarget;
        String swap = page.hmxSwap;
        if (target == null) {
            target = "body";
        }
        if (swap == null) {
            swap = "innerHTML";
        }
        if (debug) {
            Debug.out.println("BrowserWindow: htmx swap target=" + target + " swap=" + swap);
        }
        HtmlDocument incoming = page.document;
        if ("body".equals(target)) {
            // Replace the entire document and image store
            blurField();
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
        if (target.startsWith("#")) {
            String id = target.substring(1);
            int[] range = document.findItemsRangeById(id);
            if (range != null) {
                blurField();
                ArrayList newItems = incoming.getItems();
                imageStore.resolveItems(newItems, page.url);
                if ("outerHTML".equalsIgnoreCase(swap)) {
                    // Replace the target element and its contents: replace range with new items
                    document.replaceRange(range[0], range[1], newItems);
                } else {
                    // innerHTML: replace the contents of the target element
                    // Keep the first item (the element itself), replace the rest
                    if (range[0] < range[1]) {
                        document.replaceRange(range[0] + 1, range[1], newItems);
                    } else {
                        // Target element has no content; insert after it
                        document.replaceRange(range[0], range[0], newItems);
                    }
                }
                relayout();
                redrawPage();
                startImageLoader();
                status = "Done";
                redrawStatus();
                processNextHtmxAutoLoad();
                return;
            }
            status = "HTMX target not found: " + target;
            redrawStatus();
            processNextHtmxAutoLoad();
            return;
        }
        if ("this".equals(target)) {
            status = "HTMX 'this' target not supported";
            redrawStatus();
            processNextHtmxAutoLoad();
            return;
        }
        status = "HTMX unknown target: " + target;
        redrawStatus();
        processNextHtmxAutoLoad();
    }

    /** After a page loads, process hx-trigger="load" elements for auto-fetch. */
    private void processHtmxAutoLoad() {
        hmxAutoLoadQueue.clear();
        hmxAutoLoadIndex = 0;
        if (document == null) {
            return;
        }
        ArrayList items = document.getItems();
        for (int k = 0; k < items.size(); k++) {
            HtmlDocument.Item item = (HtmlDocument.Item) items.get(k);
            if (item.isHmx && "load".equalsIgnoreCase(item.hmxTrigger)
                    && item.href != null && item.href.length() > 0) {
                // Deduplicate by URL
                boolean dup = false;
                for (int m = 0; m < hmxAutoLoadQueue.size(); m++) {
                    String[] e = (String[]) hmxAutoLoadQueue.get(m);
                    if (e[0].equals(item.href)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    String[] entry = {
                        item.href,
                        item.hmxTarget != null ? item.hmxTarget : "body",
                        item.hmxSwap != null ? item.hmxSwap : "innerHTML"
                    };
                    hmxAutoLoadQueue.add(entry);
                    if (debug) {
                        Debug.out.println("BrowserWindow: auto-load queued " + entry[0]
                            + " target=" + entry[1]);
                    }
                }
            }
        }
        if (!hmxAutoLoadQueue.isEmpty()) {
            processNextHtmxAutoLoad();
        }
    }

    /** Process the next queued htmx auto-load. */
    private void processNextHtmxAutoLoad() {
        if (hmxAutoLoadIndex >= hmxAutoLoadQueue.size()) {
            return;
        }
        String[] entry = (String[]) hmxAutoLoadQueue.get(hmxAutoLoadIndex++);
        htmxLoad(entry[0], entry[1], entry[2]);
    }

    // ---------------------------------------------------------------- geometry

    private int width() {
        return getFrame().width();
    }

    private int height() {
        return getFrame().height();
    }

    private int contentTop() {
        return TOOLBAR_H;
    }

    private int contentBottom() {
        return height() - STATUS_H;
    }

    private int scrollX() {
        return width() - SCROLL_W;
    }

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

    private int addressX() {
        return 3 * BUTTON_W + 16;
    }

    // ---------------------------------------------------------------- drawing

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

    private void redrawAll() {
        startUpdate();
        paint(getFrame());
        endUpdate();
    }

    private void redrawToolbar() {
        startUpdate();
        paintToolbar();
        endUpdate();
    }

    private void redrawStatus() {
        startUpdate();
        paintStatus();
        endUpdate();
    }

    private void redrawPage() {
        startUpdate();
        paintContent();
        paintScrollbar();
        endUpdate();
    }

    private void paintToolbar() {
        final int w = width();
        fill(0, 0, w, TOOLBAR_H, PANEL);
        button(4, "<", !history.isEmpty());
        button(4 + BUTTON_W + 4, "R", true);
        button(4 + 2 * (BUTTON_W + 4), "H", true);
        // The address field
        final int x = addressX();
        final int fw = w - x - 4;
        box(x, 3, fw, TOOLBAR_H - 6, WHITE, editing ? FOCUS : BORDER);
        final int chars = Math.max(1, (fw - 8) / CHAR_W);
        int first = 0;
        if (editing && cursor > chars - 1) {
            first = cursor - chars + 1;
        }
        String shown = address.substring(Math.min(first, address.length()));
        if (shown.length() > chars) {
            shown = shown.substring(0, chars);
        }
        if (selectAll && shown.length() > 0) {
            fill(x + 3, 5, shown.length() * CHAR_W + 2, CHAR_H + 2, ACCENT);
            text(x + 4, 6, shown, 255, 255, 255, 38, 117, 191);
        } else {
            text(x + 4, 6, shown, 0, 0, 0, 255, 255, 255);
        }
        if (editing && !selectAll) {
            final int cx = x + 4 + (cursor - first) * CHAR_W;
            fill(cx, 5, 1, CHAR_H + 2, 0x000000);
        }
    }

    private void button(int x, String label, boolean enabled) {
        box(x, 3, BUTTON_W, TOOLBAR_H - 6, WHITE, BORDER);
        final int c = enabled ? 0 : 140;
        text(x + (BUTTON_W - label.length() * CHAR_W) / 2, 6, label, c, c, c, 255, 255, 255);
    }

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

    private void drawRun(HtmlDocument.Run run, int y) {
        final int x = MARGIN + run.col * CHAR_W;
        final int style = run.style;
        final CssStyle css = run.css;
        // Start from the HTML-implied color, then let CSS override it
        int r = 0;
        int g = 0;
        int b = 0;
        if ((style & HtmlDocument.LINK) != 0) {
            final boolean hover = run.href != null && run.href.equals(hoverLink);
            r = hover ? 200 : 0;
            g = 0;
            b = hover ? 0 : 200;
        } else if ((style & HtmlDocument.HEADING) != 0) {
            r = 0;
            g = 40;
            b = 110;
        } else if ((style & HtmlDocument.CODE) != 0) {
            r = 120;
            g = 20;
            b = 20;
        } else if ((style & HtmlDocument.ITALIC) != 0) {
            r = 70;
            g = 70;
            b = 70;
        }
        if (css != null && css.textColor != -1) {
            r = (css.textColor >> 16) & 0xff;
            g = (css.textColor >> 8) & 0xff;
            b = css.textColor & 0xff;
        }
        int br = 255, bg = 255, bb = 255;
        if (css != null && css.bgColor != -1) {
            br = (css.bgColor >> 16) & 0xff;
            bg = (css.bgColor >> 8) & 0xff;
            bb = css.bgColor & 0xff;
        }
        final boolean cssBold = css != null && css.bold;
        final boolean cssUnderline = css != null && css.underline;
        final boolean bold = (style & HtmlDocument.BOLD) != 0 || cssBold;
        final boolean underline = (style & HtmlDocument.UNDERLINE) != 0 || cssUnderline;
        final String s = visible(run.text);

        if ((style & HtmlDocument.FIELD) != 0 && run.field != null) {
            final boolean focused = run.field == focusedField;
            final int fw = s.length() * CHAR_W;
            if (focused) {
                fill(x, y, fw, LINE_H, ACCENT);
                text(x, y + 1, s, 255, 255, 255, 38, 117, 191);
                final int pos = fieldCursor + 1;
                final int local = pos - run.fieldOffset;
                if (local >= 0 && local < run.text.length()) {
                    fill(x + local * CHAR_W, y + 1, 1, CHAR_H, WHITE);
                }
            } else {
                text(x, y + 1, s, 0, 0, 0, 255, 255, 255);
                fill(x, y + CHAR_H, fw, 1, BORDER);
            }
            return;
        }

        // --- Real button rendering ---
        if ((style & HtmlDocument.BUTTON) != 0) {
            final boolean hover = hoverIsButton
                && ((run.field != null && run.field == hoverSubmit)
                    || (run.href != null && run.href.equals(hoverLink)));
            int bw = s.length() * CHAR_W + 10;       // text width + padding
            int bh = LINE_H - 2;                     // button height
            int bx = x - 5;                          // padding left
            int by = y + 1;                          // top
            // Button face (raised look)
            fill(bx, by, bw, bh, hover ? 0xC0C0C0 : 0xE8E8E8);
            // Button border: light top/left, dark bottom/right
            fill(bx, by, bw, 1, 0xFFFFFF);
            fill(bx, by, 1, bh, 0xFFFFFF);
            fill(bx + bw - 1, by, 1, bh, 0x606060);
            fill(bx, by + bh - 1, bw, 1, 0x606060);
            // Button text, centered
            int tx = bx + (bw - s.length() * CHAR_W) / 2;
            text(tx, y + 1, s, r, g, b, br, bg, bb);
            // Remember button rect for hit testing
            hoverButtonX = bx;
            hoverButtonY = by;
            hoverButtonW = bw;
            hoverButtonH = bh;
            return;
        }

        text(x, y + 1, s, r, g, b, br, bg, bb);
        if (bold) {
            for (int i = 0; i < s.length(); i++) {
                final char c = s.charAt(i);
                if (c != ' ') {
                    overprint(x + i * CHAR_W + 1, y + 1, c, r, g, b);
                }
            }
        }
        if ((style & HtmlDocument.LINK) != 0 || underline) {
            fill(x, y + CHAR_H, s.length() * CHAR_W, 1, r, g, b);
        }
    }

    /** No-break spaces and control characters as blanks */
    static String visible(String s) {
        StringBuffer b = null;
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '\u00a0' || c < ' ') {
                if (b == null) {
                    b = new StringBuffer(s);
                }
                b.setCharAt(i, ' ');
            }
        }
        return b == null ? s : b.toString();
    }

    /** Draws a character over what is there: the font draws its background too, so draw it pixel by pixel */
    private void overprint(int x, int y, char c, int r, int g, int b) {
        final jx.wm.Glyph glyph = FONT.getGlyph(c);
        if (glyph == null || glyph.m_anRaster == null) {
            // No glyph available (e.g. a non-Latin character): draw a visible
            // fallback box instead of skipping, so multilanguage text is visible.
            // Clamp to window bounds to avoid ArrayIndexOutOfBoundsException
            // near the view edge.
            if (x >= 0 && y + 1 >= 0 && x < width() && y + 1 < height()) {
                fill(x, y + 1, CHAR_W - 2, CHAR_H - 2, r, g, b);
            }
            return;
        }
        setFgColor(r, g, b);
        final int bpl = glyph.m_nBytesPerLine;
        for (int gy = 0; gy < CHAR_H; gy++) {
            int start = -1;
            for (int gx = 0; gx <= bpl; gx++) {
                final boolean on = gx < bpl && glyph.m_anRaster[gy * bpl + gx] != 0;
                if (on && start < 0) {
                    start = gx;
                } else if (!on && start >= 0) {
                    fillRect(x + start, y + gy, gx - start, 1);
                    start = -1;
                }
            }
        }
    }

    private static final jx.wm.WFont FONT = new jx.wm.WFont();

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

    private void paintStatus() {
        final int y = height() - STATUS_H;
        final int w = width();
        fill(0, y, w, STATUS_H, PANEL);
        fill(0, y, w, 1, SEPARATOR);
        String s = hoverLink != null ? Url.resolve(current, hoverLink) : status;
        final int chars = Math.max(1, (w - 8) / CHAR_W);
        if (s.length() > chars) {
            s = s.substring(0, chars);
        }
        text(4, y + 3, visible(s), 0, 0, 0, 242, 242, 242);
    }

    private void fill(int x, int y, int w, int h, int r, int g, int b) {
        if (w <= 0 || h <= 0) {
            return;
        }
        setFgColor(r, g, b);
        fillRect(x, y, w, h);
    }

    /** fill() with a color as 0xRRGGBB */
    private void fill(int x, int y, int w, int h, int rgb) {
        fill(x, y, w, h, (rgb >> 16) & 0xff, (rgb >> 8) & 0xff, rgb & 0xff);
    }

    /** A box with rounded corners; the corner pixels are left as they are */
    private void box(int x, int y, int w, int h, int fill, int border) {
        fill(x + 1, y + 1, w - 2, h - 2, fill);
        fill(x + 1, y, w - 2, 1, border);
        fill(x + 1, y + h - 1, w - 2, 1, border);
        fill(x, y + 1, 1, h - 2, border);
        fill(x + w - 1, y + 1, 1, h - 2, border);
    }

    private void text(int x, int y, String s, int r, int g, int b, int br, int bg, int bb) {
        if (s.length() == 0) {
            return;
        }
        setFgColor(r, g, b);
        setBgColor(br, bg, bb);
        movePenTo(x, y);
        drawString(s);
    }

    // ---------------------------------------------------------------- scrolling

    private void scrollTo(int y) {
        final int t = Math.max(0, Math.min(y, maxScroll()));
        if (t != scrollY) {
            scrollY = t;
            redrawPage();
        }
    }

    // ---------------------------------------------------------------- mouse

    @Override
    public void mouseDown(PixelPoint pos, int button) {
        final int x = pos.m_nX;
        final int y = pos.m_nY;
        pressedLink = null;
        pressedButton = -1;
        pressedSubmit = null;
        if (y < TOOLBAR_H) {
            if (focusedField != null) {
                blurField();
                redrawPage();
            }
            for (int i = 0; i < 3; i++) {
                final int bx = 4 + i * (BUTTON_W + 4);
                if (x >= bx && x < bx + BUTTON_W) {
                    pressedButton = i;
                    return;
                }
            }
            if (x >= addressX()) {
                if (!editing) {
                    startEditing();
                    redrawToolbar();
                    return;
                }
                selectAll = false;
                final int chars = Math.max(1, (width() - addressX() - 12) / CHAR_W);
                final int first = cursor > chars - 1 ? cursor - chars + 1 : 0;
                cursor = Math.max(0, Math.min(address.length(), first + (x - addressX() - 4 + CHAR_W / 2) / CHAR_W));
                redrawToolbar();
            }
            return;
        }
        if (editing) {
            stopEditing(false);
        }
        if (focusedField != null) {
            blurField();
            redrawPage();
        }
        if (y >= contentTop() && y < contentBottom()) {
            if (x >= scrollX()) {
                final int[] t = thumb();
                if (y < t[0]) {
                    scrollTo(scrollY - viewportHeight());
                } else if (y >= t[0] + t[1]) {
                    scrollTo(scrollY + viewportHeight());
                } else {
                    draggingThumb = true;
                    dragOffset = y - t[0];
                }
                return;
            }
            final String link = linkAt(x, y);
            final FormField field = hitField;
            final int fieldPos = hitFieldPos;
            final FormField submit = hitSubmit;
            if (field != null) {
                focusField(field, fieldPos);
                return;
            }
            if (submit != null) {
                pressedSubmit = submit;
                return;
            }
            pressedLink = link;
        }
    }

    @Override
    public void mouseUp(PixelPoint pos, int button) {
        draggingThumb = false;
        if (pressedButton >= 0) {
            final int b = pressedButton;
            pressedButton = -1;
            final int bx = 4 + b * (BUTTON_W + 4);
            if (pos.m_nY < TOOLBAR_H && pos.m_nX >= bx && pos.m_nX < bx + BUTTON_W) {
                switch (b) {
                    case 0:
                        back();
                        break;
                    case 1:
                        open(current, false);
                        break;
                    default:
                        open(home, true);
                        break;
                }
            }
            return;
        }
        if (pressedSubmit != null) {
            final FormField f = pressedSubmit;
            pressedSubmit = null;
            final String link = linkAt(pos.m_nX, pos.m_nY);
            final FormField submit = hitSubmit;
            if (!same(link, hoverLink) || submit != hoverSubmit) {
                hoverLink = link;
                hoverSubmit = submit;
                redrawPage();
                redrawStatus();
            }
            if (submit == f) {
                submitForm(f.form, f);
            }
            return;
        }
        final String link = pressedLink;
        pressedLink = null;
        if (link != null && link.equals(linkAt(pos.m_nX, pos.m_nY))) {
            if (hoverIsButton) {
                if (link.length() > 0) {
                    // Button with an action: htmx or regular link
                    if (hoverIsHmx) {
                        follow(link, true, hoverHmxTarget, hoverHmxSwap);
                    } else {
                        follow(link);
                    }
                }
                // Regular button without action: nothing happens
            } else if (hoverIsHmx) {
                follow(link, true, hoverHmxTarget, hoverHmxSwap);
            } else {
                follow(link);
            }
        }
    }

    @Override
    public void mouseMoved(PixelPoint pos, int transit) {
        if (draggingThumb) {
            final int y0 = contentTop() + 1;
            final int h = contentBottom() - contentTop() - 2;
            final int th = thumb()[1];
            final int range = Math.max(1, h - th);
            scrollTo((pos.m_nY - dragOffset - y0) * maxScroll() / range);
            return;
        }
        final String link = linkAt(pos.m_nX, pos.m_nY);
        final FormField submit = hitSubmit;
        if (!same(link, hoverLink) || submit != hoverSubmit) {
            hoverLink = link;
            hoverSubmit = submit;
            redrawPage();
            redrawStatus();
        }
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private String linkAt(int x, int y) {
        hoverIsHmx = false;
        hoverHmxTarget = null;
        hoverHmxSwap = null;
        hoverIsButton = false;
        hitField = null;
        hitFieldPos = 0;
        hitSubmit = null;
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
            if (!(col >= run.col && col < run.col + run.text.length())) {
                continue;
            }
            if (run.isHmx && run.href != null) {
                hoverIsHmx = true;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                hoverIsButton = (run.style & HtmlDocument.BUTTON) != 0;
                return run.href;
            }
            if (run.field != null && run.field.kind == FormField.TEXT) {
                hitField = run.field;
                hitFieldPos = run.fieldOffset + (col - run.col);
                return null;
            }
            if (run.field != null && run.field.kind == FormField.SUBMIT) {
                hoverIsButton = true;
                hitSubmit = run.field;
                return null;
            }
            if ((run.style & HtmlDocument.BUTTON) != 0) {
                hoverIsButton = true;
                hoverIsHmx = run.isHmx;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                return run.href;
            }
            if (run.href != null) {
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

    private void focusField(FormField field, int displayPos) {
        focusedField = field;
        int c = displayPos - 1;
        if (c < 0) {
            c = 0;
        }
        if (c > field.value.length()) {
            c = field.value.length();
        }
        fieldCursor = c;
        editing = false;
        selectAll = false;
        redrawPage();
    }

    private void focusNextField(boolean forward) {
        final ArrayList fields = new ArrayList();
        int currentIndex = -1;
        if (document != null) {
            final ArrayList items = document.getItems();
            for (int i = 0; i < items.size(); i++) {
                final FormField f = ((HtmlDocument.Item) items.get(i)).field;
                if (f != null && f.kind == FormField.TEXT) {
                    if (f == focusedField) {
                        currentIndex = fields.size();
                    }
                    fields.add(f);
                }
            }
        }
        if (fields.isEmpty()) {
            if (focusedField == null) {
                startEditing();
                redrawToolbar();
            } else {
                blurField();
                redrawPage();
            }
            return;
        }
        int next;
        if (currentIndex < 0) {
            next = forward ? 0 : fields.size() - 1;
        } else {
            next = (currentIndex + (forward ? 1 : fields.size() - 1)) % fields.size();
        }
        focusedField = (FormField) fields.get(next);
        fieldCursor = focusedField.value.length();
        editing = false;
        selectAll = false;
        redrawPage();
    }

    private void fieldChanged() {
        document.invalidateLayout();
        relayout();
        redrawPage();
    }

    private void editFieldKey(int k) {
        if (focusedField == null) {
            return;
        }
        final FormField f = focusedField;
        final String v = f.value;
        switch (k) {
            case Keycode.VK_ENTER:
                submitForm(f.form, null);
                return;
            case Keycode.VK_ESCAPE:
                blurField();
                redrawPage();
                return;
            case Keycode.VK_BACKSPACE:
                if (fieldCursor > 0) {
                    f.value = v.substring(0, fieldCursor - 1) + v.substring(fieldCursor);
                    fieldCursor--;
                    fieldChanged();
                }
                return;
            case Keycode.VK_DELETE:
                if (fieldCursor < v.length()) {
                    f.value = v.substring(0, fieldCursor) + v.substring(fieldCursor + 1);
                    fieldChanged();
                }
                return;
            case Keycode.VK_LEFT_ARROW:
                if (fieldCursor > 0) {
                    fieldCursor--;
                    redrawPage();
                }
                return;
            case Keycode.VK_RIGHT_ARROW:
                if (fieldCursor < v.length()) {
                    fieldCursor++;
                    redrawPage();
                }
                return;
            case Keycode.VK_HOME:
                fieldCursor = 0;
                redrawPage();
                return;
            case Keycode.VK_END:
                fieldCursor = v.length();
                redrawPage();
                return;
            default:
                if (k >= ' ' && k != 0x7f && k < 256 && v.length() < 1000) {
                    f.value = v.substring(0, fieldCursor) + (char) k + v.substring(fieldCursor);
                    fieldCursor++;
                    fieldChanged();
                }
                return;
        }
    }

    // ---------------------------------------------------------------- keys

    @Override
    public void keyDown(Keycode key, Keycode raw, Qualifiers qualifiers) {
        final int k = key.value;
        final boolean shift = qualifiers != null
            && (qualifiers.value & Qualifiers.SHIFT) != 0;
        if (editing) {
            editKey(k);
            return;
        }
        if (focusedField != null) {
            if (k == Keycode.VK_TAB) {
                focusNextField(!shift);
                return;
            }
            editFieldKey(k);
            return;
        }
        switch (k) {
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
            case Keycode.VK_BACKSPACE:
            case Keycode.VK_LEFT_ARROW:
                back();
                break;
            case Keycode.VK_TAB:
                focusNextField(!shift);
                break;
            case Keycode.VK_ESCAPE:
                startEditing();
                redrawToolbar();
                break;
            default:
                // Typing starts a new address
                if (k > ' ' && k != 0x7f && k < 256) {
                    startEditing();
                    editKey(k);
                }
                break;
        }
    }

    private void startEditing() {
        blurField();
        editing = true;
        selectAll = true;
        address = current;
        cursor = address.length();
    }

    private void editKey(int k) {
        if (selectAll) {
            selectAll = false;
            if (k == Keycode.VK_BACKSPACE || k == Keycode.VK_DELETE) {
                address = "";
                cursor = 0;
                redrawToolbar();
                return;
            }
            if (k >= ' ' && k != 0x7f && k < 256) {
                address = "";
                cursor = 0;
            }
        }
        switch (k) {
            case Keycode.VK_ENTER:
                stopEditing(true);
                return;
            case Keycode.VK_ESCAPE:
            case Keycode.VK_TAB:
                stopEditing(false);
                return;
            case Keycode.VK_BACKSPACE:
                if (cursor > 0) {
                    address = address.substring(0, cursor - 1) + address.substring(cursor);
                    cursor--;
                }
                break;
            case Keycode.VK_DELETE:
                if (cursor < address.length()) {
                    address = address.substring(0, cursor) + address.substring(cursor + 1);
                }
                break;
            case Keycode.VK_LEFT_ARROW:
                if (cursor > 0) {
                    cursor--;
                }
                break;
            case Keycode.VK_RIGHT_ARROW:
                if (cursor < address.length()) {
                    cursor++;
                }
                break;
            case Keycode.VK_HOME:
                cursor = 0;
                break;
            case Keycode.VK_END:
                cursor = address.length();
                break;
            default:
                if (k >= ' ' && k != 0x7f && k < 256 && address.length() < 1000) {
                    address = address.substring(0, cursor) + (char) k + address.substring(cursor);
                    cursor++;
                } else {
                    return;
                }
                break;
        }
        redrawToolbar();
    }

    private void stopEditing(boolean go) {
        editing = false;
        selectAll = false;
        if (go) {
            open(Url.fromInput(address, current), true);
        } else {
            address = current;
            cursor = address.length();
            redrawToolbar();
        }
    }

    @Override
    public void closeRequested() {
        // Hide the window; the loader threads end on their own
        generation++;
        imageStore.close();
        show(false);
    }
}
