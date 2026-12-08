package com.mentalfrostbyte.jello.gui.lite;

import io.github.humbleui.skija.Image;
import io.github.humbleui.types.Rect;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The user-selected picture for the Lite window. Decode it once per path and reuse it across window layouts.
 */
final class LiteBackdrop {
    private static final Logger LOGGER = LoggerFactory.getLogger("Sigma/Lite");
    private static final Identifier ID = Identifier.withDefaultNamespace("sigma/lite/backdrop");
    private static final int MAX_SIDE = 2048;

    private static @Nullable String loadedPath;
    private static boolean uploaded;
    private static int texW;
    private static int texH;
    private static @Nullable String problem;

    private LiteBackdrop() {}

    /** Why the chosen picture can't be shown, or {@code null}. */
    static @Nullable String problem(String path) {
        return path.equals(loadedPath) ? problem : null;
    }

    /** Draws the picture inside the sheet. A missing picture lets the caller fall back to its theme colour. */
    static boolean draw(GuiGraphicsExtractor g, String path, int x, int y, int width, int height, float radius, float opacity) {
        if (path == null || path.isBlank()) return false;
        if (!path.equals(loadedPath)) load(path);
        if (!uploaded || texW <= 0 || texH <= 0) return false;
        LiteShapes.picture(g, ID, x, y, width, height, radius, texW, texH, Lite.withAlpha(0xFFFFFF, opacity));
        return true;
    }

    private static void load(String path) {
        loadedPath = path;
        problem = null;
        if (uploaded) {
            LiteRaster.release(ID);
            uploaded = false;
        }
        try {
            byte[] bytes = Files.readAllBytes(Path.of(path));
            try (Image image = Image.makeFromEncoded(bytes)) {
                int w = image.getWidth(), h = image.getHeight();
                float shrink = Math.min(1F, MAX_SIDE / (float) Math.max(w, h));
                int tw = Math.max(1, Math.round(w * shrink)), th = Math.max(1, Math.round(h * shrink));
                byte[] pixels = LiteRaster.paint(tw, th, canvas -> canvas.drawImageRect(image, Rect.makeWH(tw, th)));
                LiteRaster.uploadColor(ID, tw, th, pixels);
                texW = tw;
                texH = th;
                uploaded = true;
            }
        } catch (Exception failure) {
            problem = Lite.t("Couldn't open that picture", "无法打开这张图片");
            LOGGER.warn("Could not load the Lite background {}", path, failure);
        }
    }
}
