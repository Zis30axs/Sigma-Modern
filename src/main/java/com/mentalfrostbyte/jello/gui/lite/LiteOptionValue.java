package com.mentalfrostbyte.jello.gui.lite;

import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Lite's value controls use the option's own slider mapping, cycle order and update callbacks. */
final class LiteOptionValue {
    private LiteOptionValue() {}

    static <T> AbstractWidget create(Options options, OptionInstance<T> option, int x, int y, int w, int h) {
        if (option.values() instanceof OptionInstance.SliderableEnum<T> choices) {
            CycleButton<T> button = CycleButton.builder(option::formatValue, (Supplier<T>)option::get)
                .withValues(choices.values()).withTooltip(option::tooltipFor)
                .create(x, y, w, h, Component.literal(option.toString()), (ignored, selected) -> {
                    option.set(selected);
                    options.save();
                });
            return new Choice<>(option, button);
        }
        if (option.values() instanceof OptionInstance.SliderableValueSet<T> slider
            && !(slider instanceof OptionInstance.SliderableOrCyclableValueSet<T> both && both.createCycleButton())) {
            if (option == options.renderDistance() || option == options.framerateLimit()) {
                return new Stepper<>(options, option, slider, x, y, w, h);
            }
            return new Slider<>(options, option, slider, x, y, w, h);
        }
        AbstractWidget nativeWidget = option.createButton(options, x, y, w);
        nativeWidget.setHeight(h);
        if (nativeWidget instanceof CycleButton<?> cycle) return new Choice<>(option, cycle);
        return nativeWidget;
    }

    static void flush(AbstractWidget widget) {
        if (widget instanceof OptionInstance.OptionInstanceSliderButton<?> slider) slider.flushPendingValue();
    }

    /** Vanilla value formatters can include the caption, already printed at the start of our row. */
    private static String valueText(Component label) {
        if (label.getContents() instanceof TranslatableContents translation && translation.getArgs().length == 2) {
            Object value = translation.getArgs()[1];
            return switch (translation.getKey()) {
                case "options.generic_value" -> value instanceof Component c ? c.getString() : value.toString();
                case "options.percent_value" -> value + "%";
                case "options.pixel_value" -> value + "px";
                default -> label.getString();
            };
        }
        return label.getString();
    }

    private static void drawValueChip(GuiGraphicsExtractor g, AbstractButton button) {
        int x = button.getX(), y = button.getY() + 1, w = button.getWidth(), h = button.getHeight() - 2;
        int fill = button.isHoveredOrFocused() ? 0xE1E8F2FF : 0xA8F5F8FE;
        int edge = button.isFocused() ? Lite.BLUE : button.isHovered() ? 0x7089ADD2 : 0x3D93A7BC;
        LiteShapes.fill(g, x, y, w, h, 5F, fill);
        LiteShapes.ring(g, x, y, w, h, 5F, button.isFocused() ? 2 : 1, edge);
    }

    private static final class Choice<T> extends AbstractButton {
        private final OptionInstance<T> option;
        private final CycleButton<?> nativeButton;
        private final boolean switchStyle;
        private T displayed;

        Choice(OptionInstance<T> option, CycleButton<?> nativeButton) {
            super(nativeButton.getX(), nativeButton.getY(), nativeButton.getWidth(), nativeButton.getHeight(), nativeButton.getMessage());
            this.option = option;
            this.nativeButton = nativeButton;
            this.switchStyle = option.get() instanceof Boolean on && CommonComponents.optionStatus(on).equals(option.formatValue(option.get()));
            sync();
        }

        private void sync() {
            T current = this.option.get();
            if (Objects.equals(current, this.displayed)) return;
            this.displayed = current;
            this.nativeButton.resetValue();
            setMessage(this.nativeButton.getMessage());
            setTooltip(this.option.tooltipFor(current));
        }

        @Override
        public void onPress(InputWithModifiers input) {
            sync();
            this.nativeButton.onPress(input);
            sync();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            sync();
            int cy = getY() + getHeight() / 2;
            LiteTheme.Palette p = LiteTheme.p();
            int right = getRight() - 3;
            if (this.switchStyle) {
                boolean on = Boolean.TRUE.equals(this.displayed);
                int x = right - LiteControls.SWITCH_W;
                int y = cy - LiteControls.SWITCH_H / 2;
                LiteShapes.fill(g, x, y, LiteControls.SWITCH_W, LiteControls.SWITCH_H, 9F, on ? Lite.BLUE : p.trough());
                int knob = LiteControls.SWITCH_H - 4;
                int knobX = on ? right - knob - 2 : x + 2;
                LiteShapes.circle(g, knobX, y + 2, knob, 0xFFFFFFFF);
                if (isFocused()) LiteShapes.ring(g, x - 2, y - 2, LiteControls.SWITCH_W + 4, LiteControls.SWITCH_H + 4, 12F, 2, p.accent());
            } else {
                drawValueChip(g, this);
                float size = 8F;
                String text = LiteText.fit(LiteText.Face.TEXT, valueText(this.option.formatValue(this.displayed)), size, getWidth() - 16);
                LiteText.middleRight(g, LiteText.Face.TEXT, text, right - 11, cy, size, isHoveredOrFocused() ? p.accent() : p.ink2());
                LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_UP_DOWN, right - 4, cy, 7F, p.ink3());
            }
        }

