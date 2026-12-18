package dev.orthlib.client.mesh;

import dev.orthlib.OrthLib;
import dev.orthlib.api.geometry.Affine3;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.vecmath.Matrix4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.common.model.TRSRTransformation;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.jspecify.annotations.Nullable;

/**
 * The game's standard item camera transforms, read from its own model files: how a block item, a flat item and a tool
 * are posed in a screen, in the hand, on the ground, in a frame and on the head.
 *
 * <p>The values are the game's own {@link ItemCameraTransforms}. A model that answers them from
 * {@link net.minecraft.client.renderer.block.model.IBakedModel#getItemCameraTransforms()} is posed by them through the
 * game's default perspective handling, the left-hand mirror included: a {@link PartCatalog} model takes them through
 * {@link PartCatalog#model(net.minecraftforge.common.property.IUnlistedProperty, dev.orthlib.api.mesh.PartSelector,
 * net.minecraft.client.renderer.texture.TextureAtlasSprite, ItemCameraTransforms)}, and an item drawn by the game's
 * item-stack renderer through {@link BuiltInItemModel}. For OrthLib's own drawing, {@link #affine} gives each view of a
 * standard as the {@link Affine3} the game applies, made once per load, so asking allocates nothing.
 *
 * <p>Files are read through a resource manager, so a resource pack that replaces one is read as the game reads it.
 * {@link #current()} is the snapshot OrthLib reads at each model bake, which follows each resource reload, before the
 * bake event's other handlers; a consumer that bakes at that event, at any priority but the highest, reads the fresh
 * one. The values are the game's mutable vector objects and must not be changed. Forge registers the bake handler on
 * the physical client only, from its annotation, so the common mod entry point never links this class.
 */
@Mod.EventBusSubscriber(modid = OrthLib.MOD_ID, value = Side.CLIENT)
public final class ItemTransforms {
    /** The model every block item of the game inherits its pose from. */
    public static final ResourceLocation BLOCK = new ResourceLocation("minecraft", "block/block");
    /** The model the game's flat items inherit their pose from. */
    public static final ResourceLocation ITEM = new ResourceLocation("minecraft", "item/generated");
    /** The model the game's tools inherit their pose from. */
    public static final ResourceLocation TOOL = new ResourceLocation("minecraft", "item/handheld");

    private static final String BUILTIN = "builtin/";
    private static final TransformType[] VIEWS = TransformType.values();
    private static final Matrix4f FLIP_X = new Matrix4f(-1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);

    private static volatile @Nullable ItemTransforms current;
    private static volatile @Nullable Throwable failure;

    private final ItemCameraTransforms block, item, tool;
    private final Affine3[] blockViews, itemViews, toolViews;

    private ItemTransforms(ItemCameraTransforms block, ItemCameraTransforms item, ItemCameraTransforms tool) {
        this.block = block; this.item = item; this.tool = tool;
        blockViews = views(block); itemViews = views(item); toolViews = views(tool);
    }

    /** The pose of the game's block items, from {@link #BLOCK}. */
    public ItemCameraTransforms block() { return block; }

    /** The pose of the game's flat items, from {@link #ITEM}. */
    public ItemCameraTransforms item() { return item; }

    /** The pose of the game's tools, from {@link #TOOL}. */
    public ItemCameraTransforms tool() { return tool; }

    /**
     * One view of one of this snapshot's three standards (by identity), as the map the game's
     * {@code ForgeHooksClient.handleCameraTransforms} applies: the view's matrix, mirrored in x on both sides for the two
     * left-hand views, as the game draws them in a left hand. The game's item renderer first moves the block centre to
     * the origin, so a block-space part takes {@code Affine3.translation(-0.5, -0.5, -0.5).then(affine)}. Made once per
     * load: asking allocates nothing. Any thread.
     *
     * @throws IllegalArgumentException for transforms that are not one of this snapshot's standards; use
     *     {@link #toAffine} for others
     */
    public Affine3 affine(ItemCameraTransforms standard, TransformType view) {
        Affine3[] views = standard == block ? blockViews : standard == item ? itemViews : standard == tool ? toolViews : null;
        if (views == null) throw new IllegalArgumentException("Not one of this snapshot's standard transforms");
        return views[view.ordinal()];
    }

