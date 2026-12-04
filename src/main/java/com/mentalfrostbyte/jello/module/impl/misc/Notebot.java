package com.mentalfrostbyte.jello.module.impl.misc;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.player.EventUpdate;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMotion;
import com.mentalfrostbyte.jello.lang.ClientLanguage;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.notebot.NbsSong;
import com.mentalfrostbyte.jello.notebot.NotePlan;
import com.mentalfrostbyte.jello.notebot.NotebotEngine;
import com.mentalfrostbyte.jello.notebot.SongLibrary;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import com.mentalfrostbyte.jello.setting.TextSetting;
import com.mentalfrostbyte.jello.util.math.Rotations;
import com.mentalfrostbyte.jello.util.math.Rotations.Rotation;
import com.mentalfrostbyte.jello.util.movement.MovementCorrection;
import com.mentalfrostbyte.jello.util.movement.MovementCorrector;
import com.mentalfrostbyte.jello.util.text.ChatUtil;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Plays an {@code .nbs} song from {@code sigma5/notebot} on the note blocks around the player: it listens to every
 * block, tunes them to the notes the song uses and then strikes them in time.
 *
 * <p>Ported from the Notebot of LiquidBounce (https://github.com/CCBlueX/LiquidBounce, GPL-3.0,
 * Copyright (c) 2015 - 2026 CCBlueX; module by ccetl). The song, the planning and the stages are in
 * {@link com.mentalfrostbyte.jello.notebot}; this class is what touches the game.</p>
 */
public class Notebot extends Module {

    private final TextSetting song = this.register(new TextSetting(
        "Song", "Name of a .nbs file in sigma5/notebot.", "", 128));

    private final BooleanSetting pianoOnly = this.register(new BooleanSetting(
        "Piano Only", "Play every note on harp blocks.", false));

    private final BooleanSetting reuseBlocks = this.register(new BooleanSetting(
        "Reuse Blocks", "One block per note; off keeps separate blocks for notes struck together.", true));

    private final NumberSetting range = this.register(new NumberSetting(
        "Range", "How far from your eyes note blocks are used.", 4.5F, 1.0F, 6.0F, 0.1F));

    private final NumberSetting delay = this.register(new NumberSetting(
        "Delay", "Ticks between clicks while testing and tuning.", 1.0F, 0.0F, 10.0F, 1.0F));

    private final BooleanSetting rotate = this.register(new BooleanSetting(
        "Rotate", "Silently face each note block while tuning it.", true));

    private final BooleanSetting highlight = this.register(new BooleanSetting(
        "Highlight", "Outline the note blocks in use.", true));

    private @Nullable NotebotEngine engine;
    private NotebotEngine.@Nullable Stage announced;
    private NotebotEngine.@Nullable Click pendingTune;

    public Notebot() {
        super(ModuleCategory.MISC, "Notebot", "Tunes the note blocks around you and plays an .nbs song on them");
    }

    public String selectedSong() {
        return this.song.get();
    }

    public void selectSong(final String name) {
        this.song.set(name);
    }

    // ── What Notebot's screen asks and changes ───────────────────────────────────

    public boolean pianoOnly() {
        return this.pianoOnly.get();
    }

    public void setPianoOnly(final boolean value) {
        this.pianoOnly.set(value);
    }

    public boolean reuseBlocks() {
        return this.reuseBlocks.get();
    }

    public void setReuseBlocks(final boolean value) {
        this.reuseBlocks.set(value);
    }

    /** How many playable note blocks of each instrument are within reach, or null outside a world. */
    public @Nullable Map<NoteBlockInstrument, Integer> blocksWithinReach() {
        if (mc.player == null || mc.level == null) {
            return null;
        }
        Map<NoteBlockInstrument, Integer> counts = new EnumMap<>(NoteBlockInstrument.class);
        scan().forEach((instrument, positions) -> counts.put(instrument, positions.size()));
        return counts;
    }

    /** How far the performance under way has come, or null when there is none. */
    public @Nullable String progressLine() {
        NotebotEngine running = this.engine;
        if (running == null) {
            return null;
        }
        return stageName(running.stage()) + " " + running.progress() + "/" + running.total();
    }

