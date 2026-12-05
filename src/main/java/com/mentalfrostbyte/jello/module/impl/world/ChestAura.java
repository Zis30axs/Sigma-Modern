package com.mentalfrostbyte.jello.module.impl.world;

import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMotion;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.combat.KillAura;
import com.mentalfrostbyte.jello.module.impl.combat.Target;
import com.mentalfrostbyte.jello.module.impl.movement.BlockFly;
import com.mentalfrostbyte.jello.module.impl.player.AutoPearl;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import com.mentalfrostbyte.jello.util.math.HitboxAperture;
import com.mentalfrostbyte.jello.util.math.HitboxAperture.Selection;
import com.mentalfrostbyte.jello.util.math.Rotations;
import com.mentalfrostbyte.jello.util.math.Rotations.Rotation;
import com.mentalfrostbyte.jello.util.movement.MovementCorrector;
import com.mentalfrostbyte.jello.util.text.ChatUtil;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Opens the storage containers around the player, each once, turning to face it first.
 *
 * <p>Follows LiquidBounce's ChestAura (legacy branch, GPL-3.0, Copyright (c) CCBlueX): the settings, the order of
 * the work - pick the nearest container whose click point is in range and in sight, turn to it, and click only once
 * the look the server holds really meets it - and the bookkeeping of what is already looted: its own openings, lids
 * other players open (block events and open sounds), refill titles and refill-timer armour stands, and the optional
 * Open Info chat lines. Awaiting the container's menu and retrying a click that opened nothing follow nextgen's
 * {@code AwaitContainer}.</p>
 *
 * <p>Where LiquidBounce rasterises the block box with a fixed 0.1 step and keeps the nearest point that ray-traces to
 * the chest, this uses KillAura's aim solver ({@link HitboxAperture}, {@code Hit Position: Best}) on the container's
 * real outline, so a chest half behind a slab, under a stair or seen only through a stair notch still gets a look
 * that reaches it. The click always re-checks that look with vanilla's own block ray ({@code OUTLINE} shapes, the
 * {@code Minecraft.pick} semantics), and the hit it sends is the one that ray returns.</p>
 *
 * <p>The click goes out at the start of a tick, before the movement packet, with the look the server was already sent:
 * that is where vanilla's right click sits, and the aim for the next container is reported in the same tick's movement
 * packet. With {@code Silent} only the server is turned; the walking is kept in step by the {@link MovementCorrector}
 * in its own mode. It waits while KillAura is fighting or BlockFly is on, as LiquidBounce's does for its KillAura.</p>
 */
public final class ChestAura extends Module {

    /** How it turns to the container. */
    public enum RotationMode {
        /** Never turns: clicks along the line to the aim point, the look the server holds left as it is. */
        NONE,
        /** Faces the aim point at once. */
        SNAP,
        /** Turns towards it by at most {@code Turn Speed} a tick, in whole mouse steps. */
        SMOOTH
    }

    /** Whose lid openings Open Info reports in chat. */
    public enum OpenInfo {
        OFF,
        SELF,
        OTHER,
        EVERYONE
    }

    /** Below KillAura's, which it waits for anyway, and BlockFly's and Fucker's. */
    static final int CORRECTOR_PRIORITY = 5;

    /** Substrings of a title that say the chests were refilled; LiquidBounce's list. */
    private static final String[] REFILL_WORDS = {"refill", "reabastecidos"};

    private final BooleanSetting chests = this.register(new BooleanSetting("Chest",
            "Opens chests, trapped chests and copper chests.", true));

    private final BooleanSetting enderChests = this.register(new BooleanSetting("Ender Chest",
            "Also opens ender chests.", false));

    private final BooleanSetting barrels = this.register(new BooleanSetting("Barrel",
            "Also opens barrels.", true));

    private final BooleanSetting shulkers = this.register(new BooleanSetting("Shulker Box",
            "Also opens placed shulker boxes.", false));

