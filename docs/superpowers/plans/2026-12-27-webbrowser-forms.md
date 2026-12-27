# Web Browser Basic Forms Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add minimal interactive HTML forms (text inputs, hidden fields, submit buttons, GET and urlencoded POST) to the existing browser in `WM/src/jx/browser`.

**Architecture:** `HtmlDocument` builds package-private `Form`/`FormField` objects while parsing and lays out field references on inline `Run`s; `BrowserWindow` owns focus/editing/hit-testing and passes submissions to `PageLoader`/`ResourceFetcher`, which gain POST body support. Existing links, images, CSS, htmx, and GET requests remain unchanged.

**Tech Stack:** Java 8-compatible JX source, custom JavaOS `jx.*` APIs, Ant build (`WM/build.xml`), plain `main` host tests in `WM/test/jx/browser`.

## Global Constraints

- Follow [docs/superpowers/specs/2026-12-27-webbrowser-forms-design.md](../specs/2026-12-27-webbrowser-forms-design.md) exactly.
- JX-compatible code only: no `java.net`/`java.util.regex`/lambdas/streams; use existing raw `ArrayList`, `StringBuffer`, and Java 8 syntax.
- Text fields, hidden fields, submit controls only; no textarea/select/checkbox/radio/file/password/multipart/JS/htmx form submission.
- Do not stage unrelated modified jars (`APP/dist/testOS.jar`, `FS/dist/testFS.jar`, `assets/dist/assets.jar`, `ifOS/dist/ifOS.jar`).
- Host test compile/run classpath from repo root:
  ```bash
  (cd WM && ant -q compile)
  javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
    -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
  java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
    jx.browser.BrowserFormTest
  ```
- `JAVA_HOME=/opt/homebrew/opt/openjdk` and `PATH="$JAVA_HOME/bin:$PATH"` in this environment.

---

### Task 1: Form model, URL-encoded helpers, and query appending

**Files:**
- Create: `WM/src/jx/browser/FormField.java`
- Create: `WM/src/jx/browser/Form.java`
- Modify: `WM/src/jx/browser/Url.java`
- Test: `WM/test/jx/browser/BrowserFormTest.java` (create)

**Interfaces:**
- Produces: `FormField` constants `TEXT=0`, `HIDDEN=1`, `SUBMIT=2`; fields `kind`, `name`, `value`, `label`, `form`; `displayText()`.
- Produces: `Form(String action, String method)`, `addField(int kind, String name, String value, String label) -> FormField`, `isPost() -> boolean`, `targetUrl(String baseUrl) -> String`, `encode(FormField submit) -> String`, `getUrl(String baseUrl, FormField submit) -> String`.
- Produces: `Url.appendQuery(String url, String query) -> String`.

- [ ] **Step 1: Write the failing test**

Create `WM/test/jx/browser/BrowserFormTest.java`:

```java
package jx.browser;

import java.util.ArrayList;

public class BrowserFormTest {
    public static void main(String[] args) {
        testUrlEncoding();
        testGetTargetAndQueryMerge();
        testSubmissionFields();
        System.out.println("PASS");
    }

    private static void testUrlEncoding() {
        Form form = new Form("/search", "GET");
        form.addField(FormField.TEXT, "q", "a b", "");
        form.addField(FormField.TEXT, "sym", "caf\u00e9 & =+/", "");
        checkEquals("q=a+b&sym=caf%C3%A9+%26+%3D%2B%2F", form.encode(null),
            "url encoded data");
        checkEquals("get", form.method, "method normalized");

        Form post = new Form("/submit", "post");
        check(post.isPost(), "post method");
        Form fallback = new Form("/x", "dialog");
        checkEquals("get", fallback.method, "unsupported method falls back to get");
    }

    private static void testGetTargetAndQueryMerge() {
        Form noAction = new Form("", "get");
        noAction.addField(FormField.TEXT, "q", "hi", "");
        checkEquals("http://example.com/dir/page.html?x=1&q=hi",
            noAction.getUrl("http://example.com/dir/page.html?x=1", null),
            "empty action keeps current url and query");

        Form search = new Form("/search?lang=en", "get");
        search.addField(FormField.TEXT, "q", "hi", "");
        checkEquals("http://example.com/search?lang=en&q=hi",
            search.getUrl("http://example.com/dir/page.html", null),
            "action query preserved");

        Form endsQuestion = new Form("/search?", "get");
        endsQuestion.addField(FormField.TEXT, "q", "hi", "");
        checkEquals("http://example.com/search?q=hi",
            endsQuestion.getUrl("http://example.com/", null),
            "action ending in ? does not add ampersand");

        Form relative = new Form("next", "get");
        relative.addField(FormField.TEXT, "q", "hi", "");
        checkEquals("http://example.com/dir/next?q=hi",
            relative.getUrl("http://example.com/dir/page.html", null),
            "relative action resolved against page");

        Form empty = new Form("/empty", "get");
        checkEquals("http://example.com/empty",
            empty.getUrl("http://example.com/page", null),
            "empty form has no question mark suffix");

        checkEquals("http://example.com/page?q=1",
            Url.appendQuery("http://example.com/page#frag", "q=1"),
            "fragment dropped before query");
    }

    private static void testSubmissionFields() {
        Form form = new Form("/go", "post");
        FormField q = form.addField(FormField.TEXT, "q", "hi", "");
        FormField hidden = form.addField(FormField.HIDDEN, "tok", "a b", "");
        form.addField(FormField.TEXT, "", "ignored", "");
        FormField first = form.addField(FormField.SUBMIT, "go", "send", "Send");
        FormField second = form.addField(FormField.SUBMIT, "alt", "x", "Alt");
        checkEquals("q=hi&tok=a+b&go=send", form.encode(first), "clicked submit included");
        checkEquals("q=hi&tok=a+b", form.encode(null), "enter excludes submit buttons");
        checkEquals("q=hi&tok=a+b&alt=x", form.encode(second), "clicked second submit");
        checkEquals("[hi]", q.displayText(), "text display");
        checkEquals("Send", first.displayText(), "submit display");
        checkEquals("", hidden.displayText(), "hidden display empty");
        FormField namelessSubmit = form.addField(FormField.SUBMIT, "", "v", "V");
        checkEquals("q=hi&tok=a+b", form.encode(namelessSubmit), "nameless submit skipped");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void checkEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected " + expected + " but got " + actual);
        }
    }

    private static void checkEquals(String expected, String actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java
```
Expected: `javac` fails with `cannot find symbol: class Form` / `class FormField`.

- [ ] **Step 3: Implement `FormField.java` and `Form.java`, and add `Url.appendQuery`**

Create `WM/src/jx/browser/FormField.java`:

