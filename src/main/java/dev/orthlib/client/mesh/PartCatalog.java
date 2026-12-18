package dev.orthlib.client.mesh;

import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.mesh.PartSelection;
import dev.orthlib.api.mesh.PartSelector;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.client.render.RenderInterface;
import dev.orthlib.minecraft.geometry.Facings;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.IUnlistedProperty;
import org.jspecify.annotations.Nullable;

/**
 * Prepared parts for one borrowed atlas generation: each part's quads baked once into immutable lists of the game's
 * own {@link BakedQuad}, by layer and by face, and models that select parts by a key in the extended state.
 *
 * <p>Quads bake as {@link MeshPlan} bakes them: with no light floor in the game's {@code ITEM} format, with one in its
 * {@code BLOCK} format, each the shared {@code DefaultVertexFormats} object itself. One part and one list may hold both.
 *
 * <p>A model answers a request with no world read, no tile call and, once it has seen a selection, no allocation. It
 * reads the key from the state, asks the selector for parts, and returns the cached lists for the layer that is current
 * on the calling thread (see {@link RenderInterface}): a declared layer's quads while a provider meshes it, and none
 * while it meshes a layer retired since the catalog baked; a game
 * layer's quads, with the declared layers current there in their fallback; and every quad when no layer is current, as
 * for items and the breaking overlay. A layer the parts draw nothing in answers the shared empty list.
 *
 * <p>Closing the catalog retires it: from then on every model over it answers empty lists, on any thread, and it makes
 * no new model. A resource reload bakes a new catalog and closes the old one. No GL resource is owned.
 */
public final class PartCatalog implements AutoCloseable {
    /** At most this many parts in one catalog. */
    public static final int MAX_PARTS = 65_536;
    /** At most this many joined selections are kept by one model; past it, a new selection is joined per request. */
    public static final int MAX_JOINS = 65_536;

    private static final int GENERAL = 6;
    private static final int FACES = 7;
    private static final GameLayer[] GAME_LAYERS = GameLayer.values();
    private static final BlockRenderLayer[] FORGE_LAYERS = new BlockRenderLayer[GAME_LAYERS.length];
    static {
        for (GameLayer layer : GAME_LAYERS) FORGE_LAYERS[layer.ordinal()] = BlockRenderLayer.valueOf(layer.name());
    }

    private final Object atlas;
    private final Runnable ownerThreadCheck;
    private final AtomicBoolean retired = new AtomicBoolean();
    private final DeclaredLayer<?>[] declared;
    private final int[] fallbackOf;
    private final int[] fallbackCount = new int[GAME_LAYERS.length];
    private final Lists[] parts;
    // Each part's quads in its description's order, for the plain writer.
    private final List<BakedQuad>[] ordered;
    private final Lists empty;
    private final int quadCount;

    private PartCatalog(Object atlas, Runnable ownerThreadCheck, DeclaredLayer<?>[] declared, Lists[] parts,
                        List<BakedQuad>[] ordered, int quadCount) {
        this.atlas = atlas;
        this.ordered = ordered;
        this.ownerThreadCheck = ownerThreadCheck;
        this.declared = declared;
        this.parts = parts;
        this.quadCount = quadCount;
        fallbackOf = new int[declared.length];
        for (int slot = 0; slot < declared.length; slot++) {
            fallbackOf[slot] = declared[slot].definition().fallback().ordinal();
            fallbackCount[fallbackOf[slot]]++;
        }
        empty = lists(new ArrayList<>());
        for (int index = 0; index < parts.length; index++) parts[index] = finish(parts[index]);
    }

