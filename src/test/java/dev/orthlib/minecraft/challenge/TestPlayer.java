package dev.orthlib.minecraft.challenge;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.stats.StatBase;
import net.minecraft.util.DamageSource;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;

/** A server player with an inventory and saved data but no world, made without the game's constructor. */
class TestPlayer extends EntityPlayerMP {

    record Hurt(String type, float health) {
    }

    boolean creative;
    boolean spectator;
    boolean alive;
    boolean invulnerable;
    List<Hurt> hurts;
    List<String> messages;
    List<ItemStack> broken;
    Map<Potion, PotionEffect> effects;

    @SuppressWarnings("DataFlowIssue")
    private TestPlayer(WorldServer world) {
        super(null, world, new GameProfile(UUID.randomUUID(), "never"), new PlayerInteractionManager(world));
        throw new AssertionError("Never constructed");
    }

    static TestPlayer create() {
        return withData(new NBTTagCompound(), UUID.randomUUID());
    }

    /** The same player after a login or in a new body, with the given saved data. */
    static TestPlayer withData(NBTTagCompound entityData, UUID id) {
        TestPlayer player;
        try {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            var instance = unsafe.getDeclaredField("theUnsafe");
            instance.setAccessible(true);
            player = (TestPlayer) unsafe.getMethod("allocateInstance", Class.class)
                .invoke(instance.get(null), TestPlayer.class);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
        player.entityUniqueID = id;
        player.inventory = new InventoryPlayer(player);
        player.capabilities = new PlayerCapabilities();
        player.alive = true;
        player.hurts = new ArrayList<>();
        player.messages = new ArrayList<>();
        player.broken = new ArrayList<>();
        player.effects = new HashMap<>();
        for (String key : entityData.getKeySet()) player.getEntityData().setTag(key, entityData.getTag(key).copy());
        return player;
    }

    TestPlayer loggedInAgain() {
        return withData(getEntityData(), entityUniqueID);
    }

    void wear(ItemStack head) {
        inventory.armorInventory.set(3, head);
    }

    @Override
    public String getName() {
        return "tester";
    }

    @Override
    public UUID getUniqueID() {
        return entityUniqueID;
    }

    @Override
    public boolean isCreative() {
        return creative;
    }

    @Override
    public boolean isSpectator() {
        return spectator;
    }

    @Override
    public boolean isEntityAlive() {
        return alive;
    }

    @Override
    public boolean attackEntityFrom(DamageSource source, float amount) {
        if (invulnerable) return false;
        hurts.add(new Hurt(source.getDamageType(), amount));
        return true;
    }

    @Override
    public void sendStatusMessage(ITextComponent message, boolean actionBar) {
        messages.add(((TextComponentTranslation) message).getKey());
    }

    @Override
    public void renderBrokenItemStack(ItemStack stack) {
        broken.add(stack);
    }

    @Override
    public void addStat(StatBase stat, int amount) {
    }

    @Override
    public PotionEffect getActivePotionEffect(Potion potion) {
        return effects.get(potion);
    }

    @Override
    public void addPotionEffect(PotionEffect effect) {
        effects.put(effect.getPotion(), effect);
    }
}
