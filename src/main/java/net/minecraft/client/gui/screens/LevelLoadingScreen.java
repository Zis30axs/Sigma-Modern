package net.minecraft.client.gui.screens;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.lite.Lite;
import com.mentalfrostbyte.jello.gui.modern.WorldTransition;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.core.BlockPos;
import com.viaversion.viafabricplus.injection.access.networking.downloading_terrain.ILevelLoadingScreen;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viafabricplus.settings.impl.GeneralSettings; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viafabricplus.util.ChatUtil; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viaversion.api.connection.UserConnection; // MODIFIED for porting: ViaFabricPlus
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.client.GameNarrator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.progress.ChunkLoadStatusView;
import net.raphimc.vialegacy.protocol.classic.c0_28_30toa1_0_15.storage.ClassicProgressStorage; // MODIFIED for porting: ViaFabricPlus
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class LevelLoadingScreen extends Screen implements ILevelLoadingScreen {
    private static final Component DOWNLOADING_TERRAIN_TEXT = Component.translatable("multiplayer.downloadingTerrain");
    private static final Component READY_TO_PLAY_TEXT = Component.translatable("narrator.ready_to_play");
    private static final long NARRATION_DELAY_MS = 2000L;
    private static final long GROUND_WAIT_MS = 1500L;
    private static final int PROGRESS_BAR_WIDTH = 200;
    private LevelLoadTracker loadTracker;
    private float smoothedProgress;
    private long lastNarration = -1L;
    private boolean animateLiteEntry;
    private long groundDeadline;
    private @Nullable WorldTransition transition;
    // MODIFIED for porting: was VFP networking/level_loading MixinLevelLoadingScreen @Unique state.
    // <= 1.20.2 targets do not get a level-ready signal the modern LevelLoadTracker understands, so the
    // legacy close path is driven from these four fields instead.
    private long vfpLoadStartTime;
    private int vfpTickCounter;
    private boolean vfpReady;
    private boolean vfpCloseOnNextTick;
    private static final Object2IntMap<ChunkStatus> COLORS = Util.make(new Object2IntOpenHashMap<>(), map -> {
        map.defaultReturnValue(0);
        map.put(ChunkStatus.EMPTY, 5526612);
        map.put(ChunkStatus.STRUCTURE_STARTS, 10066329);
        map.put(ChunkStatus.STRUCTURE_REFERENCES, 6250897);
        map.put(ChunkStatus.BIOMES, 8434258);
        map.put(ChunkStatus.NOISE, 13750737);
        map.put(ChunkStatus.SURFACE, 7497737);
        map.put(ChunkStatus.CARVERS, 3159410);
        map.put(ChunkStatus.FEATURES, 2213376);
        map.put(ChunkStatus.INITIALIZE_LIGHT, 13421772);
        map.put(ChunkStatus.LIGHT, 16769184);
        map.put(ChunkStatus.SPAWN, 15884384);
        map.put(ChunkStatus.FULL, 16777215);
    });

    public LevelLoadingScreen(final LevelLoadTracker loadTracker, final LevelLoadingScreen.Reason reason) {
        super(GameNarrator.NO_TITLE);
        this.update(loadTracker, reason);
    }

    public void update(final LevelLoadTracker loadTracker, final LevelLoadingScreen.Reason reason) {
        this.loadTracker = loadTracker;
        boolean lite = Lite.active();
        this.animateLiteEntry = lite && reason != Reason.OTHER && Client.getInstance().getLiteGuiSettings().animations;
        this.groundDeadline = -1L;
        this.transition = null;
        if (reason == Reason.WORLD_TRANSITION && (!lite || this.animateLiteEntry)) {
            this.transition = lite ? WorldTransition.forLite() : new WorldTransition();
        }
        this.vfpLoadStartTime = Util.getMillis();
        this.vfpReady = false;
        this.vfpCloseOnNextTick = false;
        this.vfpTickCounter = 0;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    protected boolean shouldNarrateNavigation() {
        return false;
    }

    @Override
    protected void updateNarratedWidget(final NarrationElementOutput output) {
        if (this.loadTracker.hasProgress()) {
            output.add(NarratedElementType.TITLE, Component.translatable("loading.progress", Mth.floor(this.loadTracker.serverProgress() * 100.0F)));
        }
    }

    @Override
    public void tick() {
        if (this.transition != null && this.transition.isRevealing()) {
            if (this.transition.isFinished()) {
                super.onClose();
            }
            return;
        }
        // MODIFIED for porting: was VFP networking/level_loading MixinLevelLoadingScreen#modifyCloseCondition
        // (@Inject HEAD cancellable). Replaces the whole vanilla tick for <= 1.20.2 targets.
        if (this.vfpLegacyTick()) {
            return;
        }

        super.tick();
        this.smoothedProgress = this.smoothedProgress + (this.loadTracker.serverProgress() - this.smoothedProgress) * 0.2F;
        if (this.loadTracker.isLevelReady()) {
            this.onClose();
        }
    }

    // MODIFIED for porting: was VFP networking/level_loading MixinLevelLoadingScreen#modifyCloseCondition body.
    // Returns true when the vanilla tick must not run.
    private boolean vfpLegacyTick() {
        // Joining singleplayer resets the target version only once the integrated server starts, which is
        // after this screen has already been opened and ticked; running the legacy path there NPEs on the
        // missing network handler.
        if (Minecraft.getInstance() != null && Minecraft.getInstance().isLocalServer()) {
            return false;
        }

        if (!ProtocolTranslator.getTargetVersion().olderThanOrEqualTo(ProtocolVersion.v1_20_2)) {
            return false;
        }

        if (ProtocolTranslator.getTargetVersion().olderThanOrEqualTo(ProtocolVersion.v1_18)) {
            if (this.vfpReady) {
                this.onClose();
            }

            if (ProtocolTranslator.getTargetVersion().olderThanOrEqualTo(ProtocolVersion.v1_12_1)) {
                this.vfpTickCounter++;
                if (this.vfpTickCounter % 20 == 0) {
                    this.minecraft.getConnection().send(new ServerboundKeepAlivePacket(0));
                }
            }

            return true;
        }

        if (Util.getMillis() > this.vfpLoadStartTime + 30000L) {
            this.onClose();
            return true;
        }

        if (this.vfpCloseOnNextTick) {
            if (this.minecraft.player == null) {
                return true;
            }

            final BlockPos blockPos = this.minecraft.player.blockPosition();
            final boolean isOutOfHeightLimit = this.minecraft.level != null && this.minecraft.level.isOutsideBuildHeight(blockPos.getY());
            if (isOutOfHeightLimit
                || this.minecraft.levelRenderer.isSectionCompiledAndVisible(blockPos)
                || this.minecraft.player.isSpectator()
                || !this.minecraft.player.isAlive()) {
                this.onClose();
            }
        } else if (ProtocolTranslator.getTargetVersion().olderThanOrEqualTo(ProtocolVersion.v1_19_1)) {
            this.vfpCloseOnNextTick = this.vfpReady || Util.getMillis() > this.vfpLoadStartTime + 2000L;
        } else {
            this.vfpCloseOnNextTick = this.vfpReady;
        }

        return true;
    }

    @Override
    public void viaFabricPlus$setReady() {
        this.vfpReady = true;
    }

    @Override
    public void extractRenderState(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float a) {
        super.extractRenderState(graphics, mouseX, mouseY, a);
        long current = Util.getMillis();
        if (current - this.lastNarration > 2000L) {
            this.lastNarration = current;
            this.triggerImmediateNarration(true);
        }

        if (this.isWorldTransition()) {
            return;
        }
        int xCenter = this.width / 2;
        int yCenter = this.height / 2;
        ChunkLoadStatusView statusView = this.loadTracker.statusView();
        int textTop;
        if (statusView != null) {
            int size = 2;
            extractChunksForRendering(graphics, xCenter, yCenter, 2, 0, statusView);
            textTop = yCenter - statusView.radius() * 2 - 9 * 3;
        } else {
            textTop = yCenter - 50;
        }

        graphics.centeredText(this.font, DOWNLOADING_TERRAIN_TEXT, xCenter, textTop, -1);
        if (this.loadTracker.hasProgress()) {
            this.drawProgressBar(graphics, xCenter - 100, textTop + 9 + 3, 200, 2, this.smoothedProgress);
        }
        // MODIFIED for porting: ViaFabricPlus core/gui MixinLevelLoadingScreen#renderClassicProgress (@Inject RETURN of extractRenderState)
        if (GeneralSettings.INSTANCE.showClassicLoadingProgressInConnectScreen.getValue()) {
            // Check if ViaVersion is translating
            final UserConnection viaFabricPlus$userConnection = ProtocolTranslator.getPlayNetworkUserConnection();
            if (viaFabricPlus$userConnection != null) {
                // Check if the client is connecting to a classic server
                final ClassicProgressStorage viaFabricPlus$classicProgressStorage = viaFabricPlus$userConnection.get(ClassicProgressStorage.class);
                if (viaFabricPlus$classicProgressStorage != null) {
                    // Draw the classic loading progress
                    graphics.centeredText(
                        this.minecraft.font,
                        ChatUtil.prefixText(viaFabricPlus$classicProgressStorage.getStatus()),
                        this.width / 2,
                        this.height / 2 - 30,
                        -1
                    );
                }
            }
        }
    }

    private void drawProgressBar(final GuiGraphicsExtractor graphics, final int left, final int top, final int width, final int height, final float progress) {
        graphics.fill(left, top, left + width, top + height, -16777216);
        graphics.fill(left, top, left + Math.round(progress * width), top + height, -16711936);
    }

    public static void extractChunksForRendering(
        final GuiGraphicsExtractor graphics, final int xCenter, final int yCenter, final int size, final int margin, final ChunkLoadStatusView statusView
    ) {
        int width = size + margin;
        int diameter = statusView.radius() * 2 + 1;
        int totalWidth = diameter * width - margin;
        int xStart = xCenter - totalWidth / 2;
        int yStart = yCenter - totalWidth / 2;
        if (Minecraft.getInstance().debugEntries.isCurrentlyEnabled(DebugScreenEntries.VISUALIZE_CHUNKS_ON_SERVER)) {
            int centerWidth = width / 2 + 1;
            graphics.fill(xCenter - centerWidth, yCenter - centerWidth, xCenter + centerWidth, yCenter + centerWidth, -65536);
        }

        for (int x = 0; x < diameter; x++) {
            for (int z = 0; z < diameter; z++) {
                ChunkStatus status = statusView.get(x, z);
                int xCellStart = xStart + x * width;
                int yCellStart = yStart + z * width;
                graphics.fill(xCellStart, yCellStart, xCellStart + size, yCellStart + size, ARGB.opaque(COLORS.getInt(status)));
            }
        }
    }

    @Override
    public void extractBackground(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float a) {
        if (!this.isWorldTransition()) {
            this.extractPanorama(graphics, a);
            this.extractBlurredBackground(graphics);
            this.extractMenuBackground(graphics);
        }
    }

    public boolean isWorldTransition() {
        return this.transition != null;
    }

    public @Nullable WorldTransition worldTransition() {
        return this.transition;
    }

    @Override
    public void onClose() {
        // The camera section can be empty and ready before the section supporting the player.
        // Give the floor a bounded time to finish meshing before starting the ripple.
        if (this.animateLiteEntry && this.minecraft.player != null
            && !this.minecraft.levelRenderer.isSectionCompiledAndVisible(this.minecraft.player.getOnPos())) {
            long now = Util.getMillis();
            if (this.groundDeadline < 0L) this.groundDeadline = now + GROUND_WAIT_MS;
            if (now < this.groundDeadline) return;
        }

        this.minecraft.getNarrator().saySystemNow(READY_TO_PLAY_TEXT);
        // Login keeps its progress screen until now. Dimension changes already have a transition.
        if (this.animateLiteEntry && this.transition == null) {
            this.transition = WorldTransition.forLite();
        }
        if (this.transition != null) {
            this.transition.reveal();
        } else {
            super.onClose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @OnlyIn(Dist.CLIENT)
    public enum Reason {
        LOGIN,
        WORLD_TRANSITION,
        OTHER;
    }
}