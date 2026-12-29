# Teaching Notes

## Context
- Topic: how adblockers work internally — filter syntax, parsing, indexing, matching, cosmetic filtering, and browser integration.
- Mission: understand the design and code well enough to read real engines and explain their decisions.
- Workspace: `docs/teach/adblocker`.

## Learner starting point
- No baseline demonstrated yet; Lesson 0001's quiz and code-reading exercise will show what to emphasize next.
- Likely comfortable reading code; assume some familiarity with URLs, HTTP requests, and CSS selectors, but do not assume knowledge of any specific adblocker engine.
- Start from `adblock-rust` as the main codebase because it is compact, readable Rust with clear block/allow logic; use uBlock Origin and ABP docs for syntax and real-world behavior.

## Preferences and approach
- Short lessons (under ~10 minutes), one tightly scoped win each.
- Tie every claim to exact files, functions, and source references.
- Include retrieval practice and a small prediction/code-reading exercise in each lesson.
- Reuse shared components from `assets/`: `style.css` and `quiz.js`.
- Suggested lesson sequence after Lesson 0001: filter grammar and parsing → tokenization and indexing → network modifiers (redirect, removeparam, CSP) → cosmetic filters and scriptlets → browser integration (webRequest vs declarativeNetRequest) → performance and memory → testing/debugging rules → comparing engines (`adblock-rust` vs uBlock Origin).
