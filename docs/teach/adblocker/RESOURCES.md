# Adblocker Resources

## Knowledge

- [adblock-rust: source code](https://github.com/brave/adblock-rust)
  The main codebase for this mission. The engine powering Brave's native adblocker; readable Rust with network blocking, cosmetic filtering, redirects, and filter-list parsing. Start with `src/engine.rs`, `src/request.rs`, `src/blocker.rs`, and `src/network_filter_list.rs`.
- [adblock-rust: `Blocker::check_parameterized`](https://github.com/brave/adblock-rust/blob/master/src/blocker.rs)
  The decision order for `$important`, normal filters, exceptions, redirects, and `removeparam`. The `BlockerResult::should_block` method is the compact final rule.
- [adblock-rust: `Request`](https://github.com/brave/adblock-rust/blob/master/src/request.rs)
  Shows what the engine knows about a request: URL, hostname, source hostname, third-party flag, type, method, and tokens.
- [adblock-rust: `NetworkFilter`](https://github.com/brave/adblock-rust/blob/master/src/filters/network.rs)
  How a textual filter line becomes option bitmasks, hostname anchors, domain options, tokens, and indexed keys.
- [adblock-rust: `CosmeticFilterCache`](https://github.com/brave/adblock-rust/blob/master/src/cosmetic_filter_cache.rs)
  Explains page-specific cosmetic resources and the deferred lookup of generic class/id rules.
- [uBlock Origin: Static filter syntax](https://github.com/gorhill/uBlock/wiki/Static-filter-syntax)
  Practical reference for ABP-compatible plus uBlock-specific network and extended syntax, including exceptions, `$important`, cosmetic filters, HTML filters, and scriptlets.
- [uBlock Origin: `static-filtering-parser.js`](https://github.com/gorhill/uBlock/blob/master/src/js/static-filtering-parser.js)
  The real parser and AST for filter lines. Read when you want to see how syntax such as `||example.com^$third-party` is tokenized and classified.
- [uBlock Origin: `static-net-filtering.js`](https://github.com/gorhill/uBlock/blob/master/src/js/static-net-filtering.js)
  The compiled network-filter engine: bit-packed rule realms, token buckets, matching, and conversion to declarativeNetRequest rules.
- [Adblock Plus: Filter cheatsheet](https://adblockplus.org/filter-cheatsheet)
  Clear introduction to blocking rules, options, exception rules, element hiding, and domain restrictions in the shared ABP syntax.
- [AdGuard: Creating your own ad filters](https://adguard.com/kb/general/ad-filtering/create-own-filters/)
  Another major syntax reference. Use to compare extensions and locate behavior that is AdGuard-specific.
- [MDN: WebExtensions `webRequest` API](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/API/webRequest)
  The classic browser hook for observing and blocking requests from an extension.
- [Chrome Extensions: `declarativeNetRequest` API](https://developer.chrome.com/docs/extensions/reference/api/declarativeNetRequest)
  The declarative, rule-list-based request-blocking surface used by Manifest V3 extensions.

## Wisdom (Communities)

- [uBlock Origin issue tracker](https://github.com/gorhill/uBlock/issues)
  Real filter-matching bugs, compatibility questions, and syntax edge cases from users and filter-list maintainers.
- [adblock-rust issue tracker](https://github.com/brave/adblock-rust/issues)
  Engine behavior, performance, and compatibility discussions for the Rust engine.
- [Adblock Plus filter-list discussions](https://help.adblockplus.org/)
  Maintainer-facing guidance for shared ABP syntax; useful for checking intended semantics rather than a single engine's implementation.

## Gaps

- There is no single specification that all adblockers implement identically. Treat ABP/uBlock/AdGuard docs as syntax references and the chosen engine's source/tests as the authority for actual behavior.
- Browser integration differs sharply between extension APIs (`webRequest`, `declarativeNetRequest`) and native engines embedded in a browser; revisit the specific platform once the engine fundamentals are clear.
