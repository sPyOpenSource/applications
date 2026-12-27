# Mission: Understanding the JavaOS Browser

## Why
You want to understand how the web browser in `WM/src/jx/browser` turns an address into an interactive page, so you can read, trace, and confidently modify this codebase instead of treating it as a black box.

## Success looks like
- Trace a page from address to painted pixels, naming the classes and the message handoffs between threads.
- Explain how HTML becomes items, lines, and runs, and where CSS, images, htmx, links, and forms attach.
- Given a change (a new HTML tag, request header, or click behavior), identify the files and seams to touch and how to verify it.
- Read browser bugs and feature requests and predict the behavior from the source.

## Constraints
- Lessons stay short (under about 10 minutes each) and use real files from this repository.
- Prefer concrete traces through the code over abstract browser theory.
- The teaching workspace lives in `docs/teach/webbrowser` because the repo root already has an unrelated `assets/` project directory.
- Keep in mind the browser's JX-compatible style: Java 8 syntax, raw `ArrayList`/`StringBuffer`, and no `java.net`, regex, lambdas, or streams in the browser core.

## Out of scope
- Writing a browser from scratch.
- Adding new browser features before the existing architecture is clear.
- Deep JX OS kernel/device internals beyond the interfaces the browser uses.
- Other OS subsystems unrelated to the browser.
