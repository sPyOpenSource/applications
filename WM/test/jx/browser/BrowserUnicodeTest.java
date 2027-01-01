package jx.browser;

import jx.wm.WFont;

public class BrowserUnicodeTest {
    public static void main(String[] args) throws Exception {
        testDecodeAscii();
        testDecodeLatin1Utf8();
        testDecodeCyrillicUtf8();
        testDecodeEuroUtf8();
        testDecodeSupplementaryUtf8();
        testDecodeNonUtf8FallsBackToBytes();
        testDecodeEntities();
        testDecodeEntitiesNumericUnicode();
        testCodePointToString();
        testVisibleKeepsLatin1();
        testVisiblePreservesBeyondLatin1();
        testBreakAfterCjk();
        testCollapseIdeographicSpace();
        testCjkFontMapping();
        System.out.println("PASS");
    }

    private static void testDecodeAscii() throws Exception {
        String s = ResourceFetcher.decode(bytes('h', 'e', 'l', 'l', 'o'), 0, 5);
        check("hello".equals(s), "decode ascii: " + s);
    }

    private static void testDecodeLatin1Utf8() throws Exception {
        // U+00E9 LATIN SMALL LETTER E WITH ACUTE, UTF-8: 0xC3 0xA9
        String s = ResourceFetcher.decode(bytes(195, 169), 0, 2);
        check("\u00e9".equals(s), "decode e-acute: " + escape(s));
    }

    private static void testDecodeCyrillicUtf8() throws Exception {
        // U+0416 CYRILLIC CAPITAL LETTER ZHE, UTF-8: 0xD0 0x96
        String s = ResourceFetcher.decode(bytes(208, 150), 0, 2);
        check("\u0416".equals(s), "decode ZHE: " + escape(s));
    }

    private static void testDecodeEuroUtf8() throws Exception {
        // U+20AC EURO SIGN, UTF-8: 0xE2 0x82 0xAC
        String s = ResourceFetcher.decode(bytes(226, 130, 172), 0, 3);
        check("\u20ac".equals(s), "decode euro: " + escape(s));
    }

    private static void testDecodeSupplementaryUtf8() throws Exception {
        // U+1F600 GRINNING FACE, UTF-8: 0xF0 0x9F 0x98 0x80 -> surrogate pair d83d de00
        String s = ResourceFetcher.decode(bytes(240, 159, 152, 128), 0, 4);
        check(s.length() == 2, "decode supplementary length: " + s.length());
        check(s.charAt(0) == 0xd83d && s.charAt(1) == 0xde00,
            "decode supplementary surrogates: " + escape(s));
    }

    private static void testDecodeNonUtf8FallsBackToBytes() throws Exception {
        // 0xC3 followed by '(' is not valid UTF-8 continuation; decodes as Latin-1 bytes
        String s = ResourceFetcher.decode(bytes(195, 40), 0, 2);
        check(s.length() == 2 && s.charAt(0) == 0xc3 && s.charAt(1) == '(',
            "decode non-utf8 fallback: " + escape(s));
    }

    private static void testDecodeEntities() throws Exception {
        check("&".equals(HtmlDocument.decodeEntities("&amp;")), "entity amp");
        check("<".equals(HtmlDocument.decodeEntities("&lt;")), "entity lt");
        check("A".equals(HtmlDocument.decodeEntities("&#65;")), "entity decimal A");
        check("plain".equals(HtmlDocument.decodeEntities("plain")), "no entities unchanged");
        check("a < b".equals(HtmlDocument.decodeEntities("a &lt; b")), "entity in text");
    }

    private static void testDecodeEntitiesNumericUnicode() throws Exception {
        check("\u0416".equals(HtmlDocument.decodeEntities("&#x416;")), "entity hex ZHE: "
            + escape(HtmlDocument.decodeEntities("&#x416;")));
        check("\u20ac".equals(HtmlDocument.decodeEntities("&#x20ac;")), "entity hex euro: "
            + escape(HtmlDocument.decodeEntities("&#x20ac;")));
        check("\u00e9".equals(HtmlDocument.decodeEntities("&#233;")), "entity decimal e-acute: "
            + escape(HtmlDocument.decodeEntities("&#233;")));
    }

    private static void testCodePointToString() throws Exception {
        check("A".equals(HtmlDocument.codePointToString(0x41)), "codePoint BMP");
        check("\u0416".equals(HtmlDocument.codePointToString(0x416)), "codePoint BMP unicode");
        String sup = HtmlDocument.codePointToString(0x1f600);
        check(sup.length() == 2 && sup.charAt(0) == 0xd83d && sup.charAt(1) == 0xde00,
            "codePoint supplementary: " + escape(sup));
    }

