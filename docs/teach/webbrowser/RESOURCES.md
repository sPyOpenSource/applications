# JavaOS Browser Resources

## Knowledge

- [Source: `WM/src/jx/browser/`](../../../WM/src/jx/browser/)
  The primary source of truth for this mission. Read for exact method names, data structures, threading, and edge cases. Start with `WebBrowser`, `BrowserWindow`, `PageLoader`, and `HtmlDocument`.
- [Design: Web browser images](../../superpowers/specs/2026-12-25-webbrowser-images-design.md)
  Approved design for the image pipeline (background loading, decoding, layout, hit-testing, placeholders). Use when tracing images or layout behavior.
- [Design: Web browser forms](../../superpowers/specs/2026-12-27-webbrowser-forms-design.md)
  Approved design for form parsing, field runs, focus/editing, and GET/POST submission. Use when tracing forms or request bodies.
- [MDN: Populating the page: how browsers work](https://developer.mozilla.org/en-US/docs/Web/Performance/How_browsers_work)
  High-level overview of navigation, parsing, rendering, layout, and paint in mainstream browsers. Use for contrasting the general model with this browser's deliberately small pipeline.
- [web.dev: How browsers work](https://web.dev/articles/howbrowserswork)
  Classic long-form overview of browser architecture. Use for vocabulary and conceptual context, not as a description of this codebase.
- [WHATWG HTML Living Standard: Parsing](https://html.spec.whatwg.org/multipage/parsing.html)
  Authoritative tokenizer/tree-construction model for real browsers. Use to see what this browser's tolerant flat-item parser simplifies away.
- [RFC 9110: HTTP Semantics](https://www.rfc-editor.org/rfc/rfc9110.html)
  Authoritative reference for HTTP methods, headers, status codes, and redirects. Use when checking `ResourceFetcher` behavior.

## Wisdom (Communities)

- [sPyOpenSource/applications GitHub repository](https://github.com/sPyOpenSource/applications)
  Repository for this codebase; use its issues/PR discussions for questions and changes specific to this implementation.
- [MDN Web Docs](https://developer.mozilla.org/)
  Reliable reference and community-maintained explanations for general web-platform concepts; use it to sanity-check mental models, not to infer this browser's behavior.

## Gaps

- No dedicated forum or community was found specifically for this JX browser implementation; for codebase-specific questions, the source and repository discussions are the best authority.
