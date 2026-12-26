package dev.orthlib.minecraft.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.validation.DecodeResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fluids.capability.templates.FluidHandlerItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The pack file's entries, read from JSON and run by the step. */
class AnswerSpendingTest {

    private static final double EXACT = 1e-9;

    private static Item cell;
    private static Item tank;

    @TempDir
    Path folder;

    private final StepFixture game = new StepFixture();
    private final AnswerFile answers = new AnswerFile(game.log);
    private final TestPlayer player = TestPlayer.create();

    @BeforeAll
    static void bootstrap() throws ReflectiveOperationException {
        Bootstrap.register();
        // Forge fills these in while it loads mods, which a unit test does not do.
        if (CapabilityEnergy.ENERGY == null) CapabilityEnergy.ENERGY = capability("energy");
        if (CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY == null) {
            CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY = capability("fluid item");
        }
        cell = new Item() {
            @Override
            public ICapabilityProvider initCapabilities(ItemStack stack, NBTTagCompound nbt) {
                return new Cell();
            }
        };
        tank = new Item() {
            @Override
            public ICapabilityProvider initCapabilities(ItemStack stack, NBTTagCompound nbt) {
                return new FluidHandlerItemStack(stack, 10_000);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> Capability<T> capability(String name) throws ReflectiveOperationException {
        Constructor<?> constructor = Capability.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return (Capability<T>) constructor.newInstance(name, null, (Callable<Object>) () -> null);
    }

    /** An energy cell that gives at most 100 in one call. */
    private static final class Cell implements ICapabilityProvider {

        final EnergyStorage energy = new EnergyStorage(10_000, 10_000, 100);

        @Override
        public boolean hasCapability(Capability<?> capability, EnumFacing facing) {
            return capability == CapabilityEnergy.ENERGY;
        }

        @Override
        public <T> T getCapability(Capability<T> capability, EnumFacing facing) {
            return hasCapability(capability, facing) ? CapabilityEnergy.ENERGY.cast(energy) : null;
        }
    }

    private static ItemStack charged(int amount) {
        ItemStack stack = new ItemStack(cell);
        energy(stack).receiveEnergy(amount, false);
        return stack;
    }

    private static IEnergyStorage energy(ItemStack stack) {
        return stack.getCapability(CapabilityEnergy.ENERGY, null);
    }

    private static ItemStack filled(int amount) {
        ItemStack stack = new ItemStack(tank);
        IFluidHandlerItem handler = stack.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null);
        handler.fill(new FluidStack(FluidRegistry.WATER, amount), true);
        return stack;
    }

    private static int water(ItemStack stack) {
        FluidStack there = FluidUtil.getFluidContained(stack);
        return there == null ? 0 : there.amount;
    }

    /** An entry for the head, hands and inventory that covers air in full. */
    private static String entry(String target, String spend) {
        return "{ " + target + ", \"where\": [\"head\", \"hands\", \"inventory\"], \"challenge\": \"orthlib:air\", "
            + "\"share\": 1, \"spend\": { " + spend + " } }";
    }

    private static String item(String name) {
        return "\"item\": \"" + name + "\", \"meta\": \"any\"";
    }

    private static String file(String... entries) {
        return "{ \"version\": 1, \"answers\": [" + String.join(",", entries) + "] }";
    }

    /**
     * Reads the file and gives its entries to the step. The test's own items are not registered, so entries naming
     * {@code minecraft:stick} stand for them where one is given.
     */
    private void use(Item standIn, String... entries) {
        try {
            Path path = folder.resolve("answers.json");
            Files.writeString(path, file(entries));
            answers.load(path);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        game.file = answers.entries().stream().map(entry -> standIn != null && entry.item() == Items.STICK
            ? new AnswerFile.Entry(entry.line(), standIn, entry.effect(), entry.fluid()) : entry).toList();
        game.fileIds = answers.ids();
    }

    private double airAfter(int seconds) {
        game.seconds(seconds, player);
        return game.load(player, StepFixture.AIR);
    }

    private void hold(int slot, ItemStack stack) {
        player.inventory.mainInventory.set(slot, stack);
    }

    private ItemStack slot(int slot) {
        return player.inventory.mainInventory.get(slot);
    }

    private static int paid(TestPlayer who, String entry) {
        return PlayerLoads.read(who.getEntityData()).timeLeft(entry, 0);
    }

    @Test
    void energyIsPaidForEachPeriodAndAllOfItOrNone() {
        game.thinAir();
        use(cell, entry(item("minecraft:stick"), "\"energy\": 2, \"everyTicks\": 1"));
        hold(0, charged(90));
        assertEquals(0, airAfter(2));
        assertEquals(10, energy(slot(0)).getEnergyStored());
        assertEquals(1.0 / 90, airAfter(1), EXACT, "40 are wanted and 10 are there");
        assertEquals(10, energy(slot(0)).getEnergyStored(), "nothing is taken");
    }

    @Test
    void energyPastWhatOneCallGivesIsNotPaid() {
        game.thinAir();
        use(cell, entry(item("minecraft:stick"), "\"energy\": 101, \"everyTicks\": 20"));
        hold(0, charged(10_000));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        assertEquals(10_000, energy(slot(0)).getEnergyStored());
    }

    @Test
    void aLongPeriodIsPaidOnceAndCoversEveryStepOfIt() {
        game.thinAir();
        use(cell, entry(item("minecraft:stick"), "\"energy\": 100, \"everyTicks\": 600"));
        hold(0, charged(200));
        game.seconds(30, player);
        assertEquals(100, energy(slot(0)).getEnergyStored());
        game.seconds(1, player);
        assertEquals(0, energy(slot(0)).getEnergyStored());
        assertEquals(0, airAfter(29));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void fluidIsDrainedAllOrNone() {
        game.thinAir();
        use(tank, entry(item("minecraft:stick"), "\"fluid\": \"water\", \"amount\": 100, \"everyTicks\": 20"));
        hold(0, filled(250));
        assertEquals(0, airAfter(2));
        assertEquals(50, water(slot(0)));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        assertEquals(50, water(slot(0)));
        assertEquals(List.of(), game.log.lines);
    }

    @Test
    void theFluidsContainerGoesBackIntoItsSlot() {
        game.thinAir();
        use(null, entry(item("minecraft:water_bucket"), "\"fluid\": \"water\", \"amount\": 1000, \"everyTicks\": 20"));
        hold(3, new ItemStack(Items.WATER_BUCKET));
        player.inventory.offHandInventory.set(0, new ItemStack(Items.WATER_BUCKET));
        assertEquals(0, airAfter(1));
        assertSame(Items.BUCKET, slot(3).getItem(), "carried goes before held");
        assertSame(Items.WATER_BUCKET, player.inventory.offHandInventory.getFirst().getItem(), "one payment");
        assertEquals(0, airAfter(1));
        assertSame(Items.BUCKET, player.inventory.offHandInventory.getFirst().getItem());
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void theTimePaidInFluidOutlastsTheFullContainer() {
        game.thinAir();
        use(null, entry(item("minecraft:water_bucket"), "\"fluid\": \"water\", \"amount\": 1000, \"everyTicks\": 1200"));
        String id = answers.entries().getFirst().line().id();
        hold(0, new ItemStack(Items.WATER_BUCKET));
        assertEquals(0, airAfter(1));
        assertSame(Items.BUCKET, slot(0).getItem());
        hold(0, ItemStack.EMPTY);
        assertEquals(0, airAfter(59));
        assertEquals(0, paid(player, id));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void thePriceInFluidComesFromOneContainer() {
        game.thinAir();
        use(tank, entry(item("minecraft:stick"), "\"fluid\": \"water\", \"amount\": 100, \"everyTicks\": 20"));
        hold(0, filled(60));
        hold(1, filled(60));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        assertEquals(60, water(slot(0)));
        assertEquals(60, water(slot(1)));
    }

    @Test
    void anEmptiedContainerIsNotDrainedAgainByAnotherEntry() {
        game.thinAir();
        game.source("place:heat", StepFixture.HEAT,
            (who, position) -> dev.orthlib.api.challenge.Reading.of(60, 1.0 / 60));
        String spend = "\"fluid\": \"water\", \"amount\": 1000, \"everyTicks\": 20";
        use(null, entry(item("minecraft:water_bucket"), spend),
            entry(item("minecraft:water_bucket"), spend).replace("orthlib:air", "orthlib:heat"));
        game.answerItem("test:code", Items.WATER_BUCKET, BodyPlace.HANDS, StepFixture.HEAT,
            (need, stack) -> fail("replaced, and the bucket is gone"));
        hold(0, new ItemStack(Items.WATER_BUCKET));
        game.seconds(1, player);
        assertSame(Items.BUCKET, slot(0).getItem());
        assertEquals(0, game.load(player, StepFixture.AIR));
        assertEquals(1.0 / 60, game.load(player, StepFixture.HEAT), EXACT);
    }

    @Test
    void aPileOrAnItemWithoutTheCapabilityCoversNothing() {
        game.thinAir();
        use(tank, entry(item("minecraft:stick"), "\"fluid\": \"water\", \"amount\": 1, \"everyTicks\": 1"),
            entry(item("minecraft:apple"), "\"energy\": 1, \"everyTicks\": 1"),
            entry(item("minecraft:bread"), "\"fluid\": \"water\", \"amount\": 1, \"everyTicks\": 1"),
            entry(item("minecraft:bucket"), "\"fluid\": \"water\", \"amount\": 1, \"everyTicks\": 1"));
        ItemStack pile = filled(1_000);
        pile.setCount(2);
        hold(0, pile);
        hold(1, new ItemStack(Items.APPLE));
        hold(2, new ItemStack(Items.BREAD));
        hold(3, new ItemStack(Items.BUCKET, 2));
        assertEquals(5.0 / 90, airAfter(5), EXACT);
        assertEquals(2, slot(0).getCount());
        assertEquals(1_000, water(slot(0)));
        assertEquals(List.of(), game.log.lines);
    }

    @Test
    void itemsAreUsedUpAndTheLastOneCoversOnToItsEnd() {
        game.thinAir();
        use(null, entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 200"));
        hold(0, new ItemStack(Items.COAL, 1));
        hold(9, new ItemStack(Items.COAL, 1));
        assertEquals(0, airAfter(1));
        assertEquals(1, slot(0).getCount(), "one payment, the carried one first");
        assertTrue(slot(9).isEmpty());
        assertEquals(0, airAfter(10));
        assertTrue(slot(0).isEmpty());
        assertEquals(0, airAfter(9), "none is left, and the time is");
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void aPriceInItemsIsGatheredFromSeveralStacksOrNotTakenAtAll() {
        game.thinAir();
        use(null, entry(item("minecraft:coal"), "\"items\": 3, \"everyTicks\": 100"));
        hold(0, new ItemStack(Items.COAL, 2));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        assertEquals(2, slot(0).getCount());
        hold(1, new ItemStack(Items.COAL, 2));
        airAfter(1);
        assertEquals(1, slot(0).getCount());
        assertTrue(slot(1).isEmpty());
        assertEquals(List.of(), game.log.lines);
    }

    @Test
    void timePaidInItemsOutlastsALogin() {
        game.thinAir();
        use(null, entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 200"));
        String id = answers.entries().getFirst().line().id();
        hold(0, new ItemStack(Items.COAL));
        game.seconds(3, player);
        assertEquals(140, paid(player, id));
        TestPlayer back = player.loggedInAgain();
        game.step = game.newStep();
        game.seconds(7, back);
        assertEquals(0, game.load(back, StepFixture.AIR));
        assertEquals(0, paid(back, id));
        game.seconds(1, back);
        assertEquals(1.0 / 90, game.load(back, StepFixture.AIR), EXACT);
    }

    @Test
    void twoEntriesForOneItemEachTakeTheirOwn() {
        game.thinAir();
        game.source("place:heat", StepFixture.HEAT,
            (who, position) -> dev.orthlib.api.challenge.Reading.of(60, 1.0 / 60));
        String air = entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 100");
        use(null, air, air.replace("orthlib:air", "orthlib:heat"));
        hold(0, new ItemStack(Items.COAL, 10));
        game.seconds(10, player);
        assertEquals(6, slot(0).getCount());
        assertEquals(0, game.load(player, StepFixture.HEAT));
    }

    @Test
    void anOreNameTakesAnyOfItsItems() {
        game.thinAir();
        // Vanilla lists every plank under this name, whatever its variant.
        use(null, entry("\"ore\": \"plankWood\"", "\"items\": 1, \"everyTicks\": 20"));
        ItemStack birch = new ItemStack(net.minecraft.init.Blocks.PLANKS, 1, 2);
        hold(0, birch);
        game.answerItem("test:planks", birch.getItem(), BodyPlace.INVENTORY, StepFixture.AIR,
            (need, stack) -> fail("replaced"));
        assertEquals(0, airAfter(1));
        assertTrue(slot(0).isEmpty());
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void anEffectCoversWhileThePlayerHasItAndSparesTheSupplies() {
        game.thinAir();
        use(null, "{ \"effect\": \"minecraft:water_breathing\", \"challenge\": \"orthlib:air\", \"share\": 1 }",
            entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 20"));
        hold(0, new ItemStack(Items.COAL, 5));
        player.effects.put(MobEffects.WATER_BREATHING, new PotionEffect(MobEffects.WATER_BREATHING, 100));
        assertEquals(0, airAfter(5));
        assertEquals(5, slot(0).getCount());
        player.effects.clear();
        hold(0, ItemStack.EMPTY);
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void unknownNamesAreLoggedAndSkipped() {
        use(null, entry(item("gone:mask"), "\"items\": 1, \"everyTicks\": 1"),
            entry("\"ore\": \"noSuchOre\"", "\"items\": 1, \"everyTicks\": 1"),
            entry("\"ore\": \"\"", "\"items\": 1, \"everyTicks\": 1"),
            "{ \"effect\": \"gone:cooled\", \"challenge\": \"orthlib:air\", \"share\": 1 }",
            entry(item("minecraft:stick"), "\"fluid\": \"no_such_fluid\", \"amount\": 1, \"everyTicks\": 1"),
            entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 1"));
        assertEquals(1, answers.entries().size());
        assertEquals(6, answers.ids().orElseThrow().size());
        assertEquals(5, game.log.lines.size(), game.log.lines.toString());
        for (String name : List.of("gone:mask", "noSuchOre", "\"\"", "gone:cooled", "no_such_fluid")) {
            assertTrue(game.log.lines.stream().anyMatch(line -> line.contains(name)), name);
        }
        assertFalse(net.minecraftforge.oredict.OreDictionary.doesOreNameExist("noSuchOre"), "asking made no name");
    }

    @Test
    void eachRefusedFormNamesItsPlace() throws Exception {
        String good = entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 1");
        String effect = "{ \"effect\": \"minecraft:speed\", \"challenge\": \"orthlib:air\", \"share\": 1 }";
        var refused = Map.ofEntries(
            Map.entry(good.replace(item("minecraft:coal"), "\"meta\": \"any\""), "answers[0]"),
            Map.entry(good.replace("\"meta\": \"any\"", "\"meta\": \"any\", \"ore\": \"coal\""), "answers[0]"),
            Map.entry(good.replace("\"meta\": \"any\"", "\"effect\": \"minecraft:speed\""), "answers[0]"),
            Map.entry(good.replace(item("minecraft:coal"), "\"ore\": \"coal\", \"meta\": \"any\""), "answers[0].meta"),
            Map.entry(good.replace(item("minecraft:coal"), "\"ore\": 1"), "answers[0].ore"),
            Map.entry(good.replace(", \"meta\": \"any\"", ""), "answers[0].meta"),
            Map.entry(effect.replace("minecraft:speed", "speed"), "answers[0].effect"),
            Map.entry(effect.replace(" }", ", \"where\": [\"head\"] }"), "answers[0].where"),
            Map.entry(effect.replace(" }", ", \"spend\": {} }"), "answers[0].spend"),
            Map.entry(effect.replace(" }", ", \"meta\": \"any\" }"), "answers[0].meta"),
            Map.entry(good.replace("\"items\": 1, ", ""), "answers[0].spend"),
            Map.entry(good.replace("\"items\": 1", "\"items\": 1, \"energy\": 1"), "answers[0].spend"),
            Map.entry(good.replace("\"items\": 1", "\"items\": 0"), "answers[0].spend.items"),
            Map.entry(good.replace("\"items\": 1", "\"energy\": 100000001"), "answers[0].spend.energy"),
            Map.entry(good.replace("\"items\": 1", "\"items\": 1, \"amount\": 1"), "answers[0].spend.amount"),
            Map.entry(good.replace("\"items\": 1", "\"fluid\": \"water\""), "answers[0].spend.amount"),
            Map.entry(good.replace("\"items\": 1", "\"fluid\": 1, \"amount\": 1"), "answers[0].spend.fluid"),
            Map.entry(good.replace("\"items\": 1, \"everyTicks\": 1", "\"items\": 1"), "answers[0].spend.everyTicks"));
        for (var bad : refused.entrySet()) {
            var result = AnswerFile.read(
                new ByteArrayInputStream(file(bad.getKey()).getBytes(StandardCharsets.UTF_8)));
            var problem = assertInstanceOf(DecodeResult.Rejected.class, result, bad.getKey()).problem();
            assertEquals(bad.getValue(), problem.path().toString().replaceAll("\\['(\\w+)']", ".$1").substring(2), bad.getKey());
        }
    }

    @Test
    void thePaidTimeOfEveryKindIsSavedUnderItsEntry() {
        game.thinAir();
        use(cell, entry(item("minecraft:stick"), "\"energy\": 1, \"everyTicks\": 50"));
        hold(0, charged(100));
        game.seconds(1, player);
        String id = answers.ids().orElseThrow().iterator().next();
        assertTrue(id.startsWith("minecraft:stick any orthlib:air "), id);
        assertEquals(30, paid(player, id));
    }

    @Test
    void anUnchangedCodeAnswerSeesTheStackInTheSlot() {
        game.thinAir();
        Item mask = new Item();
        var seen = new ItemStack[1];
        game.answerItem("test:mask", mask, BodyPlace.INVENTORY, StepFixture.AIR, (need, stack) -> {
            seen[0] = stack;
            return Cover.full();
        });
        ItemStack stack = new ItemStack(mask);
        hold(0, stack);
        game.seconds(1, player);
        assertSame(stack, seen[0]);
    }

    @Test
    void anOreEntryGoesOnMatchingTheItemItHasDamaged() {
        game.thinAir();
        net.minecraftforge.oredict.OreDictionary.registerOre("orthlibTestMask", Items.IRON_CHESTPLATE);
        use(null, entry("\"ore\": \"orthlibTestMask\"", "\"durability\": 1, \"everyTicks\": 1"));
        game.answerItem("test:chestplate", Items.IRON_CHESTPLATE, BodyPlace.INVENTORY, StepFixture.AIR,
            (need, stack) -> fail("replaced, damaged or not"));
        hold(0, new ItemStack(Items.IRON_CHESTPLATE, 1, 7));
        assertEquals(0, airAfter(3));
        assertEquals(67, slot(0).getItemDamage());
    }

    @Test
    void anItemThatGivesItsDurabilityOnlyPerStackIsDamageableToo() {
        game.thinAir();
        Item worn = new Item() {
            @Override
            public int getMaxDamage(ItemStack stack) {
                return 100;
            }
        };
        net.minecraftforge.oredict.OreDictionary.registerOre("orthlibTestWorn", worn);
        use(null, entry("\"ore\": \"orthlibTestWorn\"", "\"durability\": 1, \"everyTicks\": 1"));
        game.answerItem("test:worn", worn, BodyPlace.INVENTORY, StepFixture.AIR,
            (need, stack) -> fail("replaced, damaged or not"));
        hold(0, new ItemStack(worn));
        assertEquals(0, airAfter(3));
        assertEquals(60, slot(0).getItemDamage());
    }

    @Test
    void aDurabilityEntryOnAnOreNamePaysOnceAPeriod() {
        game.thinAir();
        net.minecraftforge.oredict.OreDictionary.registerOre("orthlibTestHelmet", Items.IRON_HELMET);
        use(null, entry("\"ore\": \"orthlibTestHelmet\"", "\"durability\": 3, \"everyTicks\": 100"));
        hold(0, new ItemStack(Items.IRON_HELMET));
        assertEquals(0, airAfter(5));
        assertEquals(3, slot(0).getItemDamage());
        assertEquals(0, airAfter(1));
        assertEquals(6, slot(0).getItemDamage());
    }

    @Test
    void aHandlerThatGivesLessThanItOfferedIsPausedAndLoggedOnce() {
        game.thinAir();
        var energy = new EnergyStorage(10_000, 10_000, 10_000, 10_000) {
            @Override
            public int extractEnergy(int most, boolean simulate) {
                return super.extractEnergy(simulate ? most : most / 2, simulate);
            }
        };
        Item weak = new Item() {
            @Override
            public ICapabilityProvider initCapabilities(ItemStack stack, NBTTagCompound nbt) {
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
            }
        };
        use(weak, entry(item("minecraft:stick"), "\"energy\": 10, \"everyTicks\": 20"));
        hold(0, new ItemStack(weak));
        assertEquals(10.0 / 90, airAfter(10), EXACT);
        assertEquals(9_995, energy.getEnergyStored(), "asked once");
        airAfter(60);
        assertEquals(9_990, energy.getEnergyStored(), "and again after a minute");
        assertEquals(1, game.log.lines.size(), game.log.lines.toString());
    }

    @Test
    void aTankThatDrainsLessThanItOfferedIsPausedAndLoggedOnce() {
        game.thinAir();
        Item weak = new Item() {
            @Override
            public ICapabilityProvider initCapabilities(ItemStack stack, NBTTagCompound nbt) {
                return new FluidHandlerItemStack(stack, 10_000) {
                    @Override
                    public FluidStack drain(FluidStack wanted, boolean doDrain) {
                        return super.drain(doDrain ? new FluidStack(wanted, wanted.amount / 2) : wanted, doDrain);
                    }
                };
            }
        };
        use(weak, entry(item("minecraft:stick"), "\"fluid\": \"water\", \"amount\": 10, \"everyTicks\": 20"));
        ItemStack stack = new ItemStack(weak);
        stack.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null)
            .fill(new FluidStack(FluidRegistry.WATER, 1_000), true);
        hold(0, stack);
        assertEquals(10.0 / 90, airAfter(10), EXACT);
        assertEquals(995, water(slot(0)), "asked once");
        assertEquals(1, game.log.lines.size(), game.log.lines.toString());
    }

    @Test
    void theLastPartOfAPeriodCoversAWholeStepWhereNoMoreCanBePaid() {
        game.thinAir();
        use(null, entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 30"));
        String id = answers.entries().getFirst().line().id();
        hold(0, new ItemStack(Items.COAL));
        assertEquals(0, airAfter(1));
        assertEquals(10, paid(player, id));
        assertEquals(0, airAfter(1));
        assertEquals(0, paid(player, id));
        assertEquals(1.0 / 90, airAfter(1), EXACT);

        use(cell, entry(item("minecraft:stick"), "\"energy\": 1, \"everyTicks\": 30"));
        hold(0, charged(1));
        assertEquals(0, airAfter(2));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void aStackWithoutTheEnergyCapabilityDoesNotCoverOnAnothersTime() {
        game.thinAir();
        Item sometimes = new Item() {
            @Override
            public ICapabilityProvider initCapabilities(ItemStack stack, NBTTagCompound nbt) {
                return stack.getMetadata() == 0 ? new Cell() : null;
            }
        };
        use(sometimes, entry(item("minecraft:stick"), "\"energy\": 1, \"everyTicks\": 200"));
        ItemStack powered = new ItemStack(sometimes);
        energy(powered).receiveEnergy(100, false);
        hold(0, powered);
        assertEquals(0, airAfter(1));
        hold(0, new ItemStack(sometimes, 1, 1));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
    }

    @Test
    void anEntryForItemsTakesOnlyFromItsPlaces() {
        game.thinAir();
        use(null, entry(item("minecraft:coal"), "\"items\": 1, \"everyTicks\": 20")
            .replace("\"head\", \"hands\", \"inventory\"", "\"hands\""));
        hold(9, new ItemStack(Items.COAL, 5));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        assertEquals(5, slot(9).getCount());
        player.inventory.offHandInventory.set(0, new ItemStack(Items.COAL, 2));
        airAfter(1);
        assertEquals(1, player.inventory.offHandInventory.getFirst().getCount());
        assertEquals(5, slot(9).getCount());
    }

    @Test
    void anEntryTakenOutOfTheFileLeavesTheCodeAnswerInItsPlaceAgain() {
        game.thinAir();
        game.answerItem("test:coal", Items.COAL, BodyPlace.INVENTORY, StepFixture.AIR, (need, stack) -> Cover.full());
        use(null, entry(item("minecraft:coal"), "\"items\": 5, \"everyTicks\": 20"));
        hold(0, new ItemStack(Items.COAL));
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        use(null);
        assertTrue(airAfter(1) < 1.0 / 90);
    }
}
