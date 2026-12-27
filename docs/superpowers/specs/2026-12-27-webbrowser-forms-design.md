# Web browser: basic forms

Date: 2026-12-27

## Context

The browser in `WM/src/jx/browser` can parse HTML into text, follow links,
render images, and handle htmx GET swaps. It already recognizes `<input>` and
`<button>` tags, but only as static text: `<input type=text>` renders
`[type]` or `[value]`, and buttons cannot submit anything. `PageLoader` and
`ResourceFetcher` only issue GET requests with no request body.

This design adds a minimal interactive form capability to the existing
browser: text inputs, hidden fields, and submit buttons, with GET and
application/x-www-form-urlencoded POST submission. It extends the existing
document/layout/window/fetcher architecture rather than adding a separate
browser or UI.

## Goals

- Parse `<form>` elements and associate their controls with the form.
- Render text inputs inline and let the user click, edit, and Tab between
  them with the keyboard.
- Submit a form with GET query parameters or an urlencoded POST body from a
  submit control or the Enter key.
- Resolve relative form actions against the current page URL, including
  actions that already contain a query string.
- Keep existing links, image loading, CSS, htmx behavior, and plain GET page
  loading working unchanged.

## Non-goals

- No `textarea`, `select`, checkboxes/radios, `file`, `password`, or
  multipart forms. Other input types stay static text as they are today.
- No validation attributes (`required`, `pattern`, `maxlength`), cookies,
  sessions, or JavaScript.
- No htmx form submission (for example `hx-post` on a form). Controls with
  htmx attributes keep their existing htmx behavior; forms split across an
  htmx fragment swap are out of scope.
- No form-associated controls outside `<form>` (the HTML `form` attribute).
- No resubmission confirmation or persistence of form values across page
  loads.

## Design

### 1. Form model and parsing

Add two package-private classes, following the existing
`ImageResource`/`ImageStore` style:

- `Form`: `action` (decoded attribute, or `""`), `method` (`"get"` by default;
  `"post"` when the attribute is `post`, case-insensitive; other values fall
  back to GET), and an ordered list of its fields.
- `FormField`: kind (`TEXT`, `HIDDEN`, `SUBMIT`), `name`, mutable `value`,
  display `label`, and its owning `Form`. Hidden fields are never rendered.

`HtmlDocument` keeps a form stack while parsing:

- `<form>` pushes a new `Form`; `</form>` pops it. A nested `<form>` start tag
  is ignored so the outer form remains active. Unclosed forms end with the
  document. Controls use the form at the top of the stack, or none if outside
  a form.
- Inside a form:
  - `<input>` with a missing or `text` type becomes a rendered `TEXT` field.
  - `<input type=hidden>` becomes a non-rendered `HIDDEN` field.
  - `<input type=submit>` becomes a `SUBMIT` field whose label is its
    entity-decoded `value` attribute, or `Submit` if absent.
  - `<button>` defaults to `type=submit` and becomes a `SUBMIT` field. Its
    label is its collapsed inner text (or `Submit` if empty); its submission
    value is its `value` attribute (empty if absent), not the label. Other
    button types remain inert buttons.
  - Controls outside a form and input types other than text/hidden/submit
    remain static as today.
- Attribute values (name, value, action, labels) are entity-decoded like
  existing image attributes.

Layout references controls through the existing item/run path: `Item`, `Run`,
and button lines carry an optional `FormField` reference. A focused field and
its cursor are view state in `BrowserWindow`, not part of `HtmlDocument`.

### 2. Rendering and interaction

- `HtmlDocument` gains a `FIELD` style. A text input lays out its live value as
  `[value]` (empty `[]`) as a word in the normal text flow, so existing
  wrapping applies. Layout reads `field.value` directly; after an edit the
  window invalidates layout and re-lays out, so no item text mutation is
  needed.
- Submit controls use the existing raised `BUTTON` rendering:
  `<input type=submit value=Go>` shows `Go` (falling back to `Submit`), and
  `<button type=submit>Go</button>` shows its inner text without the current
  literal `"submit"` prefix.
- The focused text field is drawn with a highlight/box and a cursor line at
  the edit position. Each run belonging to a field remembers its offset within
  that field's display text, so cursor drawing and click positioning work even
  when a long value wraps across lines.
