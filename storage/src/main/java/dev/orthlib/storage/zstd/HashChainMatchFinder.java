// Parts of this file are ported from Zstandard 1.6.0 (lib/compress/zstd_lazy.c),
// Copyright (c) Meta Platforms, Inc. and affiliates, under its BSD licence: see NOTICE.

package dev.orthlib.storage.zstd;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * Match finding by hash chains with greedy or lazy evaluation, the scheme of zstd's {@code greedy}, {@code lazy} and
 * {@code lazy2} strategies (lib/compress/zstd_lazy.c): at each position the first repeat offset is tried,
 * then up to {@code attempts} earlier positions with the same four-byte hash, the record's own first and the
 * dictionary's after. With a depth of 1 or 2 a match is kept only if no better one starts one or two bytes later,
 * priced with zstd's gain rules. A dictionary's content is indexed once, in its {@link EncoderDictionary}, so a frame
 * costs nothing per dictionary byte.
 *
 * <p>The record's chains hold {@code generation + (position - dictLength)} in their heads, so entries of earlier
 * frames read as older than a frame's first position and the head table never needs clearing between frames.
 */
final class HashChainMatchFinder implements MatchFinder {
    static final int MIN_MATCH = 4;
    private static final int HASH_LOG = EncoderDictionary.HASH_LOG;
    private static final int MAX_CHAIN_LOG = 17;
    /** How fast the search skips ahead through input it finds no match in (zstd's {@code kSearchStrength}). */
    private static final int SKIP_STRENGTH = 8;

    private final int depth;
    private final int attempts;
    private final int niceLength;

    private final int[] head = new int[1 << HASH_LOG];
    private int[] chain = new int[0];
    private int chainMask;
    /** Package-private so that a test can bring the wrap of {@link #endFrame} near. */
    int generation = 1;
    private int nextToUpdate;

    /** The offset of the match the last {@link #search} found. */
    private int foundOffset;

    /**
     * A finder that looks {@code depth} bytes ahead (0 greedy, 1 lazy, 2 lazy2), searches {@code attempts} chain
     * entries at each position, and stops at the first match of {@code niceLength} bytes.
     */
    HashChainMatchFinder(int depth, int attempts, int niceLength) {
        if (depth < 0 || depth > 2) throw new IllegalArgumentException("depth " + depth);
        this.depth = depth;
        this.attempts = attempts;
        this.niceLength = niceLength;
    }

    static int hash4(int v) {
        return (v * 0x9E3779B1) >>> (32 - HASH_LOG);
    }

    @Override
    public void startFrame(EncoderWindow window) {
        nextToUpdate = window.dictLength;
        int length = window.end - window.dictLength;
        int chainLog = Math.min(MAX_CHAIN_LOG, Math.max(10, 32 - Integer.numberOfLeadingZeros(Math.max(1, length - 1))));
        if (chain.length < 1 << chainLog) chain = new int[1 << chainLog];
        chainMask = (1 << chainLog) - 1;
    }

    @Override
    public void endFrame(EncoderWindow window) {
        // Inputs are at most ZstdEncoder.MAX_INPUT (2^27) bytes, so the generation stays at most 2^30 + 2^27 + 1 and
        // never wraps. A frame's heads (generation + position) may, and still read right: the subtraction wraps too.
        if (generation > (1 << 30)) {
            Arrays.fill(head, 0);
            generation = 1;
        } else {
            generation += window.end - window.dictLength + 1;
        }
    }

    @Override
    public void parse(EncoderWindow window, int blockStart, int blockEnd, SequenceStore store) {
        byte[] w = window.bytes;
        @Nullable EncoderDictionary d = window.dictionary;
        int dl = window.dictLength;
        int be = blockEnd;
        int ip = blockStart;
        int anchor = blockStart;
        int ilimit = be - 8;
        int depth = this.depth;
        while (ip < ilimit) {
            int matchLength = 0;
            int offset = 0;
            int start = ip + 1;
            int r = repeatMatch(w, ip + 1, store.rep1, be);
            if (r >= MIN_MATCH) {
                matchLength = r;
                offset = store.rep1;
            }
            if (depth > 0 || matchLength == 0) {
                int m = search(w, dl, d, ip, be);
                if (m > matchLength) {
                    matchLength = m;
                    offset = foundOffset;
                    start = ip;
                }
            }
            if (matchLength < MIN_MATCH) {
                ip += ((ip - anchor) >> SKIP_STRENGTH) + 1;
                continue;
            }
            // Lazy evaluation: a better match one or two bytes on wins.
            while (depth >= 1 && ip < ilimit) {
                ip++;
                int rep1 = store.rep1;
                int mr = repeatMatch(w, ip, rep1, be);
                if (mr >= MIN_MATCH) {
                    int gain2 = mr * 3;
                    int gain1 = matchLength * 3 - highbit(offsetBase(offset, rep1)) + 1;
                    if (gain2 > gain1) {
                        matchLength = mr;
                        offset = rep1;
                        start = ip;
                    }
                }
                int m = search(w, dl, d, ip, be);
                if (m >= MIN_MATCH) {
                    int gain2 = m * 4 - highbit(foundOffset + 3);
                    int gain1 = matchLength * 4 - highbit(offsetBase(offset, rep1)) + 4;
                    if (gain2 > gain1) {
                        matchLength = m;
                        offset = foundOffset;
                        start = ip;
                        continue;
                    }
                }
                if (depth == 2 && ip < ilimit) {
                    ip++;
                    mr = repeatMatch(w, ip, rep1, be);
                    if (mr >= MIN_MATCH) {
                        int gain2 = mr * 4;
                        int gain1 = matchLength * 4 - highbit(offsetBase(offset, rep1)) + 1;
                        if (gain2 > gain1) {
                            matchLength = mr;
                            offset = rep1;
                            start = ip;
                        }
                    }
                    m = search(w, dl, d, ip, be);
                    if (m >= MIN_MATCH) {
                        int gain2 = m * 4 - highbit(foundOffset + 3);
                        int gain1 = matchLength * 4 - highbit(offsetBase(offset, rep1)) + 7;
                        if (gain2 > gain1) {
                            matchLength = m;
                            offset = foundOffset;
                            start = ip;
                            continue;
                        }
                    }
                }
                break;
            }
            // Extend the match backwards over the literals before it.
            if (offset != store.rep1) {
                while (start > anchor && start - offset > 0 && w[start - 1] == w[start - 1 - offset]) {
                    start--;
                    matchLength++;
                }
            }
            store.add(w, anchor, start - anchor, offset, matchLength);
            ip = start + matchLength;
            anchor = ip;
            // Immediate repeats of the second offset.
            while (ip <= ilimit) {
                int rm = repeatMatch(w, ip, store.rep2, be);
                if (rm < MIN_MATCH) break;
                store.add(w, ip, 0, store.rep2, rm);
                ip += rm;
                anchor = ip;
            }
        }
        store.addLiterals(w, anchor, be - anchor);
    }

