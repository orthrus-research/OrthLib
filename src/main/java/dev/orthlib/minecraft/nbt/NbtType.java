package dev.orthlib.minecraft.nbt;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;

/** Exact inherited tag classes. END is a wire delimiter, not a decodable value. */
public enum NbtType {
    BYTE(1, NBTTagByte.class), SHORT(2, NBTTagShort.class), INT(3, NBTTagInt.class),
    LONG(4, NBTTagLong.class), FLOAT(5, NBTTagFloat.class), DOUBLE(6, NBTTagDouble.class),
    BYTE_ARRAY(7, NBTTagByteArray.class), STRING(8, NBTTagString.class), LIST(9, NBTTagList.class),
    COMPOUND(10, NBTTagCompound.class), INT_ARRAY(11, NBTTagIntArray.class), LONG_ARRAY(12, NBTTagLongArray.class);

    private final int id;
    private final Class<? extends NBTBase> implementation;

    NbtType(int id, Class<? extends NBTBase> implementation) {
        this.id = id;
        this.implementation = implementation;
    }

    public int id() { return id; }

    static NbtType exact(NBTBase value) throws dev.orthlib.api.validation.DecodeException {
        for (NbtType type : values()) if (value.getClass() == type.implementation) return type;
        throw NbtNode.problem(dev.orthlib.api.validation.DecodeProblem.Code.INVALID_STRUCTURE,
            dev.orthlib.api.validation.DecodePath.ROOT, "Unsupported NBT implementation or END value");
    }
}
