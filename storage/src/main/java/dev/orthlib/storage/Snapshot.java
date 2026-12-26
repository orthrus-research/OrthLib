package dev.orthlib.storage;

import org.jspecify.annotations.Nullable;

/**
 * The published state of a region file: its durable root, the index pages it names and its dictionaries. Immutable;
 * swapped in after each durable commit (docs/region-storage-format.md, section 9.5). Page versions are shared between
 * snapshots when a commit leaves them unchanged.
 */
final class Snapshot {
    final RootBlock root;
    private final @Nullable IndexPage[] pages;
    final DictionaryTable dictionaries;
    final IndexLayout layout;

    Snapshot(RootBlock root, @Nullable IndexPage[] pages, DictionaryTable dictionaries, IndexLayout layout) {
        this.root = root;
        this.pages = pages;
        this.dictionaries = dictionaries;
        this.layout = layout;
    }

    @Nullable IndexPage page(int number) {
        return pages[number];
    }

    @Nullable IndexPage[] pagesCopy() {
        return pages.clone();
    }

    /** The used extents of this root (records and pages), packed as {@link Allocator#extent}; count in {@code [0]}. */
    long[] extents(int[] count) {
        int n = 0;
        for (IndexPage p : pages) {
            if (p != null) {
                n += 1 + p.live;
            }
        }
        long[] e = new long[n];
        int i = 0;
        for (int number = 0; number < pages.length; number++) {
            IndexPage p = pages[number];
            if (p == null) {
                continue;
            }
            e[i++] = Allocator.extent(root.pageOffset(number), Format.PAGE_UNITS);
            for (int k = 0; k < IndexLayout.ENTRIES; k++) {
                if (p.offset(k) != 0) {
                    e[i++] = Allocator.extent(p.offset(k), Format.units(p.length(k)));
                }
            }
        }
        count[0] = i;
        return e;
    }

    /** The number of live entries. */
    int live() {
        return root.live;
    }
}
