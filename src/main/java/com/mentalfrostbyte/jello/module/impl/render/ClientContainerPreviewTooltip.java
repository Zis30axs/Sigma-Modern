package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.gui.lite.Lite;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.world.item.ItemStack;

public final class ClientContainerPreviewTooltip implements ClientTooltipComponent {
    private static final int CELL = 18;
    private static final int PAD = 4;

    private final ContainerPreviewTooltip preview;

    public ClientContainerPreviewTooltip(final ContainerPreviewTooltip preview) {
        this.preview = preview;
    }

    @Override
    public int getHeight(final Font font) {
        return PAD * 2 + this.preview.rows() * CELL + 2;
    }

    @Override
    public int getWidth(final Font font) {
        return PAD * 2 + this.preview.columns() * CELL;
    }

    @Override
    public void extractImage(
            final Font font,
            final int x,
            final int y,
            final int w,
            final int h,
            final GuiGraphicsExtractor g
    ) {
        int boxW = PAD * 2 + this.preview.columns() * CELL;
        int boxH = PAD * 2 + this.preview.rows() * CELL;
        boolean lite = Lite.active();

        int surface = lite ? 0xEAF5F7FB : 0xE6131D27;
        int slotBg = lite ? 0x2864748B : 0x4D384C5E;
        int rim = ((lite ? 0x99 : 0xBF) << 24) | (this.preview.accentRgb() & 0x00FFFFFF);

        g.fill(x, y, x + boxW, y + boxH, surface);
        g.fill(x, y, x + boxW, y + 1, rim);
        g.fill(x, y + boxH - 1, x + boxW, y + boxH, rim);
        g.fill(x, y + 1, x + 1, y + boxH - 1, rim);
        g.fill(x + boxW - 1, y + 1, x + boxW, y + boxH - 1, rim);

        var items = this.preview.items();
        int cols = this.preview.columns();
        for (int i = 0; i < items.size(); i++) {
            int cellX = x + PAD + (i % cols) * CELL;
            int cellY = y + PAD + (i / cols) * CELL;
            g.fill(cellX, cellY, cellX + 17, cellY + 17, slotBg);
            ItemStack stack = items.get(i);
            if (stack.isEmpty()) continue;
            g.item(stack, cellX + 1, cellY + 1);
            g.itemDecorations(font, stack, cellX + 1, cellY + 1);
        }
    }
}
