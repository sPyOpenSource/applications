# Teaching Notes

## Context
- Topic: DNS filtering internals — resolver query path, rule syntax, compiled matching stores, response synthesis, updates, and limits.
- Mission: understand the design and code well enough to read engines such as AdGuard Home and Pi-hole/FTL and reason about their decisions.
- Workspace: `docs/teach/dns-filter`.

## Learner starting point
- No baseline demonstrated yet; Lesson 0001's quiz and code-reading exercise will show what to emphasize next.
- Likely comfortable with DNS basics (query, resolver, A/AAAA) and code reading; do not assume prior knowledge of Pi-hole FTL, AdGuard Home, or Adblock-style DNS rule matching.
- Use AdGuard Home as the main code reference because `internal/filtering/filtering.go` has a compact, readable match path, and Pi-hole/FTL as a second engine to compare data stores and CNAME handling. Connect back to the earlier adblocker workspace: DNS rules borrow Adblock syntax, but only see hostnames, not full URLs or page DOM.

## Preferences and approach
- Short lessons (under ~10 minutes), one tightly scoped win each.
- Tie every claim to exact rule syntax, source functions, or documentation.
- Include retrieval practice and a small prediction/code-reading exercise in each lesson.
- Reuse shared components from `assets/`: `style.css` and `quiz.js`.
- Suggested lesson sequence after Lesson 0001: rule parsing and indexing (`urlfilter`) → Pi-hole gravity database and FTL hook path → allowlists, exceptions, `$important`, `$client`, `$dnstype` → response modes and `dnsrewrite` → CNAME-cloaking inspection → blocklist compilation/updates/caching → encrypted DNS and bypass boundaries → writing and testing custom filter rules.
