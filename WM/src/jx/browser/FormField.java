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
