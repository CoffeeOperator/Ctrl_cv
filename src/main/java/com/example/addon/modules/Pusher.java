package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import com.example.addon.util.HoleUtils;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class Pusher extends Module {
    private static final List<Block> EXCLUDED_HEAD = List.of(Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN, Blocks.REINFORCED_DEEPSLATE, Blocks.RESPAWN_ANCHOR);

    private final SettingGroup sg = settings.getDefaultGroup();
    private final SettingGroup sgTarget = settings.createGroup("Targeting");
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder().name("range").defaultValue(5).range(1, 6).sliderMax(6).build());
    private final Setting<Integer> delay = sg.add(new IntSetting.Builder().name("delay").defaultValue(200).range(0, 500).sliderMax(500).build());
    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder().name("rotate").defaultValue(false).build());
    private final Setting<Integer> rotationPriority = sg.add(new IntSetting.Builder().name("rotation-priority").defaultValue(50).range(0, 100).sliderMax(100).build());
    private final Setting<Boolean> raytrace = sg.add(new BoolSetting.Builder().name("raytrace").defaultValue(false).build());
    private final Setting<Boolean> autoDisable = sg.add(new BoolSetting.Builder().name("auto-disable").defaultValue(false).build());
    private final Setting<Boolean> ignoreNaked = sgTarget.add(new BoolSetting.Builder().name("ignore-naked").defaultValue(false).build());
    private final Setting<Boolean> onlySafe = sgTarget.add(new BoolSetting.Builder().name("only-safe").defaultValue(false).build());
    private final Setting<Boolean> onlyHole = sgTarget.add(new BoolSetting.Builder().name("only-hole").defaultValue(false).build());
    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder().name("render").defaultValue(true).build());
    private final Setting<ShapeMode> shape = sgRender.add(new EnumSetting.Builder<ShapeMode>().name("shape-mode").defaultValue(ShapeMode.Both).build());
    private final Setting<SettingColor> fill = sgRender.add(new ColorSetting.Builder().name("fill").defaultValue(new SettingColor(255, 0, 80, 40)).build());
    private final Setting<SettingColor> line = sgRender.add(new ColorSetting.Builder().name("outline").defaultValue(new SettingColor(255, 0, 80, 200)).build());

    private record PistonPlacement(Direction support, BlockPos pos, Vec3 point, Direction look) {}
    private record PowerPlacement(Direction support, BlockPos pos) {}

    private final Map<BlockPos, Long> boxes = new HashMap<>();
    private Player target;
    private boolean powerFound;
    private boolean pending;
    private long lastAction;

    public Pusher() {
        super(AddonTemplate.CATEGORY, "pusher", "Pushes your enemies out of their holes.");
    }

    @Override public void onActivate() { pending = false; }
    @Override public String getInfoString() { return target == null ? null : target.getGameProfile().name(); }

    private static Vec3 ctr(BlockPos p) { return Vec3.atCenterOf(p); }

    @EventHandler
    private void onTick(TickEvent.Pre e) {
        pending = false;
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        long now = System.currentTimeMillis();
        boxes.values().removeIf(t -> t < now);

        target = selectTarget();
        if (target == null) return;

        if (autoDisable.get() && BlockPos.betweenClosedStream(target.getBoundingBox()).anyMatch(p -> {
            BlockState s = mc.level.getBlockState(p);
            return s.is(Blocks.PISTON_HEAD) || s.is(Blocks.PISTON);
        })) { toggle(); return; }

        if (now - lastAction >= delay.get()) pending = true;
    }

    /** Placing happens here so the RotationManager can send the rotation before the placement packets. */
    @EventHandler
    private void onRotationRequest(RotationRequestEvent e) {
        if (!pending) return;
        pending = false;
        if (mc.level == null || mc.player == null || mc.gameMode == null || target == null) return;

        powerFound = false;
        lastAction = System.currentTimeMillis();
        placePower();
        placePiston();
    }

    @EventHandler
    private void onRender(Render3DEvent e) {
        if (!render.get()) return;
        for (BlockPos p : boxes.keySet()) e.renderer.box(p, fill.get(), line.get(), shape.get(), 0);
    }

    private void placePower() {
        boolean torch = false;
        FindItemResult res = InvUtils.findInHotbar(Items.REDSTONE_BLOCK);
        if (!res.found()) { res = InvUtils.findInHotbar(Items.REDSTONE_TORCH); torch = true; }
        if (!res.found()) return;

        PowerPlacement placement = null;
        BlockPos head = target.blockPosition().above();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos pp = head.relative(d);
            if (mc.level.getBlockState(pp).getBlock() instanceof PistonBaseBlock && !isInvalidPiston(pp, d))
                placement = evalPower(torch, pp);
        }
        if (placement == null) return;
        powerFound = true;

        BlockPos sup = placement.pos.relative(placement.support);
        Vec3 point = ctr(sup).relative(placement.support.getOpposite(), 0.5);
        BlockHitResult hit = new BlockHitResult(point, placement.support.getOpposite(), sup, false);
        float[] rot = rotate.get() ? RotationManager.getRotationsToPosition(point) : null;
        if (use(res, hit, rot)) box(placement.pos);
        else lastAction = 0; // rotation was rejected, retry next tick
    }

    private void placePiston() {
        if (powerFound) return;
        FindItemResult res = InvUtils.findInHotbar(s -> s.is(Items.PISTON) || s.is(Items.STICKY_PISTON));
        if (!res.found()) return;

        PistonPlacement placement = null;
        BlockPos head = target.blockPosition().above();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos pp = head.relative(d);
            if (isInvalidPiston(pp, d)) continue;
            BlockState s = mc.level.getBlockState(pp);
            if (s.getBlock() instanceof PistonBaseBlock && s.getValue(DirectionalBlock.FACING) == d.getOpposite()) { placement = null; break; }
            if (canPlaceAt(pp)) {
                PistonPlacement c = evalPiston(pp, d);
                if (c != null) placement = c;
            }
        }
        if (placement == null) return;

        BlockPos sup = placement.pos.relative(placement.support);
        BlockHitResult hit = new BlockHitResult(placement.point, placement.support.getOpposite(), sup, false);
        float[] rot = rotate.get() ? RotationManager.getRotationsToPosition(placement.point)
            : new float[]{placement.look.toYRot(), 0f};
        if (use(res, hit, rot)) box(placement.pos);
        else lastAction = 0; // rotation was rejected, retry next tick
    }

    /** Returns false if the rotation was rejected (nothing was placed). */
    private boolean use(FindItemResult res, BlockHitResult hit, float[] rot) {
        if (rot != null) {
            RotationManager rm = RotationManager.get();
            if (rm == null || !rm.requestRotation(rot, rotationPriority.get())) return false;
        }

        if (res.isOffhand()) {
            mc.gameMode.useItemOn(mc.player, InteractionHand.OFF_HAND, hit);
            mc.player.swing(InteractionHand.OFF_HAND);
        } else {
            InvUtils.swap(res.slot(), true);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
            mc.player.swing(InteractionHand.MAIN_HAND);
            InvUtils.swapBack();
        }
        return true;
    }

    private PistonPlacement evalPiston(BlockPos pos, Direction dir) {
        Vec3 eyes = mc.player.getEyePosition();
        for (Direction d : Direction.values()) {
            BlockPos sup = pos.relative(d);
            if (!occupied(sup)) continue;
            if (raytrace.get() && !canSee(sup)) continue;
            Vec3 center = ctr(sup).relative(d.getOpposite(), 0.5);
            if (center.distanceTo(eyes) > range.get() + 1) continue;
            if (!rotate.get()) return new PistonPlacement(d, pos, center, dir);
            for (double ox = -0.375; ox <= 0.375; ox += 0.25) {
                for (double oy = -0.375; oy <= 0.375; oy += 0.25) {
                    Vec3 s = switch (d.getOpposite().getAxis()) {
                        case X -> center.add(0, ox, oy);
                        case Y -> center.add(ox, 0, oy);
                        case Z -> center.add(ox, oy, 0);
                    };
                    float[] angles = RotationManager.getRotationsToPosition(s);
                    if (lookDir(angles[0], angles[1]) == dir) return new PistonPlacement(d, pos, s, dir);
                }
            }
        }
        return null;
    }

    private Direction lookDir(double yaw, double pitch) {
        float yr = (float) (yaw * Math.PI / 180), pr = (float) (pitch * Math.PI / 180);
        return Direction.getApproximateNearest(-Mth.sin(yr) * Mth.cos(pr), -Mth.sin(pr), Mth.cos(yr) * Mth.cos(pr));
    }

    private boolean canSee(BlockPos sup) {
        BlockHitResult r = mc.level.clip(new ClipContext(mc.player.getEyePosition(), ctr(sup), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        return r.getType() == HitResult.Type.BLOCK && r.getBlockPos().equals(sup);
    }

    private PowerPlacement evalPower(boolean torch, BlockPos piston) {
        PowerPlacement placement = null;
        for (Direction d : Direction.values()) {
            BlockPos pos = piston.relative(d);
            if (mc.level.getBlockState(pos).is(Blocks.REDSTONE_BLOCK)) return null;
            if (!canPlaceAt(pos)) continue;
            Direction sd = supportDir(torch, pos, piston);
            if (sd != null) placement = new PowerPlacement(sd, pos);
        }
        return placement;
    }

    private Direction supportDir(boolean torch, BlockPos pos, BlockPos piston) {
        for (Direction d : Direction.values()) {
            BlockPos adj = pos.relative(d);
            if (adj.equals(piston) || !occupied(adj)) continue;
            if (torch && d == Direction.UP) continue;
            return d;
        }
        return null;
    }

    private boolean isInvalidPiston(BlockPos pos, Direction dir) {
        if (mc.player.getEyePosition().distanceTo(ctr(pos)) > range.get()) return true;
        BlockPos dest = pos.relative(dir.getOpposite(), 2);
        if (surroundCount(target) > 2 && replaceable(dest.below())) return true;
        return !replaceable(dest);
    }

    private int surroundCount(Player p) {
        int n = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) if (occupied(p.blockPosition().relative(d))) n++;
        return n;
    }

    private Player selectTarget() {
        Player best = null;
        float bestDiff = Float.MAX_VALUE;
        for (Player p : mc.level.players()) {
            if (p == mc.player || !p.isAlive() || p.getBoundingBox().getYsize() <= 1.0 || !p.onGround()) continue;
            if (mc.player.distanceTo(p) > range.get() || Friends.get().isFriend(p)) continue;
            if (ignoreNaked.get() && !hasArmor(p)) continue;
            if (!isValidTarget(p)) continue;
            float diff = Mth.degreesDifferenceAbs(mc.player.getYRot(), RotationManager.getRotationsToPosition(p.position())[0]);
            if (diff < bestDiff) { best = p; bestDiff = diff; }
        }
        return best;
    }

    private boolean isValidTarget(Player p) {
        BlockPos pos = p.blockPosition();
        BlockState head = mc.level.getBlockState(pos.above());
        if (EXCLUDED_HEAD.contains(head.getBlock())) return false;
        if (head.getDestroySpeed(mc.level, pos.above()) == -1.0f) return false;
        if (occupied(pos.above(2))) return false;
        boolean hole = HoleUtils.inHole(pos);
        if (onlyHole.get() && !hole) return false;
        if (onlySafe.get() && !hole && mc.level.getBlockState(pos).getBlock().getExplosionResistance() < 600f) return false;
        return surroundCount(p) <= 6;
    }

    private boolean hasArmor(Player p) {
        return !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty() || !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            || !p.getItemBySlot(EquipmentSlot.LEGS).isEmpty() || !p.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private boolean canPlaceAt(BlockPos p) {
        if (!replaceable(p)) return false;
        return mc.level.getEntities((net.minecraft.world.entity.Entity) null, new net.minecraft.world.phys.AABB(p),
            en -> !en.isSpectator() && !(en instanceof net.minecraft.world.entity.item.ItemEntity)
                && !(en instanceof net.minecraft.world.entity.boss.enderdragon.EndCrystal)).isEmpty();
    }

    private boolean replaceable(BlockPos p) { return mc.level.getBlockState(p).canBeReplaced(); }
    private boolean occupied(BlockPos p) { BlockState s = mc.level.getBlockState(p); return !s.isAir() && !s.canBeReplaced(); }
    private void box(BlockPos p) { boxes.put(p.immutable(), System.currentTimeMillis() + 700); }
}