```java
package jx.browser;

/** One control belonging to a form: text input, hidden input, or submit control. */
final class FormField {
    static final int TEXT = 0;
    static final int HIDDEN = 1;
    static final int SUBMIT = 2;

    final int kind;
    final String name;
    String value;
    String label;
    final Form form;

    FormField(Form form, int kind, String name, String value, String label) {
        this.form = form;
        this.kind = kind;
        this.name = name != null ? name : "";
        this.value = value != null ? value : "";
        this.label = label != null ? label : "";
    }

    /** Text shown on the page for this field. */
    String displayText() {
        if (kind == TEXT) {
            return "[" + value + "]";
        }
        if (kind == SUBMIT) {
            return label;
        }
        return "";
    }
}
```

Create `WM/src/jx/browser/Form.java`:

```java
package jx.browser;

import java.util.ArrayList;

/** A parsed HTML form with its fields and urlencoded submission helpers. */
final class Form {
    private static final String HEX = "0123456789ABCDEF";

    final String action;
    final String method;
    final ArrayList fields = new ArrayList();

    Form(String action, String method) {
        this.action = action != null ? action : "";
        this.method = method != null && method.trim().equalsIgnoreCase("post") ? "post" : "get";
    }

    FormField addField(int kind, String name, String value, String label) {
        final FormField field = new FormField(this, kind, name, value, label);
        fields.add(field);
        return field;
    }

    boolean isPost() {
        return "post".equals(method);
    }

    String targetUrl(String baseUrl) {
        final String a = action.trim();
        if (a.length() == 0) {
            return baseUrl;
        }
        return Url.resolve(baseUrl, a);
    }

    /** Encoded form data in document order, including the clicked submit control if named. */
    String encode(FormField submit) {
        final StringBuffer out = new StringBuffer();
        for (int i = 0; i < fields.size(); i++) {
            final FormField f = (FormField) fields.get(i);
            if (f == submit) {
                if (f.kind == FormField.SUBMIT && f.name.length() > 0) {
                    appendPair(out, f.name, f.value);
                }
                continue;
            }
            if (f.kind == FormField.SUBMIT || f.name.length() == 0) {
                continue;
            }
            appendPair(out, f.name, f.value);
        }
        return out.toString();
    }

    String getUrl(String baseUrl, FormField submit) {
        return Url.appendQuery(targetUrl(baseUrl), encode(submit));
    }

    private static void appendPair(StringBuffer out, String name, String value) {
        if (out.length() > 0) {
            out.append('&');
        }
        encodeValue(out, name);
        out.append('=');
        encodeValue(out, value);
    }

    private static void encodeValue(StringBuffer out, String s) {
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == ' ') {
                out.append('+');
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '*') {
                out.append(c);
            } else if (c < 0x80) {
                percent(out, c);
            } else if (c < 0x800) {
                percent(out, 0xc0 | (c >> 6));
                percent(out, 0x80 | (c & 0x3f));
            } else if (c >= 0xd800 && c <= 0xdbff && i + 1 < s.length()
                    && s.charAt(i + 1) >= 0xdc00 && s.charAt(i + 1) <= 0xdfff) {
                final int cp = 0x10000 + ((c - 0xd800) << 10) + (s.charAt(++i) - 0xdc00);
                percent(out, 0xf0 | (cp >> 18));
                percent(out, 0x80 | ((cp >> 12) & 0x3f));
                percent(out, 0x80 | ((cp >> 6) & 0x3f));
                percent(out, 0x80 | (cp & 0x3f));
            } else {
                percent(out, 0xe0 | (c >> 12));
                percent(out, 0x80 | ((c >> 6) & 0x3f));
                percent(out, 0x80 | (c & 0x3f));
            }
        }
    }

    private static void percent(StringBuffer out, int b) {
        out.append('%');
        out.append(HEX.charAt((b >> 4) & 0x0f));
        out.append(HEX.charAt(b & 0x0f));
    }
}
```

In `WM/src/jx/browser/Url.java`, add before `normalize(String url)`:

```java
    /** Append an already urlencoded query to a URL, preserving an existing query. */
    static String appendQuery(String url, String query) {
        if (query.length() == 0) {
            return url;
        }
        String base = url;
        final int hash = base.indexOf('#');
        if (hash >= 0) {
            base = base.substring(0, hash);
        }
        final boolean hasQuery = base.indexOf('?') >= 0;
        if (!hasQuery) {
            return base + "?" + query;
        }
        if (base.endsWith("?") || base.endsWith("&")) {
            return base + query;
        }
        return base + "&" + query;
    }
```

- [ ] **Step 4: Run test to verify it passes**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserFormTest
```
Expected: `PASS`.

- [ ] **Step 5: Commit**

```bash
git add WM/src/jx/browser/Form.java WM/src/jx/browser/FormField.java WM/src/jx/browser/Url.java WM/test/jx/browser/BrowserFormTest.java
git commit -m "browser: add form model and urlencoded helpers"
```

---

### Task 2: Parse forms and controls into `HtmlDocument`

**Files:**
- Modify: `WM/src/jx/browser/HtmlDocument.java`
- Test: `WM/test/jx/browser/BrowserFormTest.java`

**Interfaces:**
- Consumes: `Form`, `FormField`, `Form.addField`, `FormField.displayText`.
- Produces: `HtmlDocument.FIELD = 128`; `HtmlDocument.Item.field`; `HtmlDocument.getForms() -> ArrayList`; `Form`/`FormField` populated by parsing.

- [ ] **Step 1: Add failing parser tests**

In `BrowserFormTest.main`, add before `System.out.println("PASS");`:
```java
        testFormParsing();
        testFormNestingAndScope();
        testNonTextControlsStayStatic();
