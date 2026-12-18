package dev.orthlib.minecraft.nbt;

import dev.orthlib.api.validation.DecodeBudget;
import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagString;

import java.util.IdentityHashMap;

/** Checks the native tree without copying, serializing or calling overridden methods on unknown tag classes. */
final class NbtValidation {

    private final NbtLimits limits;
    private final DecodeBudget budget;
    private final IdentityHashMap<NBTBase, Boolean> active = new IdentityHashMap<>();
    private long bytes;

    NbtValidation(NbtLimits limits) {
        this.limits = limits;
        this.budget = new DecodeBudget(limits.tree());
        this.bytes = limits.maxEncodedBytes();
    }

    void validate(NBTBase value) throws DecodeException {
        // Named root compound + named child "value" + compound END, excluding the child's payload.
        takeBytes(12, DecodePath.ROOT);
        visit(value, 0, DecodePath.ROOT);
    }

    private void visit(NBTBase value, int depth, DecodePath path) throws DecodeException {
        budget.node(depth, path);
        NbtType type;
        try {
            type = NbtType.exact(value);
        } catch (DecodeException failure) {
            throw NbtNode.problem(failure.problem().code(), path, failure.problem().message());
        }
        if (active.put(value, Boolean.TRUE) != null) {
            throw NbtNode.problem(DecodeProblem.Code.INVALID_STRUCTURE, path, "Cyclic NBT is not a tree");
        }
        try {
            switch (type) {
                case BYTE -> takeBytes(1, path);
                case SHORT -> takeBytes(2, path);
                case INT, FLOAT -> takeBytes(4, path);
                case LONG, DOUBLE -> takeBytes(8, path);
                case STRING -> text(((NBTTagString) value).getString(), path);
                case BYTE_ARRAY -> array(((NBTTagByteArray) value).getByteArray().length, 1, path);
                case INT_ARRAY -> array(((NBTTagIntArray) value).getIntArray().length, 4, path);
                case LONG_ARRAY -> array(((NBTTagLongArray) value).getLongArray().length, 8, path);
                case LIST -> {
                    NBTTagList list = (NBTTagList) value;
                    if (list.getTagType() < 0 || list.getTagType() > 12) {
                        throw NbtNode.problem(DecodeProblem.Code.INVALID_STRUCTURE, path, "Invalid NBT list element type");
                    }
                    takeBytes(5, path);
                    for (int i = 0; i < list.tagCount(); i++) {
                        NBTBase child = list.get(i);
                        if (child == null) throw NbtNode.problem(DecodeProblem.Code.INVALID_STRUCTURE, path.index(i), "Null NBT child");
                        visit(child, depth + 1, path.index(i));
                        if (NbtType.exact(child).id() != list.getTagType()) {
                            throw NbtNode.problem(DecodeProblem.Code.INVALID_STRUCTURE, path.index(i), "Mixed NBT list types");
                        }
                    }
                }
                case COMPOUND -> {
                    NBTTagCompound compound = (NBTTagCompound) value;
                    takeBytes(1, path);
                    for (String key : compound.getKeySet()) {
                        DecodePath childPath = path.field(key);
                        takeBytes(1, childPath);
                        text(key, childPath);
                        NBTBase child = compound.getTag(key);
                        if (child == null) throw NbtNode.problem(DecodeProblem.Code.INVALID_STRUCTURE, childPath, "Null NBT child");
                        visit(child, depth + 1, childPath);
                    }
                }
            }
        } finally {
            active.remove(value);
        }
    }

    private void array(int length, int width, DecodePath path) throws DecodeException {
        if (length > limits.maxArrayLength()) throw DecodeBudget.limit(path, "Array element limit exceeded");
        takeBytes(4L + (long) length * width, path);
    }

    private void text(String value, DecodePath path) throws DecodeException {
        budget.stringLength(value.length(), path);
        budget.characters(value.length(), path);
        long encoded = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            encoded += c >= 1 && c <= 127 ? 1 : c <= 2047 ? 2 : 3;
            if (encoded > 65535) {
                throw NbtNode.problem(DecodeProblem.Code.INVALID_VALUE, path, "String exceeds NBT modified-UTF encoding");
            }
        }
        takeBytes(2 + encoded, path);
    }

    private void takeBytes(long count, DecodePath path) throws DecodeException {
        if (count > bytes) throw DecodeBudget.limit(path, "Encoded NBT byte limit exceeded");
        bytes -= count;
    }
}