- `BrowserWindow` adds `focusedField`, `fieldCursor`, and a field-editing
  state alongside address editing:
  - Clicking a text-field run focuses it and places the cursor at the clicked
    character. Clicking a submit control submits its owning form (including
    that control's name/value if named). Clicking elsewhere blurs the field.
  - Clicking the address bar switches to address editing; starting a
    navigation or applying an htmx swap clears field focus.
  - Links and htmx elements keep their current click behavior.
- Keyboard handling while a text field is focused:
  - Printable characters insert at the cursor (capped at 1000 characters,
    matching the address bar).
  - Backspace, Delete, Left/Right, Home, and End edit/navigate the value.
  - Enter submits the owning form with no extra submit-button pair.
  - Escape blurs the field.
  - Tab/Shift+Tab move to the next/previous text field in document order,
    wrapping around. If there are no text fields, Tab keeps today's
    address-bar behavior.
  - Arrow/Page keys scroll as today when no field is focused.
- Editing updates `field.value`, calls `invalidateLayout()`, and re-layouts and
  redraws the page. Focus is cleared on navigation and htmx swaps.

### 3. Submission and networking

- Submitting a form from `BrowserWindow`:
  - Target URL is `Url.resolve(current, form.action)`; a missing or empty
    action uses the current page URL. Existing query strings in the action are
    preserved.
  - Collect pairs in document order from named `TEXT` and `HIDDEN` fields. If
    a named submit control was clicked, include its `name` and submission
    `value`. Nameless controls are omitted. Enter-key submission includes no
    extra submit-button pair.
  - Encode with application/x-www-form-urlencoded in hand-written
    JX-compatible Java (no `java.net` helpers): space becomes `+`, unreserved
    characters stay literal, and all other bytes are percent-encoded UTF-8.
- GET:
  - Append the encoded pairs to the resolved URL with `?` or `&` depending on
    whether a query string is already present, then load through the existing
    navigation path.
- POST:
  - Send the encoded pairs as the request body to the resolved URL with
    `Content-Type: application/x-www-form-urlencoded` and `Content-Length`.
  - POST to a `file:` or other non-http(s) action shows the existing style of
    error page. After a POST response the toolbar shows the returned/final
    URL; Back and Reload simply GET that URL.
- `PageLoader` carries an optional method/body (normal navigation remains GET)
  and passes it to `ResourceFetcher`.
- `ResourceFetcher`:
  - Add a fetch overload accepting method, content type, and body; existing
    GET callers delegate to it unchanged.
  - Send `Content-Type`/`Content-Length` only for a POST/body request, and
    write the body after the headers for both plain sockets and TLS
    (`TlsClient.write`).
  - Keep the five-redirect limit. `303` (and `301`/`302` from a POST) switch
    to GET and drop the body; `307`/`308` keep method and body.
  - Existing `User-Agent`, `Accept`, and `Connection: close` headers are
    unchanged.
- Existing htmx attributes on a control take precedence over form submission
  for that control.

### 4. Errors, boundaries, and verification

- Empty action uses the current page URL. Empty GET reloads the base URL;
  empty POST sends `Content-Length: 0`.
- Unsupported methods fall back to GET. Submit controls without a name are
  not included in the body/query.
- Long values wrap like normal text; cursor/hit-test offsets follow the
  wrapped runs. Values are limited to 1000 characters.
- Host-side tests in `WM/test/jx/browser`:
  - New `BrowserFormTest`: parsing forms (action/method defaults, hidden,
    text, submit fields, entity decoding, labels, multiple forms, controls
    outside forms, ignored nested forms), plus encoding/target tests
    (parameter order, nameless fields skipped, clicked submit included, GET
    query merging, POST body encoding for spaces/`&`/`=`/unicode, empty
    action).
  - Extend `BrowserRequestTest`: POST request line/headers include
    `Content-Type` and `Content-Length`; GET requests stay unchanged.
  - Compile with `ant -q compile` from `WM`, then compile and run
    `BrowserFormTest`, `BrowserRequestTest`, and `BrowserImageTest` to confirm
    no regressions.
- Expected files: new `Form.java` and `FormField.java`; changes to
  `HtmlDocument.java`, `BrowserWindow.java`, `PageLoader.java`,
  `ResourceFetcher.java`, and `Url.java`, plus the browser host tests.
