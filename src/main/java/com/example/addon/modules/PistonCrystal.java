package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

public class PistonCrystal extends Module {
    public enum Power { RedstoneBlock, Lever }
    private enum Mode { NONE, ATTACK_ONLY, RUN }

    private final SettingGroup sg = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Integer> delay = sg.add(new IntSetting.Builder().name("delay").defaultValue(500).range(0, 1000).sliderMax(1000).build());
    private final Setting<Double> placeRange = sg.add(new DoubleSetting.Builder().name("place-range").defaultValue(4.5).range(0.1, 6).sliderMax(6).build());
    private final Setting<Double> attackRange = sg.add(new DoubleSetting.Builder().name("attack-range").defaultValue(4).range(0.1, 6).sliderMax(6).build());
    private final Setting<Double> targetRange = sg.add(new DoubleSetting.Builder().name("target-range").defaultValue(10).range(1, 20).sliderMax(20).build());
    private final Setting<Power> power = sg.add(new EnumSetting.Builder<Power>().name("power").defaultValue(Power.RedstoneBlock).build());
    private final Setting<Boolean> airPlace = sg.add(new BoolSetting.Builder().name("air-place").defaultValue(false).build());
    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder().name("rotate").defaultValue(true).build());
    private final Setting<Integer> rotationPriority = sg.add(new IntSetting.Builder().name("rotation-priority").defaultValue(50).range(0, 100).sliderMax(100).visible(rotate::get).build());
    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder().name("render").defaultValue(true).build());
    private final Setting<ShapeMode> shape = sgRender.add(new EnumSetting.Builder<ShapeMode>().name("shape-mode").defaultValue(ShapeMode.Both).build());
    private final Setting<SettingColor> fill = sgRender.add(new ColorSetting.Builder().name("fill").defaultValue(new SettingColor(255, 0, 80, 40)).build());
    private final Setting<SettingColor> line = sgRender.add(new ColorSetting.Builder().name("outline").defaultValue(new SettingColor(255, 0, 80, 200)).build());

    private record Plan(BlockPos crystal, BlockHitResult crystalHit, BlockPos piston, Direction facing, BlockHitResult pistonHit, BlockPos power, BlockHitResult powerHit) {}
    private record Cand(BlockPos pos, Direction outward) {}
    private record Pw(BlockPos pos, BlockHitResult hit) {}

    private final Map<BlockPos, Long> pendingCrystals = new HashMap<>();
    private final Map<BlockPos, Long> boxes = new HashMap<>();
    private Player target;
    private Plan plan;
    private Mode mode = Mode.NONE;
    private boolean rotatedThisTick;
    private boolean pistonPlaced, crystalPlaced, powerPlaced, forceCrystal, wasBlocked;
    private long cycleTime, forcedTime;

    public PistonCrystal() {
        super(AddonTemplate.CATEGORY, "piston-crystal", "Pushes crystals into enemies to explode them.");
    }

    @Override public void onActivate() { reset(); pendingCrystals.clear(); plan = null; target = null; mode = Mode.NONE; }
    @Override public String getInfoString() { return target == null ? null : target.getGameProfile().name(); }

    private static Vec3 ctr(BlockPos p) { return Vec3.atCenterOf(p); }

    private void reset() { pistonPlaced = crystalPlaced = powerPlaced = false; }

    // ------------------------------------------------------------------
    // Rotation helper
    // ------------------------------------------------------------------

    /**
     * Asks the RotationManager for these angles. Returns true if the caller may go ahead with its action
     * (the manager guarantees the rotation goes out before the action's packets). Returns false if it was
     * rejected, or if a different rotation was already used this tick in non-silent mode (only one rotation
     * can be sent per tick there, so the action is retried next tick).
     */
    private boolean rotateFor(float[] angles) {
        RotationManager rm = RotationManager.get();
        if (rm == null) return false;

        if (rotatedThisTick) {
            if (RotationManager.isSilentRotationMode()) {
                rm.flushActions();
            } else {
                var current = rm.getRequest();
                boolean same = current != null && Arrays.equals(current.angles(), angles);
                if (!same) return false;
                return true;
            }
        }

        if (!rm.requestRotation(angles, rotationPriority.get())) return false;
        rotatedThisTick = true;
        return true;
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    @EventHandler
    private void onTick(TickEvent.Pre e) {
        mode = Mode.NONE;
        rotatedThisTick = false;
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        long now = System.currentTimeMillis();
        pendingCrystals.values().removeIf(t -> t < now);
        boxes.values().removeIf(t -> t < now);

        Player next = selectTarget();
        if (next != target) { plan = null; reset(); target = next; }
        if (target == null) return;

        Plan p = findPlan(target);
        if (p == null) {
            if (plan != null && powerPlaced && crystalPlaced && pendingCrystals.containsKey(plan.crystal)) mode = Mode.ATTACK_ONLY;
            else { plan = null; reset(); }
            return;
        }
        plan = p;
        mode = Mode.RUN;
    }

    /** All rotating actions happen here, so the RotationManager can order rotation and packets correctly. */
    @EventHandler
    private void onRotationRequest(RotationRequestEvent e) {
        Mode m = mode;
        mode = Mode.NONE;
        if (m == Mode.NONE || plan == null) return;
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;

        if (m == Mode.ATTACK_ONLY) {
            attack(false);
            return;
        }

        long now = System.currentTimeMillis();
        if (pistonPlaced && crystalPlaced && powerPlaced && now - cycleTime >= delay.get()) {
            if (power.get() != Power.Lever || toggleLever(false)) reset();
        }
        if (isBlocked()) {
            attack(true);
            if (forceCrystal) placeCrystal(true);
            wasBlocked = true;
        } else {
            if (wasBlocked) { reset(); wasBlocked = false; }
            attack(false);
            placePiston();
            placePower();
            placeCrystal(false);
        }
    }

    @EventHandler
    private void onRender(Render3DEvent e) {
        if (!render.get()) return;
        for (BlockPos pos : boxes.keySet()) e.renderer.box(pos, fill.get(), line.get(), shape.get(), 0);
    }

    // ------------------------------------------------------------------
    // Targeting
    // ------------------------------------------------------------------

    private Player selectTarget() {
        Player sel = null;
        double best = targetRange.get();
        for (Player c : mc.level.players()) {
            if (c == mc.player || c.isSpectator() || c.getHealth() <= 0 || Friends.get().isFriend(c) || !hasArmor(c)) continue;
            double d = mc.player.getEyePosition().distanceTo(c.position());
            if (d <= best) { sel = c; best = d; }
        }
        return sel;
    }

    private boolean hasArmor(Player p) {
        return !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty() || !p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            || !p.getItemBySlot(EquipmentSlot.LEGS).isEmpty() || !p.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    private void placePiston() {
        if (pistonPlaced) return;
        if (mc.level.getBlockState(plan.piston).is(Blocks.PISTON)) { pistonPlaced = true; return; }
        float[] rot = (!rotate.get() || airPlace.get()) ? new float[]{Mth.wrapDegrees(plan.facing.toYRot() - 180f), 0f} : null;
        if (placeItem(Items.PISTON, plan.pistonHit, rot)) {
            box(plan.piston);
            pistonPlaced = true;
        }
    }

    private void placePower() {
        if (!pistonPlaced || powerPlaced) return;
        BlockState s = mc.level.getBlockState(plan.power);
        if (power.get() == Power.Lever) {
            if (s.is(Blocks.LEVER)) {
                if (!s.getValue(LeverBlock.POWERED) && !toggleLever(true)) return;
                powerPlaced = true;
                cycleTime = System.currentTimeMillis();
            } else placeItem(Items.LEVER, plan.powerHit, null);
        } else if (s.is(Blocks.REDSTONE_BLOCK)) {
            powerPlaced = true;
            cycleTime = System.currentTimeMillis();
        } else if (placeItem(Items.REDSTONE_BLOCK, plan.powerHit, null)) {
            box(plan.power);
            powerPlaced = true;
            cycleTime = System.currentTimeMillis();
        }
    }

    /** Returns true if the lever is (or already was) in the wanted state / doesn't exist, false if it still needs doing. */
    private boolean toggleLever(boolean wantPowered) {
        if (plan == null) return true;
        BlockState s = mc.level.getBlockState(plan.power);
        if (!s.is(Blocks.LEVER) || s.getValue(LeverBlock.POWERED) == wantPowered) return true;
        BlockHitResult hit = new BlockHitResult(ctr(plan.power), Direction.UP, plan.power, false);
        if (rotate.get() && !rotateFor(RotationManager.getRotationsToPosition(hit.getLocation()))) return false;
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        mc.player.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    private void placeCrystal(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && (!powerPlaced || crystalPlaced) || force && now - forcedTime < 500) return;
        if (hasEntity(new AABB(plan.crystal), this::isOld)) return;
        if (placeItem(Items.END_CRYSTAL, plan.crystalHit, null)) {
            crystalPlaced = true;
            pendingCrystals.put(plan.crystal.immutable(), now + 300);
            if (force) forcedTime = now;
        }
    }

    private void attack(boolean force) {
        if (!force && !powerPlaced) return;
        EndCrystal sel = null;
        double best = attackRange.get();
        AABB cb = crystalBounds(plan.crystal);
        for (Entity en : mc.level.entitiesForRendering()) {
            if (!(en instanceof EndCrystal c)) continue;
            if (!force && c.getX() == plan.crystal.getX() + 0.5 && c.getZ() == plan.crystal.getZ() + 0.5) continue;
            if (!c.getBoundingBox().intersects(cb) && (!force || !c.getBoundingBox().intersects(new AABB(plan.piston)))) continue;
            double d = mc.player.getEyePosition().distanceTo(c.position());
            if (d <= best) { sel = c; best = d; }
        }
        if (sel == null) return;
        if (rotate.get() && !rotateFor(RotationManager.getRotationsToPosition(sel.getBoundingBox().getCenter()))) return;
        mc.gameMode.attack(mc.player, sel);
        mc.player.swing(InteractionHand.MAIN_HAND);
    }

    private boolean placeItem(Item item, BlockHitResult hit, float[] forced) {
        if (hit == null) return false;
        FindItemResult res = InvUtils.findInHotbar(item);
        if (!res.found()) return false;

        float[] angles = forced != null ? forced : rotate.get() ? RotationManager.getRotationsToPosition(hit.getLocation()) : null;
        if (angles != null && !rotateFor(angles)) return false;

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

    // ------------------------------------------------------------------
    // Planning
    // ------------------------------------------------------------------

    private boolean isBlocked() {
        BlockState ps = mc.level.getBlockState(plan.piston);
        boolean blocked = false;
        forceCrystal = false;
        if (!(ps.getBlock() instanceof PistonBaseBlock)) {
            blocked = hasEntity(new AABB(plan.piston), en -> !en.isSpectator() && !(en instanceof ItemEntity));
        } else if (ps.getValue(DirectionalBlock.FACING) != plan.facing
            || ps.getValue(PistonBaseBlock.EXTENDED) && System.currentTimeMillis() - cycleTime >= 300 && powerPlaced) {
            forceCrystal = true;
        }
        if (hasEntity(new AABB(plan.crystal), this::isOld) || crystalPlaced && powerPlaced) blocked = true;
        return blocked || forceCrystal;
    }

    private boolean isOld(Entity en) { return !en.isSpectator() && en.tickCount >= 10; }
    private boolean isPlayer(Entity en) { return !en.isSpectator() && en instanceof Player; }
    private boolean blocksCrystal(Entity en) { return !en.isSpectator() && (en instanceof ItemEntity && en.tickCount > 3 || en instanceof LivingEntity); }
    private AABB crystalBounds(BlockPos p) { return new AABB(p).expandTowards(0, 1, 0); }
    private void box(BlockPos p) { boxes.put(p.immutable(), System.currentTimeMillis() + 700); }

    private boolean hasEntity(AABB bounds, Predicate<Entity> pred) {
        for (Entity en : mc.level.entitiesForRendering()) if (pred.test(en) && en.getBoundingBox().intersects(bounds)) return true;
        return false;
    }

    private boolean replaceable(BlockPos p) { return mc.level.getBlockState(p).canBeReplaced(); }
    private boolean occupied(BlockPos p) { BlockState s = mc.level.getBlockState(p); return !s.isAir() && !s.canBeReplaced(); }

    private Plan findPlan(Player t) {
        for (int h = 0; h < 3; h++) {
            Plan p = findPlan(t, h);
            if (p != null) return p;
        }
        return null;
    }

    private Plan findPlan(Player t, int height) {
        Plan sel = null;
        double score = Double.MAX_VALUE;
        for (Cand c : candidates(t)) {
            BlockPos pos = c.pos.offset(0, height, 0);
            double cs = -mc.player.getEyePosition().distanceTo(ctr(pos));
            if (cs < score) {
                for (int y = 0; y < height; y++)
                    if (!replaceable(pos.relative(c.outward.getOpposite()).above(y + 1))) return null;
                Plan p = buildPlan(pos, c.outward);
                if (p != null) { sel = p; score = cs; }
            }
        }
        return sel;
    }

    private Plan buildPlan(BlockPos cp, Direction outward) {
        BlockState base = mc.level.getBlockState(cp.below());
        if (!(base.is(Blocks.OBSIDIAN) || base.is(Blocks.BEDROCK)) || !replaceable(cp) || hasEntity(crystalBounds(cp), this::blocksCrystal)) return null;
        Vec3 eyes = mc.player.getEyePosition();
        Vec3 ch = ctr(cp.below()).add(0, 0.5, 0);
        if (eyes.distanceTo(ch) > placeRange.get()) return null;
        if (ctr(cp).relative(outward.getOpposite(), 0.02).distanceTo(eyes) > attackRange.get()) return null;
        Direction inward = outward.getOpposite();
        BlockPos bestPos = null;
        BlockHitResult bestHit = null;
        Pw bestPower = null;
        double dist = Double.MAX_VALUE;
        for (BlockPos pos : pistonPositions(cp, outward)) {
            double d = eyes.distanceTo(ctr(pos));
            if (d >= dist) continue;
            if (pos.relative(inward).equals(cp) && occupied(pos.relative(inward, 2))) continue;
            BlockHitResult hit = findHit(pos, rotate.get() ? outward : null, true, (s, dir) -> {
                BlockState st = mc.level.getBlockState(s);
                Block b = st.getBlock();
                return !st.isAir() && !(b instanceof PistonBaseBlock) && !(b instanceof PistonHeadBlock)
                    && !(b instanceof MovingPistonBlock) && !(b instanceof FireBlock);
            });
            if (hit == null) continue;
            Pw pw = power.get() == Power.Lever ? findLever(pos, inward, cp) : findRedstone(pos, inward, cp);
            if (pw != null) { bestPos = pos; bestHit = hit; bestPower = pw; dist = d; }
        }
        if (bestPos == null) return null;
        return new Plan(cp, new BlockHitResult(ch, Direction.UP, cp.below(), false), bestPos, inward, bestHit, bestPower.pos, bestPower.hit);
    }

    private List<BlockPos> pistonPositions(BlockPos cp, Direction outward) {
        List<BlockPos> out = new ArrayList<>();
        int dx = outward.getStepX(), dz = outward.getStepZ();
        int minX = dx == 0 ? -1 : Math.min(0, dx), maxX = dx == 0 ? 1 : Math.max(0, dx);
        int minZ = dz == 0 ? -1 : Math.min(0, dz), maxZ = dz == 0 ? 1 : Math.max(0, dz);
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++)
                for (int y = 0; y <= 1; y++) {
                    if (x == 0 && y == 0 && z == 0) continue;
                    BlockPos pos = cp.offset(x, y, z);
                    if (!angleValid(pos) || !allowsHead(pos.relative(outward.getOpposite())) || hasEntity(new AABB(pos), this::isPlayer)) continue;
                    BlockState s = mc.level.getBlockState(pos);
                    Block b = s.getBlock();
                    if (b instanceof PistonBaseBlock || b instanceof MovingPistonBlock || b instanceof FireBlock || s.canBeReplaced()) out.add(pos);
                }
        return out;
    }

    private Set<Cand> candidates(LivingEntity t) {
        int height = (int) t.getEyeHeight(t.getPose());
        Set<Cand> out = new HashSet<>();
        AABB bb = t.getBoundingBox();
        int y = Mth.floor(bb.minY);
        for (int x = Mth.floor(bb.minX); x <= Mth.floor(bb.maxX); x++)
            for (int z = Mth.floor(bb.minZ); z <= Mth.floor(bb.maxZ); z++) {
                BlockPos occ = new BlockPos(x, y, z);
                if (!replaceable(occ)) continue;
                for (Direction o : Direction.Plane.HORIZONTAL) {
                    BlockPos pos = occ.relative(o);
                    if (!bb.intersects(new AABB(pos))) out.add(new Cand(pos.offset(0, height, 0), o));
                }
            }
        return out;
    }

    private Pw findLever(BlockPos piston, Direction facing, BlockPos cp) {
        Pw sel = null;
        double dist = Double.MAX_VALUE;
        for (Direction dir : Direction.values()) {
            if (dir == facing) continue;
            BlockPos pos = piston.relative(dir);
            if (pos.equals(cp)) continue;
            double d = mc.player.getEyePosition().distanceTo(ctr(pos));
            if (d >= dist) continue;
            BlockState s = mc.level.getBlockState(pos);
            if (!s.canBeReplaced() && !s.is(Blocks.LEVER)) continue;
            BlockHitResult hit = findHit(pos, null, false, (sup, side) -> !sup.equals(piston) && occupied(sup)
                && mc.level.getBlockState(sup).isFaceSturdy(mc.level, sup, side.getOpposite()));
            if (hit != null) { sel = new Pw(pos, hit); dist = d; }
        }
        return sel;
    }

    private Pw findRedstone(BlockPos piston, Direction facing, BlockPos cp) {
        Pw sel = null;
        double dist = Double.MAX_VALUE;
        for (Direction dir : Direction.values()) {
            if (dir == facing) continue;
            BlockPos pos = piston.relative(dir);
            if (pos.equals(cp) || pos.getY() < cp.getY()) continue;
            double d = mc.player.getEyePosition().distanceTo(ctr(pos));
            if (d >= dist) continue;
            BlockState s = mc.level.getBlockState(pos);
            if (!s.canBeReplaced() && !s.is(Blocks.REDSTONE_BLOCK) || hasEntity(new AABB(pos), this::isPlayer)) continue;
            BlockHitResult hit = findHit(pos, null, true, (a, b) -> true);
            if (hit != null) { sel = new Pw(pos, hit); dist = d; }
        }
        return sel;
    }

    private BlockHitResult findHit(BlockPos pos, Direction facing, boolean allowAir, BiPredicate<BlockPos, Direction> pred) {
        if (airPlace.get() && allowAir) return new BlockHitResult(ctr(pos), Direction.UP, pos, false);
        for (Direction dir : Direction.values()) {
            BlockPos sup = pos.relative(dir);
            if (sup.getY() >= mc.level.getMaxY() || !occupied(sup) || pred != null && !pred.test(sup, dir)) continue;
            Vec3 pt = ctr(sup).relative(dir.getOpposite(), 0.5);
            if (pt.distanceTo(mc.player.getEyePosition()) > placeRange.get()) continue;
            if (facing != null) {
                float[] angles = RotationManager.getRotationsToPosition(pt);
                if (Math.abs(angles[1]) > 45 || Direction.fromYRot(angles[0]) != facing) continue;
            }
            return new BlockHitResult(pt, dir.getOpposite(), sup, false);
        }
        return null;
    }

    private boolean angleValid(BlockPos p) {
        Vec3 e = mc.player.getEyePosition();
        double dx = e.x - p.getX() - 0.5, dz = e.z - p.getZ() - 0.5;
        return Math.sqrt(dx * dx + dz * dz) > Math.abs(e.y - p.getY() - 0.5);
    }

    private boolean allowsHead(BlockPos p) {
        Block b = mc.level.getBlockState(p).getBlock();
        return b instanceof AirBlock || b instanceof FireBlock || b instanceof PistonHeadBlock
            || b instanceof MovingPistonBlock || b instanceof RedstoneTorchBlock;
    }
}
