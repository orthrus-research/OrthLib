package dev.orthlib.verification.challenge;

import java.nio.file.Path;
import java.util.function.Function;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fluids.capability.templates.FluidHandlerItemStack;

/**
 * On a dedicated server started by the driver it logs in players of its own, plays the scenario, writes the result and
 * stops. In any other game it opens {@link ThinAirPlace} for a real player, and the client writes what it receives.
 */
@Mod(modid = ChallengeProbeMod.MOD_ID, name = "OrthLib Challenge Probe", version = "1",
    dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
@Mod.EventBusSubscriber(modid = ChallengeProbeMod.MOD_ID)
public final class ChallengeProbeMod {

    public static final String MOD_ID = "orthlib_challenge_probe";

    static final Item HELMET = item("helmet");
    static final Item SUIT = item("suit");
    /** Answers only through the pack's file, which the driver writes. */
    static final Item MASK = item("air_mask").setMaxDamage(10_000);
    static final Item FILTER = item("air_filter").setMaxStackSize(64);
    static final Item CELL = holder("air_cell", stack -> {
        var energy = new EnergyStorage(100_000);
        energy.receiveEnergy(100_000, false);
        return new ICapabilityProvider() {
            @Override
            public boolean hasCapability(Capability<?> capability, EnumFacing facing) {
                return capability == CapabilityEnergy.ENERGY;
            }

            @Override
            public <T> T getCapability(Capability<T> capability, EnumFacing facing) {
                return hasCapability(capability, facing) ? CapabilityEnergy.ENERGY.cast(energy) : null;
            }
        };
    });
    static final Item TANK = holder("air_tank", stack -> new FluidHandlerItemStack(stack, 10_000));

    /** A client starts one server for each world it opens, and names are taken once. */
    private boolean placeOpen;

    private static Item item(String name) {
        return new Item().setRegistryName(MOD_ID, name).setMaxStackSize(1);
    }

    /** An item whose stacks hold something for the pack's file to spend. */
    private static Item holder(String name, Function<ItemStack, ICapabilityProvider> capabilities) {
        return new Item() {
            @Override
            public ICapabilityProvider initCapabilities(ItemStack stack, NBTTagCompound nbt) {
                return capabilities.apply(stack);
            }
        }.setRegistryName(MOD_ID, name).setMaxStackSize(1);
    }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().registerAll(HELMET, SUIT, MASK, FILTER, CELL, TANK);
    }

    @Mod.EventHandler
    public void started(FMLServerStartedEvent event) {
        String output = System.getProperty("orthlib.challengeProbe.out");
        if (output == null) {
            if (placeOpen) return;
            placeOpen = true;
            ThinAirPlace.open();
            MinecraftForge.EVENT_BUS.register(ThinAirPlace.class);
            return;
        }
        MinecraftForge.EVENT_BUS.register(
            new ChallengeScenario(FMLCommonHandler.instance().getMinecraftServerInstance(), Path.of(output)));
    }
}
