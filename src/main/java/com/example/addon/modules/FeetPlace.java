package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import com.example.addon.managers.SwapManager;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.Predicate;

public class FeetPlace extends Module {
    public enum Coverage {
        Feet(false, false), Eyes(true, false), Roof(false, true), Full(true, true);
        final boolean eyes, roof;
        Coverage(boolean eyes, boolean roof) { this.eyes = eyes; this.roof = roof; }
    }

    public enum DisableOn {
        Never(false, false), Jump(true, false), Height(false, true), Both(true, true);
        final boolean jump, height;
        DisableOn(boolean jump, boolean height) { this.jump = jump; this.height = height; }
    }

    public enum CenterMode { Teleport, NCP, None }
    public enum CrystalHandling { Off, Attack }
    public enum Sequential { None, Strict, Strong }
    public enum IgnoreMode { None, Mining, Enemy, Both }

    private record Placement(BlockPos neighbour, Direction face, Vec3 hit) {
    }

    private static final int ROTATION_PRIORITY = 200;
    private static final int CONFIRM_TICKS = 6;
    private static final int FACE_WINDOW = 60;
    private static final int FACE_HOLD = 200;
    private static final int ATTACK_GAP = 3;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgShape = settings.createGroup("Shape");
    private final SettingGroup sgPlace = settings.createGroup("Placement");
    private final SettingGroup sgMovement = settings.createGroup("Movement");
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<List<Block>> blocksSetting = sgGeneral.add(new BlockListSetting.Builder().name("blocks").defaultValue(Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN).build());
    private final Setting<Boolean> onlyObby = sgGeneral.add(new BoolSetting.Builder().name("only-obby").description("Ignores the block list and uses obsidian only.").defaultValue(false).build());
    private final Setting<Integer> blocksPerTick = sgGeneral.add(new IntSetting.Builder().name("blocks-per-tick").defaultValue(4).min(1).sliderMax(8).build());
    private final Setting<Integer> placeDelay = sgGeneral.add(new IntSetting.Builder().name("place-delay").defaultValue(0).min(0).sliderMax(10).build());
    private final Setting<Double> shiftDelay = sgGeneral.add(new DoubleSetting.Builder().name("shift-delay").description("Ticks before a position is retried.").defaultValue(1.0).min(0).sliderMax(5).build());
    // CHANGED: new setting. Normal = swap and stay on the block. Silent = swap in once per tick, place everything, swap back once.
    private final Setting<SwapManager.Mode> swapMode = sgGeneral.add(new EnumSetting.Builder<SwapManager.Mode>().name("swap-mode").description("Normal stays on the block after swapping. Silent swaps in once per tick, places everything, then swaps back once.").defaultValue(SwapManager.Mode.Silent).build());
    private final Setting<Boolean> swapBack = sgGeneral.add(new BoolSetting.Builder().name("swap-back").description("Normal mode: reselects your previous slot after placing.").defaultValue(true).visible(() -> swapMode.get() == SwapManager.Mode.Normal).build());
    private final Setting<Integer> swapSlot = sgGeneral.add(new IntSetting.Builder().name("swap-slot").description("Hotbar slot (1-9) for blocks pulled from the inventory.").defaultValue(9).min(1).max(9).build());
    private final Setting<Boolean> debug = sgGeneral.add(new BoolSetting.Builder().name("debug").description("When the server corrects your position, prints what the module did in the last ticks.").defaultValue(false).build());

    private final Setting<Coverage> coverage = sgShape.add(new EnumSetting.Builder<Coverage>().name("coverage").defaultValue(Coverage.Feet).build());
    private final Setting<Boolean> support = sgShape.add(new BoolSetting.Builder().name("support").defaultValue(true).build());
    private final Setting<Boolean> smartFace = sgShape.add(new BoolSetting.Builder().name("smart-face").description("Adds an eye-level layer for 10 seconds once enough crystals sit on your surround.").defaultValue(false).build());
    private final Setting<Double> faceDamageNeeded = sgShape.add(new DoubleSetting.Builder().name("face-damage").description("Damage from face-level crystal blasts within 3 seconds needed to trigger smart-face.").defaultValue(4.0).min(0.5).sliderMax(20).visible(() -> smartFace.get()).build());

