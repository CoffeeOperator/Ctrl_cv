package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.entity.player.SendMovementPacketsEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.world.Timer;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.List;

public class SmarterStepPlus extends Module {
    public enum Mode { Vanilla, Normal }

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Mode> mode = sg.add(new EnumSetting.Builder<Mode>()
        .name("mode").defaultValue(Mode.Normal).build());

    private final Setting<Double> height = sg.add(new DoubleSetting.Builder()
        .name("height").defaultValue(2.0).min(1).sliderMax(4).build());

    private final Setting<List<Module>> pauseModules = sg.add(new ModuleListSetting.Builder()
        .name("pause-modules").description("Step is off while any of these are active.").build());

    private final Setting<Boolean> pauseInHole = sg.add(new BoolSetting.Builder()
        .name("pause-in-hole").defaultValue(true).build());

    private final Setting<Boolean> useTimer = sg.add(new BoolSetting.Builder()
        .name("use-timer").defaultValue(true).visible(() -> mode.get() == Mode.Normal).build());

    private final Setting<Double> timerSpeed = sg.add(new DoubleSetting.Builder()
        .name("timer-speed").defaultValue(0.3).min(0.01).sliderMax(1)
        .visible(() -> mode.get() == Mode.Normal && useTimer.get()).build());

    private double prevY;
    private boolean prevGround, timing;
    private double defaultHeight = 0.6;

    public SmarterStepPlus() {
        super(AddonTemplate.CATEGORY, "smarter-step-plus", "Step that pauses in holes and while surround modules run.");
    }

    @Override
    public void onActivate() {
        AttributeInstance a = mc.player.getAttribute(Attributes.STEP_HEIGHT);
        if (a != null) defaultHeight = a.getBaseValue();
    }

    @Override
    public void onDeactivate() {
        setStep(defaultHeight);
        releaseTimer();
    }

    @EventHandler
    private void onPreTick(TickEvent.Pre event) {
        releaseTimer();
        prevY = mc.player.getY();
        prevGround = mc.player.onGround();
        setStep(isPaused() ? defaultHeight : height.get());
    }

    @EventHandler
    private void onSendMovement(SendMovementPacketsEvent.Pre event) {
        if (mode.get() != Mode.Normal || isPaused() || !prevGround) return;

        double d = mc.player.getY() - prevY;
        if (d <= 0.6 || d > height.get()) return;

        double[] offsets;
        if (d <= 1.0) offsets = new double[]{0.42 * d, 0.75 * d};
        else if (d <= 1.5) offsets = new double[]{0.42, 0.75, 1.0, 1.16, 1.23, 1.2};
        else offsets = new double[]{0.42, 0.78, 0.63, 0.51, 0.9, 1.21, 1.45, 1.43};

        if (useTimer.get()) {
            Modules.get().get(Timer.class).setOverride(timerSpeed.get().floatValue());
            timing = true;
        }

        for (double o : offsets) {
            mc.player.connection.send(new ServerboundMovePlayerPacket.Pos(
                mc.player.getX(), prevY + o, mc.player.getZ(), false, mc.player.horizontalCollision));
        }
    }

    private boolean isPaused() {
        for (Module m : pauseModules.get()) if (m.isActive()) return true;
        return pauseInHole.get() && inHole();
    }

    private boolean inHole() {
        BlockPos p = mc.player.blockPosition();
        for (Direction d : Direction.Plane.HORIZONTAL) if (!solid(p.relative(d))) return false;
        return solid(p.below());
    }

    private boolean solid(BlockPos pos) {
        return !mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty();
    }

    private void setStep(double v) {
        AttributeInstance a = mc.player.getAttribute(Attributes.STEP_HEIGHT);
        if (a != null && a.getBaseValue() != v) a.setBaseValue(v);
    }

    private void releaseTimer() {
        if (!timing) return;
        Modules.get().get(Timer.class).setOverride(Timer.OFF);
        timing = false;
    }
}