    /**
     * Bakes every part on the resource owner's permitted thread while the supplied atlas is stable. Each declared layer
     * a part names must be live in {@code declaredLayers}. Sprites are borrowed; descriptions are not kept.
     *
     * @throws IllegalArgumentException for no part, more than {@link #MAX_PARTS}, a missing sprite or declared layer,
     *     a retired declared layer, or geometry that collapses at the game's float precision
     */
    public static PartCatalog bake(List<MeshPart> parts, Object atlasIdentity, Map<String, TextureAtlasSprite> sprites,
                                   Map<RenderKey, ? extends DeclaredLayer<?>> declaredLayers, Runnable ownerThreadCheck) {
        Objects.requireNonNull(ownerThreadCheck).run();
        Objects.requireNonNull(atlasIdentity); Objects.requireNonNull(sprites); Objects.requireNonNull(declaredLayers);
        List<MeshPart> admitted = List.copyOf(parts);
        if (admitted.isEmpty() || admitted.size() > MAX_PARTS) {
            throw new IllegalArgumentException("A catalog holds one through 65,536 parts");
        }
        MeshPlan.requireNativeFormats();
        IdentityHashMap<DeclaredLayer<?>, Integer> slots = new IdentityHashMap<>();
        List<DeclaredLayer<?>> declared = new ArrayList<>();
        Map<String, TextureAtlasSprite> resolved = new java.util.HashMap<>();
        int quadCount = 0;
        Lists[] baked = new Lists[admitted.size()];
        @SuppressWarnings({"unchecked", "rawtypes"}) List<BakedQuad>[] ordered = new List[admitted.size()];
        for (int index = 0; index < baked.length; index++) {
            MeshPart part = admitted.get(index);
            int slot = switch (part.layer()) {
                case PartLayer.Game(GameLayer layer) -> layer.ordinal();
                case PartLayer.Declared(RenderKey key) -> {
                    DeclaredLayer<?> layer = declaredLayers.get(key);
                    if (layer == null) throw new IllegalArgumentException("Missing declared layer: " + key.key());
                    if (!layer.isLive()) throw new IllegalArgumentException("Declared layer is retired: " + key.key());
                    if (!layer.definition().key().equals(key)) {
                        throw new IllegalArgumentException("Declared layer is under another key: " + key.key());
                    }
                    Integer known = slots.get(layer);
                    if (known == null) {
                        known = declared.size();
                        slots.put(layer, known);
                        declared.add(layer);
                    }
                    yield GAME_LAYERS.length + known;
                }
            };
            MeshDefinition mesh = part.mesh();
            Lists lists = new Lists(slot + 1);
            List<BakedQuad> inOrder = new ArrayList<>(mesh.quadCount());
            for (MeshQuad quad : mesh.quads()) {
                MeshMaterial material = mesh.materials().get(quad.material());
                TextureAtlasSprite sprite = resolved.computeIfAbsent(material.spriteId(), id -> {
                    TextureAtlasSprite found = Objects.requireNonNull(sprites.get(id), "Missing sprite: " + id);
                    MeshPlan.validateSprite(found);
                    return found;
                });
                BakedQuad bakedQuad = MeshPlan.bakeOne(quad, material, sprite);
                int face = quad.cullFace().isPresent() ? Facings.facing(quad.cullFace().get()).getIndex() : GENERAL;
                lists.add(slot, face, bakedQuad);
                inOrder.add(bakedQuad);
            }
            ordered[index] = List.copyOf(inOrder);
            quadCount = Math.addExact(quadCount, mesh.quadCount());
            baked[index] = lists;
        }
        ownerThreadCheck.run();
        return new PartCatalog(atlasIdentity, ownerThreadCheck, declared.toArray(DeclaredLayer<?>[]::new), baked, ordered,
                quadCount);
    }

    /**
     * A model that selects this catalog's parts. {@code property} is the consumer's own key in its block's extended
     * state; {@code selector} is its pure policy. The particle sprite is the one the game asks the model for with no
     * state.
     *
     * @throws IllegalStateException if the catalog is retired
     */
    public <K> IBakedModel model(IUnlistedProperty<K> property, PartSelector<K> selector, TextureAtlasSprite particle) {
        return model(property, selector, particle, ItemCameraTransforms.DEFAULT);
    }

    /**
     * A model that selects this catalog's parts, as {@link #model(IUnlistedProperty, PartSelector, TextureAtlasSprite)}
     * does, and that answers {@code transforms} from {@link IBakedModel#getItemCameraTransforms()}. The game poses an item
     * drawn from the model by them, through its default perspective handling: see {@code ItemTransforms} for the game's
     * own standards. The three-argument model answers {@link ItemCameraTransforms#DEFAULT}, the identity.
     *
     * @throws IllegalStateException if the catalog is retired
     */
    public <K> IBakedModel model(IUnlistedProperty<K> property, PartSelector<K> selector, TextureAtlasSprite particle,
                                 ItemCameraTransforms transforms) {
        Objects.requireNonNull(property); Objects.requireNonNull(selector); Objects.requireNonNull(particle);
        Objects.requireNonNull(transforms);
        if (retired.get()) throw new IllegalStateException("Part catalog is retired");
        return new SelectingModel<>(property, selector, particle, transforms);
    }