    @Override
    protected void onEnable() {
        // The song is loaded on the next tick: enabling can happen with no world, while the config is read.
        reset();
    }

    @Override
    protected void onDisable() {
        reset();
    }

    private void reset() {
        this.engine = null;
        this.announced = null;
        this.pendingTune = null;
        releaseRotation();
    }

    @EventTarget
    public void onLoadWorld(final EventLoadWorld event) {
        if (this.engine != null) {
            say(t("Stopped: the world changed.", "已停止：世界已切换。"));
        }
        this.setEnabled(false);
    }

    @EventTarget
    public void onUpdate(final EventUpdate event) {
        if (!event.isPre() || mc.player == null || mc.level == null || mc.gameMode == null) {
            return;
        }
        if (!mc.player.isAlive()) {
            stop(t("Stopped: you died.", "已停止：角色死亡。"));
            return;
        }
        if (mc.player.getAbilities().instabuild) {
            stop(t("Not in creative mode: a left click would break the block.", "创造模式下无法使用：左键会直接打掉方块。"));
            return;
        }
        if (this.engine == null) {
            start();
            return;
        }
        String waiting = whyWaiting();
        if (waiting != null) {
            overlay(waiting);
            return;
        }

        List<NotebotEngine.Click> clicks = this.engine.tick();
        if (this.engine.stage() == NotebotEngine.Stage.FAILED) {
            stop(failureText(this.engine));
            return;
        }
        for (NotebotEngine.Click click : clicks) {
            String problem = problemWith(click);
            if (problem != null) {
                stop(problem);
                return;
            }
            if (click.tune() && this.rotate.get()) {
                this.pendingTune = click; // sent once this tick's movement packet has turned towards the block
            } else {
                perform(click);
            }
        }
        announce(this.engine);
        if (this.engine.stage() == NotebotEngine.Stage.FINISHED) {
            stop(t("Finished.", "演奏完毕。"));
            return;
        }
        showHighlight(this.engine);
        showProgress(this.engine);
    }

