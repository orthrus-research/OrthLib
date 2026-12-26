package dev.orthlib.minecraft.nbt;

import dev.orthlib.api.validation.DecodeLimits;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;
import dev.orthlib.api.validation.RejectedData;

import net.minecraft.nbt.CompressedStreamTools;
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

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class NbtDecoderTest {

    @Test
    void everyNativeScalarAndArrayHasExactTypedAccess() throws Exception {
        NbtNode root = success(NbtDecoder.decode(allTypes(), NbtLimits.DEFAULT, node -> node));
        assertEquals((byte) 1, root.field("byte").byteValue());
        assertTrue(root.field("byte").booleanValue());
        assertEquals((short) 2, root.field("short").shortValue());
        assertEquals(3, root.field("int").intValue());
        assertEquals(4L, root.field("long").longValue());
        assertEquals(5.5F, root.field("float").floatValue());
        assertEquals(6.5D, root.field("double").doubleValue());
        assertEquals("\u0000\uD83D\uDE00\uD800", root.field("string").string());
        assertArrayEquals(new byte[] { 1, 2 }, root.field("bytes").byteArray());
        assertArrayEquals(new int[] { 3, 4 }, root.field("ints").intArray());
        assertArrayEquals(new long[] { 5, 6 }, root.field("longs").longArray());
        assertEquals(7, root.field("list").element(0).intValue());
        assertEquals(1, root.field("list").elements().size());
        assertTrue(root.field("empty").elements().isEmpty());
        assertTrue(root.keys().contains("int"));
        assertThrows(UnsupportedOperationException.class, () -> root.keys().clear());
        assertThrows(UnsupportedOperationException.class, () -> root.field("list").elements().clear());
    }

    @Test
    void wrongNumericTypesNeverCoerceAndBooleansRequireZeroOrOne() {
        List<NBTBase> values = List.of(new NBTTagByte((byte) 1), new NBTTagShort((short) 1), new NBTTagInt(1),
            new NBTTagLong(1), new NBTTagFloat(1), new NBTTagDouble(1), new NBTTagString("1"));
        for (NBTBase value : values) {
            DecodeResult<Integer> result = NbtDecoder.decode(value, NbtLimits.DEFAULT, NbtNode::intValue);
            if (value.getClass() == NBTTagInt.class) assertEquals(1, success(result));
            else assertEquals(DecodeProblem.Code.WRONG_TYPE, rejected(result).problem().code());
        }
        assertFalse(success(NbtDecoder.decode(new NBTTagByte((byte) 0), NbtLimits.DEFAULT, NbtNode::booleanValue)));
        assertEquals(DecodeProblem.Code.INVALID_VALUE, rejected(NbtDecoder.decode(new NBTTagByte((byte) 2),
            NbtLimits.DEFAULT, NbtNode::booleanValue)).problem().code());
    }

    @Test
    void snapshotAndEveryMutableReturnAreIndependentOfCallerData() throws Exception {
        NBTTagCompound source = allTypes();
        NBTTagCompound before = source.copy();
        NbtNode root = success(NbtDecoder.decode(source, NbtLimits.DEFAULT, node -> node));
        assertEquals(before, source);
        source.setInteger("int", 99);
        ((NBTTagByteArray) source.getTag("bytes")).getByteArray()[0] = 99;
        root.field("bytes").byteArray()[1] = 99;
        root.field("ints").intArray()[0] = 99;
        root.field("longs").longArray()[0] = 99;
        ((NBTTagCompound) root.copyRaw()).setInteger("int", 88);
        assertEquals(3, root.field("int").intValue());
        assertArrayEquals(new byte[] { 1, 2 }, root.field("bytes").byteArray());
        assertArrayEquals(new int[] { 3, 4 }, root.field("ints").intArray());
        assertArrayEquals(new long[] { 5, 6 }, root.field("longs").longArray());
        assertEquals(before, root.copyRaw());
    }

    @Test
    void pathsDistinguishMissingWrongTypeAndUnsupportedVersions() {
        NBTTagCompound source = new NBTTagCompound();
        assertEquals(DecodeProblem.Code.MISSING, rejected(NbtDecoder.decodeVersioned(source, NbtLimits.DEFAULT,
            "version", Map.of(1, node -> "ok"))).problem().code());
        source.setByte("version", (byte) 1);
        DecodeResult.Rejected<String> wrong = rejected(NbtDecoder.decodeVersioned(source, NbtLimits.DEFAULT,
            "version", Map.of(1, node -> "ok")));
        assertEquals(DecodeProblem.Code.WRONG_TYPE, wrong.problem().code());
        assertEquals("$['version']", wrong.problem().path().toString());
        source.setInteger("version", 2);
        assertEquals(DecodeProblem.Code.UNSUPPORTED_VERSION, rejected(NbtDecoder.decodeVersioned(source, NbtLimits.DEFAULT,
            "version", Map.of(1, node -> "ok"))).problem().code());
        source.setInteger("version", 1);
        Map<Integer, NbtSchema<String>> schemas = new HashMap<>();
        schemas.put(1, node -> { schemas.clear(); return "one"; });
        assertEquals("one", success(NbtDecoder.decodeVersioned(source, NbtLimits.DEFAULT, "version", schemas)));
        assertTrue(schemas.isEmpty());
    }

    @Test
    void depthAndOccurrenceBoundsRejectBeforeSchemaOrCopyAndCyclesFailClosed() {
        AtomicInteger callbacks = new AtomicInteger();
        NbtSchema<Integer> schema = node -> { callbacks.incrementAndGet(); return 1; };
        NbtLimits shallow = limits(new DecodeLimits(1, 3, 100, 20, 20), 1000, 20, 1000);
        NBTTagCompound root = new NBTTagCompound();
        NBTTagCompound child = new NBTTagCompound();
        root.setTag("child", child);
        assertEquals(1, success(NbtDecoder.decode(root, shallow, schema)));
        child.setInteger("deep", 1);
        assertEquals(DecodeProblem.Code.LIMIT, rejected(NbtDecoder.decode(root, shallow, schema)).problem().code());
        assertEquals(1, callbacks.get());

        NBTTagCompound cycle = new NBTTagCompound();
        cycle.setTag("self", cycle);
        DecodeResult.Rejected<Integer> cyclic = rejected(NbtDecoder.decode(cycle, NbtLimits.DEFAULT, schema));
        assertEquals(DecodeProblem.Code.INVALID_STRUCTURE, cyclic.problem().code());
        NBTTagList cycleList = new NBTTagList();
        cycleList.appendTag(cycleList);
        assertEquals(DecodeProblem.Code.INVALID_STRUCTURE, rejected(NbtDecoder.decode(cycleList, NbtLimits.DEFAULT, schema)).problem().code());
        assertEquals(1, callbacks.get(), "Cyclic input must reject before copying or invoking schema code");

        NBTTagCompound aliases = new NBTTagCompound();
        NBTTagInt shared = new NBTTagInt(1);
        aliases.setTag("first", shared);
        aliases.setTag("second", shared);
        assertEquals(1, success(NbtDecoder.decode(aliases, shallow, schema)));
        NbtLimits twoNodes = limits(new DecodeLimits(1, 2, 100, 20, 20), 1000, 20, 0);
        assertEquals(DecodeProblem.Code.LIMIT, rejected(NbtDecoder.decode(aliases, twoNodes, schema)).problem().code());
    }

    @Test
    void unknownImplementationsAndEndValuesNeverRunCustomCopyOrAccessors() {
        NBTTagCompound hostile = new NBTTagCompound() {
            @Override public byte getId() { throw new AssertionError("Do not inspect unknown implementation"); }
            @Override public NBTTagCompound copy() { throw new AssertionError("Do not copy unknown implementation"); }
        };
        assertEquals(DecodeProblem.Code.INVALID_STRUCTURE, rejected(NbtDecoder.decode(hostile, NbtLimits.DEFAULT, node -> node)).problem().code());
        assertEquals(DecodeProblem.Code.INVALID_STRUCTURE, rejected(NbtDecoder.decode(new NBTTagList().get(0), NbtLimits.DEFAULT, node -> node)).problem().code());
        assertEquals(DecodeProblem.Code.MISSING, rejected(NbtDecoder.decode(null, NbtLimits.DEFAULT, node -> node)).problem().code());
    }

    @Test
    void nativeParsedEmptyListsValidateTheirDeclaredTypeWithoutRejectingLegalTypedEmpties() throws Exception {
        for (int type = 0; type <= 12; type++) {
            NBTTagCompound source = emptyList(type);
            assertEquals(type, ((NBTTagList) source.getTag("list")).getTagType());
            assertTrue(success(NbtDecoder.decode(source, NbtLimits.DEFAULT, node -> node.field("list").elements())).isEmpty());
        }
        AtomicInteger callbacks = new AtomicInteger();
        for (int type : new int[] { 13, 127, 255 }) {
            NBTTagCompound source = emptyList(type);
            DecodeResult.Rejected<Integer> result = rejected(NbtDecoder.decode(source, NbtLimits.DEFAULT,
                node -> { callbacks.incrementAndGet(); return 1; }));
            assertEquals(DecodeProblem.Code.INVALID_STRUCTURE, result.problem().code());
            assertEquals("$['list']", result.problem().path().toString());
            assertEquals((byte) type, ((NBTTagList) source.getTag("list")).getTagType());
        }
        assertEquals(0, callbacks.get());
    }

    @Test
    void encodedByteMeasurementMatchesActualModifiedUtfAndAllArrayWidths() throws Exception {
        NBTTagCompound source = allTypes();
        int size = encoded(source).length;
        for (long bound : new long[] { size - 1L, size, size + 1L }) {
            NbtLimits limits = limits(NbtLimits.DEFAULT.tree(), bound, 100, 0);
            DecodeResult<NbtNode> result = NbtDecoder.decode(source, limits, node -> node);
            if (bound < size) assertEquals(DecodeProblem.Code.LIMIT, rejected(result).problem().code());
            else assertEquals(source, success(result).copyRaw());
        }
    }

    @Test
    void eachArrayLengthBoundAndTextBoundAreInclusive() {
        for (int size : new int[] { 2, 3, 4 }) {
            for (NBTBase array : List.of(new NBTTagByteArray(new byte[size]), new NBTTagIntArray(new int[size]),
                new NBTTagLongArray(new long[size]))) {
                DecodeResult<NbtNode> result = NbtDecoder.decode(array, limits(NbtLimits.DEFAULT.tree(), 1000, 3, 0), node -> node);
                if (size <= 3) success(result);
                else assertEquals(DecodeProblem.Code.LIMIT, rejected(result).problem().code());
            }
            DecodeResult<String> text = NbtDecoder.decode(new NBTTagString("x".repeat(size)),
                limits(new DecodeLimits(1, 1, 3, 3, 1), 1000, 3, 0), NbtNode::string);
            if (size <= 3) assertEquals("x".repeat(size), success(text));
            else assertEquals(DecodeProblem.Code.LIMIT, rejected(text).problem().code());
        }
        NBTTagCompound keys = new NBTTagCompound();
        keys.setInteger("abcd", 1);
        assertEquals(DecodeProblem.Code.LIMIT, rejected(NbtDecoder.decode(keys,
            limits(new DecodeLimits(1, 2, 100, 3, 1), 1000, 3, 0), node -> node)).problem().code());
    }

    @Test
    void modifiedUtfBoundaryRejectsUnencodableDataBeforeSchemaAndRetention() {
        NbtLimits limits = limits(new DecodeLimits(1, 1, 100000, 100000, 1), 100000, 1, 100000);
        String threeByte = "\u0800".repeat(21845);
        assertEquals(threeByte, success(NbtDecoder.decode(new NBTTagString(threeByte), limits, NbtNode::string)));
        String below = "\u0800".repeat(21844) + "xx";
        assertEquals(below, success(NbtDecoder.decode(new NBTTagString(below), limits, NbtNode::string)));
        AtomicInteger callbacks = new AtomicInteger();
        DecodeResult.Rejected<String> over = rejected(NbtDecoder.decode(new NBTTagString(threeByte + "x"), limits,
            node -> { callbacks.incrementAndGet(); return node.string(); }));
        assertEquals(DecodeProblem.Code.INVALID_VALUE, over.problem().code());
        assertInstanceOf(RejectedData.Omitted.class, over.retained());
        assertEquals(0, callbacks.get());
    }

    @Test
    void rejectionRetentionIsOptInCompleteOrExplicitlyOmittedAndDefensive() throws Exception {
        NBTTagCompound source = allTypes();
        byte[] original = encoded(source);
        NbtSchema<Integer> invalid = node -> { throw node.field("int").invalid("Schema rejects this value"); };
        assertInstanceOf(RejectedData.None.class, rejected(NbtDecoder.decode(source, NbtLimits.DEFAULT, invalid)).retained());
        for (int bound : new int[] { original.length - 1, original.length, original.length + 1 }) {
            DecodeResult.Rejected<Integer> result = rejected(NbtDecoder.decode(source,
                limits(NbtLimits.DEFAULT.tree(), 10000, 100, bound), invalid));
            if (bound < original.length) {
                assertEquals(RejectedData.Reason.LIMIT, assertInstanceOf(RejectedData.Omitted.class, result.retained()).reason());
            } else {
                RejectedData.Complete retained = assertInstanceOf(RejectedData.Complete.class, result.retained());
                assertEquals("orthlib:nbt-envelope-v1", retained.format());
                assertArrayEquals(original, retained.bytes());
                retained.bytes()[0] = 0;
                assertArrayEquals(original, retained.bytes());
                NBTTagCompound decoded = CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(retained.bytes())));
                assertEquals(source, decoded.getTag("value"));
            }
        }
        NbtLimits tooSmall = limits(NbtLimits.DEFAULT.tree(), 1, 100, 10000);
        assertEquals(RejectedData.Reason.LIMIT, assertInstanceOf(RejectedData.Omitted.class,
            rejected(NbtDecoder.decode(source, tooSmall, invalid)).retained()).reason());
        NBTTagCompound cycle = new NBTTagCompound();
        cycle.setTag("cycle", cycle);
        assertEquals(RejectedData.Reason.UNSAFE_STRUCTURE, assertInstanceOf(RejectedData.Omitted.class,
            rejected(NbtDecoder.decode(cycle, limits(NbtLimits.DEFAULT.tree(), 10000, 100, 10000), invalid)).retained()).reason());
    }

    @Test
    void programmerErrorsAndFatalErrorsRemainVisibleAndPathsRemainBounded() {
        RuntimeException bug = new IllegalStateException("schema bug");
        assertSame(bug, assertThrows(IllegalStateException.class, () -> NbtDecoder.decode(new NBTTagInt(1), NbtLimits.DEFAULT,
            node -> { throw bug; })));
        AssertionError fatal = new AssertionError("fatal");
        assertSame(fatal, assertThrows(AssertionError.class, () -> NbtDecoder.decode(new NBTTagInt(1), NbtLimits.DEFAULT,
            node -> { throw fatal; })));
        NBTTagCompound source = new NBTTagCompound();
        source.setInteger("k".repeat(10000), 1);
        DecodeResult.Rejected<NbtNode> result = rejected(NbtDecoder.decode(source,
            limits(new DecodeLimits(1, 2, 20000, 3, 1), 100000, 100, 0), node -> node));
        assertTrue(result.problem().path().toString().length() <= 512);
        assertTrue(result.problem().message().length() <= 256);
    }

    private static NBTTagCompound allTypes() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("byte", new NBTTagByte((byte) 1));
        tag.setTag("short", new NBTTagShort((short) 2));
        tag.setTag("int", new NBTTagInt(3));
        tag.setTag("long", new NBTTagLong(4));
        tag.setTag("float", new NBTTagFloat(5.5F));
        tag.setTag("double", new NBTTagDouble(6.5D));
        tag.setString("string", "\u0000\uD83D\uDE00\uD800");
        tag.setTag("bytes", new NBTTagByteArray(new byte[] { 1, 2 }));
        tag.setTag("ints", new NBTTagIntArray(new int[] { 3, 4 }));
        tag.setTag("longs", new NBTTagLongArray(new long[] { 5, 6 }));
        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagInt(7));
        tag.setTag("list", list);
        tag.setTag("empty", new NBTTagList());
        tag.setTag("compound", new NBTTagCompound());
        return tag;
    }

    private static NbtLimits limits(DecodeLimits tree, long bytes, int arrays, int retained) {
        return new NbtLimits(tree, bytes, arrays, retained);
    }

    private static byte[] encoded(NBTBase value) throws Exception {
        NBTTagCompound envelope = new NBTTagCompound();
        envelope.setTag("value", value);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.write(envelope, new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    private static NBTTagCompound emptyList(int elementType) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(bytes);
        data.writeByte(10);
        data.writeUTF("");
        data.writeByte(9);
        data.writeUTF("list");
        data.writeByte(elementType);
        data.writeInt(0);
        data.writeByte(0);
        return CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
    }

    private static <T> T success(DecodeResult<T> result) {
        if (result instanceof DecodeResult.Success<T> success) return success.value();
        fail("Expected complete decoded value, got " + result);
        throw new AssertionError();
    }

    private static <T> DecodeResult.Rejected<T> rejected(DecodeResult<T> result) {
        if (result instanceof DecodeResult.Rejected<T> rejected) return rejected;
        fail("Expected explicit rejection, got " + result);
        throw new AssertionError();
    }
}
