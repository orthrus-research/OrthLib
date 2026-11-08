package dev.orthlib.verification.meshnative;

import java.util.Arrays;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;

/** Bounded native attribute sink, owned by one worker; not a world-lighting or GL sink. */
final class RecordingConsumer implements IVertexConsumer {
    private final int[] words;
    private int cursor;
    private int quads;

    RecordingConsumer(int quadCapacity) {
        if (quadCapacity < 1 || quadCapacity > 16_384) throw new IllegalArgumentException();
        words = new int[Math.multiplyExact(quadCapacity, 4 * 5 * 5 + 4)];
    }

    void reset() { cursor = 0; quads = 0; }
    int[] words() { return words; }
    int count() { return cursor; }
    int quadCount() { return quads; }
    int[] snapshot() { return Arrays.copyOf(words, cursor); }

    private void append(int value) {
        if (cursor == words.length) throw new IllegalStateException("Native sink budget exceeded");
        words[cursor++] = value;
    }

    @Override public VertexFormat getVertexFormat() { return DefaultVertexFormats.ITEM; }
    @Override public void setQuadTint(int tint) { append(0x10000000 | tint & 0x00ffffff); }
    @Override public void setQuadOrientation(EnumFacing face) { append(0x20000000 | face.ordinal()); quads++; }
    @Override public void setApplyDiffuseLighting(boolean value) { append(value ? 0x30000001 : 0x30000000); }
    @Override public void setTexture(TextureAtlasSprite sprite) { append(0x40000000 | sprite.getIconName().hashCode() & 0x00ffffff); }
    @Override public void put(int element, float... values) {
        append(element);
        for (int component = 0; component < 4; component++) {
            float value = component < values.length ? values[component] : 0;
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Nonfinite native pipe attribute");
            append(Float.floatToRawIntBits(value));
        }
    }
}
