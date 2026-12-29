# Mission: How Adblockers Work Internally

## Why
You want to understand how an adblocker turns filter lists into fast blocking decisions and page clean-up actions, so you can read adblocker engines and specs with confidence instead of treating them as magic.

## Success looks like
- Explain the compile-then-query pipeline and the split between network filters and cosmetic filters.
- Trace one network request through an engine, naming the request fields, matching stages, and precedence rules that decide block, allow, redirect, or rewrite.
- Decode common Adblock Plus/uBlock Origin filter syntax and predict whether a given request matches.
- Explain how indexing (hostnames and URL tokens) keeps matching fast, and why cosmetic selectors are often deferred until the page reveals matching classes or ids.
- Read engine code such as `adblock-rust` and uBlock Origin's filtering parser/engine and point to where a rule is parsed, indexed, evaluated, and enforced by the browser.

## Constraints
- Lessons stay short (under about 10 minutes each) and use real source from adblocker projects and primary documentation.
- Prefer concrete traces and runnable-looking examples over broad "ads are bad" commentary.
- Call out engine differences: ABP syntax is a shared base, but uBlock Origin, AdGuard, and `adblock-rust` each support different extensions and edge cases.
- The teaching workspace lives in `docs/teach/adblocker`.

## Out of scope
- Adding an adblocker to the JavaOS browser in `WM/src/jx/browser` (revisit as a separate mission if you want to build one).
- Practical browsing tips, choosing consumer blocklists, or evading anti-adblock walls.
- Maintaining public filter lists or running a filter-list distribution service.
- Deep browser-engine internals beyond the hook points an adblocker needs.