    private final NumberSetting range = this.register(new NumberSetting("Range",
            "How far away the clicked point may be, in blocks. Vanilla's block reach is 4.5.", 4.5F, 1.0F, 6.0F, 0.1F));

    private final NumberSetting delay = this.register(new NumberSetting("Delay",
            "Milliseconds after a container closes, or after a click, before the next one is opened.", 200.0F, 0.0F, 1000.0F, 10.0F));

    private final BooleanSetting throughWalls = this.register(new BooleanSetting("Through Walls",
            "Also opens containers no look can reach past the blocks in the way.", false));

    private final NumberSetting wallsRange = this.register(new NumberSetting("Walls Range",
            "Through Walls: how far away a hidden container may be, in blocks; never more than Range.", 3.0F, 1.0F, 6.0F, 0.1F));

    private final NumberSetting opponentDistance = this.register(new NumberSetting("Opponent Distance",
            "Waits while anything the Target module would attack is this close, in blocks; 0 never waits.", 10.0F, 0.0F, 30.0F, 0.5F));

    private final EnumSetting<RotationMode> rotationMode = this.register(new EnumSetting<>("Rotation",
            "How it turns to the container: not at all, at once, or a step at a time.", RotationMode.SNAP));

    private final NumberSetting turnSpeed = this.register(new NumberSetting("Turn Speed",
            "Smooth: the most it turns in a tick, in degrees.", 60.0F, 1.0F, 180.0F, 1.0F));

    private final BooleanSetting silent = this.register(new BooleanSetting("Silent",
            "Turns only what the server is told; your camera stays where you point it.", true));

    private final BooleanSetting visualSwing = this.register(new BooleanSetting("Visual Swing",
            "Swings the arm on screen; off, only the server is told about the swing.", true));

    private final BooleanSetting ignoreLooted = this.register(new BooleanSetting("Ignore Looted",
            "Skips containers seen opened by anyone, and chests under a refill-timer armour stand.", true));

    private final BooleanSetting detectRefill = this.register(new BooleanSetting("Detect Refill",
            "Forgets which containers were opened when a title announces that chests were refilled.", true));

    private final NumberSetting awaitTimeout = this.register(new NumberSetting("Await Timeout",
            "Ticks to wait for a clicked container to open before clicking it again.", 10.0F, 1.0F, 80.0F, 1.0F));

    private final NumberSetting maxRetries = this.register(new NumberSetting("Max Retries",
            "Clicks on a container that will not open before it is skipped.", 3.0F, 1.0F, 10.0F, 1.0F));

    private final EnumSetting<OpenInfo> openInfo = this.register(new EnumSetting<>("Open Info",
            "Says in chat when a chest lid opens or closes: yours, other players', or both.", OpenInfo.OFF));

    /** One container to click: a block, or both halves of a double chest, with its outline in world space. */
    record Container(BlockPos pos, @Nullable BlockPos partner, AABB box) {

        boolean contains(final BlockPos other) {
            return this.pos.equals(other) || this.partner != null && this.partner.equals(other);
        }
    }

    private record Aim(Container container, Selection selection) {
    }

    /** A lid as last reported: open or not, since when, and whether it was this player who opened it. */
    private record LidState(boolean open, long sinceMs, boolean ours) {
    }

    // Game thread only; packet listeners hand their work over with mc.execute.
    private final Set<BlockPos> looted = new HashSet<>();
    private final Map<BlockPos, LidState> lids = new HashMap<>();
    private final HitboxAperture.Scanner aperture = new HitboxAperture.Scanner();
    private @Nullable Container target;
    private @Nullable Vec3 lastAimOffset;
    private boolean lastInPreferredZone;
    /** The look reported this tick, or null to leave the report to vanilla. */
    private @Nullable Rotation rotation;
    /** Clicked and waiting for its menu; the last container clicked, for Open Info. */
    private @Nullable Container pending, lastClicked;
    private int pendingTicks, attempts;
    private long lastActionMs;
    /** How far away the last click was, which Open Info reports for this player's own lids. */
    private double lastClickDistance;

