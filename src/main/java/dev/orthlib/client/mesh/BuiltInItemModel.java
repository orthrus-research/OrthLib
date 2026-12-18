package dev.orthlib.client.mesh;

import java.util.Objects;
import net.minecraft.client.renderer.block.model.BuiltInModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * The game's {@link BuiltInModel}, for an item its item-stack renderer draws, with a particle sprite. The game's model
 * answers no particle sprite, so the game's item-crack particles of such an item (eating it, its breaking as a tool, a
 * thrown item's hit) draw a corner of the block atlas instead of the item. This model answers the sprite it is given,
 * and is otherwise the game's: no quads, drawn by the item-stack renderer, posed by the transforms it is given (see
 * {@link ItemTransforms}).
 */
public final class BuiltInItemModel extends BuiltInModel {
    private final TextureAtlasSprite particle;

    public BuiltInItemModel(ItemCameraTransforms transforms, TextureAtlasSprite particle) {
        super(Objects.requireNonNull(transforms), ItemOverrideList.NONE);
        this.particle = Objects.requireNonNull(particle);
    }

    @Override public TextureAtlasSprite getParticleTexture() { return particle; }
}
