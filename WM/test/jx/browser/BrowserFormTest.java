package jx.browser;

import java.util.ArrayList;

public class BrowserFormTest {
    public static void main(String[] args) {
        testUrlEncoding();
        testGetTargetAndQueryMerge();
        testSubmissionFields();
        testFormParsing();
        testFormNestingAndScope();
        testNonTextControlsStayStatic();
        testFieldLayout();
        testFieldWrappingOffsets();
        testSubmitButtonLayout();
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