    private final DecimalFormat decimal = new DecimalFormat("##0.00", DecimalFormatSymbols.getInstance(Locale.ENGLISH));

    public ChestAura() {
        super(ModuleCategory.WORLD, "ChestAura", "Opens the storage containers around you, turning to face each first.");
        this.wallsRange.visibleWhen(this.throughWalls::get);
        this.turnSpeed.visibleWhen(() -> this.rotationMode.is(RotationMode.SMOOTH));
        this.silent.visibleWhen(() -> !this.rotationMode.is(RotationMode.NONE));
        this.rotationMode.onChange(this::releaseLook);
        this.silent.onChange(this::releaseLook);
    }

    @Override
    protected void onEnable() {
        this.forget();
    }

    @Override
    protected void onDisable() {
        this.forget();
    }

    @EventTarget
    public void onLoadWorld(final EventLoadWorld event) {
        this.forget();
    }

    private void forget() {
        this.looted.clear();
        this.lids.clear();
        this.pending = this.lastClicked = null;
        this.pendingTicks = this.attempts = 0;
        this.lastActionMs = 0L;
        this.dropTarget();
        this.releaseLook();
    }

    private void dropTarget() {
        this.target = null;
        this.lastAimOffset = null;
        this.lastInPreferredZone = false;
        this.aperture.clearObstacles();
    }

