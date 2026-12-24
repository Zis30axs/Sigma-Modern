package com.mentalfrostbyte.jello.module.impl.render;

import java.util.List;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

public record ContainerPreviewTooltip(List<ItemStack> items, int columns, int rows, int accentRgb)
        implements TooltipComponent {
}
