package dev.orthlib.storage;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** A file's dictionaries by slot, resolved against the group's: what its records may name. Immutable. */
final class DictionaryTable {
    static final DictionaryTable EMPTY = new DictionaryTable(List.of(), new Dictionary[256]);

    private final List<DictEntry> entries;
    private final @Nullable Dictionary[] bySlot;

    private DictionaryTable(List<DictEntry> entries, @Nullable Dictionary[] bySlot) {
        this.entries = entries;
        this.bySlot = bySlot;
    }

    /** Resolves a root's entries; {@code resolved} holds the dictionary of each entry in order. */
    static DictionaryTable of(List<DictEntry> entries, List<Dictionary> resolved) {
        @Nullable Dictionary[] by = new Dictionary[256];
        for (int i = 0; i < entries.size(); i++) {
            by[entries.get(i).slot()] = resolved.get(i);
        }
        return new DictionaryTable(List.copyOf(entries), by);
    }

    @Nullable Dictionary bySlot(int slot) {
        return slot <= 0 || slot > 255 ? null : bySlot[slot];
    }

    List<DictEntry> entries() {
        return entries;
    }

    /** The slot of a dictionary in this table, or 0. */
    int slotOf(Dictionary d) {
        for (DictEntry e : entries) {
            if (java.util.Arrays.equals(e.sha256(), d.sha256Bytes())) {
                return e.slot();
            }
        }
        return 0;
    }

    /** This table with the dictionary added at the next free slot; the same table when it is full. */
    DictionaryTable with(Dictionary d) {
        if (entries.size() >= Format.MAX_DICTIONARIES) {
            return this;
        }
        int next = 1;
        for (DictEntry e : entries) {
            next = Math.max(next, e.slot() + 1);
        }
        if (next > 255) {
            return this;
        }
        List<DictEntry> list = new java.util.ArrayList<>(entries);
        list.add(DictEntry.of(next, d));
        @Nullable Dictionary[] by = bySlot.clone();
        by[next] = d;
        return new DictionaryTable(List.copyOf(list), by);
    }
}