    private static void testVisibleKeepsLatin1() throws Exception {
        check("a\u00e9b".equals(BrowserWindow.visible("a\u00e9b")), "visible keeps Latin-1");
        check("abc".equals(BrowserWindow.visible("abc")), "visible ascii unchanged");
    }

    private static void testVisiblePreservesBeyondLatin1() throws Exception {
        // Non-Latin characters are preserved (no longer replaced with '?')
        // so the renderer can draw a visible fallback box for them.
        check("a\u0416b".equals(BrowserWindow.visible("a\u0416b")), "visible preserves Cyrillic");
        check("\u4e00\u4e01".equals(BrowserWindow.visible("\u4e00\u4e01")),
            "visible preserves CJK");
        check("a\u0416b".equals(BrowserWindow.visible("a\u0416b")),
            "visible preserves multiple beyond Latin-1");
        // Control characters still become spaces
        check("a b".equals(BrowserWindow.visible("a\nb")), "visible converts newline to space");
    }

    private static void testCjkFontMapping() throws Exception {
        // CJK code points have extended glyph mappings in WFont
        check(WFont.hasExtendedGlyph(0x4E00), "CJK one U+4E00 mapped");
        check(WFont.hasExtendedGlyph(0x4E8C), "CJK two U+4E8C mapped");
        check(WFont.hasExtendedGlyph(0x4E09), "CJK three U+4E09 mapped");
        check(WFont.hasExtendedGlyph(0x5341), "CJK ten U+5341 mapped");
        check(WFont.hasExtendedGlyph(0x53E3), "CJK mouth U+53E3 mapped");
        check(WFont.hasExtendedGlyph(0x65E5), "CJK sun U+65E5 mapped");
        check(WFont.hasExtendedGlyph(0x4EBA), "CJK person U+4EBA mapped");
        check(WFont.hasExtendedGlyph(0x4E2D), "CJK middle U+4E2D mapped");
        check(WFont.hasExtendedGlyph(0x5C71), "CJK mountain U+5C71 mapped");
        check(WFont.hasExtendedGlyph(0x91D1), "CJK gold U+91D1 mapped");
        // Latin-1 and unmapped code points are not extended glyphs
        check(!WFont.hasExtendedGlyph(0x0041), "Latin A not extended");
        check(!WFont.hasExtendedGlyph(0x00E9), "Latin e-acute not extended");
        check(!WFont.hasExtendedGlyph(0x4E01), "Unmapped CJK not extended");
    }

    private static void testBreakAfterCjk() throws Exception {
        check(HtmlDocument.isBreakAfter('\u4e00'), "break after CJK unified ideograph");
        check(HtmlDocument.isBreakAfter('\u9fff'), "break after CJK unified ideograph end");
        check(HtmlDocument.isBreakAfter('\u3400'), "break after CJK extension A");
        check(HtmlDocument.isBreakAfter('\u4dbf'), "break after CJK extension A end");
        check(HtmlDocument.isBreakAfter('\uac00'), "break after Hangul syllable");
        check(HtmlDocument.isBreakAfter('\u3042'), "break after Hiragana");
        check(HtmlDocument.isBreakAfter('\u30a2'), "break after Katakana");
        check(!HtmlDocument.isBreakAfter('a'), "no break after Latin");
        check(!HtmlDocument.isBreakAfter(' '), "no break after space");
        check(!HtmlDocument.isBreakAfter('\u00e9'), "no break after Latin-1 e-acute");
    }

    private static void testCollapseIdeographicSpace() throws Exception {
        // U+3000 IDEOGRAPHIC SPACE is treated as whitespace and collapsed
        check("abc".equals(HtmlDocument.collapse("\u3000abc\u3000")),
            "collapse ideographic space: " + escape(HtmlDocument.collapse("\u3000abc\u3000")));
        check("a b".equals(HtmlDocument.collapse("a\u3000\u3000b")),
            "collapse multiple ideographic spaces");
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int v = c;
            b.append("\\u");
            b.append(Character.forDigit((v >> 12) & 0xf, 16));
            b.append(Character.forDigit((v >> 8) & 0xf, 16));
            b.append(Character.forDigit((v >> 4) & 0xf, 16));
            b.append(Character.forDigit(v & 0xf, 16));
        }
        return b.toString();
    }
}
