package com.mentalfrostbyte.jello.gui.lite;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Paints with Skia into a texture the GUI can blit. Lite's shapes, shadows, icons and wallpaper blobs are all small
 * images painted once per size and device density and then tinted, so nothing is painted per frame.
 */
final class LiteRaster {
    private LiteRaster() {}

    /** Paints into a fresh {@code width}×{@code height} straight-alpha RGBA buffer. */
    static byte[] paint(int width, int height, Consumer<Canvas> draw) {
        try (Surface surface = Surface.makeRaster(new ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL));
             Bitmap bitmap = new Bitmap()) {
            Canvas canvas = surface.getCanvas();
            canvas.clear(0);
            draw.accept(canvas);
            ImageInfo info = new ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL);
            if (!bitmap.allocPixels(info) || !surface.readPixels(bitmap, 0, 0)) {
                throw new IllegalStateException("Cannot read a Lite Skia surface");
            }
            return bitmap.readPixels();
        }
    }

    /**
     * Uploads a coverage mask: only the alpha is kept and the colour is white, so a blit's tint colour is exactly the
     * colour drawn (and linear filtering never pulls a dark fringe in from transparent texels).
     */
    static void uploadMask(Identifier id, int width, int height, byte[] rgba) {
        NativeImage pixels = new NativeImage(width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int alpha = rgba[(y * width + x) * 4 + 3] & 0xFF;
                pixels.setPixel(x, y, alpha << 24 | 0x00FFFFFF);
            }
        }
        register(id, pixels);
    }

    /** Uploads a painted image, keeping its colours. */
    static void uploadColor(Identifier id, int width, int height, byte[] rgba) {
        NativeImage pixels = new NativeImage(width, height, false);
        org.lwjgl.system.MemoryUtil.memByteBuffer(pixels.getPointer(), rgba.length).put(rgba);
        register(id, pixels);
    }

    private static void register(Identifier id, NativeImage pixels) {
        Minecraft.getInstance().getTextureManager().register(id, new SmoothTexture(pixels));
    }

    static void release(Identifier id) {
        Minecraft.getInstance().getTextureManager().release(id);
    }

    /** The device pixels behind one GUI unit, doubled for crispness and capped for memory. */
    static int density() {
        return Math.clamp(Minecraft.getInstance().getWindow().getGuiScale() * 2, 2, 12);
    }

    private static final class SmoothTexture extends DynamicTexture {
        SmoothTexture(NativeImage pixels) {
            super(() -> "Sigma Lite Skia raster", pixels);
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }
    }
}