    private final Setting<Boolean> rotate = sgPlace.add(new BoolSetting.Builder().name("rotate").defaultValue(false).build());
    private final Setting<Boolean> airplace = sgPlace.add(new BoolSetting.Builder().name("airplace").description("When off, places a support block first if a spot has nothing to click.").defaultValue(false).build());
    private final Setting<Boolean> multitask = sgPlace.add(new BoolSetting.Builder().name("multitask").defaultValue(false).build());
    private final Setting<Sequential> sequential = sgPlace.add(new EnumSetting.Builder<Sequential>().name("sequential").description("Places again on each block update. Strict once per tick, Strong every update.").defaultValue(Sequential.Strict).build());
    private final Setting<Boolean> packetReaction = sgPlace.add(new BoolSetting.Builder().name("packet-reaction").description("Refills immediately when a surround block is removed or explosions hit.").defaultValue(true).build());
    private final Setting<CrystalHandling> crystalHandling = sgPlace.add(new EnumSetting.Builder<CrystalHandling>().name("crystal-handling").defaultValue(CrystalHandling.Attack).build());
    private final Setting<Boolean> instant = sgPlace.add(new BoolSetting.Builder().name("instant").description("Places in the same cycle as the crystal attack and reacts to crystal spawns.").defaultValue(true).build());
    private final Setting<IgnoreMode> blockIgnore = sgPlace.add(new EnumSetting.Builder<IgnoreMode>().name("block-ignore").description("Skips blocks SpeedMinev1 is mining and/or spots around nearby enemies.").defaultValue(IgnoreMode.Mining).build());
    private final Setting<Boolean> breakReact = sgPlace.add(new BoolSetting.Builder().name("break-react").description("Skips the place delay while an enemy is about to break a surround block.").defaultValue(true).build());
    private final Setting<Double> breakThreshold = sgPlace.add(new DoubleSetting.Builder().name("break-threshold").description("Break progress at which refilling gets priority.").defaultValue(0.8).min(0.1).sliderMax(1.5).visible(breakReact::get).build());

    private final Setting<Boolean> reachCheck = sgPlace.add(new BoolSetting.Builder().name("reach-check").description("Skips spots you can't reach or click from your eye position.").defaultValue(true).build());
    private final Setting<Integer> maxAttempts = sgPlace.add(new IntSetting.Builder().name("max-attempts").description("Tries on one spot before it goes on cooldown.").defaultValue(3).min(1).sliderMax(10).build());
    private final Setting<Integer> failCooldown = sgPlace.add(new IntSetting.Builder().name("fail-cooldown").description("Ticks a failing spot is skipped.").defaultValue(10).min(1).sliderMax(40).build());
    private final Setting<Integer> settleTicks = sgPlace.add(new IntSetting.Builder().name("settle-ticks").description("Ticks your footprint must stay unchanged before far-side blocks are placed.").defaultValue(2).min(0).sliderMax(10).build());

    private final Setting<Integer> rotateActions = sgPlace.add(new IntSetting.Builder().name("rotate-actions").description("Silent mode only: max rotating attacks + places per tick; each one sends an extra look packet.").defaultValue(2).min(1).sliderMax(6).visible(rotate::get).build());
    private final Setting<Integer> lagbackPause = sgPlace.add(new IntSetting.Builder().name("lagback-pause").description("Ticks attacks and places are held after a position correction.").defaultValue(2).min(0).sliderMax(10).build());