    /** Puts the positions from {@link #nextToUpdate} up to {@code target} (exclusive) into the record's chains. */
    private void insert(byte[] w, int dl, int target) {
        int[] h = head;
        int[] c = chain;
        int mask = chainMask;
        int gen = generation;
        for (int p = nextToUpdate; p < target; p++) {
            int hash = hash4(LittleEndian.getInt(w, p));
            int prev = h[hash] - gen;
            c[(p - dl) & mask] = prev >= 0 ? dl + prev : -1;
            h[hash] = gen + (p - dl);
        }
        nextToUpdate = Math.max(nextToUpdate, target);
    }

    /**
     * The longest match at {@code p} that ends by {@code limit}, from the record's chains and then the dictionary's:
     * its length (0 for none of at least {@link #MIN_MATCH}), with its offset in {@link #foundOffset}.
     */
    private int search(byte[] w, int dl, @Nullable EncoderDictionary d, int p, int limit) {
        insert(w, dl, p);
        int hash = hash4(LittleEndian.getInt(w, p));
        int best = MIN_MATCH - 1;
        int bestOffset = 0;
        int left = attempts;
        int low = Math.max(dl, p - chainMask);
        int v = head[hash] - generation;
        int candidate = v >= 0 ? dl + v : -1;
        int nice = Math.min(niceLength, limit - p);
        int[] c = chain;
        int mask = chainMask;
        while (candidate >= low && left-- > 0) {
            if (w[candidate + best] == w[p + best]) {
                int len = count(w, p, candidate, limit);
                if (len > best) {
                    best = len;
                    bestOffset = p - candidate;
                    if (len >= nice) {
                        foundOffset = bestOffset;
                        return best;
                    }
                }
            }
            candidate = c[(candidate - dl) & mask];
        }
        if (d != null && left > 0) {
            int[] dc = d.chain;
            candidate = d.head[hash];
            while (candidate >= 0 && left-- > 0) {
                if (w[candidate + best] == w[p + best]) {
                    int len = count(w, p, candidate, limit);
                    if (len > best) {
                        best = len;
                        bestOffset = p - candidate;
                        if (len >= nice) break;
                    }
                }
                candidate = dc[candidate];
            }
        }
        foundOffset = bestOffset;
        return best >= MIN_MATCH ? best : 0;
    }

    /** How many bytes at {@code p} equal those at {@code q < p}, up to {@code limit}. */
    static int count(byte[] w, int p, int q, int limit) {
        int start = p;
        while (p + 8 <= limit) {
            long x = LittleEndian.getLong(w, p) ^ LittleEndian.getLong(w, q);
            if (x != 0) return p - start + (Long.numberOfTrailingZeros(x) >>> 3);
            p += 8;
            q += 8;
        }
        while (p < limit && w[p] == w[q]) {
            p++;
            q++;
        }
        return p - start;
    }

    /** The length of a match at {@code p} with offset {@code offset}, or 0 when it is shorter than four bytes. */
    private static int repeatMatch(byte[] w, int p, int offset, int limit) {
        int q = p - offset;
        if (q < 0) return 0;
        if (LittleEndian.getInt(w, p) != LittleEndian.getInt(w, q)) return 0;
        return count(w, p, q, limit);
    }

    private static int highbit(int v) {
        return 31 - Integer.numberOfLeadingZeros(v);
    }

    /** zstd's offset base for pricing: 1 for the first repeat offset, the offset plus 3 otherwise. */
    private static int offsetBase(int offset, int rep1) {
        return offset == rep1 ? 1 : offset + 3;
    }
}
