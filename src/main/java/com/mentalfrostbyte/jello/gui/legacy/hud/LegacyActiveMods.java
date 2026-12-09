package com.mentalfrostbyte.jello.gui.legacy.hud;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ArrayListMotion;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.gui.legacy.LegacyCanvas;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;

/** Framebuffer-pixel layout shared by the two legacy module lists. */
final class LegacyActiveMods {
    private static final ArrayListMotion<Module> MOTION = new ArrayListMotion<>();
    private static ModuleStyleFilter lastStyle;

    private LegacyActiveMods() {}

    record Label(String name, String mode, float width, float modeWidth) {}
    record Row(Label label, float y, float height, float alpha) {}
    record Frame(List<Row> rows, float x, float y, float width, float height, float textRight,
                 float radius, float alpha) {}

    static void reset() {
        MOTION.clear();
        lastStyle = null;
    }

    static Frame layout(LegacyCanvas c, ModuleArrayList list, ModuleStyleFilter style, int top,
                        float rowHeight, long now, Function<Module, Label> measure) {
        if (lastStyle != style) {
            MOTION.clear();
            lastStyle = style;
        }
        var labels = new IdentityHashMap<Module, Label>();
        List<Module> enabled = new ArrayList<>();
        for (Module module : Client.getInstance().getModuleManager().all()) {
            if (module.isEnabled() && style.includes(module) && list.lists(module)) {
                enabled.add(module);
            }
        }
        var order = list.rowOrder(Module::getName, module -> labels.computeIfAbsent(module, measure).width());
        enabled.sort(order);
        var animated = MOTION.update(enabled, order, now, list.isAnimated());
        List<Row> rows = new ArrayList<>(animated.size());
        float extent = 0F, widest = 0F, alpha = 0F;
        float y = Math.max(3F, top);
        float padY = Math.min(4F, rowHeight * 0.18F);
        float padX = Math.min(10F, rowHeight * 0.45F);
        boolean slideOnly = style == ModuleStyleFilter.CLASSIC && list.getTransition() == ModuleArrayList.Transition.SLIDE;
        for (var row : animated) {
            Label label = labels.computeIfAbsent(row.entry(), measure);
            float offset = slideOnly ? extent : row.offset() * rowHeight;
            float height = slideOnly ? rowHeight : row.height() * rowHeight;
            rows.add(new Row(label, y + padY + offset, height, row.alpha()));
            extent = Math.max(extent, offset + height);
            widest = Math.max(widest, label.width() * row.alpha());
            alpha = Math.max(alpha, row.alpha());
        }
        float right = c.width() - 3F;
        float width = widest + 2F * padX;
        return new Frame(rows, right - width, y, width, extent + 2F * padY, right - padX,
                rowHeight * 0.55F, alpha);
    }
}
