import net.minecraft.util.math.BlockPos;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.pathfinding.WalkNodeProcessor;

/** Standalone exact-native data-structure checks; never starts Minecraft or applies Mixins. */
public final class NativeAssumptionProbe {
    public static void main(String[] args) throws Exception {
        boolean packedAlias = new BlockPos(7, 0, 11).toLong() == new BlockPos(7, 4096, 11).toLong();
        int positiveWrap = BlockPos.fromLong(new BlockPos(7, 2048, 11).toLong()).getY();
        int negativeWrap = BlockPos.fromLong(new BlockPos(7, -2049, 11).toLong()).getY();
        boolean nodeHashAlias = PathPoint.makeHash(7, 64, 11) == PathPoint.makeHash(7, 320, 11);
        NodeProcessor processor = new WalkNodeProcessor();
        var open = NodeProcessor.class.getDeclaredMethod("openPoint", int.class, int.class, int.class);
        open.setAccessible(true);
        PathPoint first = (PathPoint) open.invoke(processor, 7, 64, 11);
        PathPoint second = (PathPoint) open.invoke(processor, 7, 320, 11);
        boolean nodeIdentityAlias = first == second && second.y == 64;
        if (!packedAlias || positiveWrap != -2048 || negativeWrap != 2047 || !nodeHashAlias || !nodeIdentityAlias) {
            throw new AssertionError("Expected exact-native coordinate assumptions were not reproduced");
        }
        System.out.println("{\"packedY0EqualsY4096\":" + packedAlias +
            ",\"decodedY2048\":" + positiveWrap + ",\"decodedYMinus2049\":" + negativeWrap +
            ",\"nodeHashY64EqualsY320\":" + nodeHashAlias +
            ",\"nodeProcessorReturnsSameNode\":" + nodeIdentityAlias +
            ",\"secondRequestedY\":320,\"secondReturnedY\":" + second.y +
            ",\"assertions\":5,\"minecraftLaunched\":false,\"cubatureMixinsApplied\":false}");
    }
}
