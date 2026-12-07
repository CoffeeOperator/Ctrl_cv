package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.MovementPredictionManager;
import com.example.addon.managers.RotationManager;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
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
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public class WebAura extends Module {
    private static final int ROTATION_PRIORITY = 100;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTarget = settings.createGroup("Target");
    private final SettingGroup sgPrediction = settings.createGroup("Extrapolation");
    private final SettingGroup sgPositions = settings.createGroup("Positions");

    // General
    private final Setting<Boolean> alternative = sgGeneral.add(new BoolSetting.Builder()
        .name("alternative")
        .description("Also pull cobwebs from the inventory (swaps into your hotbar slot and back).")
        .defaultValue(false)
        .build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Ticks between placement attempts.")
        .defaultValue(1)
        .min(0)
        .sliderMax(10)
        .build());

    private final Setting<Integer> blocksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("blocks-per-tick")
        .description("In Motion rotation mode only one rotated placement happens per tick.")
        .defaultValue(2)
        .min(1)
        .sliderMax(4)
        .build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Rotate when placing, through the RotationManager.")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> pauseOnUse = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-use")
        .description("Pauses while eating/drinking/using an item (replacement for Zio's MultiTask check).")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> selfSafety = sgGeneral.add(new BoolSetting.Builder()
        .name("self-safety")
        .description("Don't place webs inside your own (predicted) hitbox.")
        .defaultValue(false)
        .build());

    // Target
    private final Setting<Double> range = sgTarget.add(new DoubleSetting.Builder()
        .name("range")
        .defaultValue(5.0)
        .min(0)
        .sliderMax(6)
        .build());

    private final Setting<Boolean> ignoreNakeds = sgTarget.add(new BoolSetting.Builder()
        .name("ignore-nakeds")
        .defaultValue(false)
        .build());

    private final Setting<Boolean> ignoreHole = sgTarget.add(new BoolSetting.Builder()
        .name("ignore-hole")
        .description("Skip players standing in a hole.")
        .defaultValue(false)
        .build());

    private final Setting<Boolean> onlyFish = sgTarget.add(new BoolSetting.Builder()
        .name("only-fish")
        .description("Only target players that are swimming.")
        .defaultValue(false)
        .build());

    // Extrapolation
    private final Setting<Boolean> extrapolation = sgPrediction.add(new BoolSetting.Builder()
        .name("extrapolation")
        .defaultValue(true)
        .build());

    private final Setting<Integer> ticks = sgPrediction.add(new IntSetting.Builder()
        .name("ticks")
        .description("0 = Auto (based on your ping).")
        .defaultValue(4)
        .min(0)
        .sliderMax(8)
        .visible(extrapolation::get)
        .build());

    // Positions
    private final Setting<Boolean> head = sgPositions.add(new BoolSetting.Builder()
        .name("head")
        .defaultValue(false)
        .build());

    private final Setting<Boolean> legs = sgPositions.add(new BoolSetting.Builder()
        .name("legs")
        .defaultValue(true)
        .build());

    private record Placement(BlockPos neighbour, Direction face, Vec3 hit) {
    }

    private Player target;
    private int timer;
    private boolean actPending;
    private boolean rotationRejected;
    private int rotated;

    public WebAura() {
        // Swap to Categories.Combat if you don't want your addon category
        super(AddonTemplate.CATEGORY, "web-aura", "Traps your enemies with cobwebs.");
    }

    @Override
    public void onActivate() {
        timer = 0;
        target = null;
        actPending = false;
    }

    @Override
    public void onDeactivate() {
        target = null;
        actPending = false;
    }

    @Override
    public String getInfoString() {
        return target != null ? target.getGameProfile().name() : null;
    }

    // ------------------------------------------------------------------
    // Planning (every tick): find the target and decide whether to act this tick
    // ------------------------------------------------------------------

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        actPending = false;
        if (mc.player == null || mc.level == null) return;

        target = findNearestTarget();
        if (target == null) return;

        if (pauseOnUse.get() && mc.player.isUsingItem()) return;

        if (timer > 0) {
            timer--;
            return;
        }

        actPending = true;
    }

    // ------------------------------------------------------------------
    // Acting: placements happen here so the manager can order them.
    // Event priority follows rotation priority: lower rotation priority runs later.
    // ------------------------------------------------------------------

    @EventHandler(priority = -50)
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending) return;
        actPending = false;

        if (target == null || mc.player == null || mc.level == null) return;
        if (pauseOnUse.get() && mc.player.isUsingItem()) return;

        List<BlockPos> positions = getPlacementPositions();
        if (positions.isEmpty()) return;

        FindItemResult web = alternative.get()
            ? InvUtils.find(Items.COBWEB)
            : InvUtils.findInHotbar(Items.COBWEB);
        if (!web.found()) return;

        rotationRejected = false;
        rotated = 0;

        int placed = 0;
        for (BlockPos pos : positions) {
            if (placed >= blocksPerTick.get() || !canRotateAgain()) break;

            if (placeWeb(pos, web)) {
                placed++;
            } else if (rotationRejected) {
                break; // the rest would be rejected too
            }
        }

        if (placed > 0) timer = delay.get();
    }

    /** In Motion mode only one rotation exists per tick, so only one rotated placement may happen. */
    private boolean canRotateAgain() {
        return !rotate.get() || RotationManager.isSilentRotationMode() || rotated == 0;
    }

    /** In Silent mode every request already sent its own packet; send the queued placement before the next one. */
    private void afterAction() {
        if (rotate.get() && RotationManager.isSilentRotationMode()) {
            RotationManager.get().flushActions();
        }
    }

    private boolean placeWeb(BlockPos pos, FindItemResult web) {
        Placement placement = findPlacement(pos);
        if (placement == null) return false;

        if (rotate.get()) {
            if (!RotationManager.get().requestRotation(
                RotationManager.getRotationsToPosition(placement.hit()), ROTATION_PRIORITY)) {
                rotationRejected = true;
                return false;
            }
            rotated++;
        }

        BlockHitResult hit = new BlockHitResult(placement.hit(), placement.face(), placement.neighbour(), false);

        if (web.isOffhand()) {
            use(InteractionHand.OFF_HAND, hit);
        } else if (web.isHotbar()) {
            InvUtils.swap(web.slot(), true);
            use(InteractionHand.MAIN_HAND, hit);
            InvUtils.swapBack();
        } else {
            // Alternative: bring the web from the inventory into the current hotbar slot, place, swap back.
            // While the manager is collecting, these clicks are queued and replayed in order around the
            // placement packet, so the server sees: swap in, place, swap back.
            int selected = mc.player.getInventory().getSelectedSlot();
            InvUtils.quickSwap().fromId(selected).to(web.slot());
            use(InteractionHand.MAIN_HAND, hit);
            InvUtils.quickSwap().fromId(selected).to(web.slot());
        }

        afterAction();
        return true;
    }

    private void use(InteractionHand hand, BlockHitResult hit) {
        mc.gameMode.useItemOn(mc.player, hand, hit);
        mc.player.swing(hand);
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

    // ---------------------------------------------------------------- targeting

    private Player findNearestTarget() {
        Player best = null;
        double bestDist = Double.MAX_VALUE;
        Vec3 eyes = mc.player.getEyePosition();

        for (Player candidate : mc.level.players()) {
            if (candidate == mc.player) continue;
            if (Friends.get().isFriend(candidate)) continue;
            if (!candidate.isAlive() || candidate.isDeadOrDying()) continue;

            if (onlyFish.get() && !candidate.isVisuallySwimming()) continue;
            if (ignoreNakeds.get() && !hasArmor(candidate)) continue;
            if (ignoreHole.get() && isInHole(candidate.blockPosition())) continue;

            if (getBottomCenter(getBounds(candidate)).distanceTo(eyes) > range.get()) continue;

            double dist = candidate.distanceToSqr(mc.player);
            if (dist < bestDist) {
                bestDist = dist;
                best = candidate;
            }
        }

        return best;
    }

    private boolean hasArmor(Player player) {
        return !player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
            || !player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            || !player.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
            || !player.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private boolean isInHole(BlockPos pos) {
        if (!isSolid(pos.below())) return false;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            if (!isSolid(pos.relative(dir))) return false;
        }
        return true;
    }

    private boolean isSolid(BlockPos pos) {
        return !mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty();
    }

    // ---------------------------------------------------------------- positions

    private List<BlockPos> getPlacementPositions() {
        List<BlockPos> positions = new ArrayList<>();

        AABB bounds = getBounds(target);
        BlockPos base = BlockPos.containing(getBottomCenter(bounds));

        if (legs.get()) {
            if (bounds.minY - base.getY() <= 0.5) {
                positions.add(base.below());
                positions.add(base);
            }
        }

        if (head.get()) {
            positions.add(base.above());
        }

        positions.removeIf(pos -> {
            if (isOccupied(pos)) return true;
            if (!mc.level.getFluidState(pos).isEmpty()) return true;
            return !isSafeForSelf(pos);
        });

        return positions;
    }

    private boolean isOccupied(BlockPos pos) {
        // Not replaceable, or can't be placed because of entity collisions
        return !BlockUtils.canPlace(pos, false);
    }

    private boolean isSafeForSelf(BlockPos pos) {
        if (!selfSafety.get()) return true;

        AABB placeBox = new AABB(pos);
        if (mc.player.getBoundingBox().intersects(placeBox)) return false;

        if (extrapolation.get()) {
            for (int t = getPredictionTicks(); t >= 0; t--) {
                if (predictBounds(mc.player, t).intersects(placeBox)) return false;
            }
        }

        return true;
    }

    // ---------------------------------------------------------------- prediction

    private AABB getBounds(Player player) {
        return extrapolation.get() ? predictBounds(player, getPredictionTicks()) : player.getBoundingBox();
    }

    private AABB predictBounds(Player player, int predTicks) {
        if (predTicks <= 0) return player.getBoundingBox();
        return MovementPredictionManager.get().getPredictedBoundingBox(player, predTicks - 1);
    }

    // Simple linear prediction from last tick's movement
    private AABB predictBounds(Entity entity, int predTicks) {
        double dx = entity.getX() - entity.xo;
        double dy = entity.getY() - entity.yo;
        double dz = entity.getZ() - entity.zo;
        return entity.getBoundingBox().move(dx * predTicks, dy * predTicks, dz * predTicks);
    }

    private int getPredictionTicks() {
        int t = ticks.get();
        if (t > 0) return t;

        // Auto: ping in ticks, clamped
        var info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(mc.player.getUUID()) : null;
        int latency = info != null ? info.getLatency() : 0;
        return Math.max(0, Math.min(8, Math.round(latency / 50f)));
    }

    private static Vec3 getBottomCenter(AABB box) {
        return new Vec3((box.minX + box.maxX) / 2.0, box.minY, (box.minZ + box.maxZ) / 2.0);
    }
}
