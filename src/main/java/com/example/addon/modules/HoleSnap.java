// File: HoleSnap.java (src/main/java/com/example/addon/modules/) — replace the entire file
package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.world.Timer;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

public class HoleSnap extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder().name("range").defaultValue(2.0).min(0.1).sliderMax(5).build());
    private final Setting<Double> height = sg.add(new DoubleSetting.Builder().name("height").defaultValue(3.0).min(1).sliderMax(6).build());
    private final Setting<Double> speed = sg.add(new DoubleSetting.Builder().name("speed").defaultValue(1.0).min(0.5).sliderMax(3).build());
    private final Setting<Double> minPitch = sg.add(new DoubleSetting.Builder().name("min-pitch").description("0 = ignore.").defaultValue(0).min(0).sliderMax(90).build());
    private final Setting<Boolean> autoDisable = sg.add(new BoolSetting.Builder().name("auto-disable").defaultValue(true).build());
    private final Setting<Boolean> shift = sg.add(new BoolSetting.Builder().name("shift").defaultValue(false).build());
    private final Setting<Integer> factor = sg.add(new IntSetting.Builder().name("factor").defaultValue(2).range(1, 6).visible(shift::get).build());
    private final Setting<Integer> charge = sg.add(new IntSetting.Builder().name("charge").defaultValue(3).range(1, 16).visible(shift::get).build());

    private int chargeTicks;
    private boolean shifting;

    public HoleSnap() {
        super(AddonTemplate.CATEGORY, "hole-snap", "Pushes you into holes as you go past them.");
    }

    @Override
    public void onDeactivate() {
        chargeTicks = 0;
        shifting = false;
        Modules.get().get(Timer.class).setOverride(Timer.OFF);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        Timer timer = Modules.get().get(Timer.class);
        boolean moving = mc.player.position().distanceToSqr(mc.player.xo, mc.player.yo, mc.player.zo) > 0;

        if (shift.get() && moving && mc.player.onGround() && chargeTicks > 0 && findHole() != null) {
            shifting = true;
            chargeTicks--;
            timer.setOverride(factor.get());
        } else {
            if (shifting) timer.setOverride(Timer.OFF);
            shifting = false;
            if (!moving || !shift.get()) chargeTicks = Math.min(charge.get(), chargeTicks + 1);
        }
    }

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (mc.player == null || mc.level == null || event.type != MoverType.SELF || mc.player.isPassenger()) return;
        if (minPitch.get() > 0 && mc.player.getXRot() < minPitch.get()) return;

        Vec3 target = findHole();
        if (target == null) return;

        Vec3 pos = mc.player.position();
        double dx = target.x - pos.x, dz = target.z - pos.z;
        double dist = Math.hypot(dx, dz);

        if (dist < 0.05) {
            if (mc.player.getY() - target.y < 0.1) {
                if (autoDisable.get()) toggle();
                return;
            }
            event.movement = new Vec3(0, event.movement.y, 0);
            return;
        }

        double step = Math.min(0.2873 * speed.get(), dist);
        event.movement = new Vec3(dx / dist * step, event.movement.y, dz / dist * step);
    }

    private Vec3 findHole() {
        BlockPos base = mc.player.blockPosition();
        int r = (int) Math.ceil(range.get()), h = (int) Math.ceil(height.get());
        Vec3 pos = mc.player.position();
        Vec3 best = null;
        double bestDist = Double.MAX_VALUE;

        for (int x = -r; x <= r; x++) for (int y = -h; y <= 0; y++) for (int z = -r; z <= r; z++) {
            BlockPos p = base.offset(x, y, z);
            if (!isHole(p)) continue;

            Vec3 c = new Vec3(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            double d = Math.hypot(c.x - pos.x, c.z - pos.z);
            if (d > range.get() || pos.y - c.y > height.get() || d >= bestDist) continue;
            bestDist = d;
            best = c;
        }
        return best;
    }

    private boolean isHole(BlockPos p) {
        if (!clear(p) || !clear(p.above())) return false;
        return safe(p.below()) && safe(p.north()) && safe(p.south()) && safe(p.east()) && safe(p.west());
    }

    private boolean clear(BlockPos p) {
        return mc.level.getBlockState(p).getCollisionShape(mc.level, p).isEmpty();
    }

    private boolean safe(BlockPos p) {
        Block b = mc.level.getBlockState(p).getBlock();
        return b == Blocks.BEDROCK || b == Blocks.OBSIDIAN || b == Blocks.CRYING_OBSIDIAN
            || b == Blocks.NETHERITE_BLOCK || b == Blocks.RESPAWN_ANCHOR || b == Blocks.ENDER_CHEST;
    }
}
