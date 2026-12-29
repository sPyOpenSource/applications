# Mission: How DNS Filtering Works Internally

## Why
You want to understand how DNS-level blockers turn lists of domains and rules into fast allow/block/rewrite decisions at the resolver, so you can read the code and configuration of tools such as AdGuard Home and Pi-hole instead of treating them as magic black boxes.

## Success looks like
- Trace one DNS query from client to resolver, through normalization and rule matching, to either a synthesized blocked response or a forwarded upstream query.
- Explain the difference between hosts-style lists, domain-only lists, and Adblock-style DNS rules, and predict whether a rule matches a given hostname/query type/client.
- Describe the matching precedence for allowlists, blocklists, exceptions, `$important`, `dnsrewrite`, and client/type modifiers.
- Explain how a compiled rule store (AdGuard Home's `urlfilter.DNSEngine`, Pi-hole's `gravity` database and regex engine) keeps matching fast and how updates are applied without corrupting live queries.
- State exactly what DNS filtering can and cannot block, including CNAME chains, DoH/DoT bypass, cached answers, and first-party content.

## Constraints
- Lessons stay short (under about 10 minutes each) and use primary documentation and source from real DNS filtering engines.
- Prefer concrete queries and rule examples over generic “DNS blockers stop ads” explanations.
- Be precise about response semantics: `0.0.0.0`/`::`, `NXDOMAIN`, `NODATA`, `REFUSED`, and rewrites are different outcomes.
- The teaching workspace lives in `docs/teach/dns-filter`.

## Out of scope
- Installing or operating Pi-hole/AdGuard Home in your home network.
- Choosing the “best” public blocklist or tuning ad-blocking for everyday browsing.
- Evading paywalls, anti-adblock walls, or enterprise DNS policies.
- Deep DNS protocol mechanics beyond what a filtering resolver touches (full DNSSEC validation, zone transfer, registrar operations).
- Building a full filtering resolver from scratch.
