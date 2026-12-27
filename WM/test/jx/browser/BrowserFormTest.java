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