    /**
     * Every quad of one part, in its description's order, whatever its layer and face: what {@link PlainWriter} writes.
     * The list is immutable and made at bake, so asking allocates nothing. Once the catalog is retired it is the empty
     * list. Any thread.
     *
     * @throws IndexOutOfBoundsException for a part not in the catalog
     */
    public List<BakedQuad> quads(int part) {
        List<BakedQuad> quads = ordered[Objects.checkIndex(part, ordered.length)];
        return retired.get() ? List.of() : quads;
    }

    /** Whether the catalog is live and belongs to the given atlas generation. Any thread. */
    public boolean isUsable(Object currentAtlas) { return !retired.get() && atlas == currentAtlas; }

    public int partCount() { return parts.length; }

    public int quadCount() { return quadCount; }

    /** Retires the catalog, on the resource owner's thread. Models already handed out answer empty lists from now on. */
    @Override public void close() {
        ownerThreadCheck.run();
        retired.set(true);
    }

    /**
     * The lists of one part, or of a join of parts, by slot (game layers, then declared layers) and face. Within a slot,
     * quads keep the selection's part order; a list of several slots runs in slot order.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static final class Lists {
        /** Slots by face while the lists are built; emptied once they are frozen. */
        final ArrayList<List<BakedQuad>[]> slots;
        List<BakedQuad>[][] game;
        List<BakedQuad>[][] declared;
        List<BakedQuad>[][] withFallbacks;
        List<BakedQuad>[] all;

        Lists(int slotCount) {
            slots = new ArrayList<>();
            ensure(slotCount);
        }

        void ensure(int slotCount) {
            while (slots.size() < slotCount) {
                List<BakedQuad>[] faces = new List[FACES];
                for (int face = 0; face < FACES; face++) faces[face] = new ArrayList<>();
                slots.add(faces);
            }
        }

