package com.mentalfrostbyte.jello.module.impl.player;

import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.misc.Notebot;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class AutoTool extends Module {
    public enum EnchantPreference { NONE, SILK_TOUCH, FORTUNE }

    private final BooleanSetting switchBack = register(new BooleanSetting(
            "Switch Back", "Restore the previous hotbar slot after mining stops.", true));
    private final BooleanSetting saveDurability = register(new BooleanSetting(
            "Save Durability", "Avoid selecting damageable tools at or below the durability threshold.", true));
    private final NumberSetting minDurability = register(new NumberSetting(
            "Min Durability", "Minimum remaining uses required on a damageable tool.", 3F, 1F, 50F, 1F));
    private final BooleanSetting avoidSwords = register(new BooleanSetting(
            "Avoid Swords", "Keep swords unselected unless they mine the target block significantly faster.", true));
    private final EnumSetting<EnchantPreference> preference = register(new EnumSetting<>(
            "Tie Breaker", "Preferred enchantment when multiple tools mine at the same speed.", EnchantPreference.NONE));

    private int savedSlot = -1;
    private int assignedSlot = -1;
    private int activeTicks;

    public AutoTool() {
        super(ModuleCategory.PLAYER, "AutoTool", "Switches to the fastest hotbar tool while mining blocks.");
        this.minDurability.visibleWhen(this.saveDurability::get);
    }

    @Override
    protected void onDisable() {
        restoreIfPossible();
        reset();
    }

    @EventTarget
    public void onWorld(final EventLoadWorld event) {
        reset();
    }

    @EventTarget
    public void onTick(final EventTick event) {
        if (!event.isPre() || this.savedSlot < 0) return;
        if (mc == null || mc.player == null || mc.gameMode == null || !mc.player.isAlive()) {
            reset();
            return;
        }
        var inventory = mc.player.getInventory();
        if (inventory.getSelectedSlot() != this.assignedSlot) {
            // Respect manual hotbar changes while mining.
            reset();
            return;
        }
        if (this.activeTicks > 0) {
            this.activeTicks--;
        }
        if (!mc.gameMode.isDestroying() && !mc.options.keyAttack.isDown() && this.activeTicks <= 0) {
            if (this.switchBack.get()) {
                inventory.setSelectedSlot(this.savedSlot);
                mc.gameMode.syncCarriedItem();
            }
            reset();
        }
    }

    public static void onMineBlock(final Minecraft client, final BlockPos pos) {
        AutoTool module = Modules.enabled(AutoTool.class);
        if (module == null || client.player == null || client.level == null || client.gameMode == null) return;
        var player = client.player;
        if (!player.isAlive() || player.isSpectator() || player.getAbilities().instabuild
                || player.isUsingItem() || AutoPearl.isRescuing()) {
            return;
        }

        BlockState state = client.level.getBlockState(pos);
        if (state.isAir() || state.getDestroySpeed(client.level, pos) <= 0.0F) return;
        if (Modules.enabled(Notebot.class) != null && state.is(Blocks.NOTE_BLOCK)) return;

        var inventory = player.getInventory();
        int current = inventory.getSelectedSlot();
        List<ItemStack> hotbar = IntStream.range(0, 9).mapToObj(inventory::getItem).toList();
        int best = selectBestSlot(
                hotbar,
                current,
                state,
                module.saveDurability.get(),
                module.minDurability.getInt(),
                module.avoidSwords.get(),
                module.preference.get()
        );
        if (best == current) {
            if (module.savedSlot >= 0 && current == module.assignedSlot) {
                module.activeTicks = 2;
            }
            return;
        }
        if (best >= 0 && best < 9) {
            if (module.savedSlot < 0) {
                module.savedSlot = current;
            }
            inventory.setSelectedSlot(best);
            module.assignedSlot = best;
            module.activeTicks = 2;
            client.gameMode.syncCarriedItem();
        }
    }

    static int selectBestSlot(
            final List<ItemStack> hotbar,
            final int currentSlot,
            final BlockState state,
            final boolean saveDurability,
            final int minRemaining,
            final boolean avoidSwords,
            final EnchantPreference preference
    ) {
        if (hotbar.isEmpty()) return currentSlot;
        int safeCurrent = Math.clamp(currentSlot, 0, hotbar.size() - 1);
        ItemStack currentStack = hotbar.get(safeCurrent);
        boolean currentEndangered = saveDurability && isEndangered(currentStack, minRemaining);

        int bestSlot = currentEndangered ? -1 : safeCurrent;
        float bestScore = currentEndangered ? -1.0F : scoreTool(currentStack, state, avoidSwords, preference);

        for (int slot = 0; slot < Math.min(9, hotbar.size()); slot++) {
            ItemStack candidate = hotbar.get(slot);
            if (saveDurability && isEndangered(candidate, minRemaining)) continue;
            float score = scoreTool(candidate, state, avoidSwords, preference);
            if (score > bestScore + 1.0e-4F) {
                bestScore = score;
                bestSlot = slot;
            }
        }
        return bestSlot >= 0 ? bestSlot : safeCurrent;
    }

    static float scoreTool(
            final ItemStack stack,
            final BlockState state,
            final boolean avoidSwords,
            final EnchantPreference preference
    ) {
        boolean requiresTool = state.requiresCorrectToolForDrops();
        boolean correctForItem = !stack.isEmpty() && stack.isCorrectToolForDrops(state);
        boolean canHarvest = !requiresTool || correctForItem;
        float divisor = canHarvest ? 30.0F : 100.0F;
        float harvestTierBonus = requiresTool && correctForItem ? 1000.0F : 0.0F;

        if (stack.isEmpty()) {
            return harvestTierBonus + 1.0F / divisor;
        }
        float base = stack.getDestroySpeed(state);
        if (avoidSwords && stack.is(ItemTags.SWORDS) && base <= 2.0F && !correctForItem) {
            return 0.5F / divisor;
        }
        float effective = base;
        if (base > 1.0F) {
            int efficiency = enchantmentLevel(stack, Enchantments.EFFICIENCY);
            if (efficiency > 0) {
                effective += efficiency * efficiency + 1.0F;
            }
            effective += switch (preference) {
                case NONE -> 0.0F;
                case SILK_TOUCH -> enchantmentLevel(stack, Enchantments.SILK_TOUCH) > 0 ? 0.05F : 0.0F;
                case FORTUNE -> enchantmentLevel(stack, Enchantments.FORTUNE) * 0.01F;
            };
        }
        return harvestTierBonus + effective / divisor;
    }

    static boolean isEndangered(final ItemStack stack, final int minRemaining) {
        return !stack.isEmpty()
                && stack.isDamageableItem()
                && (stack.getMaxDamage() - stack.getDamageValue()) <= minRemaining;
    }

    private static int enchantmentLevel(final ItemStack stack, final ResourceKey<Enchantment> key) {
        for (var entry : stack.getEnchantments().entrySet()) {
            if (entry.getKey().is(key)) return entry.getIntValue();
        }
        return 0;
    }

    private void restoreIfPossible() {
        if (this.switchBack.get() && this.savedSlot >= 0 && mc != null && mc.player != null) {
            var inventory = mc.player.getInventory();
            if (inventory.getSelectedSlot() == this.assignedSlot) {
                inventory.setSelectedSlot(this.savedSlot);
                if (mc.gameMode != null) {
                    mc.gameMode.syncCarriedItem();
                }
            }
        }
    }

    private void reset() {
        this.savedSlot = -1;
        this.assignedSlot = -1;
        this.activeTicks = 0;
    }
}
