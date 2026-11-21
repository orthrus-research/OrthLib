package dev.orthlib.client.render;

import java.util.Objects;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;

/**
 * The frame a provider is drawing, as its emissive sources see it: the partial tick, the camera's position (vertices
 * are written relative to it), the entity the frame is viewed from and the world drawn. Valid for that frame.
 */
public record FrameView(float partialTicks, double cameraX, double cameraY, double cameraZ, Entity viewer, World world) {

    /** @throws IllegalArgumentException if the partial tick or a camera coordinate is not finite */
    public FrameView {
        Objects.requireNonNull(viewer);
        Objects.requireNonNull(world);
        if (!Float.isFinite(partialTicks) || !Double.isFinite(cameraX) || !Double.isFinite(cameraY)
                || !Double.isFinite(cameraZ)) {
            throw new IllegalArgumentException("A frame's partial tick and camera position are finite");
        }
    }
}