        void add(int slot, int face, BakedQuad quad) {
            ensure(slot + 1);
            slots.get(slot)[face].add(quad);
        }
    }

    private Lists lists(ArrayList<Lists> sources) {
        Lists joined = new Lists(GAME_LAYERS.length + declared.length);
        for (Lists source : sources) {
            for (int face = 0; face < FACES; face++) {
                for (int game = 0; game < GAME_LAYERS.length; game++) joined.slots.get(game)[face].addAll(source.game[game][face]);
                for (int slot = 0; slot < declared.length; slot++) {
                    joined.slots.get(GAME_LAYERS.length + slot)[face].addAll(source.declared[slot][face]);
                }
            }
        }
        return finish(joined);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Lists finish(Lists lists) {
        int slotCount = GAME_LAYERS.length + declared.length;
        lists.ensure(slotCount);
        lists.game = new List[GAME_LAYERS.length][FACES];
        lists.declared = new List[declared.length][FACES];
        lists.withFallbacks = new List[GAME_LAYERS.length][FACES];
        lists.all = new List[FACES];
        for (int face = 0; face < FACES; face++) {
            List<BakedQuad> all = new ArrayList<>();
            for (int game = 0; game < GAME_LAYERS.length; game++) {
                List<BakedQuad> own = lists.slots.get(game)[face];
                List<BakedQuad> with = new ArrayList<>(own);
                for (int slot = 0; slot < declared.length; slot++) {
                    if (fallbackOf[slot] == game) with.addAll(lists.slots.get(GAME_LAYERS.length + slot)[face]);
                }
                lists.game[game][face] = List.copyOf(own);
                lists.withFallbacks[game][face] = with.size() == own.size() ? lists.game[game][face] : List.copyOf(with);
                all.addAll(own);
            }
            for (int slot = 0; slot < declared.length; slot++) {
                List<BakedQuad> own = lists.slots.get(GAME_LAYERS.length + slot)[face];
                lists.declared[slot][face] = List.copyOf(own);
                all.addAll(own);
            }
            lists.all[face] = List.copyOf(all);
        }
        lists.slots.clear();
        lists.slots.trimToSize();
        return lists;
    }

    /** The current layer's list of one face. Reads only thread-confined scope state and the lists. */
    private List<BakedQuad> current(Lists lists, int face) {
        DeclaredLayer<?> meshed = RenderInterface.currentDeclaredLayer();
        if (meshed != null) {
            for (int slot = 0; slot < declared.length; slot++) {
                if (declared[slot] == meshed) return lists.declared[slot][face];
            }
            return List.of();
        }
        // Meshing a declared layer that has been retired: nothing is current, and nothing is drawn into its buffer.
        if (RenderInterface.isMeshing()) return List.of();
        for (int game = 0; game < FORGE_LAYERS.length; game++) {
            if (!RenderInterface.isCurrent(FORGE_LAYERS[game])) continue;
            int expected = fallbackCount[game];
            if (expected == 0) return lists.game[game][face];
            int current = 0;
            for (int slot = 0; slot < declared.length; slot++) {
                if (fallbackOf[slot] == game && RenderInterface.isCurrent(declared[slot])) current++;
            }
            if (current == 0) return lists.game[game][face];
            if (current == expected) return lists.withFallbacks[game][face];
            // Some, not all, of the declared layers falling back here are live: one was retired during this
            // generation. Rare, and joined for this request only.
            List<BakedQuad> some = new ArrayList<>(lists.game[game][face]);
            for (int slot = 0; slot < declared.length; slot++) {
                if (fallbackOf[slot] == game && RenderInterface.isCurrent(declared[slot])) some.addAll(lists.declared[slot][face]);
            }
            return some;
        }
        return lists.all[face];
    }

    private final class SelectingModel<K> implements IBakedModel {
        private final IUnlistedProperty<K> property;
        private final PartSelector<K> selector;
        private final TextureAtlasSprite particle;
        private final ItemCameraTransforms transforms;
        private final ConcurrentHashMap<PartSelection, Lists> joins = new ConcurrentHashMap<>();

        SelectingModel(IUnlistedProperty<K> property, PartSelector<K> selector, TextureAtlasSprite particle,
                       ItemCameraTransforms transforms) {
            this.property = property; this.selector = selector; this.particle = particle; this.transforms = transforms;
        }

        @Override public List<BakedQuad> getQuads(@Nullable IBlockState state, @Nullable EnumFacing side, long seed) {
            if (retired.get()) return List.of();
            K key = null;
            if (state instanceof IExtendedBlockState extended) {
                Optional<?> value = extended.getUnlistedProperties().get(property);
                if (value != null && value.isPresent()) key = property.getType().cast(value.get());
            }
            PartSelection selection = Objects.requireNonNull(selector.select(key), "A part selector answered null");
            return current(lists(selection), side == null ? GENERAL : side.getIndex());
        }

        private Lists lists(PartSelection selection) {
            int size = selection.size();
            if (size == 0) return empty;
            if (size == 1) return parts[part(selection, 0)];
            Lists joined = joins.get(selection);
            if (joined != null) return joined;
            ArrayList<Lists> sources = new ArrayList<>(size);
            for (int index = 0; index < size; index++) sources.add(parts[part(selection, index)]);
            joined = PartCatalog.this.lists(sources);
            if (joins.size() < MAX_JOINS) {
                Lists raced = joins.putIfAbsent(selection, joined);
                if (raced != null) return raced;
            }
            return joined;
        }

        private int part(PartSelection selection, int index) {
            int part = selection.part(index);
            if (part >= parts.length) throw new IllegalArgumentException("Selected part " + part + " is not in the catalog");
            return part;
        }

        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return particle; }
        // Forge marks this deprecated in favour of handlePerspective, whose default reads it; the game's own models answer
        // their pose here too, so every reader, Forge's default or the game's, sees the same transforms.
        @SuppressWarnings("deprecation")
        @Override public ItemCameraTransforms getItemCameraTransforms() { return transforms; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }
}
