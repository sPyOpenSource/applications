# Web browser: real image rendering

Date: 2026-12-25

## Context

The browser in `WM/src/jx/browser` renders pages as fixed-width text lines.
CSS handles colors, weights, styles, decoration, and `display:none`; layout is
a sequence of 16px-tall lines. An `<img>` tag currently turns into a word such
as `[alt]` or `[image]` and never loads the referenced bitmap. The OS already
has a PNG decoder (`jx.awt.image.PNGParser`), a PPM parser, and
`WBitmap`/`WWindow` bitmap drawing, including scaled copies, but the browser
does not use them.

The result is that image-heavy pages show only placeholder text, even for PNG
files on the USB stick or simple HTTP servers the browser can already reach.

## Goals

- Render `<img>` elements as real PNG and PPM bitmaps.
- Load images from `file:` (USB stick) and `http(s):` URLs, resolved relative
  to the page URL.
- Keep the page responsive: text appears immediately, images are fetched in
  the background, and each image is drawn when it arrives.
- Honor HTML `width`/`height` attributes, preserve aspect ratio when one
  dimension is given, and downscale images wider than the content viewport.
- Keep image links clickable and htmx behavior working for images.
- Fall back to the existing alt placeholder for pending, failed, unsupported,
  or oversized images.
- Support correct scrolling, scrollbar dragging, hit-testing, and resize for
  pages whose lines have different heights.

## Non-goals

- JPEG, GIF, SVG, WebP, or other formats beyond PNG and PPM. Unsupported
  formats keep the alt placeholder.
- CSS `background-image`.
- Cross-page or persistent image caching. Resources live for the lifetime of
  one document.
- Lazy loading based on viewport visibility.
- Horizontal scrolling.
- Editing the image files, formats, or OS image loader APIs beyond exposing
  a byte-array decode entry point.

## Design

### 1. Image items and resources

`HtmlDocument` gains an `IMAGE` item kind instead of immediately emitting alt
text for `<img>`:

- The item stores `src` (decoded entities), `alt` text, and parsed
  `width`/`height` attributes (`0` when absent or invalid).
- It still runs through the existing link/htmx handling after the tag's
  attributes are read, so an `<img>` inside `<a>` or an htmx element inherits
  the href/hmx fields.
- The previous alt text rule is preserved for display: `[alt]` when alt is
  non-empty, otherwise `[image]`.

A package-private `ImageResource` represents one resolved URL within a
document:

- Fields: resolved URL, state (`PENDING`, `LOADED`, `FAILED`), intrinsic
  pixel width/height, optional ARGB pixel array, and optional `WBitmap`.
- One `ImageResource` per distinct resolved URL in the document's
  `ImageStore`. Multiple `<img>` items with the same URL share it, while each
  item keeps its own size attributes and link/hmx context.
- `HtmlDocument.Item` gains a reference to its `ImageResource`.

`BrowserWindow` owns the current document's `ImageStore`. Full page loads and
htmx `body` replacements create a new store; htmx fragment swaps reuse the
current store. Loader messages carry the store/resource they belong to and are
ignored when that store is no longer current, so late results from a previous
page cannot affect the visible page.

After a page or fragment is parsed, `BrowserWindow` walks its items, resolves
each relative `src` against the page or htmx request URL, and asks the store
for the corresponding resource. Missing, empty, or non-`file:`/`http(s):` URLs
are marked `FAILED` without a fetch.

### 2. Layout with images and variable line heights

`HtmlDocument.Line` gains a pixel `height`, optional rendered width and
image/link fields. `Line.height` and `Line.width` describe the rendered image
rectangle; text and `RULE` lines keep their current heights.

Image layout is block-like: an image ends any current text line and occupies
its own line at the left page margin. Its rendered size is computed as:

- `LOADED`: start from intrinsic dimensions. If both HTML attributes are
  positive, use them as the rendered size. If only one is positive, use it and
  scale the other preserving intrinsic aspect ratio. If neither is present,
  use intrinsic dimensions.
- If rendered width exceeds the available content width (content area width
  minus the left/right margins), scale width down to that limit and scale
  height by the same factor, rounding to at least 1px.
- `PENDING` or `FAILED`: lay out as an alt placeholder text line of normal
  line height, using the same `[alt]`/`[image]` text and link/hmx fields the
  old parser produced. When a pending image becomes loaded, the document is
  re-laid out and the line becomes a bitmap line.

`HtmlDocument.layout(int cols, int contentWidthPx)` computes lines for the
current column count and pixel content width. Layout is invalidated when an
image state changes (pending to loaded/failed), when an htmx swap changes
items, and when the window content width changes. The existing column cache is
extended with the content pixel width and an invalidation hook.

### 3. Scrolling and hit-testing in pixels

Scrolling switches from a line index to a pixel offset (`scrollY`):

- After layout, `BrowserWindow` keeps the cumulative top offset of each line.
- `maxScroll` is `max(0, totalLineHeight - viewportHeight)` (including the
  content top margin). Painting iterates only visible lines and fills each
  line's background for its full height.
- The scrollbar thumb position and size use visible content height over total
  content height. Clicking the track pages by one viewport; dragging maps the
  pointer to a pixel offset.
