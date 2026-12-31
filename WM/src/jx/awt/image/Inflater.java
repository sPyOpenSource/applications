package jx.awt.image;

/**
 * Decompresses a zlib stream (RFC 1950 and 1951), the compression of PNG files.
 *
 * The JX compiler makes wrong code for a local variable that changes by more than 127 (wide iinc).
 */
final class Inflater {

    private static final int MAX_BITS = 15;
    private static final int[] LENGTH_BASE = {3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
    private static final int[] LENGTH_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
        3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
    private static final int[] DISTANCE_BASE = {1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577};
    private static final int[] DISTANCE_BITS = {0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
    /** The lengths of the code for the code lengths come in this order */
    private static final int[] ORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    /** A canonical Huffman code: how many codes have each length, and the symbols in order */
    private static final class Code {
        final int[] count = new int[MAX_BITS + 1];
        final int[] symbol;

        Code(int[] lengths, int offset, int n) {
            symbol = new int[n];
            final int[] next = new int[MAX_BITS + 2];
            for (int i = 0; i < n; i++) {
                final int length = lengths[offset + i];
                count[length] = count[length] + 1;
            }
            count[0] = 0;
            for (int i = 1; i <= MAX_BITS; i++) {
                next[i + 1] = next[i] + count[i];
            }
            for (int i = 0; i < n; i++) {
                final int length = lengths[offset + i];
                if (length != 0) {
                    final int place = next[length];
                    symbol[place] = i;
                    next[length] = place + 1;
                }
            }
        }
    }

    private final byte[] in;
    private final int end;
    private final byte[] out;
    private int position;
    private int filled;
    private int bitBuffer;
    private int bitCount;

    private Inflater(byte[] in, int length, byte[] out) {
        this.in = in;
        this.end = length;
        this.out = out;
    }

    /** @param size the exact number of bytes that must come out */
    static byte[] inflate(byte[] in, int length, int size) {
        final Inflater inflater = new Inflater(in, length, new byte[size]);
        inflater.run();
        if (inflater.filled < size) {
            throw new Error("the image data is too short");
        }
        return inflater.out;
    }

    private void run() {
        final int method = bits(8);
        final int flags = bits(8);
        if ((method & 15) != 8 || (method * 256 + flags) % 31 != 0 || (flags & 32) != 0) {
            throw new Error("not a zlib stream");
        }
        boolean last;
        do {
            last = bits(1) == 1;
            switch (bits(2)) {
                case 0:
                    stored();
                    break;
                case 1:
                    fixed();
                    break;
                case 2:
                    dynamic();
                    break;
                default:
                    throw damaged();
            }
        } while (!last && filled < out.length);
    }

    private static Error damaged() {
        return new Error("the image data is damaged");
    }

    private int bits(int n) {
        while (bitCount < n) {
            if (position >= end) {
                throw damaged();
            }
            final int next = in[position] & 0xFF;
            position = position + 1;
            bitBuffer = bitBuffer | next << bitCount;
            bitCount = bitCount + 8;
        }
        final int value = bitBuffer & ((1 << n) - 1);
        bitBuffer = bitBuffer >>> n;
        bitCount = bitCount - n;
        return value;
    }

    private int symbol(Code code) {
        int value = 0;
        int first = 0;
        int index = 0;
        for (int i = 1; i <= MAX_BITS; i++) {
            value |= bits(1);
            final int count = code.count[i];
            if (value - count < first) {
                return code.symbol[index + value - first];
            }
            index += count;
            first = (first + count) << 1;
            value <<= 1;
        }
        throw damaged();
    }

    private void put(int value) {
        if (filled >= out.length) {
            throw damaged();
        }
        out[filled] = (byte) value;
        filled = filled + 1;
    }

    private void stored() {
        bitBuffer = 0; // the rest of the byte
        bitCount = 0;
        final int length = bits(16);
        if ((length ^ 0xFFFF) != bits(16)) {
            throw damaged();
        }
        for (int i = 0; i < length; i++) {
            put(bits(8));
        }
    }

    private void fixed() {
        final int[] lengths = new int[288 + 30];
        for (int i = 0; i < lengths.length; i++) {
            lengths[i] = i < 144 ? 8 : i < 256 ? 9 : i < 280 ? 7 : i < 288 ? 8 : 5;
        }
        codes(new Code(lengths, 0, 288), new Code(lengths, 288, 30));
    }

    private void dynamic() {
        final int literals = bits(5) + 257;
        final int distances = bits(5) + 1;
        final int n = bits(4) + 4;
        final int[] lengths = new int[320];
        for (int i = 0; i < n; i++) {
            lengths[ORDER[i]] = bits(3);
        }
        final Code code = new Code(lengths, 0, 19);
        for (int i = 0; i < 19; i++) {
            lengths[i] = 0;
        }
        int i = 0;
        while (i < literals + distances) {
            final int symbol = symbol(code);
            if (symbol < 16) {
                lengths[i] = symbol;
                i++;
                continue;
            }
            int value = 0;
            int repeat;
            switch (symbol) {
                case 16:
                    if (i == 0) {
                        throw damaged();
                    }   value = lengths[i - 1];
                    repeat = 3 + bits(2);
                    break;
                case 17:
                    repeat = 3 + bits(3);
                    break;
                default:
                    repeat = 11 + bits(7);
                    break;
            }
            if (i + repeat > literals + distances) {
                throw damaged();
            }
            final int stop = i + repeat;
            while (i < stop) {
                lengths[i] = value;
                i++;
            }
        }
        codes(new Code(lengths, 0, literals), new Code(lengths, literals, distances));
    }

    private void codes(Code literals, Code distances) {
        while (true) {
            final int symbol = symbol(literals);
            if (symbol < 256) {
                put(symbol);
                continue;
            }
            if (symbol == 256) {
                return;
            }
            final int l = symbol - 257;
            if (l >= LENGTH_BASE.length) {
                throw damaged();
            }
            final int length = LENGTH_BASE[l] + bits(LENGTH_BITS[l]);
            final int d = symbol(distances);
            if (d >= DISTANCE_BASE.length) {
                throw damaged();
            }
            final int distance = DISTANCE_BASE[d] + bits(DISTANCE_BITS[d]);
            if (distance > filled) {
                throw damaged();
            }
            for (int i = 0; i < length; i++) {
                put(out[filled - distance]);
            }
        }
    }
}
