package com.mentalfrostbyte.jello.gui.modern;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.music.lyrics.Lyrics;
import com.mentalfrostbyte.jello.music.lyrics.LyricsService;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * Each sung line floats in the local world as a card: a dark rounded plate in the cover's deep colour carrying the
 * line, its unsung part in half-white and its sung part swept over it in white, with a glow in the cover's accent.
 * The card is rasterized by Skia once per lyric line into one atlas texture, on a worker thread and one line ahead,
 * so a line change only uploads a finished texture; the sweep, the glow, the travelling halo and the bass-reactive
 * pulse are clipped and tinted quads over it on the GPU, with no per-frame Skia work.
 * <p>
 * All of a card's layers are one texture drawn in one submit with a render type that keeps its quads in order: the
 * feature renderer batches translucent custom geometry by render type in a hash map, so separate textures per layer
 * would be drawn in an arbitrary order (the plate over the text).
 * <p>
 * A line is put where the camera looks: below the crosshair, or above it when the ground or a block is in the way,
 * to alternating sides, and only where every edge of the card is in open air. It then stays where it was put while
 * the player looks around, and moves only once it has left the middle of the view, is hidden behind a block, or is
 * too near or too far.
 */
public final class WorldLyrics {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("Sigma/WorldLyrics");
    private static final int FADE_IN_MS = 280, FADE_OUT_MS = 440;
    private static final float SCALE = 0.023F;
    private static final double BASE_DISTANCE = 6.0, MAX_DISTANCE = 10.0;
    private static final double MIN_DISTANCE = 2.5, MAX_ANCHOR_DISTANCE = 14.0;
    private static final double OBSTACLE_MARGIN = 0.25, MOVEMENT_LOOK_AHEAD = 0.5;
    private static final long RELOCATION_COOLDOWN_NS = 1_000_000_000L;
    private static final long RELOCATION_DURATION_NS = 350_000_000L;
    private static final long VISIBILITY_FADE_NS = 250_000_000L;
    private static final long PLACEMENT_RETRY_NS = 250_000_000L;
    private static final long OUT_OF_VIEW_DELAY_NS = 300_000_000L;
    /** Texture pixels per card unit. A card unit is about two screen pixels at 720p, so this stays sharp at 1440p. */
    private static final float DENSITY = 3.0F;
    private static final float MAIN_SCALE = 1.0F, EXTRA_SCALE = 0.72F;
    private static final float MAIN_LINE_H = 13.5F, EXTRA_LINE_H = 10.5F, EXTRA_GAP = 2.5F;
    private static final float MAX_MAIN_W = 220F, MAX_EXTRA_W = 210F;
    private static final float PAD_X = 11F, PAD_Y = 6F, MIN_CARD_W = 56F, CARD_RADIUS = 8F;
    /** Room around the card in its textures, for the plate's soft edge and the glow of the sung glyphs. */
    private static final float MARGIN = 12F;
    /** Width of the soft edge of the sweep, centred on the sung position. */
    private static final float SWEEP_FEATHER = 10F;
    /** The plate is a tint, not a panel: the world stays visible through it, the text shadow keeps the line legible. */
    private static final float PLATE_ALPHA = 0.42F;
    private static final int UNSUNG = 0xA8F4F7FB, TRANSLATION = 0xC4E6ECF4, TEXT_SHADOW = 0xB4000000;
    /**
     * Where on screen a line may go: its centre's offset from the crosshair, in fractions of the view's half-width
     * (right) and half-height (up) - around the crosshair, never on it. Each line takes a different one from the line
     * before it, in an order that changes from line to line, so the lyrics spread over the scene.
     */
    private static final float[][] SLOTS = {
            {-0.52F, -0.34F}, {0.52F, -0.34F},  // lower left, lower right
            {-0.60F, 0.00F}, {0.60F, 0.00F},    // left, right
            {-0.44F, 0.30F}, {0.44F, 0.30F},    // upper left, upper right
            {0.00F, -0.50F}, {0.00F, 0.34F},    // under, over
    };
    /** How far a slot is moved at random (a share of the half-view), and the spread of the distance a card stands at. */
    private static final double JITTER = 0.08, DEPTH_SPREAD = 0.15;
    /** Half-size, in degrees, of the box round the crosshair that no card covers. */
    private static final double CLEAR_X_DEG = 7.0, CLEAR_Y_DEG = 5.0;
    /** The part of the view a card is put in, edges in fractions of the half-view: clear of the sides, the HUD's top strip and the hotbar. */
    private static final double VIEW_SIDE = 0.86, VIEW_TOP = 0.62, VIEW_BOTTOM = 0.74;
    /** How far out of the middle a card's centre may drift, in normalized device coordinates, before it moves. */
    private static final float VIEW_X = 0.92F, VIEW_Y = 0.9F;
    /** How far a card fades while the crosshair is on it, so a lyric never hides what is aimed at, and the slack around it in blocks. */
    private static final float AIM_FADE = 0.28F, AIM_MARGIN = 0.12F;

    /** The atlas's rows, top to bottom, then the halo's square under them; rows are this many pixels apart. */
    private static final int PLATE = 0, BASE = 1, GLOW = 2, LIT = 3, LAYERS = 4, ROW_GAP = 4, HALO_PX = 64;
    /**
     * Each layer sits a little nearer the camera than the one before it (+z faces the camera once the pose is turned
     * to it), so the depth test never rejects a layer drawn over another.
     */
    private static final float LAYER_Z = 0.01F;

