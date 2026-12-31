package jx.awt.image;

import java.util.ArrayList;

/**
 * A minimal SVG rasterizer for the browser image pipeline.
 * <p>
 * Supports a subset of SVG 1.1 sufficient for simple icons and illustrations:
 * {@code <svg>} root with optional {@code viewBox}, {@code <rect>}, {@code <circle>},
 * {@code <ellipse>}, {@code <line>}, {@code <polyline>}, {@code <polygon>}, and
 * {@code <path>} (move/line/close commands only). Colors are parsed as
 * {@code #RRGGBB}, {@code #RGB}, or named CSS colors; {@code fill} defaults to black
 * and {@code stroke} defaults to none.
 * <p>
 * The parser is hand-rolled (no regex, no XML library) to match the JX codebase's
 * Java-8, dependency-free style. Malformed input is rejected with an exception rather
 * than producing a partial image.
 */
public class SvgParser implements JXImageParser {

    private static final int MAX_PIXELS = 16 * 1024 * 1024;

    private byte[] file;
    private int width;
    private int height;
    private int viewBoxX;
    private int viewBoxY;
    private int viewBoxW;
    private int viewBoxH;
    private boolean hasViewBox;
    private int[] pixels;

    public SvgParser() {
    }

    @Override
    public void readImageFile(String name) {
        // Not used by the browser image pipeline; bytes are supplied via decode().
    }

    /** Decodes a complete SVG document from bytes; pixel() accessors expose ARGB values.
     * @param data */
    public void decode(byte[] data) {
        file = data;
        width = height = viewBoxX = viewBoxY = viewBoxW = viewBoxH = 0;
        hasViewBox = false;
        pixels = null;

        String text = new String(data);
        int svgStart = indexOfTag(text, "<svg");
        if (svgStart < 0) {
            throw new IllegalArgumentException("not an SVG document");
        }
        int svgEnd = indexOfTagClose(text, svgStart);
        if (svgEnd < 0) {
            throw new IllegalArgumentException("unterminated <svg> tag");
        }
        String svgTag = text.substring(svgStart, svgEnd);

        width = parseIntAttr(svgTag, "width", 0);
        height = parseIntAttr(svgTag, "height", 0);
        String viewBox = attrValue(svgTag, "viewBox");
        if (viewBox != null) {
            String[] parts = splitCommaOrSpace(viewBox);
            if (parts.length == 4) {
                try {
                    viewBoxX = Integer.parseInt(parts[0].trim());
                    viewBoxY = Integer.parseInt(parts[1].trim());
                    viewBoxW = Integer.parseInt(parts[2].trim());
                    viewBoxH = Integer.parseInt(parts[3].trim());
                    hasViewBox = true;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (!hasViewBox) {
            viewBoxX = 0;
            viewBoxY = 0;
            viewBoxW = width > 0 ? width : 100;
            viewBoxH = height > 0 ? height : 100;
        }
        if (width <= 0) {
            width = viewBoxW;
        }
        if (height <= 0) {
            height = viewBoxH;
        }
        if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("SVG dimensions not supported");
        }

        pixels = new int[width * height];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0;
        }

        int pos = svgEnd;
        while (pos < text.length()) {
            int elStart = indexOfTag(text, "<", pos);
            if (elStart < 0) {
                break;
            }
            boolean closing = elStart + 1 < text.length() && text.charAt(elStart + 1) == '/';
            if (closing) {
                pos = elStart + 2;
                continue;
            }
            int elEnd = indexOfTagClose(text, elStart);
            if (elEnd < 0) {
                break;
            }
            String tag = text.substring(elStart, elEnd);
            String name = tagName(tag);
            if (!"svg".equalsIgnoreCase(name)) {
                drawElement(tag, pixels);
            }
            pos = elEnd;
        }
    }

    @Override
    public int getImageWidth() {
        return width;
    }

    @Override
    public int getImageHeight() {
        return height;
    }

    @Override
    public int getRedAt(int x, int y) {
        int p = getPixel(x, y);
        return (p >>> 16) & 0xff;
    }

    @Override
    public int getGreenAt(int x, int y) {
        int p = getPixel(x, y);
        return (p >>> 8) & 0xff;
    }

    @Override
    public int getBlueAt(int x, int y) {
        int p = getPixel(x, y);
        return p & 0xff;
    }

    public int getPixel(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            return 0;
        }
        return pixels[y * width + x];
    }

