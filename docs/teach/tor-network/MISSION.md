# Mission: How Tor Works Internally

## Why
You want to understand how Tor moves a TCP stream across relays without revealing the source and destination to the same node, so you can read the Tor specifications and implementation source with confidence instead of treating Tor as magic.

## Success looks like
- Trace a stream from directory consensus and path selection through circuit construction, relay-cell encryption, stream opening, and exit-side TCP connection.
- Explain exactly what each hop learns — client IP, next hop, destination, plaintext vs TLS payload — and what Tor deliberately does not hide.
- Read Tor cells and relay messages, distinguishing link-level cells (`CREATE2`, `RELAY`, `DESTROY`) from end-to-end relay commands (`BEGIN`, `DATA`, `CONNECTED`, `SENDME`).
- Explain how hop-by-hop keys, `recognized`/digest checks, and layered encryption let a relay know only whether a cell is for it.
- Locate the corresponding pieces in the Tor specifications and implementation source (C Tor and/or Arti), including directory documents, circuit building, relay-cell routing, and onion-service rendezvous.

## Constraints
- Lessons stay short (under about 10 minutes each) and use primary Tor specifications and source.
- Prefer concrete packet/cell traces over broad claims about anonymity.
- State the threat model precisely: say which adversary sees what, rather than saying “Tor is anonymous.”
- The teaching workspace lives in `docs/teach/tor-network`.

## Out of scope
- Installing or configuring Tor Browser or a personal relay/exit.
- Censorship circumvention and pluggable transports (obfs4, Snowflake, WebTunnel); revisit as a separate mission if wanted.
- Operational security advice, legal considerations of running exits, or comparisons of VPNs and proxies.
- Application-level privacy and browser fingerprinting beyond the transport boundary.
- Implementing a Tor client from scratch.