    /** Lays lines out and rasterizes them, one line ahead of the singing; see {@link #prepare}. */
    private static final ExecutorService RASTER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Sigma world lyrics");
        thread.setDaemon(true);
        return thread;
    });
    /** The worker's own font: a renderer's layout caches are not thread-safe, so it never shares the UI's. Worker only. */
    private static @Nullable ModernFontRenderer workerFont;

    private Identifier active = slot("a"), retiring = slot("b");
    private boolean activeUploaded, retiringUploaded;

    private @Nullable ClientLevel level;
    private @Nullable Track track;
    private long lastPosition, entered, retired, lastFrameNanos;
    private int index = -1;
    private float time, bass, anchorVisibility, aimFade = 1F;
    private Vec3 lastEye = Vec3.ZERO, anchor = Vec3.ZERO;
    private Vec3 relocationFrom = Vec3.ZERO, relocationTo = Vec3.ZERO;
    private long lastPlacementAttemptNanos, lastRelocatedNanos, relocationStartNanos;
    private long outOfViewSinceNanos, lastOcclusionCheckNanos;
    private boolean hasAnchor, placementBlocked;
    /** The slot the current line's card took, the one the line before took (the next avoids it), and how many times this line was placed. */
    private int currentSlot = -1, previousSlot = -1, placements;
    private @Nullable Caption current, previous;
    private Lyrics.@Nullable Line cachedLine;
    private @Nullable String cachedExtra;
    private @Nullable CardMetrics cachedMetrics;
    /** The next line, being rasterized ahead of time, and what it was asked for. */
    private @Nullable CompletableFuture<Prepared> pending;
    private Lyrics.@Nullable Line pendingLine;
    private @Nullable String pendingExtra;
    /** A line whose card could not be made: not tried again every frame. */
    private Lyrics.@Nullable Line failedLine;

    /** What placement asks of the world: where the straight sightline between two points meets a block, if it does. */
    @FunctionalInterface
    interface Sightline {
        @Nullable Vec3 hit(Vec3 from, Vec3 to);
    }

    private static Identifier slot(String name) {
        return Identifier.withDefaultNamespace("sigma/world_lyrics/card_" + name);
    }

    private record LineBand(float x, float y, float width, float height) {}

    /**
     * A card's layout in card units: a layer's size, the card's size inside it, the wrapped main lines, and
     * {@code stops} - for each character boundary of the line's text, how far into the main lines' widths it falls.
     * {@code layerV}/{@code strideV} are a layer's height and the distance between layers in the atlas, and
     * {@code haloU}/{@code haloV0}/{@code haloV1} where the halo's square is, all in texture coordinates.
     */
    private record CardMetrics(float width, float height, float cardWidth, float cardHeight,
                               float totalMainWidth, List<LineBand> mainBands, float[] stops,
                               float layerV, float strideV, float haloU, float haloV0, float haloV1) {
        float v(int layer, float y) {
            return layer * strideV + y / height * layerV;
        }
    }

    /** {@code progress} is the sung share of the main lines' total width, not of their characters. */
    private record Caption(Vec3 anchor, Identifier texture, CardMetrics metrics,
                           float progress, int accent, int deep, float pulse,
                           float opacity, float rise, float scale, float recede) {
        void submit(PoseStack pose, SubmitNodeCollector output, CameraRenderState camera) {
            Vec3 pos = recede > 0F ? recedeFrom(anchor, camera.pos, recede) : anchor;
            double distance = camera.pos.distanceTo(pos);
            float proximity = (float)Math.clamp((distance - (MIN_DISTANCE - 0.5)) / 0.5, 0.0, 1.0);
            float alphaF = opacity * proximity;
            if (alphaF < 0.015F || metrics.width <= 0F || metrics.height <= 0F) return;

            pose.pushPose();
            pose.translate(pos.x - camera.pos.x, pos.y - camera.pos.y + rise, pos.z - camera.pos.z);
            pose.mulPose(camera.orientation);
            float size = unitSize(distance) * scale;
            pose.scale(size, -size, size);

            float hw = metrics.width * 0.5F, hh = metrics.height * 0.5F;
            int plateColor = argb(alphaF * PLATE_ALPHA, ModernStyle.mix(0xFF04070D, deep, 0.5F));
            int baseColor = argb(alphaF, 0xFFFFFF);
            int haloColor = argb(alphaF * (0.12F + 0.12F * pulse), accent);
            int glowColor = argb(alphaF * (0.62F + 0.38F * pulse), ModernStyle.mix(accent, 0xFFFFFFFF, 0.22F));
            int litColor = argb(alphaF, ModernStyle.mix(0xFFFFFFFF, accent, 0.06F));
            boolean sung = progress > 0.001F && !metrics.mainBands.isEmpty();

            output.submitCustomGeometry(pose, RenderTypes.text(texture), (entry, buffer) -> {
                // 1. The plate: a dark rounded card with a soft edge, in the cover's deep colour.
                layer(entry, buffer, PLATE, -hw, -hh, hw, hh, plateColor, plateColor);
                // 2. A halo of the accent travelling with the sung word, on the plate and under the text.
                if (sung) halo(entry, buffer, hw, hh, haloColor);
                // 3. The card's face: its rim and sheen, the unsung line and the translation.
                layer(entry, buffer, BASE, -hw, -hh, hw, hh, baseColor, baseColor);
                // 4-5. The sung part over it: the accent glow, then the white glyphs, both clipped at the sweep.
                if (sung) {
                    sweep(entry, buffer, GLOW, glowColor);
                    sweep(entry, buffer, LIT, litColor);
                }
            });
            pose.popPose();
        }

        /** Part of layer {@code layer}: the rectangle x0..x1, y0..y1 of the card, at its own depth. */
        private void layer(PoseStack.Pose entry, VertexConsumer buffer, int layer, float x0, float y0, float x1, float y1,
                           int leftColor, int rightColor) {
            float hw = metrics.width * 0.5F, hh = metrics.height * 0.5F;
            quad(entry, buffer, x0, y0, x1, y1, (x0 + hw) / metrics.width, metrics.v(layer, y0 + hh),
                    (x1 + hw) / metrics.width, metrics.v(layer, y1 + hh), layer * LAYER_Z, leftColor, rightColor);
        }

        private void halo(PoseStack.Pose entry, VertexConsumer buffer, float hw, float hh, int color) {
            float targetAdv = Math.max(1F, metrics.totalMainWidth) * progress;
            float x = 0F, y = 0F, walked = 0F;
            for (int i = 0; i < metrics.mainBands.size(); i++) {
                LineBand b = metrics.mainBands.get(i);
                if (targetAdv <= walked + b.width || i == metrics.mainBands.size() - 1) {
                    x = -hw + b.x + Math.clamp(targetAdv - walked, 0F, b.width);
                    y = -hh + b.y + b.height * 0.5F;
                    break;
                }
                walked += b.width;
            }
            float rx = 28F + pulse * 10F, ry = 12F + pulse * 4F;
            quad(entry, buffer, x - rx, y - ry, x + rx, y + ry, 0F, metrics.haloV0, metrics.haloU, metrics.haloV1,
                    PLATE * LAYER_Z + LAYER_Z * 0.5F, color, color);
        }

        private void sweep(PoseStack.Pose entry, VertexConsumer buffer, int layer, int color) {
            float w = metrics.width, h = metrics.height, hw = w * 0.5F, hh = h * 0.5F;
            float totalW = Math.max(1F, metrics.totalMainWidth);
            List<LineBand> bands = metrics.mainBands;
            int clear = color & 0x00FFFFFF;
            float consumed = 0F;
            for (int i = 0; i < bands.size(); i++) {
                LineBand band = bands.get(i);
                float lp = lineProgress(progress, consumed, band.width, totalW);
                consumed += band.width;
                if (lp <= 0.001F) continue;
                // Wrapped lines share the layer: each owns the rows from its top to the next one's, so a sung first
                // line never lights the glow or the glyphs of the line under it.
                float y0 = -hh + (i == 0 ? 0F : band.y);
                float y1 = -hh + (i == bands.size() - 1 ? h : bands.get(i + 1).y);
                if (lp >= 0.999F) {
                    layer(entry, buffer, layer, -hw, y0, hw, y1, color, color);
                    continue;
                }
                float edge = band.x + band.width * lp;
                float solidEnd = Math.clamp(edge - SWEEP_FEATHER * 0.5F, 0F, w);
                float featherEnd = Math.clamp(edge + SWEEP_FEATHER * 0.5F, solidEnd, w);
                if (solidEnd > 0F) layer(entry, buffer, layer, -hw, y0, -hw + solidEnd, y1, color, color);
                if (featherEnd > solidEnd) layer(entry, buffer, layer, -hw + solidEnd, y0, -hw + featherEnd, y1, color, clear);
            }
        }

        private static void quad(PoseStack.Pose entry, VertexConsumer buffer,
                                 float x0, float y0, float x1, float y1,
                                 float u0, float v0, float u1, float v1, float z,
                                 int leftColor, int rightColor) {
            buffer.addVertex(entry, x0, y0, z).setColor(leftColor).setUv(u0, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(entry, 0F, 0F, 1F);
            buffer.addVertex(entry, x0, y1, z).setColor(leftColor).setUv(u0, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(entry, 0F, 0F, 1F);
            buffer.addVertex(entry, x1, y1, z).setColor(rightColor).setUv(u1, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(entry, 0F, 0F, 1F);
            buffer.addVertex(entry, x1, y0, z).setColor(rightColor).setUv(u1, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(entry, 0F, 0F, 1F);
        }
    }

    public static final class Frame {
        private final @Nullable Caption old, active;
        private Frame(@Nullable Caption old, @Nullable Caption active) { this.old = old; this.active = active; }
        public void submit(PoseStack pose, SubmitNodeCollector output, CameraRenderState camera) {
            if (old != null) old.submit(pose, output, camera);
            if (active != null) active.submit(pose, output, camera);
        }
    }

    public void clear() {
        level = null;
        track = null;
        current = previous = null;
        index = -1;
        cachedLine = null;
        cachedExtra = null;
        cachedMetrics = null;
        failedLine = null;
        discardPending();
        lastFrameNanos = 0L;
        lastEye = Vec3.ZERO;
        bass = 0F;
        previousSlot = -1;
        resetPlacement();
        releaseActive();
        releaseRetiring();
    }

    private void resetPlacement() {
        anchor = relocationFrom = relocationTo = Vec3.ZERO;
        hasAnchor = placementBlocked = false;
        anchorVisibility = 0F;
        aimFade = 1F;
        currentSlot = -1;
        placements = 0;
        lastPlacementAttemptNanos = lastRelocatedNanos = relocationStartNanos = 0L;
        outOfViewSinceNanos = lastOcclusionCheckNanos = 0L;
    }

    private void releaseActive() {
        if (activeUploaded) {
            activeUploaded = false;
            ModernSkiaRaster.release(active);
        }
    }

    private void releaseRetiring() {
        if (retiringUploaded) {
            retiringUploaded = false;
            ModernSkiaRaster.release(retiring);
        }
    }

    private void swapSlots() {
        Identifier slot = active;
        active = retiring;
        retiring = slot;
        boolean uploaded = activeUploaded;
        activeUploaded = retiringUploaded;
        retiringUploaded = uploaded;
    }

    public @Nullable Frame extract(Minecraft mc, CameraRenderState camera, float partialTick) {
        Client client = Client.getInstance();
        if (!client.isStarted() || mc.level == null || mc.player == null || camera.isPanoramicMode
                || mc.getCameraEntity() != mc.player || !client.getMusicLibrary().lyrics().worldLyrics()) {
            if (level != null) clear();
            return null;
        }
        var player = client.getMusicPlayer();
        if (!player.isPlaying() || player.isBuffering()) {
            if (level != null) clear();
            return null;
        }
        long nowNanos = System.nanoTime();
        long elapsedNanos = lastFrameNanos == 0L ? 0L : Math.max(0L, nowNanos - lastFrameNanos);
        float dt = lastFrameNanos == 0L ? 0.016F : Math.min(0.05F, elapsedNanos / 1_000_000_000F);

        long pos = player.positionMs();
        Vec3 eye = mc.player.getEyePosition(partialTick);
        boolean discontinuity = level != mc.level || track != player.current()
                || (lastFrameNanos != 0L && playbackJumped(lastPosition, pos, elapsedNanos));
        // A teleport changes placement, while ordinary travel never discards the current lyric or its textures.
        boolean teleported = !discontinuity && lastFrameNanos != 0L && eye.distanceToSqr(lastEye) > 256.0;
        if (discontinuity) {
            clear();
            level = mc.level;
            track = player.current();
        }
        lastFrameNanos = nowNanos;
        lastEye = eye;
        lastPosition = pos;
        time += dt;

        ModernCoverColors.update(track, client.getMusicEffects().islandColor());
        float[] levels = ModernMusicView.levels(player.spectrum(), 5);
        float targetBass = levels == null ? 0F : Math.clamp((levels[0] + levels[1]) * 0.5F, 0F, 1F);
        bass = ModernStyle.smooth(bass, targetBass, dt, 10F);

        var now = ModernLyricSweep.now(player, pos);
        int next = now == null ? -1 : now.index();
        if (next != index) {
            if (current != null && activeUploaded) {
                previous = current;
                retired = pos;
                swapSlots();
            } else {
                previous = null;
                releaseRetiring();
            }
            current = null;
            index = next;
            entered = pos;
            cachedLine = null;
            cachedMetrics = null;
            previousSlot = currentSlot;
            resetPlacement();
        }

        int accent = ModernCoverColors.accent();
        int deep = ModernCoverColors.deep();

        if (now != null) {
            var line = now.line();
            String extra = LyricsService.extra(line, client.getMusicLibrary().lyrics().language());

            // Rasterized once per lyric line, normally while the line before it was sung - no Skia work on this thread.
            if (line != failedLine
                    && (!activeUploaded || cachedMetrics == null || line != cachedLine || !Objects.equals(extra, cachedExtra))) {
                Prepared card = take(line, extra);
                if (card == null) {
                    failedLine = line;
                } else {
                    ModernSkiaRaster.registerColor(active, card.pixels);
                    activeUploaded = true;
                    cachedLine = line;
                    cachedExtra = extra;
                    cachedMetrics = card.metrics;
                    prepareNext(now.lyrics(), now.index(), client.getMusicLibrary().lyrics().language());
                }
            }
        }
        if (now != null && cachedMetrics != null && cachedLine == now.line()) {
            CardMetrics metrics = cachedMetrics;
            updatePlacement(mc, eye, camera, metrics, dt, nowNanos, teleported);
            boolean aimedAt = hasAnchor && underCrosshair(camera, anchor, metrics.cardWidth * 0.5F, metrics.cardHeight * 0.5F);
            aimFade = ModernStyle.smooth(aimFade, aimedAt ? AIM_FADE : 1F, dt, 9F);
            float sung = advance(metrics.stops, Math.clamp(now.progress(), 0F, 1F)) / Math.max(1F, metrics.totalMainWidth);
            float shown = ease(pos - entered, FADE_IN_MS);
            float bob = (float)Math.sin(time * 1.45) * 0.032F;
            float scale = (0.93F + 0.07F * shown) * (1F + bass * 0.022F);
            current = new Caption(anchor, active, metrics, Math.clamp(sung, 0F, 1F), accent, deep, bass,
                    shown * anchorVisibility * aimFade, -0.14F * (1F - shown) + bob, scale, 0F);
        }

        Caption ghost = null;
        if (previous != null && retiringUploaded) {
            float out = Math.clamp((pos - retired) / (float)FADE_OUT_MS, 0F, 1F);
            if (out >= 1F) {
                previous = null;
                releaseRetiring();
            } else {
                float fade = 1F - out;
                ghost = new Caption(previous.anchor, previous.texture, previous.metrics,
                        previous.progress, previous.accent, previous.deep, 0F,
                        previous.opacity * fade * fade, previous.rise + 0.24F * out,
                        previous.scale * (1F - 0.10F * out), 0.34F * out);
            }
        }
        return current == null && ghost == null ? null : new Frame(ghost, current);
    }

    /** A card made on the worker: its atlas, ready to register, and its layout. */
    private record Prepared(NativeImage pixels, CardMetrics metrics) {}

    /** Lays out and rasterizes {@code line} on the worker, down to texture pixels. */
    private static CompletableFuture<Prepared> prepare(Lyrics.Line line, @Nullable String extra) {
        return CompletableFuture.supplyAsync(() -> {
            if (workerFont == null) workerFont = new ModernFontRenderer();
            Rasterized card = rasterizeLine(workerFont, line.text(), extra);
            return new Prepared(ModernSkiaRaster.prepareColor(card.atlas), card.metrics);
        }, RASTER);
    }

    /**
     * {@code line}'s card: the one made ahead of time when it is the line that was expected, else made now (after a
     * seek, say), waiting for the worker. {@code null} if it could not be made.
     */
    private @Nullable Prepared take(Lyrics.Line line, @Nullable String extra) {
        CompletableFuture<Prepared> job;
        if (pending != null && pendingLine == line && Objects.equals(pendingExtra, extra)) {
            job = pending;
            pending = null;
            pendingLine = null;
            pendingExtra = null;
        } else {
            discardPending();
            job = prepare(line, extra);
        }
        try {
            return job.join();
        } catch (CompletionException | CancellationException e) {
            LOGGER.warn("Could not draw a lyric line", e);
            return null;
        }
    }

    /** Starts on the next line with words while line {@code index} is sung, so it is ready when it comes. */
    private void prepareNext(Lyrics lyrics, int index, LyricsService.Language language) {
        discardPending();
        List<Lyrics.Line> lines = lyrics.lines();
        for (int i = index + 1; i < lines.size(); i++) {
            Lyrics.Line upcoming = lines.get(i);
            if (upcoming.text().isBlank()) continue;
            pendingLine = upcoming;
            pendingExtra = LyricsService.extra(upcoming, language);
            pending = prepare(upcoming, pendingExtra);
            return;
        }
    }

    /** Lets go of a card made ahead of time that will not be used, freeing its pixels once it is done. */
    private void discardPending() {
        if (pending != null) {
            pending.thenAccept(card -> card.pixels.close());
            pending = null;
        }
        pendingLine = null;
        pendingExtra = null;
    }

    /** Relocation only changes the world pose; the lyric index, entry time and uploaded textures remain intact. */
    private void updatePlacement(Minecraft mc, Vec3 eye, CameraRenderState camera, CardMetrics metrics, float dt,
                                 long nowNanos, boolean teleported) {
        if (relocationStartNanos != 0L) {
            float t = (float)Math.clamp((nowNanos - relocationStartNanos) / (double)RELOCATION_DURATION_NS, 0.0, 1.0);
            anchor = relocationFrom.lerp(relocationTo, t * t * (3F - 2F * t));
            if (t >= 1F) relocationStartNanos = 0L;
        }

        boolean inView = !hasAnchor || anchorInView(camera, anchor);
        if (inView) outOfViewSinceNanos = 0L;
        else if (outOfViewSinceNanos == 0L) outOfViewSinceNanos = nowNanos;
        boolean outOfView = outOfViewSinceNanos != 0L && nowNanos - outOfViewSinceNanos >= OUT_OF_VIEW_DELAY_NS;

        Sightline world = sightline(mc);
        // Check the anchor's sightline at most four times per second, including while a relocation is in progress.
        if (hasAnchor && (lastOcclusionCheckNanos == 0L || nowNanos - lastOcclusionCheckNanos >= PLACEMENT_RETRY_NS)) {
            placementBlocked = world.hit(eye, anchor) != null;
            lastOcclusionCheckNanos = nowNanos;
        }
        double distanceSqr = eye.distanceToSqr(anchor);
        boolean relocate = teleported || !hasAnchor || placementBlocked || outOfView
                || distanceSqr < MIN_DISTANCE * MIN_DISTANCE || distanceSqr > MAX_ANCHOR_DISTANCE * MAX_ANCHOR_DISTANCE;
        boolean retryReady = lastPlacementAttemptNanos == 0L || nowNanos - lastPlacementAttemptNanos >= PLACEMENT_RETRY_NS;
        boolean cooldownReady = !hasAnchor || lastRelocatedNanos == 0L || nowNanos - lastRelocatedNanos >= RELOCATION_COOLDOWN_NS;
        if (relocate && (teleported || (retryReady && cooldownReady))) {
            lastPlacementAttemptNanos = nowNanos;
            double speed = mc.player.getDeltaMovement().horizontalDistance() * 20.0;
            Placement placement = place(world, view(eye, camera), hudBoxes(), index * 1013 + placements, previousSlot,
                    generationDistance(speed), metrics.cardWidth * 0.5F, metrics.cardHeight * 0.5F);
            if (placement == null) {
                placementBlocked = true;
            } else {
                Vec3 nextAnchor = placement.spot;
                currentSlot = placement.slot;
                placements++;
                if (!hasAnchor || teleported) {
                    anchor = nextAnchor;
                    relocationStartNanos = 0L;
                } else {
                    relocationFrom = anchor;
                    relocationTo = nextAnchor;
                    relocationStartNanos = nowNanos;
                }
                hasAnchor = true;
                placementBlocked = false;
                lastRelocatedNanos = lastOcclusionCheckNanos = nowNanos;
                outOfViewSinceNanos = 0L;
            }
        }
        float visibilityStep = dt * 1_000_000_000F / VISIBILITY_FADE_NS;
        anchorVisibility = hasAnchor && !placementBlocked
                ? Math.min(1F, anchorVisibility + visibilityStep)
                : Math.max(0F, anchorVisibility - visibilityStep);
    }

    /** The camera as placement sees it, its half-view taken from the projection (so FOV changes count). */
    private static View view(Vec3 eye, CameraRenderState camera) {
        double tanY = Math.tan(Math.toRadians(35.0)), tanX = tanY * 16.0 / 9.0;
        if (camera.initialized) {
            float m00 = camera.projectionMatrix.m00(), m11 = camera.projectionMatrix.m11();
            if (m00 > 0F && m11 > 0F) {
                tanX = 1.0 / m00;
                tanY = 1.0 / m11;
            }
        }
        return new View(eye, camera.yRot, camera.xRot, tanX, tanY);
    }

    private static Sightline sightline(Minecraft mc) {
        ClientLevel world = Objects.requireNonNull(mc.level);
        Entity viewer = Objects.requireNonNull(mc.player);
        return (from, to) -> {
            HitResult hit = world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));
            return hit.getType() == HitResult.Type.MISS ? null : hit.getLocation();
        };
    }

    /** Whether the crosshair is on the card standing at {@code anchor} (half-size in card units). */
    private static boolean underCrosshair(CameraRenderState camera, Vec3 anchor, float halfWidth, float halfHeight) {
        if (!camera.initialized) return false;
        Vec3 relative = anchor.subtract(camera.pos);
        Vector4f view = new Vector4f((float)relative.x, (float)relative.y, (float)relative.z, 0F);
        camera.viewRotationMatrix.transform(view);
        return coversCrosshair(view.x, view.y, -view.z, halfWidth, halfHeight);
    }

    /**
     * Whether the line of sight passes through a camera-facing card whose centre is {@code right}, {@code up} and
     * {@code forward} blocks from the eye along the view's axes (half-size in card units, with a little slack).
     */
    static boolean coversCrosshair(double right, double up, double forward, float halfWidth, float halfHeight) {
        if (forward <= 0.0) return false;
        double unit = unitSize(Math.sqrt(right * right + up * up + forward * forward));
        return Math.abs(right) <= halfWidth * unit + AIM_MARGIN && Math.abs(up) <= halfHeight * unit + AIM_MARGIN;
    }

    /** Whether the anchor is still in the middle of the view, rather than near (or past) an edge of the screen. */
    private static boolean anchorInView(CameraRenderState camera, Vec3 anchor) {
        if (!camera.initialized) return true;
        Vec3 relative = anchor.subtract(camera.pos);
        Vector4f clip = new Vector4f((float)relative.x, (float)relative.y, (float)relative.z, 1F);
        camera.viewRotationMatrix.transform(clip);
        camera.projectionMatrix.transform(clip);
        // Rendering projection stays meaningful even when an Iris pack disables the culling frustum.
        return clip.w > 0F && Math.abs(clip.x) <= clip.w * VIEW_X && Math.abs(clip.y) <= clip.w * VIEW_Y;
    }

    private record Rasterized(ModernSkiaRaster.Image atlas, CardMetrics metrics) {}

    private static Rasterized rasterizeLine(ModernFontRenderer face, String text, @Nullable String extra) {
        List<String> mainLines = ModernTypography.wrap(s -> face.width(s) * MAIN_SCALE, text, MAX_MAIN_W, 2);
        List<String> extraLines = extra == null || extra.isBlank()
                ? List.of()
                : ModernTypography.wrap(s -> face.width(s) * EXTRA_SCALE, extra, MAX_EXTRA_W, 2);

        float[] mainWidths = new float[mainLines.size()];
        float totalMainWidth = 0F, contentW = 0F;
        for (int i = 0; i < mainLines.size(); i++) {
            mainWidths[i] = face.measure(mainLines.get(i)) * MAIN_SCALE;
            totalMainWidth += mainWidths[i];
            contentW = Math.max(contentW, mainWidths[i]);
        }
        float[] extraWidths = new float[extraLines.size()];
        for (int i = 0; i < extraLines.size(); i++) {
            extraWidths[i] = face.measure(extraLines.get(i)) * EXTRA_SCALE;
            contentW = Math.max(contentW, extraWidths[i]);
        }

        float mainBlockH = mainLines.size() * MAIN_LINE_H;
        float contentH = mainBlockH + (extraLines.isEmpty() ? 0F : EXTRA_GAP + extraLines.size() * EXTRA_LINE_H);
        final float cardW = Math.max(MIN_CARD_W, contentW + PAD_X * 2F);
        final float cardH = contentH + PAD_Y * 2F;
        final float logicalW = cardW + MARGIN * 2F;
        final float logicalH = cardH + MARGIN * 2F;
        final int pxW = Math.clamp((int)Math.ceil(logicalW * DENSITY), HALO_PX, 1024);
        final int pxH = Math.clamp((int)Math.ceil(logicalH * DENSITY), 16, 400);
        final int stride = pxH + ROW_GAP;
        final int atlasH = LAYERS * stride + HALO_PX;
        final float sx = pxW / logicalW, sy = pxH / logicalH;
        final float radius = Math.min(CARD_RADIUS, cardH * 0.5F);
        final RRect card = RRect.makeXYWH(MARGIN, MARGIN, cardW, cardH, radius);

        LineBand[] bands = new LineBand[mainLines.size()];
        for (int i = 0; i < mainLines.size(); i++) {
            bands[i] = new LineBand((logicalW - mainWidths[i]) * 0.5F, MARGIN + PAD_Y + i * MAIN_LINE_H, mainWidths[i], MAIN_LINE_H);
        }
        final float extraTop = MARGIN + PAD_Y + mainBlockH + EXTRA_GAP;

        ModernSkiaRaster.Image atlas = ModernSkiaRaster.render(pxW, atlasH, canvas -> {
            // Plate (a mask): the card, solid, over a soft edge that settles a little below it.
            row(canvas, PLATE, stride, pxW, pxH, sx, sy, c -> {
                try (MaskFilter soft = MaskFilter.makeBlur(FilterBlurMode.NORMAL, 3.5F);
                     Paint edge = new Paint().setAntiAlias(true).setColor(0x70FFFFFF).setMaskFilter(soft);
                     Paint fill = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF)) {
                    c.save();
                    c.translate(0F, 1.5F);
                    c.drawRRect(card, edge);
                    c.restore();
                    c.drawRRect(card, fill);
                }
            });

            // Face (painted): a light sheen and rim, so the plate reads as glass, then the unsung line and the translation.
            row(canvas, BASE, stride, pxW, pxH, sx, sy, c -> {
                RRect rimShape = RRect.makeXYWH(MARGIN + 0.45F, MARGIN + 0.45F, cardW - 0.9F, cardH - 0.9F, radius - 0.45F);
                try (Shader sheenShader = Shader.makeLinearGradient(0F, MARGIN, 0F, MARGIN + cardH * 0.65F,
                             new int[]{0x12FFFFFF, 0x00FFFFFF});
                     Paint sheen = new Paint().setAntiAlias(true).setShader(sheenShader);
                     Shader rimShader = Shader.makeLinearGradient(0F, MARGIN, 0F, MARGIN + cardH,
                             new int[]{0x40FFFFFF, 0x0CFFFFFF});
                     Paint rim = new Paint().setAntiAlias(true).setShader(rimShader).setMode(PaintMode.STROKE).setStrokeWidth(0.9F)) {
                    c.drawRRect(card, sheen);
                    c.drawRRect(rimShape, rim);
                }
                try (MaskFilter shadowBlur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, 1.2F);
                     Paint shadow = new Paint().setAntiAlias(true).setColor(TEXT_SHADOW).setMaskFilter(shadowBlur);
                     Paint unsung = new Paint().setAntiAlias(true).setColor(UNSUNG);
                     Paint translation = new Paint().setAntiAlias(true).setColor(TRANSLATION)) {
                    for (int i = 0; i < mainLines.size(); i++) {
                        LineBand b = bands[i];
                        paint(face, c, mainLines.get(i), b.x, b.y + 0.8F, MAIN_SCALE, shadow);
                        paint(face, c, mainLines.get(i), b.x, b.y, MAIN_SCALE, unsung);
                    }
                    for (int i = 0; i < extraLines.size(); i++) {
                        float lx = (logicalW - extraWidths[i]) * 0.5F;
                        float ly = extraTop + i * EXTRA_LINE_H;
                        paint(face, c, extraLines.get(i), lx, ly + 0.6F, EXTRA_SCALE, shadow);
                        paint(face, c, extraLines.get(i), lx, ly, EXTRA_SCALE, translation);
                    }
                }
            });

            // Glow (a mask): the main line blurred twice, a wide haze and a tight bloom, tinted with the accent on the GPU.
            row(canvas, GLOW, stride, pxW, pxH, sx, sy, c -> {
                try (MaskFilter wideBlur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, 5.0F);
                     MaskFilter nearBlur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, 2.0F);
                     Paint wide = new Paint().setAntiAlias(true).setColor(0x99FFFFFF).setMaskFilter(wideBlur);
                     Paint near = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMaskFilter(nearBlur)) {
                    for (int i = 0; i < mainLines.size(); i++) {
                        LineBand b = bands[i];
                        paint(face, c, mainLines.get(i), b.x, b.y, MAIN_SCALE, wide);
                        paint(face, c, mainLines.get(i), b.x, b.y, MAIN_SCALE, near);
                    }
                }
            });

            // Glyphs (a mask): the main line, crisp, drawn white over the unsung line where it is sung.
            row(canvas, LIT, stride, pxW, pxH, sx, sy, c -> {
                try (Paint solid = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF)) {
                    for (int i = 0; i < mainLines.size(); i++) {
                        LineBand b = bands[i];
                        paint(face, c, mainLines.get(i), b.x, b.y, MAIN_SCALE, solid);
                    }
                }
            });

            // Halo (a mask): a soft round spot under the rows.
            float r = HALO_PX * 0.5F;
            try (Shader shader = Shader.makeRadialGradient(r, LAYERS * stride + r, r,
                    new int[]{0xFFFFFFFF, 0xB8FFFFFF, 0x42FFFFFF, 0x00FFFFFF});
                 Paint paint = new Paint().setAntiAlias(true).setShader(shader)) {
                canvas.drawCircle(r, LAYERS * stride + r, r, paint);
            }
        });

        float[] stops = sweepStops(text, mainLines, mainWidths, s -> face.measure(s) * MAIN_SCALE);
        CardMetrics metrics = new CardMetrics(logicalW, logicalH, cardW, cardH, totalMainWidth, List.of(bands), stops,
                pxH / (float)atlasH, stride / (float)atlasH, HALO_PX / (float)pxW,
                LAYERS * stride / (float)atlasH, 1F);
        return new Rasterized(atlas, metrics);
    }

    /** {@code text} at x, y (its top) in card units, {@code scale} times the face's size. */
    private static void paint(ModernFontRenderer face, Canvas canvas, String text, float x, float y, float scale, Paint paint) {
        if (text.isEmpty()) return;
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(scale, scale);
        face.paint(canvas, text, 0F, 0F, paint);
        canvas.restore();
    }

    /** Draws one layer into its row of the atlas, in card units, clipped to the row. */
    private static void row(Canvas canvas, int layer, int stride, int pxW, int pxH, float sx, float sy, Consumer<Canvas> draw) {
        canvas.save();
        canvas.translate(0F, layer * stride);
        canvas.clipRect(Rect.makeWH(pxW, pxH));
        canvas.scale(sx, sy);
        draw.accept(canvas);
        canvas.restore();
    }

    private static int argb(float alpha, int rgb) {
        return (Math.clamp(Math.round(alpha * 255F), 0, 255) << 24) | (rgb & 0xFFFFFF);
    }

    /** Blocks per card unit at {@code distance}: a card keeps its size on screen from 2.7 to 10 blocks away. */
    static float unitSize(double distance) {
        return SCALE * (float)Math.clamp(distance / BASE_DISTANCE, 0.45, MAX_DISTANCE / BASE_DISTANCE);
    }

    static float lineProgress(float overallProgress, float priorWidth, float lineWidth, float totalWidth) {
        if (lineWidth <= 0F || totalWidth <= 0F) return overallProgress >= 1F ? 1F : 0F;
        return Math.clamp((overallProgress * totalWidth - priorWidth) / lineWidth, 0F, 1F);
    }

    /**
     * For each character boundary of {@code text} (0 to its length), how far into the wrapped {@code lines} it falls,
     * measured along the lines laid end to end, so a sweep driven by sung characters stops at the sung glyph rather
     * than at the same share of the width. Spaces dropped at a wrap stay at the end of their line; when the last
     * line was cut short with an ellipsis, the text past the cut spreads over the rest of that line.
     */
    static float[] sweepStops(String text, List<String> lines, float[] widths, ToDoubleFunction<String> measure) {
        int n = text.length();
        float[] stops = new float[n + 1];
        int cursor = 0;
        float before = 0F;
        for (int k = 0; k < lines.size(); k++) {
            String line = lines.get(k);
            int start = cursor;
            while (start < n && Character.isWhitespace(text.charAt(start))) start++;
            for (int i = cursor; i <= start; i++) stops[i] = before;
            int matched = 0;
            while (matched < line.length() && start + matched < n && line.charAt(matched) == text.charAt(start + matched)) {
                matched++;
            }
            for (int j = 1; j <= matched; j++) {
                boolean midPair = j < line.length() && Character.isLowSurrogate(line.charAt(j))
                        && Character.isHighSurrogate(line.charAt(j - 1));
                stops[start + j] = midPair ? stops[start + j - 1] : before + (float)measure.applyAsDouble(line.substring(0, j));
            }
            int end = start + matched;
            float lineEnd = before + widths[k];
            if (matched < line.length() && k == lines.size() - 1) {
                float from = stops[end];
                for (int i = end + 1; i <= n; i++) stops[i] = from + (lineEnd - from) * (i - end) / (float)(n - end);
                return stops;
            }
            cursor = end;
            before = lineEnd;
        }
        for (int i = cursor + 1; i <= n; i++) stops[i] = before;
        return stops;
    }

    /** Where the sweep stands with {@code progress} (0..1 of the characters) sung: between two stops, in proportion. */
    static float advance(float[] stops, float progress) {
        int last = stops.length - 1;
        if (last <= 0) return 0F;
        float at = Math.clamp(progress, 0F, 1F) * last;
        int i = Math.min(last - 1, (int)at);
        return stops[i] + (stops[i + 1] - stops[i]) * (at - i);
    }

    static Vec3 recedeFrom(Vec3 anchor, Vec3 cameraPos, float amount) {
        Vec3 away = anchor.subtract(cameraPos);
        double len = away.length();
        return len < 1e-5 ? anchor : anchor.add(away.scale(amount / len));
    }

    static float ease(long elapsed, int duration) {
        float t = Math.clamp(elapsed / (float)duration, 0F, 1F);
        float inv = 1F - t;
        return 1F - inv * inv * inv;
    }

    // The lyric service measures progress in UTF-16 units. Never split a supplementary glyph in half.
    static int boundary(String text, float progress) {
        int n = Math.clamp((int)(progress * text.length()), 0, text.length());
        return n > 0 && n < text.length() && Character.isLowSurrogate(text.charAt(n))
                && Character.isHighSurrogate(text.charAt(n - 1)) ? n - 1 : n;
    }

    /** The unit vector a camera at {@code yaw}/{@code pitch} looks along (Minecraft's angles: pitch is positive down). */
    static Vec3 direction(float yaw, float pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        double flat = Math.cos(p);
        return new Vec3(-Math.sin(y) * flat, -Math.sin(p), Math.cos(y) * flat);
    }

    static double generationDistance(double speed) {
        if (!Double.isFinite(speed)) return BASE_DISTANCE;
        return Math.clamp(BASE_DISTANCE + Math.max(0.0, speed) * MOVEMENT_LOOK_AHEAD, BASE_DISTANCE, MAX_DISTANCE);
    }

    static boolean playbackJumped(long previousPosition, long position, long elapsedNanos) {
        return position < previousPosition || position - previousPosition > Math.max(0L, elapsedNanos) / 1_000_000L + 1200L;
    }

    static @Nullable Vec3 beforeObstacle(Vec3 eye, Vec3 surface) {
        Vec3 delta = surface.subtract(eye);
        double distance = delta.length() - OBSTACLE_MARGIN;
        return distance < MIN_DISTANCE ? null : eye.add(delta.normalize().scale(distance));
    }

    /**
     * A camera for placement: where the eye is, where it looks, and its half-view ({@code tanX}, {@code tanY}: the
     * tangents of half its field of view across and up).
     */
    record View(Vec3 eye, float yaw, float pitch, double tanX, double tanY) {
        Vec3 forward() {
            return direction(yaw, pitch);
        }

        Vec3 right() {
            double a = Math.toRadians(yaw);
            return new Vec3(-Math.cos(a), 0.0, -Math.sin(a));
        }

        Vec3 up() {
            return right().cross(forward());
        }

        /** The direction through the screen point {@code x}, {@code y} (fractions of the half-view, right and up). */
        Vec3 through(double x, double y) {
            return forward().add(right().scale(x * tanX)).add(up().scale(y * tanY)).normalize();
        }

        /** Where {@code point} shows on screen, in fractions of the half-view (right, up), or null when behind the eye. */
        double @Nullable [] screen(Vec3 point) {
            Vec3 d = point.subtract(eye);
            double ahead = d.dot(forward());
            if (ahead <= 1e-6) return null;
            return new double[]{d.dot(right()) / ahead / tanX, d.dot(up()) / ahead / tanY};
        }
    }

    /** A card's spot in the world, and the slot it took ({@code -1}: by the crosshair, where nothing else fitted). */
    record Placement(Vec3 spot, int slot) {}

    /** A screen rectangle in fractions of the half-view (x right, y up, both -1..1): a HUD widget a card keeps clear of. */
    record ScreenBox(double x0, double y0, double x1, double y1) {
        boolean overlaps(double x, double y, double hw, double hh) {
            return x + hw > x0 && x - hw < x1 && y + hh > y0 && y - hh < y1;
        }
    }

    /** The screen HUD's widgets as last laid out, in the half-view's terms, a little enlarged. */
    private static List<ScreenBox> hudBoxes() {
        float width = ModernHudEditor.frameWidth(), height = ModernHudEditor.frameHeight();
        if (width <= 0F || height <= 0F) return List.of();
        double pad = 4.0;
        return ModernHudEditor.occupied().stream()
                .map(r -> new ScreenBox((r.x() - pad) / width * 2.0 - 1.0, 1.0 - (r.y() + r.height() + pad) / height * 2.0,
                        (r.x() + r.width() + pad) / width * 2.0 - 1.0, 1.0 - (r.y() - pad) / height * 2.0))
                .toList();
    }

    /**
     * Where a card of {@code halfWidth} x {@code halfHeight} card units goes: in one of the {@link #SLOTS} around the
     * crosshair, never {@code avoid} (the previous line's), tried in an order {@code seed} picks, each moved a little at
     * random and put at a slightly different depth - the first that is in the allowed part of the view, off the
     * crosshair's box, clear of the {@code hud} and in open air up to every edge of the card. Where none is (a corridor,
     * a cave, a crowded HUD), just under the
     * crosshair or just over it. {@code null} when not even that is free (walled in, or looking down at ground right ahead).
     */
    static @Nullable Placement place(Sightline world, View view, List<ScreenBox> hud, int seed, int avoid, double forward,
                                     float halfWidth, float halfHeight) {
        double hw = halfWidth * SCALE / BASE_DISTANCE / view.tanX, hh = halfHeight * SCALE / BASE_DISTANCE / view.tanY;
        double zx = Math.tan(Math.toRadians(CLEAR_X_DEG)) / view.tanX, zy = Math.tan(Math.toRadians(CLEAR_Y_DEG)) / view.tanY;
        int start = Math.floorMod(mix(seed), SLOTS.length);
        int stride = 1 + 2 * Math.floorMod(mix(seed ^ 0x5bd1e995), SLOTS.length / 2);
        for (int k = 0; k < SLOTS.length; k++) {
            int slot = Math.floorMod(start + k * stride, SLOTS.length);
            if (slot == avoid) continue;
            double[] at = fit(SLOTS[slot][0] + JITTER * signed(seed, 2 * slot), SLOTS[slot][1] + JITTER * signed(seed, 2 * slot + 1),
                    hw, hh, zx, zy);
            if (at == null || hud.stream().anyMatch(box -> box.overlaps(at[0], at[1], hw, hh))) continue;
            Vec3 spot = standing(world, view, at, forward * (1.0 + DEPTH_SPREAD * signed(seed, 40 + slot)), halfWidth, halfHeight);
            if (spot != null) return new Placement(spot, slot);
        }
        for (double y : new double[]{-(zy + hh), zy + hh}) {
            if (y - hh < -VIEW_BOTTOM || y + hh > VIEW_TOP) continue;
            Vec3 spot = standing(world, view, new double[]{0.0, y}, forward, halfWidth, halfHeight);
            if (spot != null) return new Placement(spot, -1);
        }
        return null;
    }

    /**
     * Moves a card centred at {@code x}, {@code y} (fractions of the half-view; half-size {@code hw} x {@code hh}) into
     * the allowed part of the view and out of the crosshair's box ({@code zx} x {@code zy}), whichever way out is
     * shorter and has room. {@code null} when it cannot be both.
     */
    static double @Nullable [] fit(double x, double y, double hw, double hh, double zx, double zy) {
        double maxX = VIEW_SIDE - hw, minY = -VIEW_BOTTOM + hh, maxY = VIEW_TOP - hh;
        if (maxX < 0.0 || minY > maxY) return null;
        x = Math.clamp(x, -maxX, maxX);
        y = Math.clamp(y, minY, maxY);
        double outX = zx + hw, outY = zy + hh;
        if (Math.abs(x) >= outX || Math.abs(y) >= outY) return new double[]{x, y};
        double sx = x < 0.0 ? -1.0 : 1.0, sy = y < 0.0 ? -1.0 : 1.0;
        boolean sideways = outX <= maxX, vertical = sy > 0.0 ? outY <= maxY : -outY >= minY;
        if (sideways && (!vertical || outX - Math.abs(x) <= outY - Math.abs(y))) return new double[]{sx * outX, y};
        if (vertical) return new double[]{x, sy * outY};
        return null;
    }

    /** The card's spot along the screen point {@code at}: {@code distance} ahead, or short of a block; null unless in open air. */
    private static @Nullable Vec3 standing(Sightline world, View view, double[] at, double distance, float halfWidth, float halfHeight) {
        Vec3 target = view.eye.add(view.through(at[0], at[1]).scale(distance));
        Vec3 hit = world.hit(view.eye, target);
        Vec3 spot = hit == null ? target : beforeObstacle(view.eye, hit);
        return spot != null && inOpenAir(world, view, spot, halfWidth, halfHeight) ? spot : null;
    }

    /** Whether a card standing at {@code spot}, facing the camera, can be seen up to its edges: no block cuts into it. */
    private static boolean inOpenAir(Sightline world, View view, Vec3 spot, float halfWidth, float halfHeight) {
        double unit = unitSize(view.eye.distanceTo(spot));
        // The full height and a little more, so a bottom edge never dips into the ground; the sides keep some padding.
        Vec3 up = view.up().scale(halfHeight * unit + 0.05), across = view.right().scale(halfWidth * unit * 0.85);
        return world.hit(view.eye, spot.subtract(up)) == null
                && world.hit(view.eye, spot.add(up)) == null
                && world.hit(view.eye, spot.add(across)) == null
                && world.hit(view.eye, spot.subtract(across)) == null;
    }

    private static int mix(int x) {
        x *= 0x9E3779B9;
        x ^= x >>> 16;
        x *= 0x85EBCA6B;
        x ^= x >>> 13;
        return x;
    }

    /** A number in -1..1 that depends only on {@code seed} and {@code salt}. */
    private static double signed(int seed, int salt) {
        return (mix(seed * 31 + salt) & 0xFFFF) / 32767.5 - 1.0;
    }
}
