package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.MovementPredictionManager;
import com.example.addon.managers.RotationManager;
import com.example.addon.managers.SwapManager;
import meteordevelopment.meteorclient.events.entity.EntityAddedEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class AutoTrapPlus extends Module {
    private static final int ROTATION_PRIORITY = 110;
    private static final long CONFIRM_WINDOW_MS = 1000;

    private final SettingGroup sg = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder().name("range").defaultValue(5).min(1).sliderMax(6.5).build());
    private final Setting<Integer> blocksPerTick = sg.add(new IntSetting.Builder().name("blocks-per-tick").description("In Motion rotation mode only one rotated action happens per tick.").defaultValue(2).min(1).sliderMax(8).build());
    private final Setting<Integer> delay = sg.add(new IntSetting.Builder().name("delay").defaultValue(0).min(0).sliderMax(10).build());
    private final Setting<Boolean> sequential = sg.add(new BoolSetting.Builder().name("sequential").description("Skips the delay right after the server confirms one of the blocks you placed.").defaultValue(false).build());
    private final Setting<Boolean> head = sg.add(new BoolSetting.Builder().name("head").defaultValue(true).build());
    private final Setting<Boolean> face = sg.add(new BoolSetting.Builder().name("face").defaultValue(true).build());
    private final Setting<Boolean> legs = sg.add(new BoolSetting.Builder().name("legs").defaultValue(false).build());
    private final Setting<Boolean> below = sg.add(new BoolSetting.Builder().name("below").defaultValue(false).build());
    private final Setting<Boolean> antiStep = sg.add(new BoolSetting.Builder().name("anti-step").defaultValue(false).build());
    private final Setting<Boolean> expand = sg.add(new BoolSetting.Builder().name("expand").description("Trap every block the target's hitbox touches, so a target that is not centered cannot slip out.").defaultValue(true).build());
    private final Setting<Boolean> opening = sg.add(new BoolSetting.Builder().name("crystal-opening").description("Leave the feet-level block on the side facing you open so you can place crystals.").defaultValue(false).build());
    private final Setting<Boolean> onlyPhased = sg.add(new BoolSetting.Builder().name("only-phased").defaultValue(false).build());
    private final Setting<Boolean> ignoreNakeds = sg.add(new BoolSetting.Builder().name("ignore-nakeds").defaultValue(false).build());
    private final Setting<Boolean> ignoreCrawl = sg.add(new BoolSetting.Builder().name("ignore-crawl").defaultValue(false).build());
    private final Setting<Boolean> stationaryOnly = sg.add(new BoolSetting.Builder().name("stationary-only").defaultValue(false).build());
    private final Setting<Boolean> logouts = sg.add(new BoolSetting.Builder().name("logouts").defaultValue(false).build());
    private final Setting<Boolean> predict = sg.add(new BoolSetting.Builder().name("prediction").defaultValue(true).build());
    private final Setting<Boolean> onlyObby = sg.add(new BoolSetting.Builder().name("only-obby").defaultValue(false).build());
    private final Setting<Boolean> airPlace = sg.add(new BoolSetting.Builder().name("air-place").defaultValue(false).build());
    private final Setting<Boolean> raytrace = sg.add(new BoolSetting.Builder().name("raytrace-sort").defaultValue(false).build());
    private final Setting<Boolean> attack = sg.add(new BoolSetting.Builder().name("attack-crystals").defaultValue(false).build());
    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder().name("rotate").defaultValue(true).build());
    // CHANGED: new setting. Normal = swap and stay. Silent = swap in once per cycle, place everything, swap back once.
    private final Setting<SwapManager.Mode> swapMode = sg.add(new EnumSetting.Builder<SwapManager.Mode>().name("swap-mode").description("Normal stays on the block after swapping. Silent swaps in once per cycle, places everything, then swaps back once.").defaultValue(SwapManager.Mode.Silent).build());
    private final Setting<Boolean> autoDisable = sg.add(new BoolSetting.Builder().name("complete-disable").defaultValue(false).build());

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render").description("Highlights the blocks you just placed.").defaultValue(true).build());
    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode").defaultValue(ShapeMode.Both).visible(render::get).build());
    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color").defaultValue(new SettingColor(255, 60, 60, 45)).visible(render::get).build());
    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color").defaultValue(new SettingColor(255, 60, 60, 220)).visible(render::get).build());
    private final Setting<Integer> fadeTime = sgRender.add(new IntSetting.Builder()
        .name("fade-time").description("How long placed blocks stay highlighted, in ms.")
        .defaultValue(500).min(50).sliderMax(2000).visible(render::get).build());

    private final Map<UUID, Player> seen = new HashMap<>();
    private final Map<UUID, Player> ghosts = new HashMap<>();
    private final Map<BlockPos, Long> placedAt = new HashMap<>();        // for the render
    private final Map<BlockPos, Long> awaitingConfirm = new HashMap<>(); // for sequential
    private DimensionType lastDimension;
    private Player target;
    private int timer;
    private boolean cyclePending;
    private boolean sequentialTrigger;
    private boolean rotationRejected;

    private record Placement(BlockPos neighbour, Direction face, Vec3 hit) {
    }

    public AutoTrapPlus() {
        super(AddonTemplate.CATEGORY, "auto-trap-plus", "Traps your enemies with obsidian.");
    }

    @Override
    public void onActivate() {
        SwapManager.get().end(); // CHANGED: make sure no swap is left pending from a previous run
        timer = 0;
        target = null;
        cyclePending = false;
        sequentialTrigger = false;
        rotationRejected = false;
        seen.clear();
        ghosts.clear();
        placedAt.clear();
        awaitingConfirm.clear();
        lastDimension = mc.level.dimensionType();
    }

    @Override
    public void onDeactivate() {
        SwapManager.get().end(); // CHANGED: never leave a silent swap pending
        seen.clear();
        ghosts.clear();
        placedAt.clear();
        awaitingConfirm.clear();
    }

    @Override
    public String getInfoString() {
        return target == null ? null : target.getGameProfile().name();
    }

    @EventHandler
    private void onEntityAdded(EntityAddedEvent event) {
        if (event.entity instanceof Player) ghosts.remove(event.entity.getUUID());
    }

    // ------------------------------------------------------------------
    // Planning (every tick): find the target and decide whether to act this tick
    // ------------------------------------------------------------------

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        long now = System.currentTimeMillis();
        placedAt.values().removeIf(t -> now - t > fadeTime.get());
        awaitingConfirm.values().removeIf(t -> now - t > CONFIRM_WINDOW_MS);

        trackLogouts();
        cyclePending = false;

        // Consume the trigger before the target check so it can't go stale
        boolean forced = sequentialTrigger;
        sequentialTrigger = false;

        target = findTarget();
        if (target == null) return;

        if (!forced && timer++ < delay.get()) return;
        cyclePending = true;
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (!sequential.get() || !(event.packet instanceof ClientboundBlockUpdatePacket update)) return;

        BlockPos pos = update.getPos();

        // Network thread: do the bookkeeping on the main thread
        mc.execute(() -> {
            if (awaitingConfirm.remove(pos) != null) sequentialTrigger = true;
        });
    }

    // ------------------------------------------------------------------
    // Acting: placements and attacks happen here so the manager can order them
    // ------------------------------------------------------------------

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!cyclePending) return;
        cyclePending = false;

        if (target == null || mc.player == null || mc.level == null) return;

        if (cycle()) timer = 0;
    }

    private boolean cycle() {
        rotationRejected = false;

        List<BlockPos> positions = getPositions();
        if (positions.isEmpty()) {
            if (autoDisable.get()) toggle();
            return false;
        }

        FindItemResult item = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!item.found() && !onlyObby.get()) item = InvUtils.findInHotbar(Items.CRYING_OBSIDIAN, Items.ENDER_CHEST);
        if (!item.found()) return false;

        int placed = 0;
        int rotated = 0;

        // CHANGED: the swap happens lazily on the first real placement (place() calls begin()),
        // and is restored exactly once here, however many blocks were placed this cycle.
        try {
            for (BlockPos pos : positions) {
                if (placed >= blocksPerTick.get()) break;

                if (attack.get()) {
                    for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, new AABB(pos))) {
                        if (!canRotateAgain(rotated)) return placed > 0;

                        if (rotate.get()) {
                            if (!lookAt(RotationManager.getRotationsToEntity(crystal))) return placed > 0;
                            rotated++;
                        }

                        mc.gameMode.attack(mc.player, crystal);
                        mc.player.swing(InteractionHand.MAIN_HAND);
                        afterAction();
                    }
                }

                if (!canRotateAgain(rotated)) break;

                if (place(pos, item)) {
                    placed++;
                    if (rotate.get()) rotated++;
                    afterAction(); // still swapped in here, so the flush goes out with the right item
                } else if (rotationRejected) {
                    break; // the rest would be rejected too
                }
            }
        } finally {
            SwapManager.get().end();
        }

        return placed > 0;
    }

    /** In Motion mode only one rotation exists per tick, so only one rotated action may happen. */
    private boolean canRotateAgain(int rotated) {
        return !rotate.get() || RotationManager.isSilentRotationMode() || rotated == 0;
    }

    /** In Silent mode every request already sent its own packet; send the queued action before the next one. */
    private void afterAction() {
        if (rotate.get() && RotationManager.isSilentRotationMode()) {
            RotationManager.get().flushActions();
        }
    }

    /** Returns false if the manager rejected the rotation, in which case the caller must skip its action. */
    private boolean lookAt(float[] angles) {
        return RotationManager.get().requestRotation(angles, ROTATION_PRIORITY);
    }

    private boolean place(BlockPos pos, FindItemResult item) {
        Placement placement = findPlacement(pos);
        if (placement == null) return false;

        if (rotate.get() && !lookAt(RotationManager.getRotationsToPosition(placement.hit()))) {
            rotationRejected = true;
            return false;
        }

        boolean offhand = item.isOffhand();
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

        // CHANGED: swap once per cycle (begin only swaps the first time); cycle() restores it.
        if (!SwapManager.get().begin(item, swapMode.get())) return false;

        mc.gameMode.useItemOn(mc.player, hand, new BlockHitResult(
            placement.hit(), placement.face(), placement.neighbour(), false
        ));
        mc.player.swing(hand);

        long now = System.currentTimeMillis();
        placedAt.put(pos, now);
        awaitingConfirm.put(pos, now);
        return true;
    }

    private Placement findPlacement(BlockPos pos) {
        Vec3 eyes = mc.player.getEyePosition();
        Placement best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Direction d : Direction.values()) {
            BlockPos neighbour = pos.relative(d);
            BlockState state = mc.level.getBlockState(neighbour);
            if (state.canBeReplaced() || isClickable(state)) continue;

            // The face of pos that touches the neighbour is also the neighbour's opposite face
            Vec3 hit = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            double distance = eyes.distanceToSqr(hit);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = new Placement(neighbour, d.getOpposite(), hit);
            }
        }

        if (best == null && airPlace.get()) {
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

    // ------------------------------------------------------------------
    // Render
    // ------------------------------------------------------------------

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || placedAt.isEmpty()) return;

        long now = System.currentTimeMillis();
        int fade = Math.max(1, fadeTime.get());

        for (Map.Entry<BlockPos, Long> entry : placedAt.entrySet()) {
            double remaining = 1.0 - (now - entry.getValue()) / (double) fade;
            if (remaining <= 0) continue;

            Color side = new Color(sideColor.get());
            Color line = new Color(lineColor.get());
            side.a = (int) (side.a * remaining);
            line.a = (int) (line.a * remaining);

            event.renderer.box(entry.getKey(), side, line, shapeMode.get(), 0);
        }
    }

    // ------------------------------------------------------------------
    // Targeting and position planning
    // ------------------------------------------------------------------

    private void trackLogouts() {
        DimensionType dimension = mc.level.dimensionType();
        if (dimension != lastDimension) {
            seen.clear();
            ghosts.clear();
        }
        lastDimension = dimension;

        Set<UUID> online = new HashSet<>();
        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) online.add(info.getProfile().id());

        for (Map.Entry<UUID, Player> e : seen.entrySet()) {
            if (online.contains(e.getKey())) continue;
            Player last = e.getValue();
            RemotePlayer ghost = new RemotePlayer(mc.level, last.getGameProfile());
            ghost.setPos(last.getX(), last.getY(), last.getZ());
            ghost.setYRot(last.getYRot());
            ghost.setOldPosAndRot();
            ghosts.put(e.getKey(), ghost);
        }

        seen.keySet().removeIf(id -> !online.contains(id));
        for (Player p : mc.level.players()) {
            if (p != mc.player) seen.put(p.getUUID(), p);
        }
    }

    private List<BlockPos> getPositions() {
        List<BlockPos> cells = footprint();
        Set<BlockPos> cellSet = new HashSet<>(cells);
        Set<BlockPos> visited = new HashSet<>(cells);
        Set<BlockPos> unique = new LinkedHashSet<>();
        for (BlockPos cell : cells) unique.addAll(collect(visited, cell, cellSet));

        List<BlockPos> positions = new ArrayList<>(unique);
        positions.removeIf(this::shouldSkip);
        if (opening.get()) {
            BlockPos gap = openingPos(cells);
            if (gap != null) positions.remove(gap);
        }
        sort(positions);

        AABB top = topBounds(target);
        for (BlockPos p : positions) {
            if (top.contains(Vec3.atCenterOf(p))) {
                positions.remove(p);
                positions.addFirst(p);
                break;
            }
        }
        return positions;
    }

    /** Every block column the target's (predicted) hitbox touches, at feet level. */
    private List<BlockPos> footprint() {
        Vec3 pos = targetPos(target);
        int y = BlockPos.containing(pos).getY();
        List<BlockPos> cells = new ArrayList<>();
        if (!expand.get()) {
            cells.add(BlockPos.containing(pos));
            return cells;
        }
        double hw = target.getBbWidth() / 2.0;
        int x0 = Mth.floor(pos.x - hw), x1 = Math.max(x0, Mth.floor(pos.x + hw - 1.0E-4));
        int z0 = Mth.floor(pos.z - hw), z1 = Math.max(z0, Mth.floor(pos.z + hw - 1.0E-4));
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) cells.add(new BlockPos(x, y, z));
        }
        return cells;
    }

    /** The feet-level block next to the footprint on the side facing you, closest to you. */
    private BlockPos openingPos(List<BlockPos> cells) {
        double dx = mc.player.getX() - target.getX(), dz = mc.player.getZ() - target.getZ();
        Direction dir = Math.abs(dx) > Math.abs(dz)
            ? (dx > 0 ? Direction.EAST : Direction.WEST)
            : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        Set<BlockPos> set = new HashSet<>(cells);
        Vec3 eyes = mc.player.getEyePosition();
        return cells.stream().map(c -> c.relative(dir)).filter(p -> !set.contains(p))
            .min(Comparator.comparingDouble(p -> eyes.distanceToSqr(Vec3.atCenterOf(p)))).orElse(null);
    }

    private List<BlockPos> collect(Set<BlockPos> visited, BlockPos origin, Set<BlockPos> footprint) {
        List<BlockPos> out = new ArrayList<>();
        visited.add(origin);
        int h = (int) Math.ceil(target.getBbHeight());

        List<int[]> offsets = new ArrayList<>();
        if (below.get()) offsets.add(new int[]{0, -1, 0});
        for (int y = 0; y < h; y++) {
            boolean legLevel = y == 0 && h > 1;
            if (legLevel ? !legs.get() : !face.get()) continue;
            for (Direction d : Direction.Plane.HORIZONTAL) offsets.add(new int[]{d.getStepX(), y, d.getStepZ()});
        }
        if (head.get()) offsets.add(new int[]{0, h, 0});
        if (antiStep.get()) offsets.add(new int[]{0, h + 1, 0});

        for (int[] o : offsets) {
            BlockPos p = origin.offset(o[0], o[1], o[2]);
            if ((o[0] != 0 || o[2] != 0) && footprint.contains(p.atY(origin.getY()))) continue;
            if (!mc.level.getBlockState(p).canBeReplaced()) continue;

            if (o[1] == 0 && !visited.contains(p) && !mc.level.getEntitiesOfClass(Player.class, new AABB(p)).isEmpty()) {
                out.addAll(collect(visited, p, footprint));
                continue;
            }

            if (!airPlace.get() && !supported(p, out)) {
                BlockPos support = Arrays.stream(Direction.values())
                    .map(p::relative)
                    .sorted(Comparator.comparingDouble(this::supportKey))
                    .filter(n -> canPlaceAt(n) && supported(n, out))
                    .findFirst().orElse(null);
                if (support != null) out.add(support);
            }
            out.add(p);
        }

        if (h > 1 && !legs.get() && !(head.get() && !face.get())) {
            int baseY = target.blockPosition().getY();
            out.removeIf(p -> p.getY() == baseY);
        }
        out.remove(origin);
        return out;
    }

    private boolean shouldSkip(BlockPos p) {
        if (!canPlaceAt(p)) return true;
        for (EndCrystal c : mc.level.getEntitiesOfClass(EndCrystal.class, new AABB(p.above()))) {
            if (c.blockPosition().equals(p.above())) return true;
        }
        if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(p)) > range.get()) return true;
        if (!legs.get() && target.getBbHeight() > 1f && p.getY() == target.blockPosition().getY()) {
            return !mc.level.getBlockState(p.above()).canBeReplaced();
        }
        return false;
    }

    private boolean canPlaceAt(BlockPos p) {
        if (!BlockUtils.canPlace(p, false)) return false;
        return mc.level.getEntities((Entity) null, new AABB(p),
            e -> e.isAlive() && !e.isSpectator() && !(e instanceof ItemEntity) && !(attack.get() && e instanceof EndCrystal)).isEmpty();
    }

    private boolean supported(BlockPos pos, Collection<BlockPos> planned) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (planned.contains(n) || !mc.level.getBlockState(n).canBeReplaced()) return true;
        }
        return false;
    }

    private double supportKey(BlockPos p) {
        return raytrace.get() ? -mc.player.position().distanceToSqr(Vec3.atCenterOf(p)) : p.getY();
    }

    private void sort(List<BlockPos> list) {
        if (predict.get()) {
            if (target.isFallFlying()) {
                Vec3 move = new Vec3(target.getX() - target.xo, target.getY() - target.yo, target.getZ() - target.zo).normalize();
                Vec3 predicted = target.position().add(move.scale(8));
                list.sort(Comparator.comparingDouble(p -> Vec3.atCenterOf(p).distanceToSqr(predicted)));
            } else {
                float yaw = target.getYRot();
                list.sort(Comparator.comparingDouble(p -> Mth.degreesDifferenceAbs(yaw, (float) Rotations.getYaw(Vec3.atCenterOf(p)))));
            }
        } else {
            list.sort(Comparator.comparingInt(p -> -p.getY()));
            if (raytrace.get()) list.sort(Comparator.comparingDouble(p -> -mc.player.position().distanceTo(Vec3.atCenterOf(p))));
        }
    }

    private AABB topBounds(Entity e) {
        double minY = Math.ceil(e.getY() + e.getBbHeight()) + 1;
        return e.getBoundingBox().setMinY(minY).setMaxY(minY + 1);
    }

    private Vec3 targetPos(Player p) {
        if (!predict.get() || ghosts.containsValue(p) || mc.getConnection() == null) return p.position();
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        int ticks = info == null ? 0 : Mth.clamp(info.getLatency() / 50, 0, 5);
        if (ticks <= 0) return p.position();
        AABB box = MovementPredictionManager.get().getPredictedBoundingBox(p, ticks - 1);
        return new Vec3((box.minX + box.maxX) / 2.0, p.getY(), (box.minZ + box.maxZ) / 2.0);
    }

    private Player findTarget() {
        List<Player> candidates = new ArrayList<>(mc.level.players());
        if (logouts.get()) candidates.addAll(ghosts.values());

        Player best = null;
        float bestDiff = Float.MAX_VALUE;
        for (Player p : candidates) {
            if (!valid(p)) continue;
            float diff = Mth.degreesDifferenceAbs(mc.player.getYRot(), (float) Rotations.getYaw(p));
            if (diff < bestDiff) {
                best = p;
                bestDiff = diff;
            }
        }
        return best;
    }

    private boolean valid(Player p) {
        if (p == mc.player || !p.isAlive() || p.isDeadOrDying() || Friends.get().isFriend(p)) return false;
        if (ignoreNakeds.get() && naked(p)) return false;
        if (onlyPhased.get() && !phased(p)) return false;
        if (ignoreCrawl.get() && p.getBbHeight() <= 1f && !p.isFallFlying()) return false;

        if (stationaryOnly.get() && !ghosts.containsValue(p)) {
            double speed = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) * 20 * 3.6;
            if (speed > 20 || !p.onGround() || Math.abs(p.yo - p.getY()) > 0.6) return false;
        }

        double max = p.isFallFlying() ? 14 : range.get() + 2;
        return targetPos(p).distanceTo(mc.player.getEyePosition()) <= max;
    }

    private boolean naked(Player p) {
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            if (!p.getItemBySlot(s).isEmpty()) return false;
        }
        return true;
    }

    private boolean phased(Player p) {
        if (p.isFallFlying()) return false;
        BlockPos bp = BlockPos.containing(p.getX(), p.getY() + 0.1, p.getZ());
        return !mc.level.getBlockState(bp).getCollisionShape(mc.level, bp).isEmpty();
    }
}
