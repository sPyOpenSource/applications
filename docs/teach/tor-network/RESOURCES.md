# Tor Resources

## Knowledge

- [Tor Specifications](https://spec.torproject.org/)
  Root index for all current Tor protocol specifications. Start here when a question is about *intended* behavior.
- [Tor Protocol Specification (`tor-spec`)](https://spec.torproject.org/tor-spec/)
  The primary source for cells, circuit construction, relay-cell routing, streams, and flow control. Lesson 0001 links directly to its subpages.
- [Cell Packet Format](https://spec.torproject.org/tor-spec/cell-packet-format.html)
  Defines fixed-length and variable-length cells: `CircID`, `Command`, `Body`, padding, and link-protocol framing inside TLS.
- [Creating and Extending Circuits](https://spec.torproject.org/tor-spec/create-created-cells.html)
  `CREATE2`/`CREATED2`, `EXTEND2`/`EXTENDED2`, handshake types, and circuit-extension handshakes (ntor, etc.).
- [Setting Circuit Keys](https://spec.torproject.org/tor-spec/setting-circuit-keys.html)
  How each hop derives forward/backward encryption keys (`Kf`, `Kb`) and digest seeds (`Df`, `Db`), including KDF-TOR and HKDF-SHA256.
- [Routing Relay Cells](https://spec.torproject.org/tor-spec/routing-relay-cells.html)
  The layer-peeling procedure in each direction and how an intermediate relay decides whether a cell is for it or must be forwarded.
- [Relay Cells](https://spec.torproject.org/tor-spec/relay-cells.html)
  Relay-cell layout (`command`, `recognized`, `StreamID`, `digest`, `length`, `data`, `padding`), the command table, `recognized`/digest semantics, and the rolling hash definition.
- [Opening Streams and Transferring Data](https://spec.torproject.org/tor-spec/opening-streams.html)
  `RELAY_BEGIN`, `ADDRPORT`, `RELAY_CONNECTED`, `RELAY_DATA`, `RELAY_END`, optimistic data, and directory streams.
- [Legacy Flow Control](https://spec.torproject.org/tor-spec/flow-control.html)
  Circuit- and stream-level windows and `RELAY_SENDME`. Note the page marks legacy flow control as deprecated in favor of congestion control for newer circuits.
- [Tor Directory Protocol, Version 3 (`dir-spec`)](https://spec.torproject.org/dir-spec/)
  How directory authorities produce a signed consensus describing relays, identity keys, flags, and exit policies.
- [Tor Rendezvous Specification (`rend-spec`)](https://spec.torproject.org/rend-spec/)
  Onion services v3: descriptors, introduction points, rendezvous points, and the `INTRODUCE`/`RENDEZVOUS` command family.
- [Tor Project: How is Tor different from other proxies?](https://support.torproject.org/about/how-is-tor-different-from-other-proxies/)
  Concise explanation of the trust boundary compared with single-hop proxies and VPNs.
- [Tor implementation source (C Tor) on GitLab](https://gitlab.torproject.org/tpo/core/tor)
  Main Tor implementation. Historically the core circuit/relay code lives under `src/core/or/` (for example `circuitbuild.c`, `circuituse.c`, `relay.c`, `connection_edge.c`) and directory code under `src/feature/dirparse/` and related directories; verify paths against the current tree because the repository has moved from GitHub to GitLab.
- [Arti (Rust Tor implementation)](https://gitlab.torproject.org/tpo/core/arti)
  The Tor Project's Rust implementation. Useful for comparing a modern, modular reimplementation of the same specs.

## Wisdom (Communities)

- [Tor Project Forum](https://forum.torproject.org/)
  User and developer discussion around Tor behavior, specifications, and tooling.
- [tor-dev mailing list](https://lists.torproject.org/cgi-bin/mailman/listinfo/tor-dev)
  Historical and current design discussions for protocol changes and proposals.
- [Tor Project GitLab issues](https://gitlab.torproject.org/tpo/core/tor/-/issues)
  Implementation bugs, spec ambiguities, and proposal tracking for C Tor and related components.
- [Tor Specifications repository](https://gitlab.torproject.org/tpo/core/torspec)
  Source for the specs and proposals; useful for tracing why a rule exists and what changed between versions.

## Gaps

- There is no single short “implementation guide” covering every detail; `tor-spec` plus current source/tests is the authority. Some spec pages still describe legacy behavior (for example legacy flow control) and note newer proposals elsewhere.
- The C implementation is the long-running reference, while Arti reimplements the protocol in Rust; when they differ in edge cases, check the specs, proposals, and issue tracker rather than assuming one implementation defines the protocol.
- The specs define many threat-model assumptions and limits (traffic correlation, malicious exits, end-to-end encryption, path selection), but a full security analysis spans several proposals beyond Lesson 0001.
