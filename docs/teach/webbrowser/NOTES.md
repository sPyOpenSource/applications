# Teaching Notes

## Context
- Topic: the browser implementation in `WM/src/jx/browser` (not general browser usage).
- Mission: understand this codebase deeply enough to trace and modify it with confidence.
- Workspace: `docs/teach/webbrowser` (chosen to avoid colliding with the repo-root `assets/` project).

## Learner starting point
- Has recent context on the forms feature that was added to the browser, but do not assume deep familiarity with the rest of the pipeline.
- Likely comfortable with Java, but new to this browser's architecture.
- No learning records yet; establish the baseline with Lesson 0001 and its quiz.

## Preferences and approach
- Short lessons (under ~10 minutes), one tightly scoped win each.
- Tie every claim to real files, methods, and line-level behavior in this repo.
- Use retrieval practice at the end of each lesson.
- Reuse shared components from `assets/`: `style.css` and `quiz.js`.
- Suggested lesson sequence after Lesson 0001: loading and networking → HTML parsing → CSS → layout → painting → mouse/keyboard interaction → images → htmx → forms.
