package dev.orthlib.api.world;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Admits owner-supplied loaded-only reads against an explicit bounds snapshot.
 * This class never requests loading or generation. The supplied reader must also
 * avoid loading, generation and placeholders; core cannot enforce that property
 * on an arbitrary callback. No Minecraft or Cubature adapter is implied.
 *
 * <p>The access check must reject the wrong thread and a retired world lifetime.
 * It runs before bounds admission and before the reader. Replace this view when
 * its legal bounds change. Revalidate before subsequent world actions: an
 * observation holds no ticket and may become stale immediately.</p>
 *
 * @param <T> immutable block state or independent block-state snapshot
 */
public final class NonLoadingBlockView<T> {

    private final WorldBounds bounds;
    private final Runnable requireAccess;
    private final Function<BlockPosition, Optional<T>> loadedReader;

    /**
     * @param loadedReader returns empty for unavailable or placeholder data;
     *                     returns a value for resident data, including known air
     */
    public NonLoadingBlockView(WorldBounds bounds, Runnable requireAccess,
            Function<BlockPosition, Optional<T>> loadedReader) {
        this.bounds = Objects.requireNonNull(bounds, "bounds");
        this.requireAccess = Objects.requireNonNull(requireAccess, "requireAccess");
        this.loadedReader = Objects.requireNonNull(loadedReader, "loadedReader");
    }

    /** The immutable legal-domain snapshot, not live residency information. */
    public WorldBounds bounds() {
        return bounds;
    }

    /** Outside cells are classified without invoking the owner reader. */
    public BlockObservation<T> observe(BlockPosition position) {
        requireAccess.run();
        Objects.requireNonNull(position, "position");
        if (!bounds.containsCell(position)) {
            return new BlockObservation.OutsideBounds<>();
        }
        Optional<T> value = Objects.requireNonNull(loadedReader.apply(position), "reader result");
        return value.<BlockObservation<T>>map(BlockObservation.Known::new)
                .orElseGet(BlockObservation.Unavailable::new);
    }
}
