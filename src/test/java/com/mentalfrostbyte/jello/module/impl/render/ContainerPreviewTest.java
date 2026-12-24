package com.mentalfrostbyte.jello.module.impl.render;

import static org.junit.jupiter.api.Assertions.*;

import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ContainerPreviewTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        HolderLookup.Provider lookup = VanillaRegistries.createLookup();
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(components -> components.apply());
    }

    @Test
    void registersAsSharedRenderModuleAndCreatesClientTooltipComponent() {
        ModuleManager manager = new ModuleManager();
        manager.registerAll();
        ContainerPreview module = manager.get(ContainerPreview.class);
        assertNotNull(module);
        assertEquals(ModuleCategory.RENDER, module.getCategory());
        assertEquals(ModuleStyleFilter.SHARED, ModuleStyleFilter.styleOf(module));
        assertFalse(module.isEnabled());

        ContainerPreviewTooltip data = new ContainerPreviewTooltip(
                List.of(new ItemStack(Items.DIAMOND, 12)), 1, 1, ContainerPreview.SHULKER_ACCENT);
        ClientTooltipComponent client = ClientTooltipComponent.create(data);
        assertInstanceOf(ClientContainerPreviewTooltip.class, client);
        assertEquals(26, client.getWidth(null));
        assertEquals(28, client.getHeight(null));
    }

    @Test
    void buildsFullAndCompactShulkerGridsWithDyeTint() {
        ContainerPreview module = new ContainerPreview();
        ItemStack emptyBox = new ItemStack(Items.CYAN_SHULKER_BOX);
        assertTrue(module.buildPreview(emptyBox).isEmpty());

        List<ItemStack> contents = new ArrayList<>(Collections.nCopies(27, ItemStack.EMPTY));
        contents.set(0, new ItemStack(Items.DIAMOND, 8));
        contents.set(14, new ItemStack(Items.GOLDEN_APPLE, 3));
        ItemStack filledBox = new ItemStack(Items.CYAN_SHULKER_BOX);
        filledBox.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));

        ContainerPreviewTooltip full = module.buildPreview(filledBox).orElseThrow();
        assertEquals(9, full.columns());
        assertEquals(3, full.rows());
        assertEquals(27, full.items().size());
        assertEquals(8, full.items().get(0).getCount());
        assertEquals(3, full.items().get(14).getCount());
        int expectedTint = 0xFF000000 | (DyeColor.CYAN.getTextureDiffuseColor() & 0x00FFFFFF);
        assertEquals(expectedTint, full.accentRgb());

        BooleanSetting compact = (BooleanSetting) module.setting("Compact Rows").orElseThrow();
        compact.set(true);
        ContainerPreviewTooltip compacted = module.buildPreview(filledBox).orElseThrow();
        assertEquals(2, compacted.columns());
        assertEquals(1, compacted.rows());
        assertEquals(2, compacted.items().size());
    }

    @Test
    void respectsContainerDimensionsAndClearsEnderSnapshotOnWorldChange() {
        assertEquals(5, ContainerPreview.naturalColumns(new ItemStack(Items.HOPPER)));
        assertEquals(3, ContainerPreview.naturalColumns(new ItemStack(Items.DISPENSER)));
        assertEquals(6, ContainerPreview.naturalColumns(new ItemStack(Items.CHISELED_BOOKSHELF)));

        ContainerPreview module = new ContainerPreview();
        ItemStack enderChest = new ItemStack(Items.ENDER_CHEST);
        assertTrue(module.buildPreview(enderChest).isEmpty());

        List<ItemStack> snapshot = new ArrayList<>(Collections.nCopies(27, ItemStack.EMPTY));
        snapshot.set(4, new ItemStack(Items.TOTEM_OF_UNDYING));
        module.setEnderSnapshotForTest(snapshot);

        ContainerPreviewTooltip preview = module.buildPreview(enderChest).orElseThrow();
        assertEquals(9, preview.columns());
        assertEquals(3, preview.rows());
        assertTrue(preview.items().get(4).is(Items.TOTEM_OF_UNDYING));

        module.onWorld(new EventLoadWorld());
        assertTrue(module.buildPreview(enderChest).isEmpty());
    }
}
