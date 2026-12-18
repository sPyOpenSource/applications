package jx.browser;

import jx.devices.fb.PixelRect;
import jx.wm.WindowManager;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.LookupHelper;

/**
 * A simple web browser, started as a component from boot.rc:
 *
 *   [Component Browser]
 *   StartClass = jx/browser/WebBrowser
 *   InitLib    = wm.jll
 *   Args       = file:/index.html
 *
 * It opens its first page as soon as the desktop is up: by default index.html
 * on the USB stick, the page the web server shows. Args may name another
 * address, such as http://10.0.2.2:8000/.
 */
public final class WebBrowser {

    public static final String HOME = "file:/index.html";

    private WebBrowser() {
    }

    public static void main(String[] args) {
        final String home = args != null && args.length > 0 && args[0] != null && args[0].length() > 0
            ? Url.fromInput(args[0], HOME) : HOME;
        final WindowManager wm = (WindowManager) LookupHelper.waitUntilPortalAvailable(
            InitialNaming.getInitialNaming(), "WindowManager");
        final int w = wm.getDisplayWidth();
        final int h = wm.getDisplayHeight();
        // Most of the screen, leaving room for the window border
        final int x0 = Math.max(0, w / 16);
        final int y0 = Math.max(0, h / 16);
        final PixelRect frame = new PixelRect(x0, y0, w - x0 - 1, h - y0 - 1);
        Debug.out.println("WebBrowser: opening " + home);
        final BrowserWindow window = new BrowserWindow(frame, home);
        window.show(true);
        window.start();
    }
}
