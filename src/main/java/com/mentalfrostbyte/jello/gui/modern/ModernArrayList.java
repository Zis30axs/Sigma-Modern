package com.mentalfrostbyte.jello.gui.modern;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ArrayListCapsule;
import com.mentalfrostbyte.jello.gui.ArrayListMotion;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList.ColorMode;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList.Corner;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/** The active modules share one glass capsule and open their own space at the configured sort position. */
final class ModernArrayList {
    private static final String LAYOUT_ID = "array-list";
    private static final int MARGIN = 10;
    private static final int PAD_X = 7;
    private static final int BAR_W = 2;
    private static final int BACKGROUND_RGB = 0x101B26;
    private static final long GAP_NANOS = 250_000_000L;

    private static final ArrayListMotion<Module> MOTION = new ArrayListMotion<>();
    private static long lastDraw;
    private static float listTop = -1F, time;
    private static int bottomRightTop = Integer.MAX_VALUE;
    private static int topRightBottom = Integer.MIN_VALUE;

    private ModernArrayList() {}

    private record Caption(String name, @Nullable String suffix, float width) {}
    private record Line(String name, @Nullable String suffix, float width, float offset, float height, float alpha) {}

    static void render(GuiGraphicsExtractor g) {
        ModuleArrayList list = Modules.enabled(ModuleArrayList.class);
        bottomRightTop = Integer.MAX_VALUE;
        topRightBottom = Integer.MIN_VALUE;
        if (list == null) {
            MOTION.clear();
            lastDraw = 0L;
            listTop = -1F;
            return;
        }

        long now = System.nanoTime();
        boolean editing = ModernHudEditor.isEditing();
        boolean animate = list.isAnimated() && !editing;
        boolean snap = !animate || lastDraw == 0L || now - lastDraw > GAP_NANOS;
        float dt = lastDraw == 0L ? 0F : Math.min(0.05F, (now - lastDraw) * 1.0e-9F);
        lastDraw = now;
        time += dt;

        float scale = list.getFontSize() / ModernFontRenderer.SIZE;
        int rowH = Math.round(list.getFontSize()) + 4 + list.getSpacing();
        var captions = new IdentityHashMap<Module, Caption>();
        Function<Module, Caption> caption = module -> {
            String name = module.getName(), suffix = list.suffixOf(module);
            return new Caption(name, suffix, ModernTypography.width(ModernTypography.Face.TEXT, label(name, suffix), scale));
        };
        ToDoubleFunction<Module> measure = module -> captions.computeIfAbsent(module, caption).width;
        var order = list.rowOrder(Module::getName, measure);
        List<Module> listed = list.listed(ModuleStyleFilter.MODERN.select(Client.getInstance().getModuleManager().all(), null), order);
        var rows = MOTION.update(listed, order, now, animate);
        List<Line> lines = new ArrayList<>(rows.size());
        float contentWidth = 0F, alpha = 0F;
        for (var row : rows) {
            Caption text = captions.computeIfAbsent(row.entry(), caption);
            lines.add(new Line(text.name, text.suffix, text.width, row.offset(), row.height(), row.alpha()));
            contentWidth = Math.max(contentWidth, text.width * row.alpha());
            alpha = Math.max(alpha, row.alpha());
        }
        boolean preview = editing && lines.isEmpty();
        if (preview) {
            String label = ModernText.t("ArrayList · Preview", "模块列表 · 预览");
            contentWidth = ModernTypography.width(ModernTypography.Face.TEXT, label, scale);
            lines.add(new Line(label, null, contentWidth, 0F, 1F, 1F));
            alpha = 1F;
        }
        if (alpha <= 0F) {
            listTop = -1F;
            return;
        }

        Corner corner = list.getPosition();
        int target = switch (corner) {
            case TOP_RIGHT -> Math.max(ModernHud.rightStack(), ModernHud.debugBottom(false) + 6);
            case TOP_LEFT -> Math.max(ModernHud.leftStack(), ModernHud.debugBottom(true) + 6);
            case BOTTOM_RIGHT -> MARGIN;
        };
        listTop = snap || listTop < 0F ? target : ModernStyle.smooth(listTop, target, dt, 14F);

        Line last = lines.getLast();
        float height = (last.offset + last.height) * rowH;
        float padding = PAD_X * alpha;
        float accentSpace = list.hasAccentBar() ? (BAR_W + 2F) * alpha : 0F;
        float width = contentWidth + 2F * padding + accentSpace;
        float hudScale = ModernHudEditor.fittingScale(LAYOUT_ID, width, height, g.guiWidth(), g.guiHeight());
        if (hudScale <= 0F) return;
        float scaledW = width * hudScale, scaledH = height * hudScale;
        float x = corner.isRight() ? g.guiWidth() - MARGIN - scaledW : MARGIN;
        float y = corner.isBottom() ? g.guiHeight() - MARGIN - scaledH : listTop;
        var bounds = ModernHudEditor.place(g, LAYOUT_ID, ModernText.t("Module list", "模块列表"), x, y, scaledW, scaledH);
        if (!preview && !ModernHudEditor.hasPosition(LAYOUT_ID)) {
            if (corner == Corner.BOTTOM_RIGHT) bottomRightTop = Math.round(bounds.y());
            if (corner == Corner.TOP_RIGHT) topRightBottom = Math.round(bounds.y() + scaledH);
        }

        g.pose().pushMatrix();
        try {
            g.pose().translate(bounds.x(), bounds.y());
            g.pose().scale(hudScale, hudScale);
            try (var ignored = ModernStyle.alphaScope(alpha)) {
                // The first/last row scales as one capsule. Keep its Gaussian source at the nominal size
                // instead of rasterizing a different small round-rect for each frame of that transition.
                g.pose().pushMatrix();
                try {
                    g.pose().scale(alpha, alpha);
                    drawCapsule(g, list, width / alpha, height / alpha, rowH);
                } finally {
                    g.pose().popMatrix();
                }
            }
            float contentX = padding + (corner.isRight() ? 0F : accentSpace);
            for (Line line : lines) {
                if (line.alpha <= 0F) continue;
                float textWidth = Math.min(contentWidth, line.width);
                float textX = contentX + (corner.isRight() ? contentWidth - textWidth : 0F);
                int color = preview ? ModernStyle.MUTED : lineColor(list.getColorMode(), list.getColor(), line.offset, time);
                try (var ignored = ModernStyle.alphaScope(line.alpha)) {
                    g.pose().pushMatrix();
                    try {
                        g.pose().translate(textX, rowH * line.offset);
                        g.pose().scale(line.width > 0F ? textWidth / line.width : 1F, line.height);
                        float textY = (rowH - list.getFontSize()) * 0.5F;
                        ModernTypography.draw(g, line.name, 0F, textY, scale, color, list.hasTextShadow());
                        if (line.suffix != null) {
                            float suffixX = line.width - ModernTypography.width(ModernTypography.Face.TEXT, line.suffix, scale);
                            ModernTypography.draw(g, line.suffix, suffixX, textY, scale, ModernStyle.MUTED, list.hasTextShadow());
                        }
                    } finally {
                        g.pose().popMatrix();
                    }
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private static void drawCapsule(GuiGraphicsExtractor g, ModuleArrayList list, float width, float height, int rowH) {
        int w = Math.max(1, Math.round(width)), h = Math.max(1, Math.round(height));
        int radius = Math.min(rowH, Math.min(w, h)) / 2;
        var colorMode = list.getColorMode();
        int color = list.getColor();
        float seconds = time;
        g.pose().pushMatrix();
        try {
            g.pose().scale(width / w, height / h);
            if (list.hasBloom() && list.getBloomStrength() > 0F) {
                int colorStep = colorMode == ColorMode.STATIC ? h + 2 * ModernBloom.PADDING : rowH;
                ModernBloom.rounded(g, 0, 0, w, h, radius, colorStep,
                        y -> lineColor(colorMode, color, Math.max(0F, y / (float)rowH - 0.5F), seconds),
                        list.getBloomStrength());
                g.nextStratum();
            }
            if (list.hasBlur() && list.getBlurStrength() > 0F) g.sigma$blurRounded(0, 0, w, h, radius, list.getBlurStrength());
            if (list.getBackground() > 0F) {
                int surface = ModernStyle.a(Math.round(list.getBackground() * 0xCC) << 24 | BACKGROUND_RGB);
                ArrayListCapsule.fill(g, 0, 0, w, h, radius, surface, surface);
            }
            if (list.hasAccentBar() && h > 4) {
                int x = list.getPosition().isRight() ? w - 4 - BAR_W : 4;
                int start = Math.min(h / 2, 4);
                int bottom = h - start;
                for (int y = start; y < bottom; y += rowH) {
                    int end = Math.min(y + rowH, bottom);
                    int a = lineColor(colorMode, color, Math.max(0F, y / (float)rowH - 0.5F), seconds);
                    int b = lineColor(colorMode, color, Math.max(0F, end / (float)rowH - 0.5F), seconds);
                    ModernStyle.fillGradient(g, x, y, x + BAR_W, end, a, b);
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    /** Limits for the automatic right-side potion stack. */
    static int bottomRightTop(GuiGraphicsExtractor g) {
        return Math.min(bottomRightTop, g.guiHeight());
    }

    static int topRightBottom() {
        return Math.max(topRightBottom, 0);
    }

    static String label(String name, @Nullable String suffix) {
        return suffix == null ? name : name + " " + suffix;
    }

    /**
     * A line's color. {@code position} is the line's place in the list (fractional while it moves), so the wave and
     * the rainbow run smoothly down the list and follow a line as it moves.
     */
    static int lineColor(ColorMode mode, int base, float position, float seconds) {
        return switch (mode) {
            case STATIC -> base;
            case WAVE -> {
                float brightness = 0.775F + 0.225F * (float)Math.cos(seconds * 2.5F - position * 0.45F);
                int r = Math.round((base >> 16 & 0xFF) * brightness);
                int gr = Math.round((base >> 8 & 0xFF) * brightness);
                int b = Math.round((base & 0xFF) * brightness);
                yield base & 0xFF000000 | r << 16 | gr << 8 | b;
            }
            case RAINBOW -> {
                float hue = seconds * 0.12F + position * 0.04F;
                yield Mth.hsvToArgb(hue - (float)Math.floor(hue), 0.45F, 1F, 0xFF);
            }
        };
    }
}
