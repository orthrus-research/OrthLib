package dev.orthlib.storage;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * Synthetic dictionaries in the zstd dictionary format: magic, id, fixed entropy tables, then plain content. A group
 * adds only a dictionary that parses as a zstd dictionary (section 7), and codec 1 uses only the dictionary's tail as
 * a preset, so this is enough for the engine's tests; real dictionaries are trained by a tool.
 */
final class TestDictionaries {
    /**
     * Valid entropy tables and repeat offsets (1, 4 and 8): the Huffman table, then the offset, match length and
     * literal length tables, of the decodecorpus dictionary in the zstd package's test resources.
     */
    private static final byte[] TABLES = HexFormat.of().parseHex(
            "0c1010df0000989999592fb51653d368341a8d46a3d1344dd3b4d61ea44081828282828282828282c2868282828282828282"
            + "8282828282828242a15028140a8542a15028148a89a22893524a1fe4408783838383838383838383838383838383c3e17038"
            + "1c0e87c3e1388ee338f7010000000400000008000000");

    private TestDictionaries() {
    }

    static Dictionary small() {
        return of(40_001, "test dictionary content ", 4096);
    }

    static Dictionary of(int id, String text, int length) {
        int content = 8 + TABLES.length;
        if (length < content + 8) {
            throw new IllegalArgumentException("a test dictionary needs at least " + (content + 8) + " bytes");
        }
        byte[] b = new byte[length];
        byte[] t = text.getBytes(StandardCharsets.US_ASCII);
        for (int i = content; i < length; i++) {
            b[i] = t[i % t.length];
        }
        Le.i32(b, 0, Dictionary.MAGIC);
        Le.i32(b, 4, id);
        System.arraycopy(TABLES, 0, b, 8, TABLES.length);
        return Dictionary.of(b);
    }
}