    /**
     * Any transforms' view as the map the game applies, by the rule of {@link #affine}. Computed on each call, so a
     * consumer drawing every frame keeps the result.
     */
    @SuppressWarnings("deprecation")
    public static Affine3 toAffine(ItemCameraTransforms transforms, TransformType view) {
        Objects.requireNonNull(transforms); Objects.requireNonNull(view);
        TRSRTransformation transformation = TRSRTransformation.from(transforms.getTransform(view));
        if (transformation.isIdentity()) return Affine3.identity();
        Matrix4f matrix = new Matrix4f(transformation.getMatrix());
        if (view == TransformType.FIRST_PERSON_LEFT_HAND || view == TransformType.THIRD_PERSON_LEFT_HAND) {
            matrix.mul(FLIP_X, matrix);
            matrix.mul(matrix, FLIP_X);
        }
        return Affine3.of(matrix.m00, matrix.m01, matrix.m02, matrix.m03, matrix.m10, matrix.m11, matrix.m12, matrix.m13,
                matrix.m20, matrix.m21, matrix.m22, matrix.m23);
    }

    private static Affine3[] views(ItemCameraTransforms transforms) {
        Affine3[] views = new Affine3[VIEWS.length];
        for (TransformType view : VIEWS) views[view.ordinal()] = toAffine(transforms, view);
        return views;
    }

    /**
     * The standards OrthLib read at the last model bake. Any thread.
     *
     * @throws IllegalStateException before the first model bake, or if the last bake's read failed (its failure is the
     *     cause)
     */
    public static ItemTransforms current() {
        ItemTransforms now = current;
        if (now == null) {
            throw new IllegalStateException(failure == null ? "Item transforms are read at the first model bake"
                    : "The item transforms could not be read at the last model bake", failure);
        }
        return now;
    }

    /** At each model bake, before the event's other handlers: reads the standards through the game's resources. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void modelBake(ModelBakeEvent event) {
        load(Minecraft.getMinecraft().getResourceManager());
    }

    static void load(IResourceManager resources) {
        try {
            ItemTransforms read = read(resources);
            failure = null;
            current = read;
        } catch (IOException | RuntimeException refused) {
            current = null;
            failure = refused;
        }
    }

    static void forget() { current = null; failure = null; }

    /**
     * Reads the three standards through {@code resources}, a snapshot of its own.
     *
     * @throws IOException if a model file or a parent's is missing or cannot be read
     */
    public static ItemTransforms read(IResourceManager resources) throws IOException {
        return new ItemTransforms(read(resources, BLOCK), read(resources, ITEM), read(resources, TOOL));
    }

    /**
     * Reads the transforms of one plain model file and its parents, as the game resolves them: each view from the
     * nearest model in the chain that sets it, a left hand from the right hand of the same model, and the identity where
     * none does. A model {@code ns:path} is the file {@code ns:models/path.json}; the chain ends at a model without a
     * parent or with a {@code builtin/} parent, which has no file.
     *
     * @throws IOException if a file in the chain is missing or cannot be read
     * @throws com.google.gson.JsonParseException if the game's deserializer refuses a file
     * @throws IllegalArgumentException for a {@code builtin/} model, or if the chain of parents returns to a model already
     *     read
     */
    public static ItemCameraTransforms read(IResourceManager resources, ResourceLocation model) throws IOException {
        Objects.requireNonNull(resources); Objects.requireNonNull(model);
        if (model.getPath().startsWith(BUILTIN)) throw new IllegalArgumentException("A builtin model has no file: " + model);
        Map<ResourceLocation, ModelBlock> chain = new HashMap<>();
        Set<ResourceLocation> seen = new LinkedHashSet<>();
        ResourceLocation next = model;
        ModelBlock first = null;
        while (next != null && !next.getPath().startsWith(BUILTIN)) {
            if (!seen.add(next)) throw new IllegalArgumentException("Model parents form a cycle: " + seen + " -> " + next);
            ModelBlock read = load(resources, next);
            chain.put(next, read);
            if (first == null) first = read;
            next = read.getParentLocation();
        }
        for (ModelBlock link : chain.values()) link.getParentFromMap(chain);
        return first.getAllTransforms();
    }

    private static ModelBlock load(IResourceManager resources, ResourceLocation model) throws IOException {
        ResourceLocation file = new ResourceLocation(model.getNamespace(), "models/" + model.getPath() + ".json");
        try (IResource resource = resources.getResource(file);
             Reader reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            ModelBlock read = ModelBlock.deserialize(reader);
            read.name = model.toString();
            return read;
        }
    }
}
