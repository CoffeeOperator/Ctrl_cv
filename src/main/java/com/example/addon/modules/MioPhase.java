package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.painting.Painting;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public class MioPhase extends Module {
    public enum Mode { Pearl, Clip }
    public enum Attack { None, Entities, Blocks, Both }

    private static final int[][] NEIGHBORS = {{1,0},{0,1},{-1,0},{0,-1},{1,1},{-1,-1},{-1,1},{1,-1}};
    private static final double[][] CORNERS = {{0,0},{0,1},{1,0},{1,1}};

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Mode> mode = sg.add(new EnumSetting.Builder<Mode>().name("mode").defaultValue(Mode.Pearl).build());
    private final Setting<Boolean> auto = sg.add(new BoolSetting.Builder().name("auto").defaultValue(false).visible(() -> mode.get() == Mode.Clip).build());
    private final Setting<Double> delay = sg.add(new DoubleSetting.Builder().name("delay").defaultValue(1).min(0).sliderMax(3).visible(() -> mode.get() == Mode.Clip && auto.get()).build());
    private final Setting<Attack> attack = sg.add(new EnumSetting.Builder<Attack>().name("attack").defaultValue(Attack.Both).visible(() -> mode.get() == Mode.Pearl).build());
    private final Setting<Boolean> dynamic = pearlBool("dynamic", false);
    private final Setting<Boolean> always = pearlBool("always", false);
    private final Setting<Boolean> inBlocks = pearlBool("in-blocks", true);
    private final Setting<Boolean> inCrawl = pearlBool("in-crawl", true);
    private final Setting<Boolean> avoid = pearlBool("avoid", false);
    private final Setting<Boolean> place = pearlBool("place", false);
    private final Setting<Boolean> await = pearlBool("await", true);
    private final Setting<Boolean> flatten = pearlBool("flatten", true);
    private final Setting<Boolean> webOwn = pearlBool("web-own-hole", true);
    private final Setting<Boolean> webTarget = pearlBool("web-target-corner", true);

    private long pearlTime, clipTime;
    private int grounded;

    public MioPhase() {
        super(AddonTemplate.CATEGORY, "phase +", "Phases you into blocks.");
    }

    private Setting<Boolean> pearlBool(String name, boolean def) {
        return sg.add(new BoolSetting.Builder().name(name).defaultValue(def).visible(() -> mode.get() == Mode.Pearl).build());
    }

    @Override
    public String getInfoString() {
        return mode.get() == Mode.Clip && auto.get() ? "Auto" : mode.get().name();
    }

    @Override
    public void onActivate() {
        pearlTime = 0;
        if (mode.get() == Mode.Clip && !auto.get()) {
            clip(mc.player.getYRot());
            toggle();
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        grounded = mc.player.onGround() ? grounded + 1 : 0;

        if (mode.get() == Mode.Pearl) {
            pearl();
        } else if (auto.get()) {
            Float dir = moveYaw();
            if (dir != null && mc.player.horizontalCollision && grounded >= 5
                && System.currentTimeMillis() - clipTime >= delay.get() * 1000) {
                clip(dir);
                clipTime = System.currentTimeMillis();
            }
        }
    }

    private void pearl() {
        var p = mc.player;
        if (always.get() && !(p.horizontalCollision && p.onGround())) return;
        if (crawlBlocked()) return;

        boolean offhand = p.getOffhandItem().is(Items.ENDER_PEARL);
        FindItemResult hotbar = InvUtils.findInHotbar(Items.ENDER_PEARL);
        if (!offhand && !hotbar.found()) { toggle(); return; }

        float[] rot = rotation();
        BlockPos feet = p.blockPosition();
        Block block = mc.level.getBlockState(feet).getBlock();
        boolean low = block == Blocks.LADDER || block instanceof CarpetBlock || singleSnow(feet);
        if (low) rot[1] = 80f;

        BlockPos fwd = forward(rot[0]);
        boolean supportOk = (BlockUtils.canPlace(fwd, true) || occupied(fwd))
            && p.getBoundingBox().intersects(new AABB(fwd).inflate(0.08));
        if (place.get() && await.get() && !supportOk) return;

        boolean fail = (mc.level.getBlockState(feet).blocksMotion() && !low && !inBlocks.get())
            || p.getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL));

        if (!fail && p.isVisuallyCrawling() && !p.onGround() && p.getDeltaMovement().y > 0 && !inCrawl.get()) return;

        if (!fail) {
            long wait = (long) (1000 / (TickRate.INSTANCE.getTickRate() / 20f));
            if (System.currentTimeMillis() - pearlTime < wait) return;

            if (attack.get() != Attack.None) clearObstacles(feet);
            if (place.get()) placeObsidian(fwd);
            placeWebs(rot[0], feet);

            sendPosRot(rot[0], rot[1]);
            InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (!offhand) InvUtils.swap(hotbar.slot(), true);
            float oy = p.getYRot(), op = p.getXRot();
            p.setYRot(rot[0]);
            p.setXRot(rot[1]);
            mc.gameMode.useItem(p, hand);
            p.setYRot(oy);
            p.setXRot(op);
            p.swing(hand);
            if (!offhand) InvUtils.swapBack();
            sendPosRot(rot[0], rot[1]);

            pearlTime = System.currentTimeMillis();
        }
        if (!always.get()) toggle();
    }

    private void placeObsidian(BlockPos fwd) {
        FindItemResult obi = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!obi.found() || !mc.player.onGround()) return;
        List<BlockPos> list = new ArrayList<>();
        if (flatten.get()) list.add(fwd.below());
        if (flatten.get() || occupied(fwd.below())) list.add(fwd);
        for (BlockPos pos : list) if (BlockUtils.canPlace(pos, true)) BlockUtils.place(pos, obi, false, 50, true, true);
    }

    private void placeWebs(float yaw, BlockPos feet) {
        FindItemResult web = InvUtils.findInHotbar(Items.COBWEB);
        if (!web.found()) return;
        if (webTarget.get()) webOnFloor(web, facingCorner(yaw, feet));
        if (webOwn.get()) webOnFloor(web, feet);
    }

    private void webOnFloor(FindItemResult web, BlockPos pos) {
        if (!mc.level.getBlockState(pos).canBeReplaced()) return;
        BlockPos floor = pos.below();
        if (mc.level.getBlockState(floor).canBeReplaced()) {
            if (BlockUtils.canPlace(pos, false)) BlockUtils.place(pos, web, false, 50, true, false);
            return;
        }
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false);
        InvUtils.swap(web.slot(), true);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        mc.player.swing(InteractionHand.MAIN_HAND);
        InvUtils.swapBack();
    }

    private BlockPos facingCorner(float yaw, BlockPos feet) {
        double r = Math.toRadians(yaw), dx = -Math.sin(r), dz = Math.cos(r);
        int sx = Math.abs(dx) > 0.38 ? (int) Math.signum(dx) : 0;
        int sz = Math.abs(dz) > 0.38 ? (int) Math.signum(dz) : 0;
        return feet.offset(sx, 0, sz);
    }

    private void clearObstacles(BlockPos feet) {
        var p = mc.player;
        Attack a = attack.get();
        if (a == Attack.Entities || a == Attack.Both) {
            AABB box = p.getBoundingBox().setMaxY(p.getY() + 1.1);
            for (Entity e : mc.level.getEntities((Entity) null, box, x -> x instanceof EndCrystal || x instanceof ItemFrame || x instanceof Painting)) {
                int hits = e instanceof ItemFrame f && !f.getItem().isEmpty() ? 2 : 1;
                for (int i = 0; i < hits; i++) mc.gameMode.attack(p, e);
                p.swing(InteractionHand.MAIN_HAND);
            }
        }
        if (a == Attack.Blocks || a == Attack.Both) {
            BlockState s = mc.level.getBlockState(feet);
            if (!s.getCollisionShape(mc.level, feet).isEmpty() && s.getDestroyProgress(p, mc.level, feet) >= 1f) {
                mc.gameMode.startDestroyBlock(feet, Direction.UP);
                mc.gameMode.continueDestroyBlock(feet, Direction.UP);
            }
        }
    }

    private float[] rotation() {
        var p = mc.player;
        AABB b = p.getBoundingBox().inflate(0.2, 0, 0.2);
        double cx = (Math.floor(b.minX) + Math.ceil(b.maxX)) / 2, cz = (Math.floor(b.minZ) + Math.ceil(b.maxZ)) / 2;
        double dx = Math.floor(p.getX()) + 0.5 - cx, dz = Math.floor(p.getZ()) + 0.5 - cz;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)) + 180f;
        float pitch = defaultPitch();

        Vec3 target = dynamicTarget();
        if (target != null) {
            Vec3 eye = p.getEyePosition();
            double tx = target.x - eye.x, ty = target.y - eye.y, tz = target.z - eye.z;
            yaw = (float) Math.toDegrees(Math.atan2(-tx, tz));
            if (pitch == 81f) {
                if (p.isVisuallyCrawling()) pitch = -10f;
                else {
                    pitch = (float) -Math.toDegrees(Math.atan2(ty, Math.hypot(tx, tz)));
                    if (p.getBoundingBox().inflate(0.3).contains(target)) pitch = Math.min(pitch + 10f, 81f);
                }
            }
        }
        return new float[]{Mth.wrapDegrees(yaw), pitch};
    }

    private float defaultPitch() {
        var p = mc.player;
        if (p.isFallFlying() && !mc.level.noCollision(p, p.getBoundingBox())) return p.getXRot();
        float pitch = 81f;
        if (p.isVisuallyCrawling() && !inCrawl.get()) pitch = -10f;
        if (avoid.get() && p.getY() <= mc.level.getMinY() + 1.5) pitch = 75f;
        return pitch;
    }

    private Vec3 dynamicTarget() {
        if (!dynamic.get() || !mc.player.onGround()) return null;
        Float dir = moveYaw();
        Vec3 proj = mc.player.position();
        if (dir != null) {
            double r = Math.toRadians(dir);
            proj = proj.add(-Math.sin(r) * 0.4, 0, Math.cos(r) * 0.4);
        }
        Vec3 from = proj;
        BlockPos base = mc.player.blockPosition();
        return Arrays.stream(NEIGHBORS)
            .map(o -> base.offset(o[0], 0, o[1]))
            .filter(pos -> !mc.level.getBlockState(pos).canBeReplaced())
            .flatMap(pos -> Arrays.stream(CORNERS).map(c -> new Vec3(pos.getX() + c[0], pos.getY(), pos.getZ() + c[1])))
            .min(Comparator.comparingDouble(from::distanceTo))
            .orElse(null);
    }

    private Float moveYaw() {
        Input in = mc.player.input.keyPresses;
        int f = (in.forward() ? 1 : 0) - (in.backward() ? 1 : 0);
        int s = (in.left() ? 1 : 0) - (in.right() ? 1 : 0);
        if (f == 0 && s == 0) return null;
        return mc.player.getYRot() - (float) Math.toDegrees(Math.atan2(s, f));
    }

    private boolean crawlBlocked() {
        if (inCrawl.get()) return false;
        double fy = mc.player.getY() - Math.floor(mc.player.getY());
        if (!mc.player.onGround() && fy < 0.39) return false;
        return mc.player.isVisuallyCrawling();
    }

    private BlockPos forward(float yaw) {
        double r = Math.toRadians(yaw);
        return BlockPos.containing(mc.player.position().add(-Math.sin(r) * 0.75, 0, Math.cos(r) * 0.75));
    }

    private boolean occupied(BlockPos pos) {
        return !mc.level.getBlockState(pos).canBeReplaced();
    }

    private boolean singleSnow(BlockPos pos) {
        BlockState s = mc.level.getBlockState(pos);
        return s.is(Blocks.SNOW) && s.getValue(SnowLayerBlock.LAYERS) == 1;
    }

    private void clip(float yaw) {
        var p = mc.player;
        double r = Math.toRadians(yaw), dx = -Math.sin(r) * 1e-8, dz = Math.cos(r) * 1e-8;
        p.setPos(p.getX() + dx, p.getY(), p.getZ() + dz);
        mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(p.getX() + dx, p.getY(), p.getZ() + dz, true, p.horizontalCollision));
    }

    private void sendPosRot(float yaw, float pitch) {
        var p = mc.player;
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(p.getX(), p.getY(), p.getZ(), yaw, pitch, p.onGround(), p.horizontalCollision));
    }

}
