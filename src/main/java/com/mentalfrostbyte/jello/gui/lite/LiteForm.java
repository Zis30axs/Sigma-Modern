package com.mentalfrostbyte.jello.gui.lite;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.jspecify.annotations.Nullable;

/**
 * Lays out the grouped lists of the settings and profiles pages from the top down: captions, then groups of rows
 * (a switch, a segmented control, a slider, a button, a value) on an inset card. A group's rows are collected and
 * drawn when it ends, so the card goes behind them.
 */
final class LiteForm {
    private record Row(LiteUi.Rect rect, Consumer<LiteUi.Rect> draw) {}

    private final LiteClickGuiScreen ui;
    private final GuiGraphicsExtractor g;
    final int x;
    final int w;
    int y;
    private final List<Row> rows = new ArrayList<>();
    private int groupTop;

    LiteForm(LiteClickGuiScreen ui, GuiGraphicsExtractor g, int x, int y, int w) {
        this.ui = ui;
        this.g = g;
        this.x = x;
        this.y = y;
        this.w = w;
    }

    int rowH() {
        return this.ui.settings().compact ? 26 : 30;
    }

    void caption(String text) {
        this.y += 4;
        LiteUi.caption(this.g, text, this.x + 12, this.y + 6);
        this.y += 13;
    }

    void gap(int h) {
        this.y += h;
    }

    void begin() {
        this.rows.clear();
        this.groupTop = this.y;
    }

    void end() {
        int h = this.y - this.groupTop;
        if (h > 0) LiteUi.card(this.g, new LiteUi.Rect(this.x, this.groupTop, this.w, h), 11F);
        for (int i = 0; i < this.rows.size(); i++) {
            Row row = this.rows.get(i);
            row.draw.accept(row.rect);
            if (i < this.rows.size() - 1) LiteUi.hairline(this.g, row.rect.x() + 12, row.rect.right(), row.rect.bottom());
        }
        this.rows.clear();
        this.y += 10;
    }

    /** A block of {@code h} drawn at once, outside any group: no card under it, so it brings its own look. */
    void block(int h, Consumer<LiteUi.Rect> draw) {
        draw.accept(new LiteUi.Rect(this.x, this.y, this.w, h));
        this.y += h;
    }

    /** A row of {@code h} drawn by {@code draw}; inside a group, after the card. */
    void row(int h, Consumer<LiteUi.Rect> draw) {
        this.rows.add(new Row(new LiteUi.Rect(this.x, this.y, this.w, h), draw));
        this.y += h;
    }

