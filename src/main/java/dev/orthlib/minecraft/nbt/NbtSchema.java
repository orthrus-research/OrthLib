package dev.orthlib.minecraft.nbt;

import dev.orthlib.api.validation.DecodeException;

/** Trusted schema code. Return an owned value; programmer errors are not silently converted to bad input. */
@FunctionalInterface
public interface NbtSchema<T> {
    T decode(NbtNode root) throws DecodeException;
}