    private void releaseLook() {
        this.rotation = null;
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector != null) {
            corrector.release(this);
        }
    }

    // --------------------------------------------------------------------------------------------------- tick

    @EventTarget
    public void onTick(final EventTick event) {
        if (!event.isPre()) {
            return;
        }
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        MultiPlayerGameMode gameMode = mc.gameMode;
        if (player == null || level == null || gameMode == null || !player.isAlive() || player.isSpectator()
                || AutoPearl.isRescuing()) {
            this.dropTarget();
            this.releaseLook();
            return;
        }
        long now = System.currentTimeMillis();

        // A menu is open: the click landed (or something else opened one). The delay counts from its closing.
        if (player.containerMenu != player.inventoryMenu) {
            if (this.pending != null) {
                this.markLooted(level, this.pending.pos());
                this.pending = null;
                this.attempts = 0;
            }
            this.lastActionMs = now;
            this.dropTarget();
            this.releaseLook();
            return;
        }
        if (mc.gui.screen() != null || this.standsDown(player, level)) {
            this.dropTarget();
            this.releaseLook();
            return;
        }

        if (this.pending != null && ++this.pendingTicks >= this.awaitTimeout.getInt()) {
            // No menu came: click again, or give the container up after Max Retries clicks.
            if (this.attempts >= this.maxRetries.getInt()) {
                this.markLooted(level, this.pending.pos());
                this.attempts = 0;
            }
            this.pending = null;
        }

        Vec3 eye = player.getEyePosition();
        Rotation held = heldLook(player);
        Aim aim = this.findAim(player, level, eye, held);
        if (aim == null) {
            this.dropTarget();
            this.attempts = 0;
            this.rotation = this.returning(held, new Rotation(player.getYRot(), player.getXRot()));
            this.correctMovement();
            return;
        }
        if (this.target == null || !this.target.pos().equals(aim.container().pos())) {
            this.attempts = 0;
            this.lastAimOffset = null;
            this.lastInPreferredZone = false;
        }
        this.target = aim.container();
        this.lastAimOffset = aim.selection().offsetFromCenter();
        this.lastInPreferredZone = aim.selection().inPreferredZone();

        // First the click, with the look the server already holds (none: the line to the aim point)...
        boolean manual = player.isUsingItem() || player.isShiftKeyDown() || player.isHandsBusy()
                || mc.options.keyUse.isDown() || mc.options.keyAttack.isDown();
        if (this.pending == null && !manual && now - this.lastActionMs >= this.delay.getInt()) {
            Rotation look = this.rotationMode.is(RotationMode.NONE) ? Rotations.towards(eye, aim.selection().point()) : held;
            BlockHitResult hit = this.clickHit(player, level, eye, look, aim.container());
            if (hit != null) {
                this.click(player, gameMode, hit, aim.container(), now);
            }
        }

        // ...then this tick's look, reported in this tick's movement packet for the next tick's click.
        Rotation wanted = Rotations.towards(eye, aim.selection().point());
        this.rotation = this.step(player, level, eye, held, wanted, aim);
        if (this.rotation != null && !this.silent.get()) {
            player.setYRot(this.rotation.yaw());
            player.setXRot(this.rotation.pitch());
        }
        this.correctMovement();
    }

    /** LiquidBounce waits for its KillAura; this one for KillAura, BlockFly and anything Target would attack nearby. */
    private boolean standsDown(final LocalPlayer player, final ClientLevel level) {
        KillAura aura = Modules.enabled(KillAura.class);
        if (aura != null && aura.isActivelyWorking() || Modules.enabled(BlockFly.class) != null) {
            return true;
        }
        double distance = this.opponentDistance.get();
        Target targets = Target.current();
        if (distance <= 0.0 || targets == null) {
            return false;
        }
        double distanceSq = distance * distance;
        for (Entity entity : level.entitiesForRendering()) {
            if (entity != player && entity instanceof net.minecraft.world.entity.LivingEntity living
                    && player.distanceToSqr(living) < distanceSq && targets.accepts(player, living)) {
                return true;
            }
        }
        return false;
    }

    /** The look in the last movement packet, which is what the server holds; the camera's until one is sent. */
    private static Rotation heldLook(final LocalPlayer player) {
        var sample = player.getReportedRotations().sample(1.0F, player.getYRot(), player.getXRot(), player.yBodyRot);
        return new Rotation(sample.yaw(), sample.pitch());
    }

    // ------------------------------------------------------------------------------------------------ targets

    /** The nearest container with a reachable aim point: the current one first while it still has one. */
    private @Nullable Aim findAim(final LocalPlayer player, final ClientLevel level, final Vec3 eye, final Rotation from) {
        double reach = this.range.get();
        CollisionContext context = CollisionContext.of(player);
        if (this.target != null) {
            Container current = this.looted.contains(this.target.pos()) ? null : this.container(level, this.target.pos(), context);
            if (current != null && current.box().distanceToSqr(eye) <= reach * reach) {
                Aim aim = this.aim(player, level, eye, from, current, this.lastAimOffset, this.lastInPreferredZone);
                if (aim != null) {
                    return aim;
                }
            }
        }
        List<Container> candidates = new ArrayList<>();
        int radius = (int) Math.ceil(reach + 1.0);
        BlockPos origin = BlockPos.containing(eye);
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-radius, -radius, -radius), origin.offset(radius, radius, radius))) {
            if (!level.hasChunkAt(pos) || this.looted.contains(pos)) {
                continue;
            }
            Container container = this.container(level, pos, context);
            // Both halves of a double chest find the same container; keep it once, under its lower position.
            if (container != null && container.pos().equals(pos) && container.box().distanceToSqr(eye) <= reach * reach) {
                candidates.add(container);
            }
        }
        candidates.sort(Comparator.comparingDouble(container -> container.box().distanceToSqr(eye)));
        for (Container container : candidates) {
            if (this.target != null && container.pos().equals(this.target.pos())) {
                continue;
            }
            Aim aim = this.aim(player, level, eye, from, container, null, false);
            if (aim != null) {
                return aim;
            }
        }
        return null;
    }

    private @Nullable Aim aim(final LocalPlayer player, final ClientLevel level, final Vec3 eye, final Rotation from,
                              final Container container, final @Nullable Vec3 previousOffset, final boolean previousInZone) {
        double reach = this.range.get();
        Selection seen = this.aperture.selectBlock(level, player, container.box(), container::contains, eye, from, reach,
                HitboxAperture.Zone.BEST, previousOffset, previousInZone, false);
        if (seen != null) {
            return new Aim(container, seen);
        }
        double walls = Math.min(this.wallsRange.get(), reach);
        if (this.throughWalls.get() && container.box().distanceToSqr(eye) <= walls * walls) {
            Selection hidden = this.aperture.selectBlock(level, player, container.box(), container::contains, eye, from, walls,
                    HitboxAperture.Zone.BEST, previousOffset, previousInZone, true);
            if (hidden != null) {
                return new Aim(container, hidden);
            }
        }
        return null;
    }

    /**
     * The container at {@code pos} if it is one to open and vanilla would open it now, else null. A double chest is
     * returned under the lower of its two positions, so either half gives the same container.
     */
    private @Nullable Container container(final ClientLevel level, final BlockPos pos, final CollisionContext context) {
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        BlockPos partner = null;
        if (block instanceof ChestBlock) {
            if (!this.chests.get() || ChestBlock.isChestBlockedAt(level, pos)) {
                return null;
            }
            if (state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
                BlockState otherState = level.getBlockState(other);
                if (otherState.getBlock() == block && otherState.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                        && ChestBlock.getConnectedDirection(otherState) == ChestBlock.getConnectedDirection(state).getOpposite()) {
                    // A double chest will not open if either half is blocked.
                    if (ChestBlock.isChestBlockedAt(level, other)) {
                        return null;
                    }
                    partner = other.immutable();
                }
            }
        } else if (block instanceof EnderChestBlock) {
            BlockPos above = pos.above();
            if (!this.enderChests.get() || level.getBlockState(above).isRedstoneConductor(level, above)) {
                return null;
            }
        } else if (block instanceof BarrelBlock) {
            if (!this.barrels.get()) {
                return null;
            }
            if (state.getValue(BarrelBlock.OPEN) && this.ignoreLooted.get() && !this.isOurs(pos)) {
                // Someone else has it open.
                this.markLooted(level, pos);
                return null;
            }
        } else if (block instanceof ShulkerBoxBlock) {
            if (!this.shulkers.get() || !shulkerCanOpen(level, pos, state)) {
                return null;
            }
        } else {
            return null;
        }

        BlockPos own = pos.immutable();
        if (partner != null && this.looted.contains(partner)) {
            return null;
        }
        if (partner != null && partner.compareTo(own) < 0) {
            BlockPos swap = own;
            own = partner;
            partner = swap;
        }
        AABB box = outline(level, own, context);
        if (partner != null) {
            AABB other = outline(level, partner, context);
            box = box == null ? other : other == null ? box : box.minmax(other);
        }
        return box == null ? null : new Container(own, partner, box);
    }

    private static @Nullable AABB outline(final ClientLevel level, final BlockPos pos, final CollisionContext context) {
        VoxelShape shape = ClipContext.Block.OUTLINE.get(level.getBlockState(pos), level, pos, context);
        return shape.isEmpty() ? null : shape.bounds().move(pos);
    }

    /** {@code ShulkerBoxBlock.canOpen}: a closed box opens only if its lid has room to rise. */
    private static boolean shulkerCanOpen(final ClientLevel level, final BlockPos pos, final BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof ShulkerBoxBlockEntity box)
                || box.getAnimationStatus() != ShulkerBoxBlockEntity.AnimationStatus.CLOSED) {
            return true;
        }
        Direction facing = state.getValue(ShulkerBoxBlock.FACING);
        AABB lid = Shulker.getProgressDeltaAabb(1.0F, facing, 0.0F, 0.5F, Vec3.atBottomCenterOf(pos)).deflate(1.0E-6);
        return level.noCollision(lid);
    }

    // ----------------------------------------------------------------------------------------------- clicking

    /**
     * Where {@code look} meets {@code container} the way vanilla's crosshair ray would ({@code OUTLINE} shapes, no
     * fluids), within Range; with Through Walls, also straight through what is in front, within Walls Range.
     */
    private @Nullable BlockHitResult clickHit(final LocalPlayer player, final ClientLevel level, final Vec3 eye,
                                              final Rotation look, final Container container) {
        double reach = this.range.get();
        Vec3 end = eye.add(Vec3.directionFromRotation(look.pitch(), look.yaw()).scale(reach));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.BLOCK && container.contains(hit.getBlockPos())) {
            return hit;
        }
        if (!this.throughWalls.get()) {
            return null;
        }
        double walls = Math.min(this.wallsRange.get(), reach);
        CollisionContext context = CollisionContext.of(player);
        BlockHitResult best = null;
        for (BlockPos pos : container.partner() == null ? List.of(container.pos()) : List.of(container.pos(), container.partner())) {
            VoxelShape shape = ClipContext.Block.OUTLINE.get(level.getBlockState(pos), level, pos, context);
            BlockHitResult through = shape.clip(eye, end, pos);
            if (through != null && through.getLocation().distanceToSqr(eye) <= walls * walls
                    && (best == null || through.getLocation().distanceToSqr(eye) < best.getLocation().distanceToSqr(eye))) {
                best = through;
            }
        }
        return best;
    }

    /** A right click on the container as {@code Minecraft.startUseItem} makes one with the main hand. */
    private void click(final LocalPlayer player, final MultiPlayerGameMode gameMode, final BlockHitResult hit,
                       final Container container, final long now) {
        InteractionResult result = gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        if (result instanceof InteractionResult.Success success && success.swingSource() == InteractionResult.SwingSource.CLIENT) {
            if (this.visualSwing.get()) {
                player.swing(InteractionHand.MAIN_HAND);
            } else {
                player.connection.send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
            }
        }
        this.pending = this.lastClicked = container;
        this.lastClickDistance = Math.sqrt(hit.getLocation().distanceToSqr(player.getEyePosition()));
        this.pendingTicks = 0;
        this.attempts++;
        this.lastActionMs = now;
    }

    // ---------------------------------------------------------------------------------------------- rotations

    /** This tick's look, stepping from what the server holds; null when Rotation is None. */
    private @Nullable Rotation step(final LocalPlayer player, final ClientLevel level, final Vec3 eye, final Rotation from,
                                    final Rotation wanted, final Aim aim) {
        return switch (this.rotationMode.get()) {
            case NONE -> null;
            case SNAP -> Rotations.continuous(from, wanted);
            case SMOOTH -> {
                double mouseStep = Rotations.mouseStep(mc.options.sensitivity().get());
                Rotation goal = Rotations.continuous(from, wanted);
                float speed = this.turnSpeed.get();
                Rotation turned = Rotations.quantize(from, Rotations.limit(from, goal, speed, speed), mouseStep);
                // Rounded to whole mouse steps, the look can land on the lip of a narrow gap; prefer a neighbour that clears it.
                yield HitboxAperture.refineQuantized(from, goal, turned, mouseStep,
                        candidate -> this.clickHit(player, level, eye, candidate, aim.container()) != null);
            }
        };
    }

    /** Smooth eases a silent look back to the camera's and then hands the report back to vanilla. */
    private @Nullable Rotation returning(final Rotation from, final Rotation own) {
        if (this.rotation == null || !this.silent.get() || !this.rotationMode.is(RotationMode.SMOOTH)) {
            return null;
        }
        Rotation back = Rotations.continuous(from, own);
        Rotation next = Rotations.limit(from, back, this.turnSpeed.get(), this.turnSpeed.get());
        if (Math.abs(next.yaw() - back.yaw()) < 1.0F && Math.abs(next.pitch() - back.pitch()) < 1.0F) {
            return null;
        }
        return next;
    }

    private void correctMovement() {
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector == null) {
            return;
        }
        if (this.rotation != null && this.silent.get()) {
            corrector.request(this, this.rotation, corrector.mode(), CORRECTOR_PRIORITY);
        } else {
            corrector.release(this);
        }
    }

    @EventTarget
    public void onMotion(final EventMotion event) {
        if (!event.isPre() || this.rotation == null || !this.silent.get() || AutoPearl.isRescuing()) {
            return;
        }
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector != null && corrector.active() != null && corrector.active().owner() != this
                && corrector.active().priority() > CORRECTOR_PRIORITY) {
            return;
        }
        event.setYaw(this.rotation.yaw());
        event.setPitch(this.rotation.pitch());
    }

    // ------------------------------------------------------------------------------------------ looted chests

    /** Packets arrive on the network thread; the work is handed to the game thread, where the rest of the state lives. */
    @EventTarget
    public void onReceive(final EventReceivePacket event) {
        if (event.getPacket() instanceof ClientboundBlockEventPacket lid && lid.getB0() == 1) {
            BlockPos pos = lid.getPos();
            Block block = lid.getBlock();
            int openers = lid.getB1();
            this.later(() -> this.lidChanged(pos, block, openers));
        } else if (event.getPacket() instanceof ClientboundSoundPacket sound && isOpenSound(sound.getSound().value())) {
            BlockPos pos = BlockPos.containing(sound.getX(), sound.getY(), sound.getZ());
            this.later(() -> this.heardOpening(pos));
        } else if (event.getPacket() instanceof ClientboundSetTitleTextPacket(Component text)) {
            this.later(() -> this.title(text));
        } else if (event.getPacket() instanceof ClientboundSetSubtitleTextPacket(Component text)) {
            this.later(() -> this.title(text));
        } else if (event.getPacket() instanceof ClientboundAddEntityPacket add && add.getType() == EntityTypes.ARMOR_STAND) {
            // Armour stands may be showing the time until an opened chest refills: skip the chest it may be in.
            BlockPos pos = BlockPos.containing(add.getX(), add.getY() + 2.0, add.getZ());
            this.later(() -> this.refillTimer(pos));
        }
    }

    private void later(final Runnable work) {
        mc.execute(() -> {
            if (this.isEnabled() && mc.level != null) {
                work.run();
            }
        });
    }

    static boolean isOpenSound(final SoundEvent sound) {
        return sound == SoundEvents.CHEST_OPEN || sound == SoundEvents.ENDER_CHEST_OPEN || sound == SoundEvents.BARREL_OPEN
                || sound == SoundEvents.SHULKER_BOX_OPEN || sound == SoundEvents.COPPER_CHEST_OPEN
                || sound == SoundEvents.COPPER_CHEST_WEATHERED_OPEN || sound == SoundEvents.COPPER_CHEST_OXIDIZED_OPEN;
    }

    static boolean announcesRefill(final String title) {
        String lower = title.toLowerCase(Locale.ROOT);
        for (String word : REFILL_WORDS) {
            if (lower.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private boolean isOurs(final BlockPos pos) {
        return this.pending != null && this.pending.contains(pos) || this.lastClicked != null && this.lastClicked.contains(pos);
    }

    /** An opening is this player's while the click still awaits its menu, or while the menu it brought is open. */
    private boolean openingIsOurs(final BlockPos pos) {
        LocalPlayer player = mc.player;
        return this.pending != null && this.pending.contains(pos) || this.lastClicked != null && this.lastClicked.contains(pos)
                && player != null && player.containerMenu != player.inventoryMenu;
    }

    private void markLooted(final ClientLevel level, final BlockPos pos) {
        this.looted.add(pos.immutable());
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            this.looted.add(pos.relative(ChestBlock.getConnectedDirection(state)));
        }
    }

    private void heardOpening(final BlockPos pos) {
        if (this.ignoreLooted.get() || this.isOurs(pos)) {
            this.markLooted(mc.level, pos);
        }
    }

    private void title(final Component text) {
        if (this.detectRefill.get() && text != null && announcesRefill(text.getString())) {
            this.looted.clear();
        }
    }

    private void refillTimer(final BlockPos pos) {
        Block block = mc.level.getBlockState(pos).getBlock();
        if (this.ignoreLooted.get() && (block instanceof ChestBlock || block instanceof EnderChestBlock)) {
            this.markLooted(mc.level, pos);
        }
    }

    /** A chest, ender chest or shulker box lid: {@code openers} is how many have it open now. */
    private void lidChanged(final BlockPos pos, final Block block, final int openers) {
        if (!(block instanceof ChestBlock || block instanceof EnderChestBlock || block instanceof ShulkerBoxBlock)) {
            return;
        }
        boolean open = openers > 0;
        if (open && (this.ignoreLooted.get() || this.isOurs(pos))) {
            this.markLooted(mc.level, pos);
        }
        if (this.openInfo.is(OpenInfo.OFF)) {
            return;
        }
        // Said once per change (another opener joining is no change), and a closing only after its opening was seen.
        LidState before = this.lids.get(pos);
        if (before != null && before.open() == open) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean ours = open ? this.openingIsOurs(pos) : before != null && before.ours();
        this.lids.put(pos.immutable(), new LidState(open, now, ours));
        if (!open && before == null) {
            return;
        }
        LocalPlayer self = mc.player;
        Vec3 centre = Vec3.atCenterOf(pos);
        AbstractClientPlayer who = ours ? self : opener(pos, centre);
        boolean isSelf = who == self;
        if (this.openInfo.is(OpenInfo.SELF) && !isSelf || this.openInfo.is(OpenInfo.OTHER) && isSelf) {
            return;
        }
        String action = open ? "§a§lOpened§3" : "§c§lClosed§3";
        String took = !open && before != null ? ", took §b" + this.decimal.format((now - before.sinceMs()) / 1000.0) + " s§3" : "";
        String distance = isSelf && ours ? this.decimal.format(this.lastClickDistance)
                : who == null ? "?" : this.decimal.format(Math.sqrt(who.getEyePosition().distanceToSqr(centre)));
        String subject = isSelf ? action
                : "§b" + (who == null ? "Someone" : who.getName().getString()) + " §3" + action.toLowerCase(Locale.ROOT);
        ChatUtil.print("§8[§9§lChestAura§8] " + subject + " " + blockName(block) + " from §b" + distance + " m§3" + took + ".");
    }

    /** The nearest player within six blocks, preferring one whose crosshair is on the block. */
    private static @Nullable AbstractClientPlayer opener(final BlockPos pos, final Vec3 centre) {
        AbstractClientPlayer nearest = null;
        double nearestSq = 36.0;
        for (AbstractClientPlayer candidate : mc.level.players()) {
            double distanceSq = candidate.distanceToSqr(centre);
            if (distanceSq > 36.0) {
                continue;
            }
            if (candidate.pick(5.0, 1.0F, false) instanceof BlockHitResult looking && looking.getBlockPos().equals(pos)) {
                return candidate;
            }
            if (distanceSq <= nearestSq) {
                nearestSq = distanceSq;
                nearest = candidate;
            }
        }
        return nearest;
    }

    private static String blockName(final Block block) {
        return block instanceof EnderChestBlock ? "ender chest" : block instanceof ShulkerBoxBlock ? "shulker box" : "chest";
    }

    /** Containers it has opened or seen opened, for tests and rendering. */
    public Set<BlockPos> looted() {
        return java.util.Collections.unmodifiableSet(this.looted);
    }
}
