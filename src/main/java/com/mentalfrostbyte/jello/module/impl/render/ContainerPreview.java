package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.block.BrewingStandBlock;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.DecoratedPotBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ShelfBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;

public final class ContainerPreview extends Module {
    static final int DEFAULT_ACCENT = 0xFF5A7285;
    static final int SHULKER_ACCENT = 0xFF976997;
    static final int ENDER_ACCENT = 0xFF2C8C7E;
    private static final int MAX_PREVIEW_SLOTS = 54;

    private final BooleanSetting compact = register(new BooleanSetting(
            "Compact Rows", "Collapse sparse container previews to non-empty items.", false));
    private final BooleanSetting shulkerTint = register(new BooleanSetting(
            "Shulker Tint", "Tint the preview border using the shulker box or container color.", true));
    private final BooleanSetting hideTextList = register(new BooleanSetting(
            "Hide Text List", "Hide vanilla's text summary lines when a visual grid is shown.", true));
    private final BooleanSetting enderChest = register(new BooleanSetting(
            "Ender Chest", "Preview the last opened ender chest when hovering an ender chest item.", true));

    private List<ItemStack> enderSnapshot = List.of();

    public ContainerPreview() {
        super(ModuleCategory.RENDER, "ContainerPreview",
                "Shows a visual item grid inside shulker box, storage and ender chest tooltips.");
    }

    @EventTarget
    public void onWorld(final EventLoadWorld event) {
        this.enderSnapshot = List.of();
    }

    @EventTarget
    public void onTick(final EventTick event) {
        if (!event.isPre() || mc == null || mc.player == null) return;
        if (!(mc.gui.screen() instanceof MenuAccess<?> screen)) return;
        if (!(mc.player.containerMenu instanceof ChestMenu menu) || screen.getMenu() != menu) return;
        if (!menu.hasReceivedInitialContents() || menu.getRowCount() != 3) return;
        if (!isEnderChestTitle(mc.gui.screen().getTitle())) return;

        List<ItemStack> copy = new ArrayList<>(27);
        for (int i = 0; i < 27 && i < menu.slots.size(); i++) {
            copy.add(menu.getSlot(i).getItem().copy());
        }
        this.enderSnapshot = Collections.unmodifiableList(copy);
    }

    void setEnderSnapshotForTest(final List<ItemStack> snapshot) {
        this.enderSnapshot = snapshot.stream().map(ItemStack::copy).toList();
    }

    public static Optional<TooltipComponent> resolveTooltipImage(final ItemStack stack) {
        if (stack.isEmpty()) return Optional.empty();
        ContainerPreview module = Modules.enabled(ContainerPreview.class);
        if (module == null) return Optional.empty();
        TooltipDisplay display = stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT);
        if (!display.shows(DataComponents.CONTAINER)) return Optional.empty();
        return module.buildPreview(stack).map(preview -> preview);
    }

    public static boolean hidesVanillaLines(final ItemContainerContents contents) {
        ContainerPreview module = Modules.enabled(ContainerPreview.class);
        return module != null && module.hideTextList.get() && contents.nonEmptyItems().iterator().hasNext();
    }

    Optional<ContainerPreviewTooltip> buildPreview(final ItemStack stack) {
        if (stack.is(Items.ENDER_CHEST)) {
            if (!this.enderChest.get() || this.enderSnapshot.stream().allMatch(ItemStack::isEmpty)) {
                return Optional.empty();
            }
            int accent = this.shulkerTint.get() ? ENDER_ACCENT : DEFAULT_ACCENT;
            return layoutGrid(this.enderSnapshot, 9, 27, this.compact.get(), accent);
        }

        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents == null || !contents.nonEmptyItems().iterator().hasNext()) {
            return Optional.empty();
        }

        int naturalCols = naturalColumns(stack);
        int naturalCap = naturalCapacity(stack, naturalCols);
        List<ItemStack> raw = contents.allItemsCopyStream().limit(MAX_PREVIEW_SLOTS).toList();
        int capacity = Math.clamp(Math.max(naturalCap, raw.size()), 1, MAX_PREVIEW_SLOTS);
        int accent = this.shulkerTint.get() ? resolveAccent(stack) : DEFAULT_ACCENT;
        return layoutGrid(raw, naturalCols, capacity, this.compact.get(), accent);
    }

    static Optional<ContainerPreviewTooltip> layoutGrid(
            final List<ItemStack> rawSlots,
            final int maxCols,
            final int capacity,
            final boolean compactMode,
            final int accentRgb
    ) {
        int safeCols = Math.max(1, maxCols);
        if (compactMode) {
            List<ItemStack> nonEmpty = rawSlots.stream().filter(s -> !s.isEmpty()).limit(MAX_PREVIEW_SLOTS).toList();
            if (nonEmpty.isEmpty()) return Optional.empty();
            int cols = Math.min(safeCols, nonEmpty.size());
            int rows = Math.ceilDiv(nonEmpty.size(), cols);
            List<ItemStack> padded = new ArrayList<>(rows * cols);
            padded.addAll(nonEmpty);
            while (padded.size() < rows * cols) padded.add(ItemStack.EMPTY);
            return Optional.of(new ContainerPreviewTooltip(List.copyOf(padded), cols, rows, accentRgb));
        }

        boolean anyItem = rawSlots.stream().anyMatch(s -> !s.isEmpty());
        if (!anyItem) return Optional.empty();

        int totalSlots = Math.max(capacity, rawSlots.size());
        int rows = Math.max(1, Math.ceilDiv(totalSlots, safeCols));
        List<ItemStack> grid = new ArrayList<>(rows * safeCols);
        for (int i = 0; i < rows * safeCols; i++) {
            grid.add(i < rawSlots.size() ? rawSlots.get(i) : ItemStack.EMPTY);
        }
        return Optional.of(new ContainerPreviewTooltip(List.copyOf(grid), safeCols, rows, accentRgb));
    }

    static int naturalColumns(final ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return 9;
        var block = blockItem.getBlock();
        if (block instanceof DecoratedPotBlock) return 1;
        if (block instanceof DispenserBlock || block instanceof CrafterBlock || block instanceof ShelfBlock) return 3;
        if (block instanceof CampfireBlock) return 4;
        if (block instanceof HopperBlock || block instanceof BrewingStandBlock) return 5;
        if (block instanceof ChiseledBookShelfBlock) return 6;
        return 9;
    }

    static int naturalCapacity(final ItemStack stack, final int cols) {
        if (!(stack.getItem() instanceof BlockItem blockItem)) return 27;
        var block = blockItem.getBlock();
        if (block instanceof DecoratedPotBlock) return 1;
        if (block instanceof ShelfBlock) return 3;
        if (block instanceof CampfireBlock) return 4;
        if (block instanceof HopperBlock || block instanceof BrewingStandBlock) return 5;
        if (block instanceof ChiseledBookShelfBlock) return 6;
        if (block instanceof DispenserBlock || block instanceof CrafterBlock) return 9;
        return cols * 3;
    }

    static int resolveAccent(final ItemStack stack) {
        if (stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock shulker) {
            DyeColor color = shulker.getColor();
            return color != null ? (0xFF000000 | (color.getTextureDiffuseColor() & 0x00FFFFFF)) : SHULKER_ACCENT;
        }
        return DEFAULT_ACCENT;
    }

    private static boolean isEnderChestTitle(final Component title) {
        if (title.getContents() instanceof TranslatableContents tc) {
            return "container.enderchest".equals(tc.getKey());
        }
        return Component.translatable("container.enderchest").getString().equals(title.getString());
    }
}