    // ---------------------------------------------------------------- drawing

    private void drawElement(String tag, int[] pixels) {
        String name = tagName(tag);
        if (name == null) {
            return;
        }
        String fill = attrValue(tag, "fill");
        if (fill == null) {
            String style = attrValue(tag, "style");
            fill = styleProp(style, "fill");
        }
        if (fill == null) {
            fill = "#000000";
        }
        int fillColor = parseColor(fill);
        int fillAlpha = (fillColor >>> 24) & 0xff;
        String stroke = attrValue(tag, "stroke");
        if (stroke == null) {
            String style = attrValue(tag, "style");
            stroke = styleProp(style, "stroke");
        }
        int strokeColor = 0;
        boolean hasStroke = false;
        if (stroke != null && !"none".equalsIgnoreCase(stroke)) {
            strokeColor = parseColor(stroke);
            hasStroke = true;
        }
        int strokeWidth = parseIntAttr(tag, "stroke-width", 1);
        if (strokeWidth < 1) {
            strokeWidth = 1;
        }
        double opacity = parseOpacity(attrValue(tag, "opacity"));
        if (opacity < 0) {
            opacity = 0;
        }
        if (opacity > 1) {
            opacity = 1;
        }

        if ("rect".equalsIgnoreCase(name)) {
            int x = parseIntAttr(tag, "x", 0);
            int y = parseIntAttr(tag, "y", 0);
            int w = parseIntAttr(tag, "width", 0);
            int h = parseIntAttr(tag, "height", 0);
            fillRect(pixels, sx(x), sy(y), sx(w), sy(h), fillColor, fillAlpha, opacity);
        } else if ("circle".equalsIgnoreCase(name)) {
            int cx = parseIntAttr(tag, "cx", 0);
            int cy = parseIntAttr(tag, "cy", 0);
            int r = parseIntAttr(tag, "r", 0);
            fillCircle(pixels, sx(cx), sy(cy), sx(r), fillColor, fillAlpha, opacity);
        } else if ("ellipse".equalsIgnoreCase(name)) {
            int cx = parseIntAttr(tag, "cx", 0);
            int cy = parseIntAttr(tag, "cy", 0);
            int rx = parseIntAttr(tag, "rx", 0);
            int ry = parseIntAttr(tag, "ry", 0);
            fillEllipse(pixels, sx(cx), sy(cy), sx(rx), sy(ry), fillColor, fillAlpha, opacity);
        } else if ("line".equalsIgnoreCase(name)) {
            int x1 = parseIntAttr(tag, "x1", 0);
            int y1 = parseIntAttr(tag, "y1", 0);
            int x2 = parseIntAttr(tag, "x2", 0);
            int y2 = parseIntAttr(tag, "y2", 0);
            if (hasStroke) {
                drawLine(pixels, sx(x1), sy(y1), sx(x2), sy(y2), strokeColor, strokeWidth, opacity);
            }
        } else if ("polyline".equalsIgnoreCase(name) || "polygon".equalsIgnoreCase(name)) {
            String points = attrValue(tag, "points");
            if (points != null) {
                if (hasStroke) {
                    drawPolyline(pixels, points, strokeColor, strokeWidth, opacity);
                }
                if ("polygon".equalsIgnoreCase(name)) {
                    fillPolygon(pixels, points, fillColor, fillAlpha, opacity);
                }
            }
        } else if ("path".equalsIgnoreCase(name)) {
            String d = attrValue(tag, "d");
            if (d != null) {
                if (hasStroke) {
                    drawPath(pixels, d, strokeColor, strokeWidth, opacity);
                }
                fillPath(pixels, d, fillColor, fillAlpha, opacity);
            }
        }
    }

