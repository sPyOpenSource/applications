# Teaching Notes

## Context
- Topic: Tor internals — directory consensus, circuit construction, layered relay-cell encryption, streams, exit policy, flow control, and onion services.
- Mission: understand the design and code well enough to trace a connection and read Tor specs/source directly.
- Workspace: `docs/teach/tor-network`.

## Learner starting point
- No baseline demonstrated yet; Lesson 0001's code/spec-reading exercise and quiz will show what to emphasize next.
- Likely comfortable reading code and networking concepts (TCP, TLS, encryption keys), but do not assume prior knowledge of Tor's cell format or directory protocol.
- Start from the Tor specifications as the primary source, using the C implementation (and optionally Arti) as the code reference. `tor-spec` is the honest authority; avoid over-indexing on a single client implementation.

## Preferences and approach
- Short lessons (under ~10 minutes), one tightly scoped win each.
- Tie every claim to exact spec sections, cell fields, commands, and source files.
- Include retrieval practice and a small prediction/trace exercise in each lesson.
- Reuse shared components from `assets/`: `style.css` and `quiz.js`.
- Keep threat-model framing concrete: for each stage, state what a guard, middle relay, exit, and client can observe.
- Suggested lesson sequence after Lesson 0001: relay-cell recognition and digest details → stream lifecycle and exit policy → directory consensus and path selection → flow control/SENDME and congestion control → onion services v3 (descriptors, introduction, rendezvous) → circuit padding and traffic-analysis defenses → reading the C implementation / Arti comparison.
