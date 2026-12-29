# DNS Filter Resources

## Knowledge

- [AdGuard DNS filtering rules syntax](https://adguard-dns.io/kb/general/dns-filtering-syntax/)
  The clearest reference for DNS-layer rule syntax: hosts-style lines, domains-only lists, Adblock-style rules, exceptions, regex, and modifiers such as `$client`, `$denyallow`, `$dnstype`, `$dnsrewrite`, `$important`, `$badfilter`, and `$ctag`. Start here for syntax questions.
- [AdGuard Home source](https://github.com/AdguardTeam/AdGuardHome)
  Main codebase for the AdGuard Home resolver. The filtering logic is in `internal/filtering/`; start with `filtering.go` (`CheckHost`, `matchHost`, `matchHostProcessDNSResult`, `initializeFiltering`).
- [AdGuard Home: `internal/filtering/filtering.go`](https://github.com/AdguardTeam/AdGuardHome/blob/master/internal/filtering/filtering.go)
  Shows the runtime decision path: rewrites, allowlist engine, blocklist engine, DNS result handling, client/type request construction, and filter-list engine setup.
- [AdGuard Home: `internal/filtering/result.go`](https://github.com/AdguardTeam/AdGuardHome/blob/master/internal/filtering/result.go)
  The `Result` object returned to the DNS server: applied rules, reason, IP list, rewrite/CNAME data, and whether the query is filtered.
- [AdGuard `urlfilter` engine](https://github.com/AdguardTeam/urlfilter)
  The rule parser and matching library used by AdGuard Home (`urlfilter.NewDNSEngine`, `filterlist.RuleStorage`, `rules.NewRequestForHostname`). Read for rule parsing, storage, and matching performance.
- [Pi-hole documentation](https://docs.pi-hole.net/)
  Operator and internals documentation for Pi-hole. Useful for how the blocklist database, per-client groups, allow/deny lists, and FTLDNS fit together.
- [Pi-hole: Blocking mode](https://docs.pi-hole.net/ftldns/blockingmode/)
  Explains Pi-hole FTLDNS response modes: `NULL` (`0.0.0.0`/`::`), `IP_NODATA_AAAA`, `IP`, `NXDOMAIN`, and `NODATA`, with advantages and drawbacks of each.
- [Pi-hole FTL source](https://github.com/pi-hole/FTL)
  `pihole-FTL` is dnsmasq plus Pi-hole's blocking/statistics code. Start with `src/dnsmasq_interface.c` (`FTL_new_query`, `_FTL_make_answer`, `FTL_check_blocking`) and `src/database/gravity-db.c`.
- [Pi-hole core source](https://github.com/pi-hole/pi-hole)
  Install scripts, `pihole` CLI, and gravity list compilation that turns blocklist URLs into the local gravity database.
- [dnsmasq manual](https://dnsmasq.org/docs/dnsmasq-man.html)
  Reference for the DNS forwarder/cache underneath FTLDNS, including `address=`, `server=`, and hosts-file behavior.
- [RFC 1035: Domain Names — Implementation and Specification](https://www.rfc-editor.org/rfc/rfc1035.html)
  Base DNS wire format and response-code semantics, including `NXDOMAIN`, `NOERROR`, and query types.
- [RFC 8914: Extended DNS Errors](https://www.rfc-editor.org/rfc/rfc8914.html)
  Defines EDE, which Pi-hole FTL can attach to blocked responses (for example `EDE_BLOCKED` with a reason such as `gravity` or `denylist`).
- [RFC 8484: DNS Queries over HTTPS (DoH)](https://www.rfc-editor.org/rfc/rfc8484.html)
  Encrypted DNS transport. Important because a client using DoH to a resolver that is not your filtering resolver bypasses DNS filtering entirely.
- [RFC 7858: Specification for DNS over Transport Layer Security (DoT)](https://www.rfc-editor.org/rfc/rfc7858.html)
  TLS-encrypted DNS alternative to DoH; same boundary question: which resolver does the client actually ask?

## Wisdom (Communities)

- [AdGuard Home GitHub issues](https://github.com/AdguardTeam/AdGuardHome/issues)
  Real rule-matching edge cases, blocking-mode behavior, CNAME handling, and feature discussions.
- [AdGuard Home Wiki](https://github.com/AdguardTeam/AdGuardHome/wiki)
  Practical configuration and troubleshooting notes from the maintainers and community.
- [Pi-hole Discourse](https://discourse.pi-hole.net/)
  Active community for Pi-hole configuration, gravity/database behavior, and blocking-mode troubleshooting.
- [Pi-hole GitHub issues](https://github.com/pi-hole/pi-hole/issues) and [FTL issues](https://github.com/pi-hole/FTL/issues)
  Implementation questions, performance fixes, and FTLDNS blocking bugs.

## Gaps

- There is no single cross-engine specification for DNS-filter rule syntax. Adblock-style DNS rules are a subset/extension of browser-adblock syntax, and engines differ on modifiers; treat the target engine's documentation and tests as authoritative.
- Behavior depends on where the query is observed: a local resolver sees plaintext DNS only if the client actually sends to it; DoH/DoT clients can bypass it, and OS/browser caches can hide repeated queries.
- The lines between “DNS filtering” and “content filtering” blur in products such as AdGuard Home (which also offers Safe Search, blocked services, parental control, and DNS rewrites); this workspace focuses on the rule-based DNS filtering core.
