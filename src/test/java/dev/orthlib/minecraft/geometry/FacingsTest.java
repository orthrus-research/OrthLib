package dev.orthlib.minecraft.geometry;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.Vec3i;
import org.junit.jupiter.api.Test;

/** OrthLib's faces and orientations against the game's own {@link EnumFacing} and {@link Rotation}. */
class FacingsTest {

    @Test void facesAndFacingsPointTheSameWay() {
        Set<EnumFacing> seen = new HashSet<>();
        for (BoxFace face : BoxFace.values()) {
            EnumFacing facing = Facings.facing(face);
            Vec3i direction = facing.getDirectionVec();
            int[] expected = new int[3];
            expected[face.axis()] = face.sign();
            assertArrayEquals(expected, new int[] {direction.getX(), direction.getY(), direction.getZ()}, face.toString());
            assertSame(face, Facings.face(facing));
            seen.add(facing);
        }
        assertEquals(6, seen.size());
        assertThrows(NullPointerException.class, () -> Facings.facing(null));
        assertThrows(NullPointerException.class, () -> Facings.face(null));
    }

    /** The game's turn of a facing about an axis; a facing on that axis stays, since the game refuses to turn it. */
    private static EnumFacing gameTurn(EnumFacing facing, EnumFacing.Axis axis) {
        return facing.getAxis() == axis ? facing : facing.rotateAround(axis);
    }

    /**
     * The game's {@code rotateAround} is one quarter turn about each positive axis, clockwise as seen from that axis
     * (OrthLib's quarter turn by -1). Pinned for each axis and each facing.
     */
    @Test void theGamesAxisTurnsAreNegativeQuarterTurns() {
        for (EnumFacing.Axis axis : EnumFacing.Axis.values()) {
            BoxFace positive = Facings.face(EnumFacing.getFacingFromAxis(EnumFacing.AxisDirection.POSITIVE, axis));
            Orientation turn = Orientation.quarterTurn(positive, -1);
            for (EnumFacing facing : EnumFacing.values()) {
                assertSame(gameTurn(facing, axis), Facings.facing(turn.apply(Facings.face(facing))), axis + " " + facing);
            }
        }
        for (EnumFacing facing : EnumFacing.HORIZONTALS) {
            assertSame(facing.rotateY(), Facings.facing(Orientation.quarterTurn(BoxFace.MAX_Y, -1).apply(Facings.face(facing))));
            assertSame(facing.rotateYCCW(), Facings.facing(Orientation.quarterTurn(BoxFace.MAX_Y, 1).apply(Facings.face(facing))));
        }
    }

    /** The game's axis turns, closed under composition on the six facings, give exactly OrthLib's 24. */
    @Test void theGamesTurnsGenerateTheSameTwentyFour() {
        List<Map<EnumFacing, EnumFacing>> found = new ArrayList<>();
        Map<EnumFacing, EnumFacing> identity = new EnumMap<>(EnumFacing.class);
        for (EnumFacing facing : EnumFacing.values()) identity.put(facing, facing);
        found.add(identity);
        for (int next = 0; next < found.size(); next++) {
            Map<EnumFacing, EnumFacing> current = found.get(next);
            for (EnumFacing.Axis axis : EnumFacing.Axis.values()) {
                Map<EnumFacing, EnumFacing> turned = new EnumMap<>(EnumFacing.class);
                current.forEach((from, to) -> turned.put(from, gameTurn(to, axis)));
                if (!found.contains(turned)) found.add(turned);
            }
        }
        assertEquals(24, found.size());
        Set<Map<EnumFacing, EnumFacing>> ours = new HashSet<>();
        for (Orientation orientation : Orientation.all()) {
            Map<EnumFacing, EnumFacing> map = new EnumMap<>(EnumFacing.class);
            for (EnumFacing facing : EnumFacing.values()) map.put(facing, Facings.facing(orientation.apply(Facings.face(facing))));
            ours.add(map);
        }
        assertEquals(new HashSet<>(found), ours);
    }

    @Test void theGamesHorizontalRotationsAreTurnsAboutUp() {
        Set<Orientation> seen = new HashSet<>();
        for (Rotation rotation : Rotation.values()) {
            Orientation orientation = Facings.orientation(rotation);
            seen.add(orientation);
            for (EnumFacing facing : EnumFacing.values()) {
                EnumFacing expected = facing.getAxis() == EnumFacing.Axis.Y ? facing : rotation.rotate(facing);
                assertSame(expected, Facings.facing(orientation.apply(Facings.face(facing))), rotation + " " + facing);
            }
            for (Rotation second : Rotation.values()) {
                assertSame(Facings.orientation(rotation.add(second)), orientation.then(Facings.orientation(second)));
            }
        }
        assertEquals(4, seen.size());
        assertSame(Orientation.identity(), Facings.orientation(Rotation.NONE));
        assertThrows(NullPointerException.class, () -> Facings.orientation(null));
    }
}
