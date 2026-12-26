package dev.orthlib.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * A store of a group: a folder of region files with one key shape (docs/region-storage-format.md, section 1). Reads
 * take no lock and may run on any thread (section 9.5); writes go through a {@link Round}.
 */
public final class Store {
    private record RegionId(int x, int y, int z) {
    }

    private final StorageGroup group;
    private final StoreSpec spec;
    private final @Nullable Dictionary dictionary;
    final Path folder;
    /** The store's position in the manifest's store list: the round digest names files by it (section 6.4.2). */
    final int index;
    private final ConcurrentHashMap<RegionId, RegionFile> files = new ConcurrentHashMap<>();

    Store(StorageGroup group, StoreSpec spec, @Nullable Dictionary dictionary, Path folder, int index) {
        this.group = group;
        this.spec = spec;
        this.dictionary = dictionary;
        this.folder = folder;
        this.index = index;
    }

    public StoreSpec spec() {
        return spec;
    }

    public String name() {
        return spec.name();
    }

    StorageGroup group() {
        return group;
    }

    /** The dictionary this store's new records are compressed against, or null. */
    @Nullable Dictionary dictionary() {
        return dictionary;
    }

    /**
     * Reads a key: present with the decoded bytes, absent, or corrupt with a reason. Never null.
     *
     * @throws StorageInterruptedException when this thread is interrupted during the read
     * @throws IOException when the file cannot be read for a reason other than corruption
     */
    public ReadResult read(Key key) throws IOException {
        group.checkOpen();
        checkKey(key);
        group.countRead();
        try {
            ReadResult result = file(key).read(slot(key));
            if (result == ReadResult.ABSENT) {
                group.countReadMiss();
            }
            return result;
        } catch (IOException | RuntimeException e) {
            group.countReadFailure();
            throw e;
        }
    }

    void checkKey(Key key) {
        if (spec.axes() == 2 && key.y() != 0) {
            throw new IllegalArgumentException("store " + spec.name() + " has 2 axes; the key's y must be 0: " + key);
        }
    }

    int slot(Key key) {
        int m = (1 << spec.regionShift()) - 1;
        return spec.layout().slot(key.x() & m, key.y() & m, key.z() & m);
    }

    RegionFile file(Key key) {
        int s = spec.regionShift();
        return region(key.x() >> s, spec.axes() == 3 ? key.y() >> s : 0, key.z() >> s);
    }

    /** The region file of region (rx, ry, rz); ry is 0 in a store of 2 axes. */
    RegionFile region(int rx, int ry, int rz) {
        RegionId id = new RegionId(rx, ry, rz);
        return files.computeIfAbsent(id, r -> new RegionFile(group, this, folder.resolve(fileName(r)), r.x(), r.y(),
                r.z()));
    }

    /**
     * The region of a file name of this store, or null when the name is not one (section 2: any other file is
     * ignored). Only the canonical spelling counts: signed decimals with no leading zeros and no plus sign.
     */
    int @Nullable [] parseName(String name) {
        if (!name.endsWith(".region")) {
            return null;
        }
        String[] parts = name.substring(0, name.length() - ".region".length()).split("\\.", -1);
        if (parts.length != spec.axes()) {
            return null;
        }
        int[] c = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                c[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (!Integer.toString(c[i]).equals(parts[i])) {
                return null;
            }
        }
        return spec.axes() == 3 ? c : new int[] {c[0], 0, c[1]};
    }

    private String fileName(RegionId r) {
        return spec.axes() == 3 ? r.x() + "." + r.y() + "." + r.z() + ".region" : r.x() + "." + r.z() + ".region";
    }

    List<RegionFile> openFiles() {
        return new ArrayList<>(files.values());
    }

    /** The path of the region file that holds a key. */
    public Path fileOf(Key key) {
        checkKey(key);
        return file(key).path;
    }

    @Override
    public String toString() {
        return "Store[" + spec.name() + " in " + folder + "]";
    }
}