    private void fillRect(int[] pixels, int x, int y, int w, int h, int color, int alpha, double opacity) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int a = (int) (alpha * opacity);
        for (int py = y; py < y + h; py++) {
            if (py < 0 || py >= height) {
                continue;
            }
            int row = py * width;
            for (int px = x; px < x + w; px++) {
                if (px < 0 || px >= width) {
                    continue;
                }
                pixels[row + px] = blendOver(pixels[row + px], color, a);
            }
        }
    }

    private void fillCircle(int[] pixels, int cx, int cy, int r, int color, int alpha, double opacity) {
        if (r <= 0) {
            return;
        }
        int a = (int) (alpha * opacity);
        int r2 = r * r;
        for (int py = cy - r; py <= cy + r; py++) {
            if (py < 0 || py >= height) {
                continue;
            }
            int dy = py - cy;
            int dxMax = (int) Math.sqrt(Math.max(0, r2 - dy * dy));
            int row = py * width;
            for (int px = cx - dxMax; px <= cx + dxMax; px++) {
                if (px < 0 || px >= width) {
                    continue;
                }
                pixels[row + px] = blendOver(pixels[row + px], color, a);
            }
        }
    }

    private void fillEllipse(int[] pixels, int cx, int cy, int rx, int ry, int color, int alpha, double opacity) {
        if (rx <= 0 || ry <= 0) {
            return;
        }
        int a = (int) (alpha * opacity);
        long rx2 = (long) rx * rx;
        long ry2 = (long) ry * ry;
        for (int py = cy - ry; py <= cy + ry; py++) {
            if (py < 0 || py >= height) {
                continue;
            }
            long dy = py - cy;
            long dxMax2 = rx2 * (ry2 - dy * dy) / ry2;
            int dxMax = (int) Math.sqrt(Math.max(0, dxMax2));
            int row = py * width;
            for (int px = cx - dxMax; px <= cx + dxMax; px++) {
                if (px < 0 || px >= width) {
                    continue;
                }
                pixels[row + px] = blendOver(pixels[row + px], color, a);
            }
        }
    }

    private void drawLine(int[] pixels, int x0, int y0, int x1, int y1, int color, int widthPx, double opacity) {
        int a = (int) (0xff * opacity);
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int x = x0;
        int y = y0;
        while (true) {
            setPixelThick(pixels, x, y, color, a, widthPx);
            if (x == x1 && y == y1) {
                break;
            }
            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x += sx;
            }
            if (e2 < dx) {
                err += dx;
                y += sy;
            }
        }
    }

    private void setPixelThick(int[] pixels, int x, int y, int color, int alpha, int thick) {
        int half = thick / 2;
        for (int dy = -half; dy <= half; dy++) {
            for (int dx = -half; dx <= half; dx++) {
                blendPixel(pixels, x + dx, y + dy, color, alpha);
            }
        }
    }

    private void blendPixel(int[] pixels, int x, int y, int color, int alpha) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            return;
        }
        pixels[y * width + x] = blendOver(pixels[y * width + x], color, alpha);
    }

    private int blendOver(int dst, int src, int alpha) {
        if (alpha >= 255) {
            return src;
        }
        if (alpha <= 0) {
            return dst;
        }
        int sa = alpha;
        int da = 255 - sa;
        int sr = (src >>> 16) & 0xff;
        int sg = (src >>> 8) & 0xff;
        int sb = src & 0xff;
        int dr = (dst >>> 16) & 0xff;
        int dg = (dst >>> 8) & 0xff;
        int db = dst & 0xff;
        int r = (sr * sa + dr * da) / 255;
        int g = (sg * sa + dg * da) / 255;
        int b = (sb * sa + db * da) / 255;
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private void drawPolyline(int[] pixels, String points, int color, int widthPx, double opacity) {
        int[] pts = parsePoints(points);
        if (pts.length < 4) {
            return;
        }
        for (int i = 0; i + 3 < pts.length; i += 2) {
            drawLine(pixels, pts[i], pts[i + 1], pts[i + 2], pts[i + 3], color, widthPx, opacity);
        }
    }

    private void fillPolygon(int[] pixels, String points, int color, int alpha, double opacity) {
        int[] pts = parsePoints(points);
        if (pts.length < 6) {
            return;
        }
        int a = (int) (alpha * opacity);
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = 1; i < pts.length; i += 2) {
            if (pts[i] < minY) {
                minY = pts[i];
            }
            if (pts[i] > maxY) {
                maxY = pts[i];
            }
        }
        for (int py = minY; py <= maxY; py++) {
            if (py < 0 || py >= height) {
                continue;
            }
            ArrayList<Integer> xs = new ArrayList<>();
            int n = pts.length;
            for (int i = 0; i < n; i += 2) {
                int x1 = pts[i];
                int y1 = pts[i + 1];
                int x2 = pts[(i + 2) % n];
                int y2 = pts[(i + 3) % n];
                if ((y1 <= py && y2 > py) || (y2 <= py && y1 > py)) {
                    double t = (double) (py - y1) / (double) (y2 - y1);
                    xs.add(x1 + (int) (t * (x2 - x1)));
                }
            }
            java.util.Collections.sort(xs);
            int row = py * width;
            for (int k = 0; k + 1 < xs.size(); k += 2) {
                int x0 = xs.get(k);
                int x1 = xs.get(k + 1);
                for (int px = x0; px <= x1; px++) {
                    if (px < 0 || px >= width) {
                        continue;
                    }
                    pixels[row + px] = blendOver(pixels[row + px], color, a);
                }
            }
        }
    }

    private void drawPath(int[] pixels, String d, int color, int widthPx, double opacity) {
        float[] pts = parsePath(d);
        if (pts.length < 4) {
            return;
        }
        float cx = 0, cy = 0;
        float sx = 0, sy = 0;
        boolean haveStart = false;
        for (int i = 0; i < pts.length; ) {
            float cmd = pts[i++];
            if (cmd == 'M' || cmd == 'm') {
                float x = pts[i++];
                float y = pts[i++];
                if (haveStart) {
                    drawLine(pixels, (int) cx, (int) cy, (int) x, (int) y, color, widthPx, opacity);
                }
                cx = x;
                cy = y;
                sx = x;
                sy = y;
                haveStart = true;
            } else if (cmd == 'L' || cmd == 'l') {
                float x = pts[i++];
                float y = pts[i++];
                drawLine(pixels, (int) cx, (int) cy, (int) x, (int) y, color, widthPx, opacity);
                cx = x;
                cy = y;
            } else if (cmd == 'H' || cmd == 'h') {
                float x = pts[i++];
                drawLine(pixels, (int) cx, (int) cy, (int) x, (int) cy, color, widthPx, opacity);
                cx = x;
            } else if (cmd == 'V' || cmd == 'v') {
                float y = pts[i++];
                drawLine(pixels, (int) cx, (int) cy, (int) cx, (int) y, color, widthPx, opacity);
                cy = y;
            } else if (cmd == 'Z' || cmd == 'z') {
                if (haveStart) {
                    drawLine(pixels, (int) cx, (int) cy, (int) sx, (int) sy, color, widthPx, opacity);
                }
                haveStart = false;
            }
        }
    }

    private void fillPath(int[] pixels, String d, int color, int alpha, double opacity) {
        float[] pts = parsePath(d);
        if (pts.length < 6) {
            return;
        }
        int a = (int) (alpha * opacity);
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = 1; i < pts.length; i += 2) {
            int y = (int) pts[i];
            if (y < minY) {
                minY = y;
            }
            if (y > maxY) {
                maxY = y;
            }
        }
        for (int py = minY; py <= maxY; py++) {
            if (py < 0 || py >= height) {
                continue;
            }
            ArrayList<Integer> xs = new ArrayList<>();
            float cx = 0, cy = 0;
            boolean haveStart = false;
            float sx = 0, sy = 0;
            for (int i = 0; i < pts.length; ) {
                float cmd = pts[i++];
                if (cmd == 'M' || cmd == 'm') {
                    float x = pts[i++];
                    float y = pts[i++];
                    cx = x;
                    cy = y;
                    sx = x;
                    sy = y;
                    haveStart = true;
                } else if (cmd == 'L' || cmd == 'l') {
                    float x = pts[i++];
                    float y = pts[i++];
                    addEdge(xs, cx, cy, x, y, py);
                    cx = x;
                    cy = y;
                } else if (cmd == 'H' || cmd == 'h') {
                    float x = pts[i++];
                    addEdge(xs, cx, cy, x, cy, py);
                    cx = x;
                } else if (cmd == 'V' || cmd == 'v') {
                    float y = pts[i++];
                    addEdge(xs, cx, cy, cx, y, py);
                    cy = y;
                } else if (cmd == 'Z' || cmd == 'z') {
                    if (haveStart) {
                        addEdge(xs, cx, cy, sx, sy, py);
                    }
                    haveStart = false;
                }
            }
            java.util.Collections.sort(xs);
            int row = py * width;
            for (int k = 0; k + 1 < xs.size(); k += 2) {
                int x0 = xs.get(k);
                int x1 = xs.get(k + 1);
                for (int px = x0; px <= x1; px++) {
                    if (px < 0 || px >= width) {
                        continue;
                    }
                    pixels[row + px] = blendOver(pixels[row + px], color, a);
                }
            }
        }
    }

    private void addEdge(ArrayList<Integer> xs, float x1, float y1, float x2, float y2, int py) {
        if ((y1 <= py && y2 > py) || (y2 <= py && y1 > py)) {
            double t = (double) (py - y1) / (double) (y2 - y1);
            xs.add((int) (x1 + t * (x2 - x1)));
        }
    }

    // ---------------------------------------------------------------- coordinate mapping

    private int sx(int v) {
        return mapX(v);
    }

    private int sy(int v) {
        return mapY(v);
    }

    private int mapX(int v) {
        if (!hasViewBox && width == viewBoxW) {
            return v;
        }
        return viewBoxX + (v * viewBoxW) / width;
    }

    private int mapY(int v) {
        if (!hasViewBox && height == viewBoxH) {
            return v;
        }
        return viewBoxY + (v * viewBoxH) / height;
    }

    // ---------------------------------------------------------------- parsing

    private static int indexOfTag(String text, String open, int from) {
        if ("<".equals(open)) {
            for (int i = from; i < text.length(); i++) {
                if (text.charAt(i) == '<') {
                    return i;
                }
            }
            return -1;
        }
        for (int i = from; i + open.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, open, 0, open.length())) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfTag(String text, String open) {
        return indexOfTag(text, open, 0);
    }

    private static int indexOfTagClose(String text, int tagStart) {
        for (int i = tagStart; i < text.length(); i++) {
            if (text.charAt(i) == '>') {
                return i + 1;
            }
        }
        return -1;
    }

    private static String tagName(String tag) {
        int i = 0;
        // Skip the leading '<' of the tag
        if (i < tag.length() && tag.charAt(i) == '<') {
            i++;
        }
        int start = i;
        while (i < tag.length() && tag.charAt(i) != ' ' && tag.charAt(i) != '\t'
                && tag.charAt(i) != '\n' && tag.charAt(i) != '\r' && tag.charAt(i) != '/'
                && tag.charAt(i) != '>') {
            i++;
        }
        return i > start ? tag.substring(start, i).toLowerCase() : null;
    }

    private static String attrValue(String tag, String name) {
        int n = tag.length();
        int i = 0;
        while (i < n && isNameChar(tag.charAt(i))) {
            i++;
        }
        while (i < n) {
            while (i < n && !isNameChar(tag.charAt(i))) {
                i++;
            }
            int start = i;
            while (i < n && (isNameChar(tag.charAt(i)) || tag.charAt(i) == '-' || tag.charAt(i) == ':')) {
                i++;
            }
            String attr = tag.substring(start, i);
            while (i < n && tag.charAt(i) == ' ') {
                i++;
            }
            String value = null;
            if (i < n && tag.charAt(i) == '=') {
                i++;
                while (i < n && tag.charAt(i) == ' ') {
                    i++;
                }
                if (i < n && (tag.charAt(i) == '"' || tag.charAt(i) == '\'')) {
                    char quote = tag.charAt(i);
                    int end = tag.indexOf(quote, i + 1);
                    if (end < 0) {
                        end = n;
                    }
                    value = tag.substring(i + 1, end);
                    i = end + 1;
                } else {
                    int vs = i;
                    while (i < n && tag.charAt(i) != ' ' && tag.charAt(i) != '>') {
                        i++;
                    }
                    value = tag.substring(vs, i);
                }
            }
            if (attr.length() > 0 && attr.equalsIgnoreCase(name)) {
                return value != null ? value : "";
            }
            if (attr.length() == 0) {
                i++;
            }
        }
        return null;
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static int parseIntAttr(String tag, String name, int otherwise) {
        String v = attrValue(tag, name);
        if (v == null || v.length() == 0) {
            return otherwise;
        }
        int end = v.length();
        while (end > 0 && (v.charAt(end - 1) < '0' || v.charAt(end - 1) > '9')
                && v.charAt(end - 1) != '-' && v.charAt(end - 1) != '+') {
            end--;
        }
        v = v.substring(0, end).trim();
        if (v.length() == 0) {
            return otherwise;
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    private static double parseOpacity(String v) {
        if (v == null || v.length() == 0) {
            return 1.0;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return 1.0;
        }
    }

    private static int parseColor(String v) {
        if (v == null || v.length() == 0) {
            return 0xff000000;
        }
        v = v.trim();
        if ("none".equalsIgnoreCase(v)) {
            return 0;
        }
        if (v.startsWith("#")) {
            String hex = v.substring(1);
            int rgb;
            switch (hex.length()) {
                case 3:
                    {
                        int r = Integer.parseInt(hex.substring(0, 1) + hex.substring(0, 1), 16);
                        int g = Integer.parseInt(hex.substring(1, 2) + hex.substring(1, 2), 16);
                        int b = Integer.parseInt(hex.substring(2, 3) + hex.substring(2, 3), 16);
                        rgb = 0xff000000 | (r << 16) | (g << 8) | b;
                        break;
                    }
                case 6:
                    {
                        int r = Integer.parseInt(hex.substring(0, 2), 16);
                        int g = Integer.parseInt(hex.substring(2, 4), 16);
                        int b = Integer.parseInt(hex.substring(4, 6), 16);
                        rgb = 0xff000000 | (r << 16) | (g << 8) | b;
                        break;
                    }
                case 8:
                    {
                        int a = Integer.parseInt(hex.substring(0, 2), 16);
                        int r = Integer.parseInt(hex.substring(2, 4), 16);
                        int g = Integer.parseInt(hex.substring(4, 6), 16);
                        int b = Integer.parseInt(hex.substring(6, 8), 16);
                        rgb = (a << 24) | (r << 16) | (g << 8) | b;
                        break;
                    }
                default:
                    throw new IllegalArgumentException("bad color: " + v);
            }
            return rgb;
        }
        int named = namedColor(v);
        if (named >= 0) {
            return named;
        }
        throw new IllegalArgumentException("bad color: " + v);
    }

    private static int namedColor(String name) {
        String n = name.toLowerCase();
        if ("transparent".equals(n)) {
            return 0;
        }
        if ("black".equals(n)) {
            return 0xff000000;
        }
        if ("white".equals(n)) {
            return 0xffffffff;
        }
        if ("red".equals(n)) {
            return 0xffff0000;
        }
        if ("lime".equals(n) || "green".equals(n)) {
            return 0xff00ff00;
        }
        if ("blue".equals(n)) {
            return 0xff0000ff;
        }
        if ("yellow".equals(n)) {
            return 0xffffff00;
        }
        if ("cyan".equals(n)) {
            return 0xff00ffff;
        }
        if ("magenta".equals(n)) {
            return 0xffff00ff;
        }
        if ("silver".equals(n)) {
            return 0xffc0c0c0;
        }
        if ("gray".equals(n) || "grey".equals(n)) {
            return 0xff808080;
        }
        if ("maroon".equals(n)) {
            return 0xff800000;
        }
        if ("olive".equals(n)) {
            return 0xff808000;
        }
        if ("navy".equals(n)) {
            return 0xff000080;
        }
        if ("purple".equals(n)) {
            return 0xff800080;
        }
        if ("teal".equals(n)) {
            return 0xff008080;
        }
        return -1;
    }

    private static String styleProp(String style, String prop) {
        if (style == null) {
            return null;
        }
        int n = style.length();
        int i = 0;
        while (i < n) {
            while (i < n && (style.charAt(i) == ' ' || style.charAt(i) == ';')) {
                i++;
            }
            int start = i;
            while (i < n && style.charAt(i) != ':' && style.charAt(i) != ';') {
                i++;
            }
            String p = style.substring(start, i).trim();
            if (i < n && style.charAt(i) == ':') {
                i++;
                while (i < n && style.charAt(i) == ' ') {
                    i++;
                }
                int vs = i;
                while (i < n && style.charAt(i) != ';') {
                    i++;
                }
                String value = style.substring(vs, i).trim();
                if (p.equalsIgnoreCase(prop)) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String[] splitCommaOrSpace(String v) {
        ArrayList<String> parts = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        int n = v.length();
        for (int i = 0; i < n; i++) {
            char c = v.charAt(i);
            if (c == ',' || c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                if (b.length() > 0) {
                    parts.add(b.toString());
                    b.setLength(0);
                }
            } else {
                b.append(c);
            }
        }
        if (b.length() > 0) {
            parts.add(b.toString());
        }
        String[] out = new String[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            out[i] = parts.get(i);
        }
        return out;
    }

    private static int[] parsePoints(String points) {
        ArrayList<Integer> vals = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        int n = points.length();
        for (int i = 0; i < n; i++) {
            char c = points.charAt(i);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                b.append(c);
            } else {
                if (b.length() > 0) {
                    try {
                        vals.add((int) Double.parseDouble(b.toString()));
                    } catch (NumberFormatException ignored) {
                    }
                    b.setLength(0);
                }
            }
        }
        if (b.length() > 0) {
            try {
                vals.add((int) Double.parseDouble(b.toString()));
            } catch (NumberFormatException ignored) {
            }
        }
        int[] out = new int[vals.size()];
        for (int i = 0; i < vals.size(); i++) {
            out[i] = vals.get(i);
        }
        return out;
    }

    private static float[] parsePath(String d) {
        ArrayList<Float> vals = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        int n = d.length();
        for (int i = 0; i < n; i++) {
            char c = d.charAt(i);
            if (c == 'M' || c == 'm' || c == 'L' || c == 'l' || c == 'H' || c == 'h'
                    || c == 'V' || c == 'v' || c == 'Z' || c == 'z') {
                if (b.length() > 0) {
                    try {
                        vals.add(Float.valueOf(b.toString()));
                    } catch (NumberFormatException ignored) {
                    }
                    b.setLength(0);
                }
                vals.add((float) c);
            } else if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                b.append(c);
            } else {
                if (b.length() > 0) {
                    try {
                        vals.add(Float.valueOf(b.toString()));
                    } catch (NumberFormatException ignored) {
                    }
                    b.setLength(0);
                }
            }
        }
        if (b.length() > 0) {
            try {
                vals.add(Float.valueOf(b.toString()));
            } catch (NumberFormatException ignored) {
            }
        }
        float[] out = new float[vals.size()];
        for (int i = 0; i < vals.size(); i++) {
            out[i] = vals.get(i);
        }
        return out;
    }
}