    /** The label and (optional) description at the left of a row; returns the right edge it may use. */
    private void label(LiteUi.Rect r, String label, @Nullable String desc, int right) {
        LiteTheme.Palette p = LiteTheme.p();
        int room = right - (r.x() + 12);
        boolean two = desc != null && !desc.isEmpty() && !this.ui.settings().compact;
        float nameY = two ? r.y() + r.h() / 2F - 4.5F : r.cy();
        LiteText.middle(this.g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, label, 8F, room), r.x() + 12, nameY, 8F, p.ink());
        if (two) {
            LiteText.middle(this.g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, desc, 6.5F, room), r.x() + 12, nameY + 9.5F, 6.5F,
                p.ink2());
        }
    }

    private int height(@Nullable String desc) {
        return desc != null && !desc.isEmpty() && !this.ui.settings().compact ? 32 : rowH();
    }

    void toggle(Object key, String label, @Nullable String desc, boolean value, Consumer<Boolean> set) {
        row(height(desc), r -> {
            LiteUi.Rect sw = new LiteUi.Rect(r.right() - 12 - LiteControls.SWITCH_W, Math.round(r.cy() - LiteControls.SWITCH_H / 2F),
                LiteControls.SWITCH_W, LiteControls.SWITCH_H);
            label(r, label, desc, sw.x() - 8);
            LiteControls.toggle(this.g, sw.x(), sw.y(), this.ui.animate(List.of("form-toggle", key), value ? 1F : 0F, 16F), 0F);
            this.ui.hit(r, (button, mx, my) -> {
                if (button == 0) set.accept(!value);
            });
        });
    }

    void segmented(Object key, String label, @Nullable String desc, List<String> labels, int index, IntConsumer set) {
        row(height(desc), r -> {
            float widest = 0F;
            for (String s : labels) widest = Math.max(widest, LiteText.width(LiteText.Face.TEXT, s, 7F));
            int sw = Math.min(Math.round(r.w() * 0.55F), Math.max(90, Math.round((widest + 14F) * labels.size()) + 4));
            LiteUi.Rect c = new LiteUi.Rect(r.right() - 12 - sw, Math.round(r.cy() - 8.5F), sw, 17);
            label(r, label, desc, c.x() - 8);
            float position = this.ui.animate(List.of("form-seg", key), index, 18F);
            int hovered = this.ui.over(c) ? Math.min(labels.size() - 1, (int) ((this.ui.mx() - c.x()) / (c.w() / (float) labels.size()))) : -1;
            LiteControls.segmented(this.g, c.x(), c.y(), c.w(), c.h(), labels, position, hovered);
            this.ui.hit(c, (button, mx, my) -> {
                if (button == 0) set.accept(Math.clamp((int) ((mx - c.x()) / (c.w() / (float) labels.size())), 0, labels.size() - 1));
            });
        });
    }

    /** A pop-up choice: the current value in the accent, a menu of {@code labels} on click. */
    void menu(String label, @Nullable String desc, List<String> labels, int index, IntConsumer set) {
        row(height(desc), r -> {
            LiteTheme.Palette p = LiteTheme.p();
            String current = index >= 0 && index < labels.size() ? labels.get(index) : "";
            int cw = Math.round(LiteText.width(LiteText.Face.TEXT, current, 7.5F)) + 22;
            LiteUi.Rect c = new LiteUi.Rect(r.right() - 12 - cw, Math.round(r.cy() - 9), cw, 18);
            label(r, label, desc, c.x() - 8);
            if (this.ui.over(c)) LiteShapes.fill(this.g, c.x(), c.y(), c.w(), c.h(), 6F, p.wash(0.08F));
            LiteText.middle(this.g, LiteText.Face.TEXT, current, c.x() + 6, c.cy(), 7.5F, p.accent());
            LiteIcons.centered(this.g, LiteIcons.Icon.CHEVRON_UP_DOWN, c.right() - 8, c.cy(), 9F, p.accent());
            this.ui.hit(r, (button, mx, my) -> {
                if (button == 0) this.ui.menu(c, labels, index, set);
            });
        });
    }

    /** A slider row: the label and value on top, the track under them. */
    void slider(Object key, String label, String value, float fraction, int ticks, Consumer<Float> set) {
        row(40, r -> {
            LiteTheme.Palette p = LiteTheme.p();
            LiteText.middle(this.g, LiteText.Face.TEXT, label, r.x() + 12, r.y() + 11F, 8F, p.ink());
            LiteText.middleRight(this.g, LiteText.Face.TEXT, value, r.right() - 12, r.y() + 11F, 7.5F, p.ink2());
            LiteUi.Rect track = new LiteUi.Rect(r.x() + 18, r.y() + 22, r.w() - 36, 14);
            boolean hover = this.ui.over(r);
            LiteControls.slider(this.g, track.x(), r.y() + 30, track.w(), this.ui.animate(List.of("form-slider", key), fraction, 22F), ticks, hover);
            this.ui.hit(new LiteUi.Rect(r.x() + 8, r.y() + 20, r.w() - 16, 18), (button, mx, my) -> {
                if (button != 0) return;
                java.util.function.DoubleConsumer apply = px -> set.accept(Lite.clamp01((float) ((px - track.x()) / Math.max(1, track.w()))));
                apply.accept(mx);
                this.ui.drag(apply);
            });
        });
    }

    void action(String label, @Nullable String desc, String button, LiteIcons.@Nullable Icon icon, LiteUi.Style style, Runnable run) {
        row(height(desc), r -> {
            int bw = LiteUi.buttonWidth(button, icon, 7.5F);
            LiteUi.Rect b = new LiteUi.Rect(r.right() - 12 - bw, Math.round(r.cy() - 9), bw, 18);
            label(r, label, desc, b.x() - 8);
            LiteUi.button(this.g, b, button, icon, style, this.ui.over(b), true);
            this.ui.hit(b, (bt, mx, my) -> {
                if (bt == 0) run.run();
            });
        });
    }

    void value(String label, String value) {
        row(rowH(), r -> {
            LiteTheme.Palette p = LiteTheme.p();
            float vw = Math.min(r.w() * 0.6F, LiteText.width(LiteText.Face.TEXT, value, 7.5F));
            label(r, label, null, Math.round(r.right() - 12 - vw - 8));
            LiteText.middleRight(this.g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, 7.5F, r.w() * 0.6F), r.right() - 12, r.cy(), 7.5F,
                p.ink2());
        });
    }

    /** A text field row; {@code field} is the screen's persistent field for it. */
    void field(String label, @Nullable String desc, LiteField field, String placeholder, int fieldW) {
        row(height(desc), r -> {
            int fw = Math.min(fieldW, Math.round(r.w() * 0.55F));
            LiteUi.Rect f = new LiteUi.Rect(r.right() - 12 - fw, Math.round(r.cy() - 9), fw, 18);
            label(r, label, desc, f.x() - 8);
            field.draw(this.g, f, placeholder, this.ui.focused(field), this.ui.over(f), null);
            this.ui.hit(f, (button, mx, my) -> this.ui.focus(field));
        });
    }

    /** Faint text under a group. */
    void note(String text) {
        LiteTheme.Palette p = LiteTheme.p();
        for (String line : LiteText.wrap(LiteText.Face.LIGHT, text, 6.5F, this.w - 24, 3)) {
            LiteText.middle(this.g, LiteText.Face.LIGHT, line, this.x + 12, this.y + 4, 6.5F, p.ink3());
            this.y += 9;
        }
        this.y += 6;
    }
}
