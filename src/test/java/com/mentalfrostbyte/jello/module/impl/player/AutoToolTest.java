package com.mentalfrostbyte.jello.module.impl.player;

import static org.junit.jupiter.api.Assertions.*;

import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import java.util.ArrayList;
import java.util.Collections;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class AutoToolTest {
    private static HolderLookup.RegistryLookup<Enchantment> enchantments;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        HolderLookup.Provider lookup = VanillaRegistries.createLookup();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(components -> components.apply());
        enchantments = lookup.lookupOrThrow(Registries.ENCHANTMENT);
    }

    private static ArrayList<ItemStack> hotbar() {
        return new ArrayList<>(Collections.nCopies(9, ItemStack.EMPTY));
    }

    private static ItemStack enchanted(final Item item, final ResourceKey<Enchantment> key, final int level) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(enchantments.getOrThrow(key), level);
        return stack;
    }

    @Test
    void registersAsSharedPlayerModuleOffByDefault() {
        ModuleManager manager = new ModuleManager();
        manager.registerAll();
        AutoTool module = manager.get(AutoTool.class);
        assertNotNull(module);
        assertEquals(ModuleCategory.PLAYER, module.getCategory());
        assertEquals(ModuleStyleFilter.SHARED, ModuleStyleFilter.styleOf(module));
        assertFalse(module.isEnabled());
    }

    @Test
    void picksHarvestCapableAndFastestToolAndRespectsEfficiency() {
        var bar = hotbar();
        bar.set(0, new ItemStack(Items.GOLDEN_PICKAXE));
        bar.set(2, new ItemStack(Items.IRON_PICKAXE));
        bar.set(5, enchanted(Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 3));

        // Diamond ore requires iron+ to drop: golden pickaxe is faster raw speed (12 vs 6) but cannot harvest drops.
        int bestForDiamondOre = AutoTool.selectBestSlot(
                bar, 0, Blocks.DIAMOND_ORE.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.NONE);
        assertEquals(5, bestForDiamondOre);

        // Dirt prefers a shovel over pickaxes.
        bar.set(7, new ItemStack(Items.DIAMOND_SHOVEL));
        int bestForDirt = AutoTool.selectBestSlot(
                bar, 2, Blocks.DIRT.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.NONE);
        assertEquals(7, bestForDirt);
    }

    @Test
    void durabilityGuardSkipsEndangeredToolsAndMovesOffEndangeredCurrentSlot() {
        var bar = hotbar();
        ItemStack almostBrokenDiamond = new ItemStack(Items.DIAMOND_PICKAXE);
        almostBrokenDiamond.setDamageValue(almostBrokenDiamond.getMaxDamage() - 2);
        bar.set(1, almostBrokenDiamond);
        bar.set(4, new ItemStack(Items.STONE_PICKAXE));

        // Holding slot 1 (endangered diamond pickaxe) should switch to slot 4 (healthy stone pickaxe).
        int chosen = AutoTool.selectBestSlot(
                bar, 1, Blocks.STONE.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.NONE);
        assertEquals(4, chosen);
    }

    @Test
    void avoidSwordsSkipsLeavesButSelectsSwordForCobwebAndTieBreakerPrefersSilkOrFortune() {
        var bar = hotbar();
        bar.set(0, ItemStack.EMPTY);
        bar.set(1, new ItemStack(Items.DIAMOND_SWORD));

        assertEquals(0, AutoTool.selectBestSlot(
                bar, 0, Blocks.OAK_LEAVES.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.NONE));
        assertEquals(1, AutoTool.selectBestSlot(
                bar, 0, Blocks.COBWEB.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.NONE));

        var picks = hotbar();
        picks.set(2, enchanted(Items.DIAMOND_PICKAXE, Enchantments.FORTUNE, 3));
        picks.set(6, enchanted(Items.DIAMOND_PICKAXE, Enchantments.SILK_TOUCH, 1));

        assertEquals(6, AutoTool.selectBestSlot(
                picks, 0, Blocks.DIAMOND_ORE.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.SILK_TOUCH));
        assertEquals(2, AutoTool.selectBestSlot(
                picks, 0, Blocks.DIAMOND_ORE.defaultBlockState(), true, 3, true, AutoTool.EnchantPreference.FORTUNE));
    }
}
