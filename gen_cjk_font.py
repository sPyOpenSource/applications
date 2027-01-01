#!/usr/bin/env python3
"""Generate CJK bitmap data for the default.fon font file.

Font format: each glyph is 9 wide x 14 tall, 1 byte per pixel (nonzero = on).
Extended glyphs are appended sequentially after the existing 256 glyphs.
Each glyph occupies 14*9 = 126 bytes.
"""

# 9 columns x 14 rows. Each string is one row (9 chars: '#' = on, '.' = off).
# Coordinates: x=0..8 (left to right), y=0..13 (top to bottom).

CJK_GLYPHS = [
    # (unicode_hex, character_name, rows)
    ("4E00", "CJK UNIFIED IDEOGRAPH-4E00 (one)", [
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("4E8C", "CJK UNIFIED IDEOGRAPH-4E8C (two)", [
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".#######.",
        ".........",
        ".........",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("4E09", "CJK UNIFIED IDEOGRAPH-4E09 (three)", [
        ".........",
        ".........",
        ".........",
        ".........",
        ".#######.",
        ".........",
        ".#######.",
        ".........",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("5341", "CJK UNIFIED IDEOGRAPH-5341 (ten)", [
        ".........",
        ".........",
        ".........",
        "....#....",
        "....#....",
        ".#######.",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("53E3", "CJK UNIFIED IDEOGRAPH-53E3 (mouth)", [
        ".........",
        ".........",
        ".#######.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#######.",
        ".........",
        ".........",
        ".........",
    ]),
    ("65E5", "CJK UNIFIED IDEOGRAPH-65E5 (sun/day)", [
        ".........",
        ".........",
        ".#######.",
        ".#.....#.",
        ".#.....#.",
        ".#######.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#.....#.",
        ".#######.",
        ".........",
        ".........",
        ".........",
    ]),
    ("4EBA", "CJK UNIFIED IDEOGRAPH-4EBA (person)", [
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#.....#.",
        "#.......#",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("5927", "CJK UNIFIED IDEOGRAPH-5927 (big)", [
        ".........",
        ".........",
        ".........",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#######.",
        ".#.....#.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("4E2D", "CJK UNIFIED IDEOGRAPH-4E2D (middle)", [
        ".........",
        ".........",
        ".#######.",
        "....#....",
        "....#....",
        ".#######.",
        "....#....",
        "....#....",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("4E0A", "CJK UNIFIED IDEOGRAPH-4E0A (up)", [
        ".........",
        ".........",
        "....#....",
        "...###...",
        "..#.#.#..",
        ".#...#.#.",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        ".........",
        ".........",
        ".........",
    ]),
    ("4E0B", "CJK UNIFIED IDEOGRAPH-4E0B (down)", [
        ".........",
        ".........",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        ".#...#.#.",
        "..#.#.#..",
        "...###...",
        "....#....",
        ".........",
        ".........",
        ".........",
    ]),
    ("5C0F", "CJK UNIFIED IDEOGRAPH-5C0F (small)", [
        ".........",
        ".........",
        ".........",
        ".........",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("5C71", "CJK UNIFIED IDEOGRAPH-5C71 (mountain)", [
        ".........",
        ".........",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#.....#.",
        "#.......#",
        "#.......#",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("7530", "CJK UNIFIED IDEOGRAPH-7530 (field)", [
        ".........",
        ".........",
        ".#######.",
        ".#.....#.",
        ".#.....#.",
        ".#######.",
        ".#.....#.",
        ".#.....#.",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("6C34", "CJK UNIFIED IDEOGRAPH-6C34 (water)", [
        ".........",
        ".........",
        ".........",
        "#.......#",
        ".#.....#.",
        "..#...#..",
        "...#.#...",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#.....#.",
        "#.......#",
        ".........",
        ".........",
    ]),
    ("706B", "CJK UNIFIED IDEOGRAPH-706B (fire)", [
        ".........",
        ".........",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#.....#.",
        "..#####..",
        "..#...#..",
        "..#.#.#..",
        "..#...#..",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("6728", "CJK UNIFIED IDEOGRAPH-6728 (tree)", [
        ".........",
        ".........",
        "....#....",
        "....#....",
        "....#....",
        "...###...",
        "..#.#.#..",
        ".#.....#.",
        "#.......#",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("5FC3", "CJK UNIFIED IDEOGRAPH-5FC3 (heart)", [
        ".........",
        ".........",
        ".#...#.#.",
        "..#.#.#..",
        "...#.#...",
        "....#....",
        "....#....",
        "...#.#...",
        "..#...#..",
        ".#.....#.",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
    ("91D1", "CJK UNIFIED IDEOGRAPH-91D1 (gold/metal)", [
        ".........",
        ".........",
        ".#######.",
        "#.......#",
        "#..#.#..#",
        "#..#.#..#",
        "#.......#",
        "#.......#",
        ".#######.",
        ".........",
        ".........",
        ".........",
        ".........",
        ".........",
    ]),
]


def rows_to_bytes(rows):
    """Convert 14 rows of 9 chars to 126 bytes."""
    b = bytearray()
    for row in rows:
        assert len(row) == 9, f"row must be 9 chars, got {len(row)}: {row!r}"
        for ch in row:
            b.append(0xFF if ch == '#' else 0x00)
    assert len(b) == 126
    return b


def generate_font_data():
    """Generate the extended font data to append to default.fon."""
    data = bytearray()
    mapping = []  # (unicode_int, name)
    for uni_hex, name, rows in CJK_GLYPHS:
        uni = int(uni_hex, 16)
        data.extend(rows_to_bytes(rows))
        mapping.append((uni, name))
    return data, mapping


def generate_java_mapping(mapping):
    """Generate Java code for the CJK glyph mapping."""
    lines = []
    lines.append("    /** Mapping from Unicode code point to extended glyph index. */")
    lines.append("    private static final int[] s_aiGlyphIndex = new int[65536];")
    lines.append("    private static final Glyph[] s_acGlyphsExt = new Glyph[%d];" % len(mapping))
    lines.append("")
    lines.append("    static {")
    lines.append("        // No extended glyphs by default")
    lines.append("        for (int i = 0; i < s_aiGlyphIndex.length; i++) {")
    lines.append("            s_aiGlyphIndex[i] = -1;")
    lines.append("        }")
    for idx, (uni, name) in enumerate(mapping):
        lines.append("        s_aiGlyphIndex[0x%04X] = %d;  // %s" % (uni, idx, name))
    lines.append("    }")
    return "\n".join(lines)


def main():
    data, mapping = generate_font_data()
    print("=== Extended font data: %d bytes (%d glyphs) ===" % (len(data), len(mapping)))
    print("Hex dump (first 256 bytes):")
    for i in range(0, min(256, len(data)), 16):
        chunk = data[i:i+16]
        hex_str = " ".join("%02X" % b for b in chunk)
        print("  %04X: %s" % (i, hex_str))
    print()
    print("=== Java mapping code ===")
    print(generate_java_mapping(mapping))
    print()
    print("To append to default.fon:")
    print("  cat cjk_glyphs.bin >> WM/src/jx/wm/default.fon")
    print("  (generated separately)")


if __name__ == "__main__":
    main()