        @Override
        public void updateWidgetNarration(NarrationElementOutput output) {
            sync();
            this.nativeButton.setFocused(isFocused());
            this.nativeButton.updateWidgetNarration(output);
        }
    }

    /** The video panel steps through real chunk and FPS values, including the unlimited FPS endpoint. */
    private static final class Stepper<T> extends AbstractButton {
        private final Options options;
        private final OptionInstance<T> option;
        private final OptionInstance.SliderableValueSet<T> range;
        private T displayed;

        Stepper(Options options, OptionInstance<T> option, OptionInstance.SliderableValueSet<T> range, int x, int y, int w, int h) {
            super(x, y, w, h, option.formatValue(option.get()));
            this.options = options;
            this.option = option;
            this.range = range;
            sync();
        }

        private void sync() {
            T current = this.option.get();
            if (Objects.equals(current, this.displayed)) return;
            this.displayed = current;
            setMessage(this.option.formatValue(current));
            setTooltip(this.option.tooltipFor(current));
        }

        private T adjacent(boolean forward) {
            T current = this.option.get();
            return (forward ? this.range.next(current) : this.range.previous(current))
                .flatMap(this.range::validateValue).orElse(current);
        }

        private void step(boolean forward) {
            T next = adjacent(forward);
            if (!Objects.equals(next, this.option.get())) {
                this.option.set(next);
                this.options.save();
            }
            sync();
        }

        @Override
        public void onPress(InputWithModifiers input) {
            step(!input.hasShiftDown());
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) {
            step(event.x() >= getX() + getWidth() / 2.0);
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (event.isLeft() || event.isRight()) {
                step(event.isRight());
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            sync();
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            float cy = y + h / 2F;
            LiteTheme.Palette p = LiteTheme.p();
            drawValueChip(g, this);
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_LEFT, x + 6, cy, 7, Objects.equals(adjacent(false), this.displayed) ? p.ink4() : p.ink2());
            String text = LiteText.fit(LiteText.Face.TEXT, valueText(getMessage()), 8F, w - 20);
            LiteText.middleCentered(g, LiteText.Face.TEXT, text, x + w / 2F, cy, 8F, p.ink());
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, getRight() - 6, cy, 7, Objects.equals(adjacent(true), this.displayed) ? p.ink4() : p.ink2());
        }

        @Override
        public void updateWidgetNarration(NarrationElementOutput output) {
            sync();
            defaultButtonNarrationText(output);
        }
    }

    private static final class Slider<T> extends OptionInstance.OptionInstanceSliderButton<T> {
        private final OptionInstance<T> option;
        private final OptionInstance.SliderableValueSet<T> range;
        private T observed;

        Slider(Options options, OptionInstance<T> option, OptionInstance.SliderableValueSet<T> range, int x, int y, int w, int h) {
            super(options, x, y, w, h, option, range);
            this.option = option;
            this.range = range;
            this.observed = option.get();
        }

        @Override
        public void applyUnsavedValue() {
            // A preset can replace a pending slider value during the same frame.
            if (!Objects.equals(this.observed, this.option.get())) resetValue();
            super.applyUnsavedValue();
            this.observed = this.option.get();
        }

        @Override
        protected void drawSlider(GuiGraphicsExtractor g, int mx, int my, float tick) {
            if (!Objects.equals(this.observed, this.option.get())) {
                resetValue();
                this.observed = this.option.get();
            }
            T selected = this.range.fromSliderValue(this.value);
            boolean fov = this.option == this.options.fov();
            String text = fov ? selected + "°" : valueText(getMessage());
            float size = 7.5F;
            int x = getX() + 4;
            int w = Math.max(1, getWidth() - 8);
            int cy = getY() + getHeight() / 2;
            LiteControls.slider(g, x, cy + 4, w, (float)this.value, 0, isHoveredOrFocused());
            if (isFocused()) {
                int thumbX = x + Math.round(w * (float)this.value);
                LiteShapes.ring(g, thumbX - 7, cy - 3, 14, 14, 7F, 2, Lite.BLUE);
            }
            LiteText.middleRight(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, text, size, w),
                getRight() - 1, fov ? getY() + 7 : cy - 6, size, fov ? Lite.BLUE : LiteTheme.p().ink2());
            handleCursor(g);
        }
    }
}