    @EventTarget
    public void onMotion(final EventMotion event) {
        NotebotEngine.Click click = this.pendingTune;
        if (mc.player == null || mc.level == null || mc.gameMode == null || click == null) {
            if (event.isPre()) {
                releaseRotation();
            }
            return;
        }
        if (!event.isPre()) {
            this.pendingTune = null;
            perform(click);
            return;
        }
        Rotation from = new Rotation(event.getYaw(), event.getPitch());
        Rotation towards = Rotations.continuous(from,
            Rotations.towards(mc.player.getEyePosition(), aim(click.pos()).getLocation()));
        Rotation look = Rotations.quantize(from, towards, Rotations.mouseStep(mc.options.sensitivity().get()));
        event.setYaw(look.yaw());
        event.setPitch(look.pitch());
        event.forceRotation();
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector != null) {
            corrector.request(this, look, MovementCorrection.SILENT);
        }
    }

    @EventTarget
    public void onReceivePacket(final EventReceivePacket event) {
        if (!(event.getPacket() instanceof ClientboundSoundPacket sound)
            || sound.getSource() != SoundSource.RECORDS
            || !sound.getSound().value().location().getPath().contains("note_block")) {
            return;
        }
        BlockPos pos = BlockPos.containing(sound.getX(), sound.getY(), sound.getZ());
        // A note block's sound is pitched 2^((note - 12) / 12).
        int note = (int) Math.round(12.0 + 12.0 * Math.log(sound.getPitch()) / Math.log(2.0));
        mc.execute(() -> { // this is the network thread
            if (this.engine != null) {
                this.engine.observe(pos, note);
            }
        });
    }

    // ── Starting ─────────────────────────────────────────────────────────────────

    private void start() {
        Path folder = mc.gameDirectory.toPath().resolve("sigma5").resolve(SongLibrary.FOLDER);
        try {
            Files.createDirectories(folder);
        } catch (final IOException ignored) {
            // Nothing is found in it then, and the message below says where it should be.
        }
        String name = this.song.get().trim();
        Path file = name.isEmpty() ? null : SongLibrary.find(folder, name);
        if (file == null) {
            stop((name.isEmpty()
                ? t("No song picked.", "尚未选择歌曲。")
                : t("No song called " + name + ".", "没有名为 " + name + " 的歌曲。"))
                + t(" Put .nbs files in " + folder + " and use " + prefix() + "notebot play <song>.",
                    " 把 .nbs 文件放进 " + folder + "，然后用 " + prefix() + "notebot play <歌名>。"));
            return;
        }
        NbsSong loaded;
        try {
            loaded = NbsSong.read(file);
        } catch (final IOException unreadable) {
            stop(t("Could not read the song: ", "无法读取歌曲：") + unreadable.getMessage());
            return;
        }

        Map<NoteBlockInstrument, Integer> needed = NotePlan.perInstrument(
            NotePlan.requirements(loaded, this.pianoOnly.get(), this.reuseBlocks.get()));
        Map<NoteBlockInstrument, List<BlockPos>> found = scan();
        if (needed.entrySet().stream().anyMatch(e -> found.getOrDefault(e.getKey(), List.of()).size() < e.getValue())) {
            say(t("Not enough note blocks within reach for " + loaded.name() + " (have/need):",
                "够得着的音符盒不够演奏 " + loaded.name() + "（现有/需要）："));
            needed.forEach((instrument, count) -> {
                int have = found.getOrDefault(instrument, List.of()).size();
                say((have >= count ? "§a" : "§c") + "  " + instrument.getSerializedName() + " " + have + "/" + count
                    + " §7" + t("on " + baseBlock(instrument, false), "下方放" + baseBlock(instrument, true)));
            });
            this.setEnabled(false);
            return;
        }
        this.engine = new NotebotEngine(loaded, found, this.pianoOnly.get(), this.reuseBlocks.get(), this.delay.getInt());
        say(t(loaded.name() + ": " + loaded.noteCount() + " notes. Listening to " + this.engine.total() + " note blocks...",
            loaded.name() + "：共 " + loaded.noteCount() + " 个音符。正在试听 " + this.engine.total() + " 个音符盒……"));
        this.announced = this.engine.stage();
    }

    /** The playable note blocks within reach, nearest first. */
    private Map<NoteBlockInstrument, List<BlockPos>> scan() {
        Vec3 eye = mc.player.getEyePosition();
        double reach = reach();
        int radius = (int) Math.ceil(reach) + 1;
        BlockPos centre = BlockPos.containing(eye);
        Map<NoteBlockInstrument, List<BlockPos>> found = new EnumMap<>(NoteBlockInstrument.class);
        for (BlockPos pos : BlockPos.betweenClosed(
            centre.offset(-radius, -radius, -radius), centre.offset(radius, radius, radius))) {
            if (!mc.level.getBlockState(pos).is(Blocks.NOTE_BLOCK)
                || !mc.level.getBlockState(pos.above()).isAir() // covered blocks stay silent
                || new AABB(pos).distanceToSqr(eye) > reach * reach) {
                continue;
            }
            NoteBlockInstrument below = mc.level.getBlockState(pos.below()).instrument();
            NoteBlockInstrument instrument = below.worksAboveNoteBlock() ? NoteBlockInstrument.HARP : below;
            found.computeIfAbsent(instrument, ignored -> new ArrayList<>()).add(pos.immutable());
        }
        found.values().forEach(list -> list.sort(Comparator.comparingDouble(pos -> eye.distanceToSqr(Vec3.atCenterOf(pos)))));
        return found;
    }

    private double reach() {
        return Math.min(this.range.get(), mc.player.blockInteractionRange());
    }

    // ── Clicking ─────────────────────────────────────────────────────────────────

    /** Why nothing should be clicked right now, or null. */
    private @Nullable String whyWaiting() {
        if (mc.options.keyAttack.isDown() || mc.player.isUsingItem()) {
            return t("[Notebot] Waiting: your hands are busy", "[Notebot] 暂停：你正在操作");
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            return t("[Notebot] Waiting: a container is open", "[Notebot] 暂停：容器界面已打开");
        }
        if (mc.player.isSecondaryUseActive()
            && (!mc.player.getMainHandItem().isEmpty() || !mc.player.getOffhandItem().isEmpty())) {
            return t("[Notebot] Waiting: sneaking with an item would use it instead of tuning",
                "[Notebot] 暂停：潜行且手持物品时右键不会调音");
        }
        return null;
    }

    /** Why this click must not be sent, or null. */
    private @Nullable String problemWith(final NotebotEngine.Click click) {
        BlockPos pos = click.pos();
        BlockState state = mc.level.getBlockState(pos);
        String at = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        if (!state.is(Blocks.NOTE_BLOCK)) {
            return t("Stopped: the note block at " + at + " is gone.", "已停止：" + at + " 处的音符盒不见了。");
        }
        double reach = reach();
        if (new AABB(pos).distanceToSqr(mc.player.getEyePosition()) > reach * reach) {
            return t("Stopped: you moved out of reach of " + at + ".", "已停止：你离 " + at + " 处的音符盒太远了。");
        }
        if (!click.tune() && state.getDestroyProgress(mc.player, mc.level, pos) >= 1.0F) {
            return t("Stopped: what you hold breaks a note block in one hit. Hold something else.",
                "已停止：手上的工具能一下打掉音符盒，请换一个物品。");
        }
        return null;
    }

    private void perform(final NotebotEngine.Click click) {
        BlockHitResult hit = aim(click.pos());
        if (click.tune()) {
            InteractionResult result = mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            if (result instanceof InteractionResult.Success success
                && success.swingSource() == InteractionResult.SwingSource.CLIENT) {
                mc.player.swing(InteractionHand.MAIN_HAND);
            }
        } else {
            // A tap of the attack key: the block sounds, and letting go at once leaves it standing.
            mc.gameMode.startDestroyBlock(click.pos(), hit.getDirection());
            mc.gameMode.stopDestroyBlock();
            mc.player.swing(InteractionHand.MAIN_HAND);
        }
    }

    /** The face to click: the nearest one in sight, else the nearest turned towards the player. */
    private BlockHitResult aim(final BlockPos pos) {
        Vec3 eye = mc.player.getEyePosition();
        // A mob head clicked onto the top would be placed there instead of tuning the block.
        boolean holdsHead = mc.player.getMainHandItem().is(ItemTags.NOTE_BLOCK_TOP_INSTRUMENTS);
        BlockHitResult seen = null;
        BlockHitResult turnedTowards = null;
        double seenDistance = Double.MAX_VALUE;
        double turnedDistance = Double.MAX_VALUE;
        for (Direction face : Direction.values()) {
            Vec3 normal = new Vec3(face.getStepX(), face.getStepY(), face.getStepZ());
            Vec3 point = Vec3.atCenterOf(pos).add(normal.scale(0.5));
            if (holdsHead && face == Direction.UP || eye.subtract(point).dot(normal) <= 0.0) {
                continue;
            }
            double distance = eye.distanceToSqr(point);
            if (distance < turnedDistance) {
                turnedDistance = distance;
                turnedTowards = new BlockHitResult(point, face, pos, false);
            }
            BlockHitResult ray = mc.level.clip(new ClipContext(eye, point.subtract(normal.scale(0.01)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
            if (ray.getType() == HitResult.Type.BLOCK && ray.getBlockPos().equals(pos) && distance < seenDistance) {
                seenDistance = distance;
                seen = ray;
            }
        }
        if (seen != null) {
            return seen;
        }
        return turnedTowards != null ? turnedTowards : new BlockHitResult(Vec3.atCenterOf(pos), Direction.NORTH, pos, false);
    }

    private void releaseRotation() {
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector != null) {
            corrector.release(this);
        }
    }

    // ── Telling the player ───────────────────────────────────────────────────────

    private void announce(final NotebotEngine running) {
        NotebotEngine.Stage stage = running.stage();
        if (stage == this.announced) {
            return;
        }
        if (stage == NotebotEngine.Stage.TUNING && this.announced == NotebotEngine.Stage.TESTING) {
            say(t("Every block heard. Tuning...", "已听清所有音符盒，开始调音……"));
        } else if (stage == NotebotEngine.Stage.PLAYING) {
            say(t("Playing " + running.song().name() + ".", "开始演奏 " + running.song().name() + "。"));
        }
        this.announced = stage;
    }

    private void showProgress(final NotebotEngine running) {
        overlay("[Notebot] " + stageName(running.stage()) + " " + running.progress() + "/" + running.total());
    }

    private static String stageName(final NotebotEngine.Stage stage) {
        return switch (stage) {
            case TESTING -> t("Testing", "试音");
            case TUNING, SETTLING -> t("Tuning", "调音");
            case PLAYING, FINISHED, FAILED -> t("Playing", "演奏");
        };
    }

    private void showHighlight(final NotebotEngine running) {
        if (!this.highlight.get()) {
            return;
        }
        int colour = switch (running.stage()) {
            case TESTING -> 0xFFFF5C5C;
            case TUNING, SETTLING -> 0xFFFFD75C;
            case PLAYING, FINISHED, FAILED -> 0xFF8FDDF2;
        };
        GizmoStyle style = GizmoStyle.strokeAndFill(colour, 2, colour & 0x00FFFFFF | 0x30000000);
        try (Gizmos.TemporaryCollection ignored = mc.collectPerTickGizmos()) {
            for (BlockPos pos : running.blocks()) {
                Gizmos.cuboid(pos, 0.002F, style);
            }
        }
    }

    private static String failureText(final NotebotEngine running) {
        BlockPos pos = running.failedAt();
        String at = pos == null ? "?" : pos.getX() + " " + pos.getY() + " " + pos.getZ();
        return running.failure() == NotebotEngine.Failure.SILENT
            ? t("Stopped: no sound from the note block at " + at + ".", "已停止：" + at + " 处的音符盒没有发声。")
            : t("Stopped: the note block at " + at + " will not stay tuned.", "已停止：" + at + " 处的音符盒调不到目标音高。");
    }

    /** What goes under a note block to give it {@code instrument}. */
    public static String baseBlock(final NoteBlockInstrument instrument, final boolean chinese) {
        String[] names = switch (instrument) {
            case BASS -> new String[]{"wood", "木质方块"};
            case BASEDRUM -> new String[]{"stone", "石头"};
            case SNARE -> new String[]{"sand", "沙子"};
            case HAT -> new String[]{"glass", "玻璃"};
            case GUITAR -> new String[]{"wool", "羊毛"};
            case FLUTE -> new String[]{"clay", "黏土块"};
            case BELL -> new String[]{"a gold block", "金块"};
            case CHIME -> new String[]{"packed ice", "浮冰"};
            case XYLOPHONE -> new String[]{"a bone block", "骨块"};
            case IRON_XYLOPHONE -> new String[]{"an iron block", "铁块"};
            case COW_BELL -> new String[]{"soul sand", "灵魂沙"};
            case DIDGERIDOO -> new String[]{"a pumpkin", "南瓜"};
            case BIT -> new String[]{"an emerald block", "绿宝石块"};
            case BANJO -> new String[]{"a hay bale", "干草块"};
            case PLING -> new String[]{"glowstone", "荧石"};
            case TRUMPET -> new String[]{"a copper block", "铜块"};
            case TRUMPET_EXPOSED -> new String[]{"exposed copper", "斑驳的铜块"};
            case TRUMPET_WEATHERED -> new String[]{"weathered copper", "锈蚀的铜块"};
            case TRUMPET_OXIDIZED -> new String[]{"oxidized copper", "氧化的铜块"};
            default -> new String[]{"dirt", "泥土"};
        };
        return names[chinese ? 1 : 0];
    }

    private void stop(final String message) {
        say(message);
        this.setEnabled(false);
    }

    private static void say(final String message) {
        ChatUtil.print("§b[Notebot] §r" + message);
    }

    private static void overlay(final String message) {
        mc.gui.hud.setOverlayMessage(Component.literal(message), false);
    }

    private static String prefix() {
        return Client.getInstance().getCommandManager().prefix();
    }

    private static String t(final String english, final String chinese) {
        return Client.getInstance().getTranslations().selected() == ClientLanguage.ZH_CN ? chinese : english;
    }
}
