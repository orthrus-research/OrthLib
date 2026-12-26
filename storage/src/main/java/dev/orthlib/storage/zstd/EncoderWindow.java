package dev.orthlib.storage.zstd;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * What a frame's matches may refer to: the dictionary's content, then the input, in one array, so that a match may
 * start in the dictionary and run on into the input. A match finder reads it; nothing else writes it. The dictionary's
 * content stays in place from one frame to the next while the dictionary does not change. The array ends with
 * {@link #SLACK} zero bytes past the input, so that wide reads near the end stay in bounds.
 */
final class EncoderWindow {
    static final int SLACK = 16;

    byte[] bytes = new byte[0];
    /** The dictionary's content length: the input starts here. */
    int dictLength;
    /** The end of the input. */
    int end;
    @Nullable EncoderDictionary dictionary;
    private @Nullable EncoderDictionary loaded;

    void load(byte[] src, int offset, int length, @Nullable EncoderDictionary d) {
        int dl = d == null ? 0 : d.contentLength;
        int need = dl + length + SLACK;
        if (bytes.length < need) bytes = Arrays.copyOf(bytes, Math.max(need, bytes.length + (bytes.length >>> 1)));
        if (d != loaded) {
            if (d != null) System.arraycopy(d.content, 0, bytes, 0, dl);
            loaded = d;
        }
        dictionary = d;
        dictLength = dl;
        System.arraycopy(src, offset, bytes, dl, length);
        end = dl + length;
        Arrays.fill(bytes, end, end + SLACK, (byte) 0);
    }

    /** Lets the array go; the next load allocates one of its size and copies the dictionary in again. */
    void release() {
        bytes = new byte[0];
        loaded = null;
        dictionary = null;
        dictLength = 0;
        end = 0;
    }
}
