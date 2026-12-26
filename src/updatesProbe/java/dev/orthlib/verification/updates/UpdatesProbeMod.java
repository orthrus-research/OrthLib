package dev.orthlib.verification.updates;

import java.nio.file.Path;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

/** Plays the updates to a real client and a second player on a dedicated server, and writes what each was sent. */
@Mod(
    modid = UpdatesProbeMod.MOD_ID,
    name = "OrthLib Updates Probe",
    version = "1",
    dependencies = "required-after:orthlib@[0.7.1,)",
    acceptableRemoteVersions = "*"
)
@Mod.EventBusSubscriber(modid = UpdatesProbeMod.MOD_ID)
public final class UpdatesProbeMod {

    public static final String MOD_ID = "orthlib_updates_probe";

    static final Block BLOCK = new Block(Material.ROCK) {
        @Override
        public boolean hasTileEntity(IBlockState state) {
            return true;
        }

        @Override
        public TileEntity createTileEntity(World world, IBlockState state) {
            return new ProbeTile();
        }
    }.setRegistryName(MOD_ID, "gauge");

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> event) {
        event.getRegistry().register(BLOCK);
        GameRegistry.registerTileEntity(ProbeTile.class, new ResourceLocation(MOD_ID, "gauge"));
    }

    @Mod.EventHandler
    public void started(FMLServerStartedEvent event) {
        var server = FMLCommonHandler.instance().getMinecraftServerInstance();
        String output = System.getProperty("orthlib.updatesProbe.out");
        if (output != null && server.isDedicatedServer()) {
            MinecraftForge.EVENT_BUS.register(new UpdatesScenario(server, Path.of(output)));
        }
    }
}
