package dev.orthlib.minecraft.nbt;

import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagString;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** A path-aware view of the decoder's private snapshot. No mutable backing tag is exposed. */
public final class NbtNode {

    private final NBTBase value;
    private final DecodePath path;

    NbtNode(NBTBase value, DecodePath path) {
        this.value = value;
        this.path = path;
    }

    public DecodePath path() { return path; }
    public NbtType type() throws DecodeException { return NbtType.exact(value); }

    public NbtNode require(NbtType expected) throws DecodeException {
        Objects.requireNonNull(expected);
        if (type() != expected) throw problem(DecodeProblem.Code.WRONG_TYPE, path, "Expected " + expected);
        return this;
    }

    public boolean has(String key) throws DecodeException {
        require(NbtType.COMPOUND);
        return ((NBTTagCompound) value).hasKey(key);
    }

    public NbtNode field(String key) throws DecodeException {
        require(NbtType.COMPOUND);
        NBTBase child = ((NBTTagCompound) value).getTag(key);
        if (child == null) throw problem(DecodeProblem.Code.MISSING, path.field(key), "Required field is missing");
        return new NbtNode(child, path.field(key));
    }

    public Set<String> keys() throws DecodeException {
        require(NbtType.COMPOUND);
        return Set.copyOf(((NBTTagCompound) value).getKeySet());
    }

    public NbtNode element(int index) throws DecodeException {
        require(NbtType.LIST);
        NBTTagList list = (NBTTagList) value;
        if (index < 0 || index >= list.tagCount()) {
            throw problem(DecodeProblem.Code.MISSING, path, "List index is outside the present elements");
        }
        return new NbtNode(list.get(index), path.index(index));
    }

    public List<NbtNode> elements() throws DecodeException {
        require(NbtType.LIST);
        NBTTagList list = (NBTTagList) value;
        List<NbtNode> nodes = new ArrayList<>(list.tagCount());
        for (int i = 0; i < list.tagCount(); i++) nodes.add(new NbtNode(list.get(i), path.index(i)));
        return List.copyOf(nodes);
    }

    public byte byteValue() throws DecodeException { require(NbtType.BYTE); return ((NBTPrimitive) value).getByte(); }
    public short shortValue() throws DecodeException { require(NbtType.SHORT); return ((NBTPrimitive) value).getShort(); }
    public int intValue() throws DecodeException { require(NbtType.INT); return ((NBTPrimitive) value).getInt(); }
    public long longValue() throws DecodeException { require(NbtType.LONG); return ((NBTPrimitive) value).getLong(); }
    public float floatValue() throws DecodeException { require(NbtType.FLOAT); return ((NBTPrimitive) value).getFloat(); }
    public double doubleValue() throws DecodeException { require(NbtType.DOUBLE); return ((NBTPrimitive) value).getDouble(); }

    /** A strict boolean is exactly a BYTE with value zero or one, never a coerced number. */
    public boolean booleanValue() throws DecodeException {
        byte number = byteValue();
        if (number != 0 && number != 1) throw problem(DecodeProblem.Code.INVALID_VALUE, path, "Expected boolean byte zero or one");
        return number == 1;
    }

    public String string() throws DecodeException { require(NbtType.STRING); return ((NBTTagString) value).getString(); }
    public byte[] byteArray() throws DecodeException { require(NbtType.BYTE_ARRAY); return ((NBTTagByteArray) value).getByteArray().clone(); }
    public int[] intArray() throws DecodeException { require(NbtType.INT_ARRAY); return ((NBTTagIntArray) value).getIntArray().clone(); }
    public long[] longArray() throws DecodeException { require(NbtType.LONG_ARRAY); return ((NBTTagLongArray) value).getLongArray().clone(); }

    /** Returns a new mutable copy, bounded by this node's already-validated source tree. */
    public NBTBase copyRaw() { return value.copy(); }

    public DecodeException invalid(String trustedMessage) {
        return problem(DecodeProblem.Code.INVALID_VALUE, path, trustedMessage);
    }

    static DecodeException problem(DecodeProblem.Code code, DecodePath path, String message) {
        return new DecodeException(new DecodeProblem(code, path, message));
    }
}
