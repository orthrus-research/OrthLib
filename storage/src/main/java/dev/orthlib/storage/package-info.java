/**
 * Region storage: the on-disk format and behaviour contract of docs/region-storage-format.md. Pure Java with no
 * dependency beyond the JDK; it knows nothing about Minecraft, Forge or Cleanroom.
 *
 * <p>Open a group with {@link dev.orthlib.storage.StorageGroup#open}, read through its
 * {@link dev.orthlib.storage.Store stores}, and write through a {@link dev.orthlib.storage.Round}. Every file
 * operation goes through the seam in {@link dev.orthlib.storage.io}.
 */
@NullMarked
package dev.orthlib.storage;

import org.jspecify.annotations.NullMarked;
