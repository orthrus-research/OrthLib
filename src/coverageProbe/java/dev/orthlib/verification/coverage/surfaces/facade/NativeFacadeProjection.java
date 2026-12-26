package dev.orthlib.verification.coverage.surfaces.facade;

import dev.orthlib.api.geometry.Bounds3;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;

import java.util.Objects;
import java.util.function.IntUnaryOperator;

/**
 * Verification consumer policy, independently expressed from the recorded facade
 * behavior. This is not a MeshDefinition conversion or a production facade API.
 * Source packed normals, colors, secondary UV/light and padding remain exact.
 * Positions may become nonplanar; their native owner retains that responsibility.
 * R3-10 behavior references are GTCEuR FacadeRenderer's ThermalDynamics-derived
 * slice/tint paths. No donor source implementation is transplanted here.
 */
public final class NativeFacadeProjection {
    private NativeFacadeProjection() { }

    public static BakedQuad project(BakedQuad source, EnumFacing side, Bounds3 plate) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(side);
        Objects.requireNonNull(plate);
        Layout layout = layout(source);
        int[] input = source.getVertexData();
        int[] output = input.clone();
        double[][] coordinates = positions(source);
        int axis = axis(side);
        double boundary = positive(side) ? 1 : 0;
        boolean front = true, opposite = true;
        boolean[] constant = {true, true, true};
        for (int vertex = 0; vertex < 4; vertex++) {
            front &= coordinates[vertex][axis] == boundary;
            opposite &= coordinates[vertex][axis] == 1 - boundary;
            for (int component = 0; component < 3; component++) {
                constant[component] &= coordinates[vertex][component] == coordinates[0][component];
            }
        }
        int tangentPlane = -1;
        for (int component = 0; component < 3; component++) {
            if (component != axis && constant[component]) { tangentPlane = component; break; }
        }
        boolean intermediate = !front && !opposite;
        boolean adjustEdges = intermediate && (!constant[axis] || tangentPlane >= 0 && tangentPlane < axis);
        int remapPlane = intermediate ? tangentPlane : -1;
        double minimum = component(plate.minimum().x(), plate.minimum().y(), plate.minimum().z(), axis);
        double maximum = component(plate.maximum().x(), plate.maximum().y(), plate.maximum().z(), axis);
        for (int vertex = 0; vertex < 4; vertex++) {
            double depth = coordinates[vertex][axis];
            double selected = Math.max(minimum, Math.min(maximum, depth));
            coordinates[vertex][axis] = selected + (depth - selected) / 512;
            if (adjustEdges && depth != boundary) {
                for (int component = 0; component < 3; component++) {
                    if (component != axis) coordinates[vertex][component] = Math.max(1.0 / 256,
                            Math.min(255.0 / 256, coordinates[vertex][component]));
                }
            }
            for (int component = 0; component < 3; component++) {
                output[vertex * layout.stride + layout.position + component] =
                        Float.floatToRawIntBits((float) coordinates[vertex][component]);
            }
            if (remapPlane >= 0) {
                int uAxis = remapPlane == 0 ? 1 : 0;
                int vAxis = remapPlane == 2 ? 1 : 2;
                double u = Math.max(0, Math.min(1, coordinates[vertex][uAxis]));
                double v = Math.max(0, Math.min(1, coordinates[vertex][vAxis]));
                output[vertex * layout.stride + layout.uv] = Float.floatToRawIntBits(source.getSprite().getInterpolatedU(u * 16));
                output[vertex * layout.stride + layout.uv + 1] = Float.floatToRawIntBits(source.getSprite().getInterpolatedV(v * 16));
            }
        }
        return new BakedQuad(output, remapPlane >= 0 ? -1 : source.getTintIndex(), source.getFace(),
                source.getSprite(), source.shouldApplyDiffuseLighting(), source.getFormat());
    }

    public static double[][] positions(BakedQuad quad) {
        Layout layout = layout(quad);
        double[][] result = new double[4][3];
        for (int vertex = 0; vertex < 4; vertex++) {
            for (int component = 0; component < 3; component++) {
                float value = Float.intBitsToFloat(quad.getVertexData()[vertex * layout.stride + layout.position + component]);
                if (!Float.isFinite(value)) throw new IllegalArgumentException("Nonfinite native facade position");
                result[vertex][component] = value;
            }
        }
        return result;
    }

    /** Probe item-tint policy; alpha remains the source alpha, tint lookup alpha is ignored. */
    public static BakedQuad resolveItemTint(BakedQuad source, IntUnaryOperator lookup) {
        int[] output = source.getVertexData().clone();
        if (source.hasTintIndex()) {
            int tint = lookup.applyAsInt(source.getTintIndex());
            VertexFormat format = source.getFormat();
            int color = -1;
            for (int index = 0; index < format.getElementCount(); index++) {
                VertexFormatElement element = format.getElement(index);
                if (element.getUsage() == VertexFormatElement.EnumUsage.COLOR) {
                    if (element.getType() != VertexFormatElement.EnumType.UBYTE || element.getElementCount() != 4
                            || format.getOffset(index) % 4 != 0) throw new IllegalArgumentException("Unsupported native color layout");
                    color = format.getOffset(index) / 4;
                }
            }
            if (color < 0) throw new IllegalArgumentException("Native tint requires packed RGBA color");
            for (int vertex = 0; vertex < 4; vertex++) {
                int offset = vertex * format.getIntegerSize() + color;
                int rgba = output[offset];
                int red = (rgba & 255) * (tint >>> 16 & 255) / 255;
                int green = (rgba >>> 8 & 255) * (tint >>> 8 & 255) / 255;
                int blue = (rgba >>> 16 & 255) * (tint & 255) / 255;
                output[offset] = rgba & 0xff000000 | blue << 16 | green << 8 | red;
            }
        }
        return new BakedQuad(output, source.getTintIndex(), source.getFace(), source.getSprite(),
                source.shouldApplyDiffuseLighting(), source.getFormat());
    }

    static Layout layout(BakedQuad quad) {
        VertexFormat format = quad.getFormat();
        int position = -1, uv = -1;
        for (int element = 0; element < format.getElementCount(); element++) {
            VertexFormatElement description = format.getElement(element);
            boolean isPosition = description.getUsage() == VertexFormatElement.EnumUsage.POSITION;
            boolean isUv = description.getUsage() == VertexFormatElement.EnumUsage.UV && description.getIndex() == 0;
            if (isPosition || isUv) {
                if (description.getType() != VertexFormatElement.EnumType.FLOAT || format.getOffset(element) % 4 != 0
                        || description.getElementCount() < (isPosition ? 3 : 2)) {
                    throw new IllegalArgumentException("Facade fixture requires aligned float XYZ and primary UV");
                }
                if (isPosition) position = format.getOffset(element) / 4;
                else uv = format.getOffset(element) / 4;
            }
        }
        int stride = format.getIntegerSize();
        if (position < 0 || uv < 0 || stride <= 0 || quad.getVertexData().length != stride * 4) {
            throw new IllegalArgumentException("Facade fixture requires exactly four complete native vertices");
        }
        return new Layout(stride, position, uv);
    }

    static int axis(EnumFacing side) {
        return switch (side.getAxis()) { case X -> 0; case Y -> 1; case Z -> 2; };
    }

    static boolean positive(EnumFacing side) {
        return side == EnumFacing.UP || side == EnumFacing.SOUTH || side == EnumFacing.EAST;
    }

    private static double component(double x, double y, double z, int axis) {
        return axis == 0 ? x : axis == 1 ? y : z;
    }

    record Layout(int stride, int position, int uv) { }
}