    private final Setting<CenterMode> centerMode = sgMovement.add(new EnumSetting.Builder<CenterMode>().name("center-mode").defaultValue(CenterMode.None).build());
    private final Setting<Boolean> onlyOnGround = sgMovement.add(new BoolSetting.Builder().name("only-on-ground").defaultValue(false).build());
    private final Setting<DisableOn> disableOn = sgMovement.add(new EnumSetting.Builder<DisableOn>().name("disable-on").defaultValue(DisableOn.Both).build());

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder().name("render").defaultValue(true).build());
    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>().name("shape-mode").defaultValue(ShapeMode.Both).visible(render::get).build());
    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder().name("side-color").defaultValue(new SettingColor(0, 255, 0, 15)).visible(() -> render.get() && shapeMode.get().sides()).build());
    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder().name("line-color").defaultValue(new SettingColor(0, 255, 0, 255)).visible(() -> render.get() && shapeMode.get().lines()).build());

    private final Set<BlockPos> targets = new LinkedHashSet<>();
    private final Map<BlockPos, Long> lastAttempt = new HashMap<>();
    private final Map<Integer, Integer> attacked = new HashMap<>();
    private final Map<BlockPos, int[]> attempts = new HashMap<>();
    private final Map<BlockPos, Integer> cooldowns = new HashMap<>();

    private Set<BlockPos> lastFootprint = new HashSet<>();
    private int stableTicks;

    private Vec3 blastCenter;
    private float lastHealth, dropAmount, faceDamage;
    private int blastTick = -100, dropTick = -100, lastFaceHit = -100;

    private Player trackedPlayer;
    private double baselineY;
    private int ticks, delayTimer, lagbackUntil, faceUntil;
    private boolean centered, sequentialDone;
    private int placedThisTick, rotated, pauseUntil;
    private boolean actPending, reactPending;
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private int lastPlaceTick = -100;

    public FeetPlace() {
        super(AddonTemplate.CATEGORY, "feet-place", "Surround with lag-back handling, sequential placement, blocker handling and crystal handling.");
    }

    @Override
    public void onActivate() {
        SwapManager.get().end(); // CHANGED: make sure no swap is left pending from a previous run
        ticks = delayTimer = lagbackUntil = faceUntil = 0;
        centered = sequentialDone = false;
        placedThisTick = rotated = pauseUntil = 0;
        actPending = reactPending = false;
        history.clear();
        lastPlaceTick = -100;
        lastAttempt.clear();
        targets.clear();
        attacked.clear();
        attempts.clear();
        cooldowns.clear();
        stableTicks = 0;
        blastCenter = null;
        lastHealth = dropAmount = faceDamage = 0;
        blastTick = dropTick = lastFaceHit = -100;
        trackedPlayer = mc.player;

        if (mc.player != null && mc.level != null) {
            baselineY = mc.player.getY();
            lastFootprint = footprint();
            rebuildTargets();
            lastHealth = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        }
    }

    @Override
    public void onDeactivate() {
        actPending = reactPending = false;
        SwapManager.get().end(); // CHANGED: never leave a silent swap pending
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        ticks++;
        sequentialDone = false;
        placedThisTick = 0;
        rotated = 0;
        actPending = false;
        attacked.values().removeIf(t -> ticks - t >= ATTACK_GAP);

        Set<BlockPos> current = footprint();
        if (current.equals(lastFootprint)) stableTicks++;
        else {
            lastFootprint = current;
            stableTicks = 0;
        }

        trackDamage();

        if (mc.player != trackedPlayer || mc.player.isDeadOrDying() || shouldDisable()) {
            toggle();
            return;
        }

        if (!centered && centerMode.get() != CenterMode.None && !mc.player.isPassenger()) centered = centerPlayer();

        if (delayTimer > 0 && !breakImminent()) {
            delayTimer--;
            return;
        }

        actPending = true;
    }

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending && !reactPending) return;

        boolean fromTick = actPending;
        actPending = false;
        reactPending = false;
        rotated = 0;

        if (mc.player == null || mc.level == null) return;

        int placed = cycle();
        if (fromTick && placed > 0) delayTimer = TpsSync.scale(placeDelay.get());
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (mc.player == null || mc.level == null) return;
        Packet<?> packet = event.packet;

        if (packet instanceof ClientboundPlayerPositionPacket position) {
            later(() -> {
                if (debug.get()) dumpLagback();
                baselineY = mc.player.getY();
                lagbackUntil = ticks + 5;
                pauseUntil = ticks + lagbackPause.get();
            });
        } else if (packet instanceof ClientboundBlockUpdatePacket update) {
            BlockPos at = update.getPos();
            boolean opened = update.getBlockState().canBeReplaced();
            later(() -> onTargetUpdate(at, opened));
        } else if (packet instanceof ClientboundExplodePacket explode) {
            Vec3 center = explode.center();
            later(() -> {
                noteBlast(center);
                runSequential(true);
            });
        } else if (packet instanceof ClientboundSectionBlocksUpdatePacket) {
            later(() -> runSequential(true));
        } else if (packet instanceof ClientboundAddEntityPacket spawn) {
            int id = spawn.getId();
            later(() -> {
                if (mc.level.getEntity(id) instanceof EndCrystal) onCrystalSpawn();
            });
        }
    }

    private boolean breakImminent() {
        if (!breakReact.get()) return false;

        BreakIndicators bi = Modules.get().get(BreakIndicators.class);
        if (bi == null || !bi.isActive()) return false;

        for (BlockPos pos : targets) {
            if (bi.isBreakingByOther(pos) && bi.getProgress(pos) >= breakThreshold.get()) return true;
        }

        return false;
    }

    private void log(String line) {
        if (!debug.get()) return;
        history.addLast("t" + ticks + " " + line);
        while (history.size() > 14) history.removeFirst();
    }

    private void dumpLagback() {
        Vec3 v = mc.player.getDeltaMovement();
        info("Lagback t%d | speed %.3f, ground %b, passenger %b | last place %d ticks ago", ticks, Math.sqrt(v.horizontalDistanceSqr()), mc.player.onGround(), mc.player.isPassenger(), ticks - lastPlaceTick);

        if (history.isEmpty()) info("  nothing logged before it, so FeetPlace did no placing, swapping or attacking recently");
        for (String line : history) info("  %s", line);
        history.clear();
    }

    private void later(Runnable runnable) {
        mc.execute(() -> mc.execute(() -> {
            if (isActive() && mc.player != null && mc.level != null) runnable.run();
        }));
    }

    private void onTargetUpdate(BlockPos pos, boolean opened) {
        if (targets.contains(pos)) runSequential(opened);
    }

    private void runSequential(boolean opened) {
        Sequential mode = sequential.get();
        boolean sequentialRun = mode == Sequential.Strong || (mode == Sequential.Strict && !sequentialDone);

        if (!sequentialRun && !(opened && packetReaction.get())) return;

        if (rotate.get()) {
            reactPending = true;
            sequentialDone = true;
        } else {
            sequentialDone = cycle() > 0;
        }
    }

    private void onCrystalSpawn() {
        if (!instant.get() || crystalHandling.get() != CrystalHandling.Attack) return;

        if (rotate.get()) reactPending = true;
        else cycle();
    }

    private void trackDamage() {
        float health = mc.player.getHealth() + mc.player.getAbsorptionAmount();

        if (lastHealth > 0 && health < lastHealth) {
            dropAmount = lastHealth - health;
            dropTick = ticks;
            if (ticks - blastTick <= 2) credit();
        }

        lastHealth = health;
    }

    private void noteBlast(Vec3 center) {
        blastCenter = center;
        blastTick = ticks;
        if (ticks - dropTick <= 2) credit();
    }

    private void credit() {
        float amount = dropAmount;
        dropAmount = 0;

        if (amount <= 0 || blastCenter == null || !faceHit(blastCenter)) return;

        if (ticks - lastFaceHit > FACE_WINDOW) faceDamage = 0;
        faceDamage += amount;
        lastFaceHit = ticks;

        if (smartFace.get() && faceDamage >= faceDamageNeeded.get()) faceUntil = ticks + FACE_HOLD;
    }

    private boolean faceHit(Vec3 center) {
        double dy = center.y - mc.player.getY();
        double dx = center.x - mc.player.getX();
        double dz = center.z - mc.player.getZ();
        return dy >= 0.5 && dy < 1.5 && dx * dx + dz * dz <= 9;
    }

    private boolean shouldDisable() {
        if (ticks < lagbackUntil) return false;

        return (disableOn.get().jump && mc.options.keyJump.isDown())
            || (disableOn.get().height && Math.abs(mc.player.getY() - baselineY) > 0.05);
    }

    private boolean canAct() {
        if (mc.player.isPassenger() || (onlyOnGround.get() && !mc.player.onGround())) return false;
        return multitask.get() || !mc.player.isUsingItem();
    }

    private boolean canRotateAgain() {
        if (!rotate.get()) return true;
        return RotationManager.isSilentRotationMode() ? rotated < rotateActions.get() : rotated == 0;
    }

    private void afterAction() {
        if (rotate.get() && RotationManager.isSilentRotationMode()) RotationManager.get().flushActions();
    }

    private int cycle() {
        if (mc.player == null || mc.level == null || ticks < pauseUntil || !canAct()) return 0;

        rebuildTargets();
        return fill();
    }

    private boolean centerPlayer() {
        if (!mc.player.onGround()) return false;
        if (footprint().size() == 1) return true;

        if (centerMode.get() == CenterMode.Teleport) {
            PlayerUtils.centerPlayer();
            return true;
        }

        double dx = Math.floor(mc.player.getX()) + 0.5 - mc.player.getX();
        double dz = Math.floor(mc.player.getZ()) + 0.5 - mc.player.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist < 0.01) return true;

        double step = Math.min(dist, 0.2);
        mc.player.setPos(mc.player.getX() + dx / dist * step, mc.player.getY(), mc.player.getZ() + dz / dist * step);
        mc.player.setDeltaMovement(0, mc.player.getDeltaMovement().y, 0);

        return step >= dist;
    }

    private Set<BlockPos> footprint() {
        AABB bb = mc.player.getBoundingBox();
        int y = mc.player.blockPosition().getY();
        Set<BlockPos> result = new LinkedHashSet<>();

        for (int x = Mth.floor(bb.minX + 1e-7); x <= Mth.floor(bb.maxX - 1e-7); x++) {
            for (int z = Mth.floor(bb.minZ + 1e-7); z <= Mth.floor(bb.maxZ - 1e-7); z++) {
                result.add(new BlockPos(x, y, z));
            }
        }

        return result;
    }

    private Set<BlockPos> occupied(Player player) {
        AABB bb = player.getBoundingBox();
        Set<BlockPos> result = new HashSet<>();

        for (int x = Mth.floor(bb.minX + 1e-7); x <= Mth.floor(bb.maxX - 1e-7); x++) {
            for (int y = Mth.floor(bb.minY + 1e-7); y <= Mth.floor(bb.maxY - 1e-7); y++) {
                for (int z = Mth.floor(bb.minZ + 1e-7); z <= Mth.floor(bb.maxZ - 1e-7); z++) {
                    result.add(new BlockPos(x, y, z));
                }
            }
        }

        return result;
    }

    private void rebuildTargets() {
        targets.clear();

        Set<BlockPos> feet = footprint();
        int height = Math.max(1, (int) Math.ceil(mc.player.getBbHeight()));
        boolean eyes = (coverage.get().eyes || (smartFace.get() && ticks < faceUntil)) && height > 1;

        for (BlockPos foot : feet) {
            if (support.get()) targets.add(foot.below());

            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos wall = foot.relative(side);
                if (feet.contains(wall)) continue;

                targets.add(wall);
                if (eyes) targets.add(wall.above());
            }

            if (coverage.get().roof) targets.add(foot.above(height));
        }

        for (BlockPos pos : new ArrayList<>(targets)) {
            if (!blockedByEntity(pos)) continue;

            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos around = pos.relative(side);
                if (feet.contains(around)) continue;

                targets.add(around);
                if (support.get()) targets.add(around.below());
            }
        }
    }

    private boolean blockedByEntity(BlockPos pos) {
        if (!mc.level.getBlockState(pos).canBeReplaced()) return false;
        return !mc.level.getEntitiesOfClass(LivingEntity.class, new AABB(pos), e -> e != mc.player).isEmpty();
    }

    private int fill() {
        int budget = blocksPerTick.get() - placedThisTick;
        if (budget <= 0) return 0;

        FindItemResult blocks = findBlocks();
        if (!blocks.found()) return 0;

        Set<BlockPos> enemies = blockIgnore.get() == IgnoreMode.Enemy || blockIgnore.get() == IgnoreMode.Both
            ? enemyPositions() : Collections.emptySet();

        List<BlockPos> order = new ArrayList<>(targets);
        order.removeIf(pos -> ignored(pos, enemies));

        boolean settled = stableTicks >= settleTicks.get();
        BlockPos origin = mc.player.blockPosition();
        cooldowns.values().removeIf(until -> until <= ticks);
        attempts.values().removeIf(record -> ticks - record[1] > 100);
        order.removeIf(pos -> cooldowns.containsKey(pos) || (!settled && !primary(pos, origin)));

        Vec3 velocity = mc.player.getDeltaMovement();
        float yaw = velocity.horizontalDistanceSqr() > 0.01
            ? (float) Math.toDegrees(Math.atan2(-velocity.x, velocity.z))
            : mc.player.getYRot();
        order.sort(Comparator.comparingDouble(pos -> Mth.degreesDifferenceAbs(yaw, (float) Rotations.getYaw(pos)) + pos.getY() * 0.001));

        // Server-side position lags the client, so don't place blocks in our own movement path.
        AABB sweep = mc.player.getBoundingBox().expandTowards(velocity.x * 2, 0, velocity.z * 2);

        long now = System.nanoTime();
        long gap = (long) (shiftDelay.get() * 50_000_000L);
        lastAttempt.values().removeIf(time -> now - time > 1_000_000_000L);

        int placed = 0;
        int sweepSkipped = 0;
        int previousSlot = mc.player.getInventory().getSelectedSlot();

        // CHANGED: the swap happens lazily on the first real placement (placeBlock calls begin()),
        // and is restored exactly once here, no matter how many blocks were placed this cycle.
        try {
            for (BlockPos pos : order) {
                if (placed >= budget || !canRotateAgain()) break;

                if (!mc.level.getBlockState(pos).canBeReplaced()) {
                    int[] record = attempts.get(pos);
                    if (record != null && ticks - record[1] >= CONFIRM_TICKS) attempts.remove(pos);
                    continue;
                }

                if (blockedByEntity(pos) || !handleCrystals(pos)) continue;
                if (!canRotateAgain()) break;

                BlockPos place = pos;
                if (!airplace.get() && !hasSupport(pos)) {
                    place = findSupport(pos);
                    if (place == null || blockedByEntity(place) || !handleCrystals(place)) continue;
                    if (!canRotateAgain()) break;
                }

                Long previous = lastAttempt.get(place);
                if (previous != null && now - previous < gap) continue;

                if (sweep.intersects(new AABB(place))) {
                    sweepSkipped++;
                    continue;
                }
                if (!reachable(place)) continue;

                if (placeBlock(place, blocks)) {
                    lastAttempt.put(place, now);
                    placed++;
                    lastPlaceTick = ticks;

                    int[] record = attempts.computeIfAbsent(pos, key -> new int[2]);
                    record[0]++;
                    record[1] = ticks;
                    log((rotate.get() ? "place(rot) " : "place ") + pos.toShortString() + (place.equals(pos) ? "" : " via support " + place.toShortString()) + " try " + record[0] + " speed " + String.format("%.3f", Math.sqrt(velocity.horizontalDistanceSqr())));

                    if (record[0] >= maxAttempts.get()) {
                        cooldowns.put(pos, ticks + failCooldown.get());
                        attempts.remove(pos);
                    }
                }
            }
        } finally {
            if (SwapManager.get().isActive()) log("silent swap: 1 swap in, 1 swap back for " + placed + " place(s)");
            SwapManager.get().end();
            if (swapMode.get() == SwapManager.Mode.Normal && swapBack.get() && mc.player.getInventory().getSelectedSlot() != previousSlot) {
                SwapManager.get().swap(previousSlot, false);
            }
        }

        if (sweepSkipped > 0) log("skipped " + sweepSkipped + " spot(s) in movement path");
        placedThisTick += placed;
        return placed;
    }

    private boolean placeBlock(BlockPos pos, FindItemResult item) {
        Placement placement = findPlacement(pos);
        if (placement == null) return false;

        if (rotate.get()) {
            if (!canRotateAgain()) return false;
            if (!RotationManager.get().requestRotation(RotationManager.getRotationsToPosition(placement.hit()), ROTATION_PRIORITY)) return false;
            rotated++;
        }

        // CHANGED: SwapManager does the swap (once per fill, not once per block).
        // It returns false if the item couldn't be brought into use; then we must not place.
        if (!SwapManager.get().begin(item, swapMode.get())) return false;

        InteractionHand hand = item.isOffhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

        mc.gameMode.useItemOn(mc.player, hand, new BlockHitResult(
            placement.hit(), placement.face(), placement.neighbour(), false
        ));
        mc.player.swing(hand);

        // Flush while the item is still swapped in; the swap back happens at the end of fill().
        afterAction();
        return true;
    }

    private Placement findPlacement(BlockPos pos) {
        Vec3 eyes = mc.player.getEyePosition();
        Placement best = null;
        double bestDistance = Double.MAX_VALUE;
        double range = mc.player.blockInteractionRange() - 0.1;

        for (Direction d : Direction.values()) {
            BlockPos neighbour = pos.relative(d);
            BlockState state = mc.level.getBlockState(neighbour);
            if (state.canBeReplaced() || isClickable(state)) continue;

            Vec3 hit = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            double distance = eyes.distanceToSqr(hit);
            double side = (eyes.x - hit.x) * d.getStepX() + (eyes.y - hit.y) * d.getStepY() + (eyes.z - hit.z) * d.getStepZ();
            if (reachCheck.get() && (distance > range * range || side >= 0)) continue;

            if (distance < bestDistance) {
                bestDistance = distance;
                best = new Placement(neighbour, d.getOpposite(), hit);
            }
        }

        if (best == null && airplace.get()) {
            best = new Placement(pos, Direction.UP, Vec3.atCenterOf(pos));
        }

        return best;
    }

    private boolean isClickable(BlockState state) {
        Block block = state.getBlock();
        return block instanceof EntityBlock
            || block instanceof CraftingTableBlock
            || block instanceof AnvilBlock
            || block instanceof DoorBlock
            || block instanceof TrapDoorBlock
            || block instanceof FenceGateBlock
            || block instanceof ButtonBlock
            || block instanceof LeverBlock;
    }

    private boolean handleCrystals(BlockPos pos) {
        if (crystalHandling.get() == CrystalHandling.Off) return true;

        for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, new AABB(pos))) {
            if (!crystal.isAlive()) continue;
            Integer last = attacked.get(crystal.getId());
            if (last != null && ticks - last < ATTACK_GAP) continue;
            if (mc.player.distanceTo(crystal) > mc.player.entityInteractionRange() - 0.1) return false;

            if (!attack(crystal)) return false;
            attacked.put(crystal.getId(), ticks);
            if (!instant.get()) return false;
        }

        return true;
    }

    private boolean attack(EndCrystal crystal) {
        if (rotate.get()) {
            if (!canRotateAgain()) return false;
            if (!RotationManager.get().requestRotation(RotationManager.getRotationsToEntity(crystal), ROTATION_PRIORITY)) return false;
            rotated++;
        }

        log("attack crystal " + crystal.blockPosition().toShortString());
        mc.gameMode.attack(mc.player, crystal);
        mc.player.swing(InteractionHand.MAIN_HAND);

        afterAction();
        return true;
    }

    private boolean primary(BlockPos pos, BlockPos origin) {
        return Math.abs(pos.getX() - origin.getX()) + Math.abs(pos.getZ() - origin.getZ()) <= 1;
    }

    private boolean reachable(BlockPos pos) {
        if (!reachCheck.get()) return true;

        Vec3 eye = mc.player.getEyePosition();
        double range = mc.player.blockInteractionRange() - 0.1;
        double max = range * range;

        if (!hasSupport(pos)) return eye.distanceToSqr(Vec3.atCenterOf(pos)) <= max;

        for (Direction d : Direction.values()) {
            if (mc.level.getBlockState(pos.relative(d)).canBeReplaced()) continue;

            Vec3 face = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            if (eye.distanceToSqr(face) > max) continue;

            double side = (eye.x - face.x) * d.getStepX() + (eye.y - face.y) * d.getStepY() + (eye.z - face.z) * d.getStepZ();
            if (side < 0) return true;
        }

        return false;
    }

    private boolean hasSupport(BlockPos pos) {
        for (Direction d : Direction.values()) {
            if (!mc.level.getBlockState(pos.relative(d)).canBeReplaced()) return true;
        }
        return false;
    }

    private BlockPos findSupport(BlockPos pos) {
        Direction[] order = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

        for (Direction d : order) {
            BlockPos candidate = pos.relative(d);
            if (mc.level.getBlockState(candidate).canBeReplaced() && hasSupport(candidate)) return candidate;
        }

        return null;
    }

    private boolean ignored(BlockPos pos, Set<BlockPos> enemies) {
        IgnoreMode mode = blockIgnore.get();
        if (mode == IgnoreMode.None) return false;

        if (mode == IgnoreMode.Mining || mode == IgnoreMode.Both) {
            SpeedMinev1 speedMine = Modules.get().get(SpeedMinev1.class);
            if (speedMine != null && speedMine.isActive() && speedMine.isMiningBlock(pos)) return true;
        }

        return (mode == IgnoreMode.Enemy || mode == IgnoreMode.Both) && enemies.contains(pos);
    }

    private Set<BlockPos> enemyPositions() {
        Set<BlockPos> result = new HashSet<>();

        for (Player player : mc.level.players()) {
            if (player == mc.player || !player.isAlive() || player.distanceTo(mc.player) > 4 || Friends.get().isFriend(player)) continue;

            for (BlockPos cell : occupied(player)) {
                if (!mc.level.getBlockState(cell).canBeReplaced()) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) result.add(cell.relative(d));
            }
        }

        return result;
    }

    private boolean allowed(Block block) {
        return onlyObby.get() ? block == Blocks.OBSIDIAN : blocksSetting.get().contains(block);
    }

    private FindItemResult findBlocks() {
        Predicate<ItemStack> match = stack -> stack.getItem() instanceof BlockItem item && allowed(item.getBlock());

        FindItemResult hotbar = InvUtils.findInHotbar(match);
        if (hotbar.found()) return hotbar;

        FindItemResult inventory = InvUtils.find(match);
        if (!inventory.found()) return hotbar;
        if (mc.player.getDeltaMovement().horizontalDistanceSqr() > 1e-4) return hotbar;

        int dest = swapSlot.get() - 1;
        log("inventory pull slot " + inventory.slot() + " -> hotbar " + (dest + 1));
        InvUtils.move().from(inventory.slot()).toHotbar(dest);
        return new FindItemResult(dest, inventory.count());
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get()) return;

        for (BlockPos pos : targets) {
            event.renderer.box(pos, sideColor.get(), lineColor.get(), shapeMode.get(), 0);
        }
    }

    @Override
    public String getInfoString() {
        long open = targets.stream().filter(pos -> mc.level != null && mc.level.getBlockState(pos).canBeReplaced()).count();
        return open == 0 ? "Filled" : open + " open";
    }
}