- Up/Down scroll by `LINE_H`; Page Up/Page Down/Space scroll by one viewport;
  Home/End go to the limits. Relayout after an image arrives or a resize
  preserves `scrollY` where possible and clamps it to the new maximum. Opening
  a new page still starts at scroll offset 0.
- `linkAt(x, y)` finds the line at pixel `y`. On an image line it checks the
  image rectangle and returns the inherited href/hmx fields; on a placeholder
  or text line the existing run-based logic applies. Hover status and click
  handling use the same result.

### 4. Fetching, decoding, and async delivery

A package-private `ResourceFetcher` extracts the reusable parts of
`PageLoader`:

- USBFS `file:` reads bounded by the existing page size cap.
- HTTP/HTTPS request, DNS, TLS, receiver, redirect, and content-length
  handling, returning raw body bytes without text decoding or text
  content-type restrictions.
- Existing page and stylesheet loading keep their current behavior by using
  the same low-level helpers.

A new package-private `ImageLoader` runs on its own background thread for a
document's store and processes queued resources sequentially:

1. Fetch bytes with the size cap (`PageLoader.MAX_SIZE` or a shared equivalent).
2. Detect the format by magic bytes: PNG signature or PPM `P6`.
3. Decode off the window thread into a `DecodedImage` (width, height, ARGB
   pixels). PNG uses the existing `jx.awt.image.PNGParser`; add a public
   byte-array decode entry point and pixel accessors so it no longer needs
   BootFS or a filename. PPM parses `P6` headers/tokens directly from the
   byte array, skipping comments and whitespace, requiring 8-bit maxval.
4. Enforce dimension/pixel limits (the existing PNG pixel limit and the same
   limit for PPM) and reject zero dimensions, truncated data, or unknown
   formats.
5. Post a result message to `BrowserWindow` carrying the store, resource, and
   either the decoded image or failure.

On receipt, if the store is still current, `BrowserWindow` converts the ARGB
pixels to a screen-compatible RGB16 `WBitmap` in the window thread, marks the
resource `LOADED` or `FAILED`, invalidates layout, recomputes line offsets,
clamps scroll, and redraws the page. A failed image stays as its clickable alt
placeholder. Reload retries every image by creating a fresh document/store.

### 5. Painting images and transparency

- Decoded pixels are composited over white according to their alpha channel
  and converted to RGB16 using `PixelColor.RGB32toRGB16`, then written into an
  RGB16 `WBitmap` via its 16-bit pixel accessors.
- `paintContent()` fills the white page background, then for each visible
  image line draws the intersection of the image with the content viewport:
  natural-size blits use `WWindow.drawBitmap(bitmap, x, y)`; scaled images use
  `drawBitmap(bitmap, srcRect, dstRect, DrawingMode.SCALEDCOPY)` with source
  and destination rectangles cropped to the visible part.
- Image lines draw no text; the page stays white behind transparent pixels.
  Image lines are left-aligned at the page margin.
- Pending/failed lines draw their alt text through the normal run drawing
  code, including link color/underline and button/htmx styling where present.

## Files

- `WM/src/jx/browser/HtmlDocument.java` — IMAGE item, resource reference,
  image-aware layout, variable line heights, layout invalidation.
- `WM/src/jx/browser/BrowserWindow.java` — image store wiring, pixel
  scrolling/scrollbar/hit-testing, image message handling, painting.
- `WM/src/jx/browser/PageLoader.java` — reuse shared fetch helpers; no change
  to page/CSS loading semantics.
- New `WM/src/jx/browser/ResourceFetcher.java` — shared raw byte fetching for
  `file:` and `http(s):`.
- New `WM/src/jx/browser/ImageLoader.java`, `ImageDecoder.java`,
  `ImageResource.java`, `ImageStore.java`, `DecodedImage.java` — background
  loading, decode, per-document resource state.
- `WM/src/jx/awt/image/PNGParser.java` — public byte-array decode and pixel
  access entry points; existing BootFS path remains.

## Error handling and limits

- Fetch failures, non-image bodies, corrupt/truncated files, unsupported
  formats, oversized files, and impossible dimensions mark only that resource
  `FAILED`; they never replace the page or change the browser status line.
- At most one fetch per distinct URL per document; late messages for an old
  store or discarded fragment are ignored.
- No automatic retry; Reload creates a fresh load and retries.

## Verification

1. Build the `WM` project with its Ant build and confirm it compiles cleanly.
2. Run the browser in JX OS against test pages on the USB `file:` source and a
   local HTTP server, covering:
   - PNG with transparency and opaque PNG.
   - P6 PPM.
   - `<img>` inside `<a>`: hover status, click navigation.
   - HTML `width` only, `height` only, and both attributes; aspect ratio
     preservation.
   - Image wider than the viewport downscaled to fit; content width changes
     after window resize re-downscale.
   - Tall image partially visible: scroll down/up, Page Up/Down, Home/End,
     scrollbar click and drag; no drawing outside the content area.
   - Broken URL, unsupported JPEG/GIF, and truncated PNG: alt placeholder
     remains and page stays usable.
   - Slow image: page text appears first, then image appears without jumping
     scroll to the top.
   - htmx fragment swap containing an image and a link-wrapped image.
   - Navigating away before an image finishes: late result does not affect the
     new page.