```
Add these methods and helpers before `check(...)`:

```java
    private static void testFormParsing() {
        HtmlDocument doc = HtmlDocument.parse(
            "<form action=\"/search\" method=\"POST\">"
            + "<input name=\"q\" value=\"a &amp; b\">"
            + "<input type=hidden name=token value=t1>"
            + "<input type=submit name=go value=\"Go &amp; find\">"
            + "<button name=btn value=yes> Send <b>now</b> </button>"
            + "</form>", false, new CssRule[0]);
        ArrayList forms = doc.getForms();
        checkEquals(1, forms.size(), "one form parsed");
        Form form = (Form) forms.get(0);
        checkEquals("/search", form.action, "form action decoded");
        checkEquals("post", form.method, "form method");
        checkEquals(4, form.fields.size(), "fields parsed");
        FormField q = (FormField) form.fields.get(0);
        checkEquals(FormField.TEXT, q.kind, "text kind");
        checkEquals("q", q.name, "text name");
        checkEquals("a & b", q.value, "text value decoded");
        check(q.form == form, "field owner");
        FormField token = (FormField) form.fields.get(1);
        checkEquals(FormField.HIDDEN, token.kind, "hidden kind");
        checkEquals("t1", token.value, "hidden value");
        FormField go = (FormField) form.fields.get(2);
        checkEquals(FormField.SUBMIT, go.kind, "input submit kind");
        checkEquals("go", go.name, "input submit name");
        checkEquals("Go & find", go.value, "input submit value");
        checkEquals("Go & find", go.label, "input submit label");
        FormField btn = (FormField) form.fields.get(3);
        checkEquals(FormField.SUBMIT, btn.kind, "button kind");
        checkEquals("btn", btn.name, "button name");
        checkEquals("yes", btn.value, "button value");
        checkEquals("Send now", btn.label, "button inner text label");

        HtmlDocument defaults = HtmlDocument.parse(
            "<form><input name=a&amp;b><input type=submit></form>", false, new CssRule[0]);
        Form d = (Form) defaults.getForms().get(0);
        checkEquals("", d.action, "default action empty");
        checkEquals("get", d.method, "default method get");
        checkEquals("a&b", ((FormField) d.fields.get(0)).name, "name decoded");
        checkEquals("Submit", ((FormField) d.fields.get(1)).label, "default submit label");
    }

    private static void testFormNestingAndScope() {
        HtmlDocument doc = HtmlDocument.parse(
            "<form action=/outer>"
            + "<form action=/inner><input name=x></form>"
            + "<input name=y>"
            + "</form>"
            + "<input name=z>"
            + "<button>Out</button>", false, new CssRule[0]);
        ArrayList forms = doc.getForms();
        checkEquals(1, forms.size(), "nested form ignored");
        Form outer = (Form) forms.get(0);
        checkEquals("/outer", outer.action, "outer action kept");
        checkEquals(2, outer.fields.size(), "both inputs belong to outer");
        checkEquals("x", ((FormField) outer.fields.get(0)).name, "inner input");
        checkEquals("y", ((FormField) outer.fields.get(1)).name, "outer input after nested close");
        HtmlDocument.Item z = itemWithText(doc, "[text]");
        check(z != null && z.field == null, "outside input has no field");
        HtmlDocument.Item out = itemWithText(doc, "Out");
        check(out != null && out.field == null, "outside button has no field");
        check((out.style & HtmlDocument.BUTTON) != 0, "outside button styled");
    }

    private static void testNonTextControlsStayStatic() {
        HtmlDocument doc = HtmlDocument.parse(
            "<form action=/f>"
            + "<input type=checkbox name=c value=1>"
            + "<input type=password name=p value=secret>"
            + "<button type=button>Cancel</button>"
            + "</form>", false, new CssRule[0]);
        Form form = (Form) doc.getForms().get(0);
        checkEquals(0, form.fields.size(), "non-text controls not form fields");
        HtmlDocument.Item checkbox = itemWithText(doc, "[1]");
        check(checkbox != null && checkbox.field == null, "checkbox stays static");
        HtmlDocument.Item password = itemWithText(doc, "[secret]");
        check(password != null && password.field == null, "password stays static");
        HtmlDocument.Item cancel = itemWithText(doc, "Cancel");
        check(cancel != null && cancel.field == null
            && (cancel.style & HtmlDocument.BUTTON) != 0, "inert button stays static");
    }

    private static HtmlDocument.Item itemWithText(HtmlDocument doc, String text) {
        ArrayList items = doc.getItems();
        for (int i = 0; i < items.size(); i++) {
            HtmlDocument.Item item = (HtmlDocument.Item) items.get(i);
            if (text.equals(item.text)) {
                return item;
            }
        }
        return null;
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java
```
Expected: `javac` fails with `cannot find symbol: method getForms()` / `variable field`.

- [ ] **Step 3: Implement parser support in `HtmlDocument.java`**

Add `FIELD` after `BUTTON`:
```java
    static final int FIELD = 128;
```

Add `field` to `Item` after `ImageResource image;`:
```java
        FormField field;
```

Add parser state after `private final ArrayList items = new ArrayList();`:
```java
    private final ArrayList forms = new ArrayList();
    private final ArrayList formStack = new ArrayList();
    private final ArrayList buttonStack = new ArrayList();

    private static final class ButtonState {
        int itemStart;
        FormField field;
    }
```

Add getter/helpers before `/** Parses a page; plain text is shown as it is */`:
```java
    /** All forms in the document, in parse order. */
    ArrayList getForms() {
        return forms;
    }

    private Form currentForm() {
        for (int i = formStack.size() - 1; i >= 0; i--) {
            final Form f = (Form) formStack.get(i);
            if (f != null) {
                return f;
            }
        }
        return null;
    }
```

In `startTag`, after `hmxTriggers.add(hmxTrg);` and before `if (name.equals("br"))`, insert:
```java
        if (name.equals("form")) {
            if (currentForm() == null) {
                final String action = attribute(tag, "action");
                final String method = attribute(tag, "method");
                final Form form = new Form(
                    action != null ? decodeEntities(action.trim()) : "",
                    method != null ? decodeEntities(method.trim()) : "get");
                forms.add(form);
                formStack.add(form);
            } else {
                formStack.add(null);
            }
        }
```

Replace the existing `} else if (name.equals("input")) { ... } else if (name.equals("button")) { ... }` branches with:
```java
        } else if (name.equals("input")) {
            final String typeAttr = attribute(tag, "type");
            final String type = typeAttr == null ? "text" : decodeEntities(typeAttr).trim().toLowerCase();
            final String rawName = attribute(tag, "name");
            final String rawValue = attribute(tag, "value");
            final String fieldName = rawName != null ? decodeEntities(rawName) : "";
            final String value = rawValue != null ? decodeEntities(rawValue) : "";
            final Form form = currentForm();
            if (type.equals("hidden")) {
                if (form != null) {
                    form.addField(FormField.HIDDEN, fieldName, value, "");
                }
            } else if (type.equals("text")) {
                if (form != null) {
                    final FormField field = form.addField(FormField.TEXT, fieldName, value, "");
                    add(WORD, field.displayText(), FIELD);
                    ((Item) items.get(items.size() - 1)).field = field;
                } else {
                    word("[" + (rawValue != null ? value : "text") + "]");
                }
            } else if (type.equals("submit")) {
                final String label = value.length() > 0 ? value : "Submit";
                if (form != null) {
                    final FormField field = form.addField(FormField.SUBMIT, fieldName, label, label);
                    add(WORD, label, BUTTON);
                    ((Item) items.get(items.size() - 1)).field = field;
                } else {
                    word("[" + label + "]");
                }
            } else {
                word("[" + (rawValue != null ? value : type) + "]");
            }
        } else if (name.equals("button")) {
            final String typeAttr = attribute(tag, "type");
            final String type = typeAttr == null ? "submit" : decodeEntities(typeAttr).trim().toLowerCase();
            final Form form = currentForm();
            FormField field = null;
            if (form != null && type.equals("submit")) {
                final String rawName = attribute(tag, "name");
                final String rawValue = attribute(tag, "value");
                final String fieldName = rawName != null ? decodeEntities(rawName) : "";
                final String value = rawValue != null ? decodeEntities(rawValue) : "";
                field = form.addField(FormField.SUBMIT, fieldName, value, "");
            }
            final ButtonState state = new ButtonState();
            state.itemStart = items.size();
            state.field = field;
            buttonStack.add(state);
```

Add `finishButton()` before `private void endTag(String name)`:
```java
    private void finishButton() {
        if (buttonStack.isEmpty()) {
            return;
        }
        final ButtonState state = (ButtonState) buttonStack.remove(buttonStack.size() - 1);
        final StringBuffer text = new StringBuffer();
        for (int i = state.itemStart; i < items.size(); i++) {
            final Item item = (Item) items.get(i);
            if (item.kind == WORD && item.text != null) {
                text.append(item.text);
            } else if (item.kind == SPACE || item.kind == BREAK || item.kind == NEWLINE) {
                text.append(' ');
            }
        }
        while (items.size() > state.itemStart) {
            items.remove(items.size() - 1);
        }
        String label = collapse(text.toString());
        if (label.length() == 0 && state.field != null) {
            label = "Submit";
        }
        if (state.field != null) {
            state.field.label = label;
            add(WORD, label, BUTTON);
            ((Item) items.get(items.size() - 1)).field = state.field;
        } else if (label.length() > 0) {
            add(WORD, label, BUTTON);
        } else {
            add(WORD, "", BUTTON);
        }
    }
```

In `endTag`, replace the opening block through the first `if` with:
```java
    private void endTag(String name) {
        // <script> and <style> were never pushed onto the stack, so don't pop them
        if (name.equals("script") || name.equals("style")) {
            return;
        }
        if (name.equals("form") && !formStack.isEmpty()) {
            formStack.remove(formStack.size() - 1);
        }
        if (name.equals("button")) {
            finishButton();
            add(PARAGRAPH, null);
        } else if (name.equals("p") || name.equals("table") || name.equals("dl")
                || name.equals("form")) {
            add(PARAGRAPH, null);
        } else if (isHeading(name)) {
```
Keep the rest of `endTag` unchanged after `} else if (isHeading(name)) {`.

- [ ] **Step 4: Run test to verify it passes**

Run the same compile/run commands as Task 1 Step 4, then compile/run all browser tests:
```bash
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserFormTest
```
Expected: `PASS`.

- [ ] **Step 5: Commit**

```bash
git add WM/src/jx/browser/HtmlDocument.java WM/test/jx/browser/BrowserFormTest.java
git commit -m "browser: parse form controls into form fields"
```

---

### Task 3: Lay out field runs and offsets in `HtmlDocument`

**Files:**
- Modify: `WM/src/jx/browser/HtmlDocument.java`
- Test: `WM/test/jx/browser/BrowserFormTest.java`

**Interfaces:**
- Consumes: `FormField.displayText`, `FormField.TEXT`.
- Produces: `HtmlDocument.Run.field`, `HtmlDocument.Run.fieldOffset`; text-field runs use `FIELD` style and live `[value]` text with per-run offsets into that display text.

- [ ] **Step 1: Add failing layout tests**

Add to `BrowserFormTest.main` before `System.out.println("PASS");`:
```java
        testFieldLayout();
        testFieldWrappingOffsets();
        testSubmitButtonLayout();
```
Add methods and helper before `itemWithText`:

```java
    private static void testFieldLayout() {
        HtmlDocument doc = HtmlDocument.parse(
            "<form action=/s><input name=q value=hello></form>", false, new CssRule[0]);
        FormField field = (FormField) ((Form) doc.getForms().get(0)).fields.get(0);
        HtmlDocument.Line[] lines = doc.layout(40, 400);
        HtmlDocument.Run run = runForField(lines, field);
        check(run != null, "text field run");
        checkEquals("[hello]", run.text, "text field display");
        checkEquals(0, run.fieldOffset, "field offset zero");
        check((run.style & HtmlDocument.FIELD) != 0, "field style");

        field.value = "bye";
        doc.invalidateLayout();
        lines = doc.layout(40, 400);
        run = runForField(lines, field);
        check(run != null && "[bye]".equals(run.text), "layout uses live field value");
    }

    private static void testFieldWrappingOffsets() {
        HtmlDocument doc = HtmlDocument.parse(
            "<form action=/s><input name=q value=abcdefghijklmno></form>", false, new CssRule[0]);
        FormField field = (FormField) ((Form) doc.getForms().get(0)).fields.get(0);
        HtmlDocument.Line[] lines = doc.layout(10, 90);
        int seen = 0;
        int total = 0;
        for (int i = 0; i < lines.length; i++) {
            for (int k = 0; k < lines[i].runs.length; k++) {
                HtmlDocument.Run run = lines[i].runs[k];
                if (run.field == field) {
                    checkEquals(total, run.fieldOffset, "wrapped run offset");
                    total += run.text.length();
                    seen++;
                }
            }
        }
        check(seen >= 2, "long field wraps across runs");
        checkEquals("[abcdefghijklmno]".length(), total, "all field text laid out");
    }

    private static void testSubmitButtonLayout() {
        HtmlDocument doc = HtmlDocument.parse(
            "<form action=/s><input type=submit value=\"Go now\"></form>", false, new CssRule[0]);
        FormField submit = (FormField) ((Form) doc.getForms().get(0)).fields.get(0);
        HtmlDocument.Run run = runForField(doc.layout(40, 400), submit);
        check(run != null, "submit run");
        checkEquals("Go now", run.text, "submit label");
        check((run.style & HtmlDocument.BUTTON) != 0, "submit styled as button");
    }

    private static HtmlDocument.Run runForField(HtmlDocument.Line[] lines, FormField field) {
        for (int i = 0; i < lines.length; i++) {
            for (int k = 0; k < lines[i].runs.length; k++) {
                if (lines[i].runs[k].field == field) {
                    return lines[i].runs[k];
                }
            }
        }
        return null;
    }
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java
```
Expected: `javac` fails with `cannot find symbol: variable fieldOffset` / `field`.

- [ ] **Step 3: Implement field runs and offsets in `HtmlDocument.java`**

Add to `Run` after `String hmxTrigger;`:
```java
        FormField field;
        int fieldOffset;
```

Replace the `case WORD:` block in `wrap(...)` with:
```java
                case WORD: {
                    if (blank) {
                        if (!result.isEmpty() && !isEmpty((Line) result.get(result.size() - 1))) {
                            result.add(new Line());
                        }
                        blank = false;
                    }
                    String text = item.field != null && item.field.kind == FormField.TEXT
                        ? item.field.displayText() : item.text;
                    int offset = 0;
                    if (atStart) {
                        col = itemIndent;
                    } else if (space) {
                        if (col + 1 + text.length() > cols) {
                            endLine(result, runs);
                            col = itemIndent;
                        } else {
                            addRun(runs, col, " ", item, true, 0);
                            col++;
                        }
                    }
                    // A word longer than the line is cut
                    while (col + text.length() > cols && text.length() > cols - itemIndent) {
                        final int fit = Math.max(1, cols - col);
                        addRun(runs, col, text.substring(0, fit), item, false, offset);
                        text = text.substring(fit);
                        offset += fit;
                        endLine(result, runs);
                        col = itemIndent;
                    }
                    if (col + text.length() > cols && col > itemIndent) {
                        endLine(result, runs);
                        col = itemIndent;
                    }
                    addRun(runs, col, text, item, false, offset);
                    col += text.length();
                    atStart = false;
                    space = false;
                    break;
                }
```

Replace `addRun(...)` with:
```java
    /** Adds text to the line; joins it with the previous run if that has the same style and link */
    private static void addRun(ArrayList runs, int col, String text, Item item, boolean isSpace,
            int fieldOffset) {
        final Run last = !runs.isEmpty() ? (Run) runs.get(runs.size() - 1) : null;
        int style = item.style;
        String href = item.href;
        CssStyle css = item.css;
        boolean isHmx = item.isHmx;
        String hmxTarget = item.hmxTarget;
        String hmxSwap = item.hmxSwap;
        String hmxTrigger = item.hmxTrigger;
        FormField field = isSpace ? null : item.field;
        int offset = field != null ? fieldOffset : 0;
        if (isSpace) {
            // A space between two words of the same link belongs to the link, other spaces are plain
            if (last != null && last.href != null && same(last.href, href) && last.isHmx == isHmx
                && same(last.hmxTrigger, hmxTrigger)) {
                style = last.style;
            } else {
                style = 0;
                href = null;
                css = null;
                isHmx = false;
                hmxTarget = null;
                hmxSwap = null;
                hmxTrigger = null;
            }
        }
        final boolean sameField = last != null && last.field == field
            && (field == null || last.fieldOffset + last.text.length() == offset);
        if (last != null && last.col + last.text.length() == col
                && last.style == style && same(last.href, href)
                && sameCss(last.css, css) && last.isHmx == isHmx
                && same(last.hmxTarget, hmxTarget) && same(last.hmxSwap, hmxSwap)
                && same(last.hmxTrigger, hmxTrigger) && sameField) {
            last.text = last.text + text;
            return;
        }
        final Run run = new Run();
        run.col = col;
        run.text = text;
        run.style = style;
        run.href = href;
        run.css = css;
        run.isHmx = isHmx;
        run.hmxTarget = hmxTarget;
        run.hmxSwap = hmxSwap;
        run.hmxTrigger = hmxTrigger;
        run.field = field;
        run.fieldOffset = offset;
        runs.add(run);
    }
```

- [ ] **Step 4: Run tests to verify they pass**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserFormTest
```
Expected: `PASS`.

- [ ] **Step 5: Commit**

```bash
git add WM/src/jx/browser/HtmlDocument.java WM/test/jx/browser/BrowserFormTest.java
git commit -m "browser: lay out form fields with inline run offsets"
```

---

### Task 4: Add POST request support in `ResourceFetcher`

**Files:**
- Modify: `WM/src/jx/browser/ResourceFetcher.java`
- Test: `WM/test/jx/browser/BrowserRequestTest.java`

**Interfaces:**
- Produces: `ResourceFetcher.fetch(Naming, String, String, BrowserWindow, int, boolean, String method, String contentType, String body) -> Response` (existing 6-arg overload delegates with GET).
- Produces: `ResourceFetcher.requestHeaders(String method, String host, int port, String path, String accept, boolean secure, String contentType, String body) -> String`.
- Produces: `ResourceFetcher.switchesToGet(int status, String method) -> boolean`.

- [ ] **Step 1: Add failing request tests**

Replace `BrowserRequestTest.java` with:

```java
package jx.browser;

public class BrowserRequestTest {
    public static void main(String[] args) {
        testRequestHeadersUseBrowserUserAgent();
        testPostRequestHeaders();
        testRedirectMethodSwitch();
        System.out.println("PASS");
    }

    private static void testRequestHeadersUseBrowserUserAgent() {
        String request = ResourceFetcher.requestHeaders(
            "example.com", 80, "/index.html", "text/html", false);
        check(request.startsWith("GET /index.html HTTP/1.0\r\n"), "request line");
        check(request.contains("\r\nHost: example.com\r\n"), "default port omitted from Host");
        check(request.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "configured user agent");
        check(request.contains("Mozilla/5.0"), "user agent looks like a browser");
        check(request.contains("\r\nAccept: text/html\r\n"), "accept header");
        check(request.endsWith("\r\nConnection: close\r\n\r\n"), "connection close");
        check(!request.contains("Content-Type"), "GET has no content type");
        check(!request.contains("Content-Length"), "GET has no content length");

        String defaultPort = ResourceFetcher.requestHeaders(
            "example.com", 80, "/image.png", "*/*", true);
        check(defaultPort.contains("\r\nHost: example.com:80\r\n"),
            "non-default port included in Host");
        check(defaultPort.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "image request uses same user agent");
    }

    private static void testPostRequestHeaders() {
        String post = ResourceFetcher.requestHeaders("POST", "example.com", 80, "/submit",
            "text/html", false, "application/x-www-form-urlencoded", "q=a+b");
        check(post.startsWith("POST /submit HTTP/1.0\r\n"), "POST request line");
        check(post.contains("\r\nHost: example.com\r\n"), "POST Host header");
        check(post.contains("\r\nContent-Type: application/x-www-form-urlencoded\r\n"),
            "POST content type");
        check(post.contains("\r\nContent-Length: 5\r\n"), "POST content length");
        check(post.contains("\r\nUser-Agent: " + ResourceFetcher.USER_AGENT + "\r\n"),
            "POST user agent");
        check(post.endsWith("Connection: close\r\n\r\n"), "POST connection close");

        String empty = ResourceFetcher.requestHeaders("POST", "example.com", 8080, "/empty",
            "*/*", false, "application/x-www-form-urlencoded", "");
        check(empty.contains("\r\nHost: example.com:8080\r\n"), "POST custom port");
        check(empty.contains("\r\nContent-Length: 0\r\n"), "empty POST still has length");
    }

    private static void testRedirectMethodSwitch() {
        check(ResourceFetcher.switchesToGet(303, "POST"), "303 switches POST to GET");
        check(ResourceFetcher.switchesToGet(302, "POST"), "302 switches POST to GET");
        check(ResourceFetcher.switchesToGet(301, "POST"), "301 switches POST to GET");
        check(!ResourceFetcher.switchesToGet(307, "POST"), "307 keeps POST");
        check(!ResourceFetcher.switchesToGet(308, "POST"), "308 keeps POST");
        check(!ResourceFetcher.switchesToGet(302, "GET"), "GET stays GET");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserRequestTest.java
```
Expected: `javac` fails on missing `requestHeaders(String,String,int,String,String,boolean,String,String)` and `switchesToGet`.

- [ ] **Step 3: Implement POST fetch, headers, and redirect switching**

In `ResourceFetcher.java`, replace the start of `fetch(...)` with a delegating overload and a method carrying method/type/body:

```java
    static Response fetch(Naming naming, String url, String accept, BrowserWindow window,
            int generation, boolean reportStatus) throws Exception {
        return fetch(naming, url, accept, window, generation, reportStatus, "GET", null, null);
    }

    static Response fetch(Naming naming, String url, String accept, BrowserWindow window,
            int generation, boolean reportStatus, String method, String contentType, String body)
            throws Exception {
```

Inside that method, after `String current = url;` add:
```java
        String currentMethod = method;
        String currentType = contentType;
        String currentBody = body;
```

Replace the `request(...)` call with:
```java
            final Receiver receiver = request(naming, address, host, port, Url.path(current), accept,
                secure, window, generation, reportStatus, currentMethod, currentType, currentBody);
```

After the check `if (!Url.isHttp(current)) { throw ... }` inside the redirect block, add before `continue;`:
```java
                if (switchesToGet(status, currentMethod)) {
                    currentMethod = "GET";
                    currentType = null;
                    currentBody = null;
                }
```

Add after `static Response fetch(...)` overload block, before `// ---------------------------------------------------------------- file:`:
```java
    static boolean switchesToGet(int status, String method) {
        return status == 303
            || ((status == 301 || status == 302) && "POST".equals(method));
    }
```

Replace `request(...)` with:
```java
    private static Receiver request(Naming naming, IPAddress address, String host, int port,
            String path, String accept, boolean secure, BrowserWindow window, int generation,
            boolean reportStatus, String method, String contentType, String body) throws Exception {
        final Socket socket = new Socket(address.toString(), port);
        final String headers = requestHeaders(method, host, port, path, accept, secure,
            contentType, body);
        final byte[] payload = toBytes(body != null ? headers + body : headers);
        final Clock clock = (Clock) naming.lookup("Clock");
        final CPUManager cpu0 = (CPUManager) naming.lookup("CPUManager");
        final Receiver receiver;
        if (secure) {
            if (reportStatus) {
                window.status(generation, "Secure connection to " + host + " (TLS 1.3) ...");
            }
            final TlsClient tls = new TlsClient(socket.getInputStream(), socket.getOutputStream(),
                host, seed(clock, cpu0));
            receiver = new Receiver(tls, payload);
        } else {
            final OutputStream out = socket.getOutputStream();
            out.write(payload);
            out.flush();
            if (reportStatus) {
                window.status(generation, "Waiting for " + host + ":" + port + " ...");
            }
            receiver = new Receiver(socket.getInputStream());
        }
        new Thread(receiver, "Browser-Receiver").start();
```

Replace `requestHeaders(host, port, path, accept, secure)` with two overloads:
```java
    static String requestHeaders(String host, int port, String path, String accept, boolean secure) {
        return requestHeaders("GET", host, port, path, accept, secure, null, null);
    }

    static String requestHeaders(String method, String host, int port, String path, String accept,
            boolean secure, String contentType, String body) {
        final StringBuffer b = new StringBuffer();
        b.append(method).append(' ').append(path).append(" HTTP/1.0\r\n");
        b.append("Host: ").append(host);
        if (port != (secure ? 443 : 80)) {
            b.append(':').append(port);
        }
        b.append("\r\n");
        b.append("User-Agent: ").append(USER_AGENT).append("\r\n");
        b.append("Accept: ").append(accept).append("\r\n");
        if (contentType != null) {
            b.append("Content-Type: ").append(contentType).append("\r\n");
        }
        if (body != null) {
            b.append("Content-Length: ").append(body.length()).append("\r\n");
        }
        b.append("Connection: close\r\n\r\n");
        return b.toString();
    }
```
Keep the existing `requestHeaders` javadoc replaced/updated as needed; keep `USER_AGENT` unchanged.

- [ ] **Step 4: Run tests to verify they pass**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserRequestTest
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserFormTest
```
Expected: both print `PASS`.

- [ ] **Step 5: Commit**

```bash
git add WM/src/jx/browser/ResourceFetcher.java WM/test/jx/browser/BrowserRequestTest.java
git commit -m "browser: support POST requests with form bodies"
```

---

### Task 5: Carry POST body through `PageLoader`

**Files:**
- Modify: `WM/src/jx/browser/PageLoader.java`

**Interfaces:**
- Consumes: `ResourceFetcher.fetch(..., "POST", "application/x-www-form-urlencoded", body)`.
- Produces: `PageLoader(BrowserWindow, String url, int generation, String postBody)` constructor; `postBody == null` means ordinary GET.

- [ ] **Step 1: Wire POST body through `PageLoader`**

In `PageLoader.java`, add field after `private final String hmxSwap;`:
```java
    private final String postBody;
```

Replace constructors with:
```java
    PageLoader(BrowserWindow window, String url, int generation) {
        this(window, url, generation, null, null, null);
    }

    PageLoader(BrowserWindow window, String url, int generation, String postBody) {
        this(window, url, generation, null, null, postBody);
    }

    PageLoader(BrowserWindow window, String url, int generation, String hmxTarget, String hmxSwap) {
        this(window, url, generation, hmxTarget, hmxSwap, null);
    }

    private PageLoader(BrowserWindow window, String url, int generation, String hmxTarget,
            String hmxSwap, String postBody) {
        this.window = window;
        this.url = url;
        this.generation = generation;
        this.hmxTarget = hmxTarget;
        this.hmxSwap = hmxSwap;
        this.postBody = postBody;
    }
```

At the start of `loadFile(Page page)` add:
```java
        if (postBody != null) {
            return HtmlDocument.message("Not supported",
                "This browser cannot send a form with POST to " + page.url);
        }
```

In `loadHttp`, replace the `ResourceFetcher.fetch(...)` call with:
```java
            final ResourceFetcher.Response response = postBody != null
                ? ResourceFetcher.fetch(naming, page.url, ACCEPT_PAGE, window, generation, true,
                    "POST", "application/x-www-form-urlencoded", postBody)
                : ResourceFetcher.fetch(naming, page.url, ACCEPT_PAGE, window, generation, true);
```

- [ ] **Step 2: Compile and run existing tests**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserFormTest
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserRequestTest
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserImageTest
```
Expected: `BUILD SUCCESSFUL`, each test prints `PASS`.

- [ ] **Step 3: Commit**

```bash
git add WM/src/jx/browser/PageLoader.java
git commit -m "browser: load pages with an optional POST body"
```

---

### Task 6: Interactive forms in `BrowserWindow`

**Files:**
- Modify: `WM/src/jx/browser/BrowserWindow.java`
- Test: compile + existing host tests (`BrowserFormTest`, `BrowserRequestTest`, `BrowserImageTest`)

**Interfaces:**
- Consumes: `Form`, `FormField`, `HtmlDocument.FIELD`, `Run.field`, `Run.fieldOffset`, `PageLoader(window, url, generation, body)`.
- Produces: inline field rendering, focus/editing/Tab/Enter handling, click/hit-testing for fields and submit buttons, and GET/POST form submission from the window.

- [ ] **Step 1: Add form state, focus helpers, and clearing hooks**

In `BrowserWindow.java`, after the address editing fields (`private boolean selectAll;`) add:
```java
    private FormField focusedField;
    private int fieldCursor;
```

In the mouse fields section after `private int hoverButtonX, ...;` add:
```java
    private FormField hitField;
    private int hitFieldPos;
    private FormField hitSubmit;
    private FormField hoverSubmit;
    private FormField pressedSubmit;
```

Add after `void start()`:
```java
    private void blurField() {
        focusedField = null;
        fieldCursor = 0;
    }
```

In `open(String url, boolean addToHistory)` after `selectAll = false;` add:
```java
        blurField();
        pressedSubmit = null;
```

In `startEditing()` add `blurField();` at the start:
```java
    private void startEditing() {
        blurField();
        editing = true;
        selectAll = true;
        address = current;
        cursor = address.length();
    }
```

In `handleMessage` `case MSG_LOADED:` after `document = page.document;` add:
```java
                blurField();
```

In `handleHtmxLoaded`, add `blurField();` in the `"body".equals(target)` branch before `document = incoming;`, and in the `target.startsWith("#")` success branch before the first `replaceRange` call.

- [ ] **Step 2: Add GET/POST submission methods**

Add after `follow(...)` methods and before `// ---------------------------------------------------------------- htmx`:

```java
    private void submitForm(Form form, FormField submit) {
        if (form == null) {
            return;
        }
        if (form.isPost()) {
            final String url = form.targetUrl(current);
            if (!Url.isHttp(url)) {
                status = "Cannot submit to " + url + ": only http:// and https://";
                redrawStatus();
                return;
            }
            openPost(url, form.encode(submit));
        } else {
            open(form.getUrl(current, submit), true);
        }
    }

    private void openPost(String url, String body) {
        if (current != null && !current.equals(url)) {
            history.add(current);
        }
        current = url;
        address = url;
        cursor = address.length();
        editing = false;
        selectAll = false;
        blurField();
        pressedSubmit = null;
        generation++;
        status = "Loading " + url + " ...";
        redrawToolbar();
        redrawStatus();
        new PageLoader(this, url, generation, body).start();
    }
```

- [ ] **Step 3: Add field focus, editing, and keyboard routing**

Add before `// ---------------------------------------------------------------- keys`:

```java
    private void focusField(FormField field, int displayPos) {
        focusedField = field;
        int c = displayPos - 1;
        if (c < 0) {
            c = 0;
        }
        if (c > field.value.length()) {
            c = field.value.length();
        }
        fieldCursor = c;
        editing = false;
        selectAll = false;
        redrawPage();
    }

    private void focusNextField(boolean forward) {
        final ArrayList items = document.getItems();
        final ArrayList fields = new ArrayList();
        int currentIndex = -1;
        for (int i = 0; i < items.size(); i++) {
            final FormField f = ((HtmlDocument.Item) items.get(i)).field;
            if (f != null && f.kind == FormField.TEXT) {
                if (f == focusedField) {
                    currentIndex = fields.size();
                }
                fields.add(f);
            }
        }
        if (fields.isEmpty()) {
            if (focusedField == null) {
                startEditing();
                redrawToolbar();
            } else {
                blurField();
                redrawPage();
            }
            return;
        }
        int next;
        if (currentIndex < 0) {
            next = forward ? 0 : fields.size() - 1;
        } else {
            next = (currentIndex + (forward ? 1 : fields.size() - 1)) % fields.size();
        }
        focusedField = (FormField) fields.get(next);
        fieldCursor = focusedField.value.length();
        editing = false;
        selectAll = false;
        redrawPage();
    }

    private void fieldChanged() {
        document.invalidateLayout();
        relayout();
        redrawPage();
    }

    private void editFieldKey(int k) {
        if (focusedField == null) {
            return;
        }
        final FormField f = focusedField;
        final String v = f.value;
        switch (k) {
            case Keycode.VK_ENTER:
                submitForm(f.form, null);
                return;
            case Keycode.VK_ESCAPE:
                blurField();
                redrawPage();
                return;
            case Keycode.VK_BACKSPACE:
                if (fieldCursor > 0) {
                    f.value = v.substring(0, fieldCursor - 1) + v.substring(fieldCursor);
                    fieldCursor--;
                    fieldChanged();
                }
                return;
            case Keycode.VK_DELETE:
                if (fieldCursor < v.length()) {
                    f.value = v.substring(0, fieldCursor) + v.substring(fieldCursor + 1);
                    fieldChanged();
                }
                return;
            case Keycode.VK_LEFT_ARROW:
                if (fieldCursor > 0) {
                    fieldCursor--;
                    redrawPage();
                }
                return;
            case Keycode.VK_RIGHT_ARROW:
                if (fieldCursor < v.length()) {
                    fieldCursor++;
                    redrawPage();
                }
                return;
            case Keycode.VK_HOME:
                fieldCursor = 0;
                redrawPage();
                return;
            case Keycode.VK_END:
                fieldCursor = v.length();
                redrawPage();
                return;
            default:
                if (k >= ' ' && k != 0x7f && k < 256 && v.length() < 1000) {
                    f.value = v.substring(0, fieldCursor) + (char) k + v.substring(fieldCursor);
                    fieldCursor++;
                    fieldChanged();
                }
                return;
        }
    }
```

Replace `keyDown` with:
```java
    @Override
    public void keyDown(Keycode key, Keycode raw, Qualifiers qualifiers) {
        final int k = key.value;
        final boolean shift = qualifiers != null
            && (qualifiers.value & Qualifiers.SHIFT) != 0;
        if (editing) {
            editKey(k);
            return;
        }
        if (focusedField != null) {
            if (k == Keycode.VK_TAB) {
                focusNextField(!shift);
                return;
            }
            editFieldKey(k);
            return;
        }
        switch (k) {
            case Keycode.VK_UP_ARROW:
                scrollTo(scrollY - LINE_H);
                break;
            case Keycode.VK_DOWN_ARROW:
                scrollTo(scrollY + LINE_H);
                break;
            case Keycode.VK_PAGE_UP:
                scrollTo(scrollY - viewportHeight());
                break;
            case Keycode.VK_PAGE_DOWN:
            case Keycode.VK_SPACE:
                scrollTo(scrollY + viewportHeight());
                break;
            case Keycode.VK_HOME:
                scrollTo(0);
                break;
            case Keycode.VK_END:
                scrollTo(maxScroll());
                break;
            case Keycode.VK_BACKSPACE:
            case Keycode.VK_LEFT_ARROW:
                back();
                break;
            case Keycode.VK_TAB:
                focusNextField(!shift);
                break;
            case Keycode.VK_ESCAPE:
                startEditing();
                redrawToolbar();
                break;
            default:
                // Typing starts a new address
                if (k > ' ' && k != 0x7f && k < 256) {
                    startEditing();
                    editKey(k);
                }
                break;
        }
    }
```

- [ ] **Step 4: Wire hit-testing and mouse handling for fields/submit buttons**

Add `pressedSubmit = null;` alongside `pressedLink = null;` at the start of `mouseDown`.

In `mouseDown`, at the top of `if (y < TOOLBAR_H) {` add `blurField();`. After `if (editing) { stopEditing(false); }` add `blurField();`. Replace the content branch's `pressedLink = linkAt(x, y);` with:
```java
            final String link = linkAt(x, y);
            final FormField field = hitField;
            final int fieldPos = hitFieldPos;
            final FormField submit = hitSubmit;
            if (field != null) {
                focusField(field, fieldPos);
                return;
            }
            if (submit != null) {
                pressedSubmit = submit;
                return;
            }
            pressedLink = link;
```

In `mouseUp`, after the `if (pressedButton >= 0) { ... return; }` block and before `final String link = pressedLink;`, add:
```java
        if (pressedSubmit != null) {
            final FormField f = pressedSubmit;
            pressedSubmit = null;
            linkAt(pos.m_nX, pos.m_nY);
            hoverSubmit = hitSubmit;
            if (hitSubmit == f) {
                submitForm(f.form, f);
            }
            return;
        }
```

Replace `mouseMoved` link hover block with:
```java
        final String link = linkAt(pos.m_nX, pos.m_nY);
        final FormField submit = hitSubmit;
        if (!same(link, hoverLink) || submit != hoverSubmit) {
            hoverLink = link;
            hoverSubmit = submit;
            redrawPage();
            redrawStatus();
        }
```

Replace `linkAt(int x, int y)` with:
```java
    private String linkAt(int x, int y) {
        hoverIsHmx = false;
        hoverHmxTarget = null;
        hoverHmxSwap = null;
        hoverIsButton = false;
        hitField = null;
        hitFieldPos = 0;
        hitSubmit = null;
        if (y < contentTop() || y >= contentBottom() || x >= scrollX() || x < MARGIN) {
            return null;
        }
        final int index = lineAt(y);
        if (index < 0) {
            return null;
        }
        final HtmlDocument.Line line = lines[index];
        if (line.image != null) {
            final int top = contentTop() + lineTops[index] - scrollY;
            if (line.href != null && x >= MARGIN && x < MARGIN + line.width
                    && y >= top && y < top + line.height) {
                hoverIsHmx = line.isHmx;
                hoverHmxTarget = line.hmxTarget;
                hoverHmxSwap = line.hmxSwap;
                return line.href;
            }
            return null;
        }
        final int col = (x - MARGIN) / CHAR_W;
        final HtmlDocument.Run[] runs = line.runs;
        for (HtmlDocument.Run run : runs) {
            if (!(col >= run.col && col < run.col + run.text.length())) {
                continue;
            }
            if (run.isHmx && run.href != null) {
                hoverIsHmx = true;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                hoverIsButton = (run.style & HtmlDocument.BUTTON) != 0;
                return run.href;
            }
            if (run.field != null && run.field.kind == FormField.TEXT) {
                hitField = run.field;
                hitFieldPos = run.fieldOffset + (col - run.col);
                return null;
            }
            if (run.field != null && run.field.kind == FormField.SUBMIT) {
                hoverIsButton = true;
                hitSubmit = run.field;
                return null;
            }
            if ((run.style & HtmlDocument.BUTTON) != 0) {
                hoverIsButton = true;
                hoverIsHmx = run.isHmx;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                return run.href;
            }
            if (run.href != null) {
                hoverIsHmx = run.isHmx;
                hoverHmxTarget = run.hmxTarget;
                hoverHmxSwap = run.hmxSwap;
                return run.href;
            }
        }
        return null;
    }
```

- [ ] **Step 5: Paint focused/unfocused text fields and submit hover**

In `drawRun`, after `final String s = visible(run.text);` and before `// --- Real button rendering ---`, insert:
```java
        if ((style & HtmlDocument.FIELD) != 0 && run.field != null) {
            final boolean focused = run.field == focusedField;
            final int fw = s.length() * CHAR_W;
            if (focused) {
                fill(x, y, fw, LINE_H, ACCENT);
                text(x, y + 1, s, 255, 255, 255, 38, 117, 191);
                final int pos = fieldCursor + 1;
                final int local = pos - run.fieldOffset;
                if (local >= 0 && local <= run.text.length()) {
                    fill(x + local * CHAR_W, y + 1, 1, CHAR_H, WHITE);
                }
            } else {
                text(x, y + 1, s, 0, 0, 0, 255, 255, 255);
                fill(x, y + CHAR_H, fw, 1, BORDER);
            }
            return;
        }
```

In the `BUTTON` branch, replace:
```java
            final boolean hover = hoverIsButton && run.href != null && run.href.equals(hoverLink);
```
with:
```java
            final boolean hover = hoverIsButton
                && ((run.field != null && run.field == hoverSubmit)
                    || (run.href != null && run.href.equals(hoverLink)));
```

- [ ] **Step 6: Compile and run all browser tests**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserFormTest
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserRequestTest
java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  jx.browser.BrowserImageTest
```
Expected: `BUILD SUCCESSFUL`, and all three tests print `PASS`.

- [ ] **Step 7: Commit**

```bash
git add WM/src/jx/browser/BrowserWindow.java
git commit -m "browser: interactive text inputs and form submission"
```

---

### Task 7: Final verification

**Files:**
- Verify only: working tree source/test/spec/plan files.

- [ ] **Step 1: Run the complete browser build and test suite**

Run:
```bash
(cd WM && ant -q compile)
javac -nowarn -cp WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
  -d WM/build/test/classes WM/test/jx/browser/BrowserFormTest.java WM/test/jx/browser/BrowserRequestTest.java WM/test/jx/browser/BrowserImageTest.java
for t in BrowserFormTest BrowserRequestTest BrowserImageTest; do
  java -cp WM/build/test/classes:WM/build/classes:ifOS/build/classes:NET/build/classes:APP/build/classes:HCI/build/classes:GUI/build/classes \
    jx.browser.$t || exit 1
done
```
Expected: `BUILD SUCCESSFUL`, then `PASS` printed three times.

- [ ] **Step 2: Check the final diff and unrelated jars**

Run:
```bash
git status --short
git diff --stat HEAD -- WM/src/jx/browser WM/test/jx/browser docs/superpowers
```
Expected: no accidental changes outside the planned browser files; pre-existing modified jars (`APP/dist/testOS.jar`, `FS/dist/testFS.jar`, `WM/dist/JavaWM.jar`, `assets/dist/assets.jar`, `ifOS/dist/ifOS.jar`) remain uncommitted.
