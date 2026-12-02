package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedList;
import java.util.Queue;

public class ChorusPlus extends Module {
    // ───────────── Enums ─────────────
    public enum YawMode {
        Keep,    // keep your current yaw after the teleport
        Invert,  // face away from the destination
        Pos      // face the destination
    }

    public enum TrapMode {
        Loose,   // all 4 sides at feet level are blocked
        Strict   // 4 sides at feet + head level and the block above your head are blocked
    }

    // ───────────── Settings ─────────────
    private final SettingGroup sgControl = settings.createGroup("Chorus Control");
    private final SettingGroup sgEat = settings.createGroup("Auto Eat");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // Control
    private final Setting<Boolean> control = sgControl.add(new BoolSetting.Builder()
        .name("chorus-control")
        .description("Holds the chorus teleport so you pick when to commit it. Sneak to teleport.")
        .defaultValue(true)
        .build());

    private final Setting<YawMode> yawMode = sgControl.add(new EnumSetting.Builder<YawMode>()
        .name("yaw")
        .description("Yaw to use after the teleport is released.")
        .defaultValue(YawMode.Keep)
        .visible(control::get)
        .build());

    private final Setting<Boolean> smart = sgControl.add(new BoolSetting.Builder()
        .name("smart")
        .description("Auto-releases the teleport when no player is near the destination. Holds it (until you sneak) when one is.")
        .defaultValue(true)
        .visible(control::get)
        .build());

    private final Setting<Double> smartRange = sgControl.add(new DoubleSetting.Builder()
        .name("range")
        .description("Release if the destination is at least this far from the nearest player.")
        .defaultValue(4)
        .min(1)
        .sliderMax(10)
        .visible(() -> control.get() && smart.get())
        .build());

    private final Setting<Integer> holdTimeout = sgControl.add(new IntSetting.Builder()
        .name("timeout")
        .description("Safety: ticks to wait for the server teleport before giving up on control.")
        .defaultValue(40)
        .min(10)
        .sliderMax(100)
        .visible(control::get)
        .build());

    // Eating
    private final Setting<Boolean> autoEat = sgEat.add(new BoolSetting.Builder()
        .name("eat-when-trapped")
        .description("Automatically eats a chorus fruit when you are trapped.")
        .defaultValue(true)
        .build());

    private final Setting<TrapMode> trapMode = sgEat.add(new EnumSetting.Builder<TrapMode>()
        .name("trap-detection")
        .description("How enclosed you have to be to count as trapped.")
        .defaultValue(TrapMode.Strict)
        .visible(autoEat::get)
        .build());

    private final Setting<Boolean> requireEnemy = sgEat.add(new BoolSetting.Builder()
        .name("require-enemy")
        .description("Only auto-eat when a player is nearby (smart detection).")
        .defaultValue(true)
        .visible(autoEat::get)
        .build());

    private final Setting<Double> enemyRange = sgEat.add(new DoubleSetting.Builder()
        .name("enemy-range")
        .description("How close a player must be to count as a threat.")
        .defaultValue(8)
        .min(1)
        .sliderMax(20)
        .visible(() -> autoEat.get() && requireEnemy.get())
        .build());

    private final Setting<Integer> trapTicks = sgEat.add(new IntSetting.Builder()
        .name("trapped-ticks")
        .description("How many ticks you must stay trapped before eating (avoids false triggers).")
        .defaultValue(2)
        .min(1)
        .sliderMax(20)
        .visible(autoEat::get)
        .build());

    private final Setting<Integer> eatCooldown = sgEat.add(new IntSetting.Builder()
        .name("cooldown")
        .description("Ticks to wait after an eat attempt before another one.")
        .defaultValue(40)
        .min(0)
        .sliderMax(100)
        .build());

    private final Setting<Keybind> eatBind = sgEat.add(new KeybindSetting.Builder()
        .name("eat-bind")
        .description("Press to eat a chorus fruit right now.")
        .defaultValue(Keybind.none())
        .action(() -> {
            if (isActive()) eatRequested = true;
        })
        .build());

    // Render
    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render")
        .description("Renders a box where the teleport will put you.")
        .defaultValue(true)
        .build());

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .defaultValue(ShapeMode.Both)
        .visible(render::get)
        .build());

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .defaultValue(new SettingColor(170, 90, 255, 40))
        .visible(render::get)
        .build());

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .defaultValue(new SettingColor(170, 90, 255, 255))
        .visible(render::get)
        .build());

    // ───────────── State ─────────────
    private final Queue<Packet<?>> queuedPackets = new LinkedList<>();
    private ClientboundPlayerPositionPacket pendingTeleport;
    private boolean controllingTeleport;
    private Vec3 originPosition;
    private Vec3 lockedEyePosition;
    private int controlTicks;

    private boolean eating;
    private int eatTicks;
    private int trappedFor;
    private int cooldown;
    private boolean eatRequested;
    private boolean beganThisEat;

    public ChorusPlus() {
        super(AddonTemplate.CATEGORY, "chorus-plus",
            "Chorus control (pick when to teleport) plus auto-eating chorus when trapped.");
    }

    // ───────────── Lifecycle ─────────────
    @Override
    public void onActivate() {
        resetControl();
        stopEating();
        trappedFor = 0;
        cooldown = 0;
        eatRequested = false;
    }

    @Override
    public void onDeactivate() {
        if (controllingTeleport) releaseTeleport();
        resetControl();
        stopEating();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        resetControl();
        stopEating();
    }

    private void resetControl() {
        controllingTeleport = false;
        pendingTeleport = null;
        originPosition = null;
        lockedEyePosition = null;
        controlTicks = 0;
        beganThisEat = false;
        queuedPackets.clear();
    }

    // ───────────── Packets ─────────────
    @EventHandler
    private void onSend(PacketEvent.Send event) {
        if (!controllingTeleport || mc.player == null) return;

        if (event.packet instanceof ServerboundAcceptTeleportationPacket
            || event.packet instanceof ServerboundMovePlayerPacket) {
            if (!mc.player.isShiftKeyDown()) {
                queuedPackets.add(event.packet);
                event.cancel();
            }
        }
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (!controllingTeleport) return;
        if (event.packet instanceof ClientboundPlayerPositionPacket packet) {
            pendingTeleport = packet;
        }
    }

    // ───────────── Main tick ─────────────
    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        if (cooldown > 0) cooldown--;

        if (control.get()) detectChorusFinish();
        tickControl();
        tickEating();
    }

    /** Starts control right as a chorus fruit is about to finish being eaten. */
    private void detectChorusFinish() {
        boolean usingChorus = mc.player.isUsingItem()
            && mc.player.getUseItem().is(Items.CHORUS_FRUIT);

        if (!usingChorus) {
            beganThisEat = false;
            return;
        }

        if (mc.player.isShiftKeyDown() || beganThisEat) return;

        if (mc.player.getUseItemRemainingTicks() <= 2) {
            beganThisEat = true;
            if (!controllingTeleport) lockedEyePosition = mc.player.getEyePosition();
            originPosition = mc.player.position();
            pendingTeleport = null;
            controlTicks = 0;
            controllingTeleport = true;
        }
    }

    private void tickControl() {
        if (!controllingTeleport) return;

        controlTicks++;

        // Never got a teleport (chorus failed / eating cancelled): give control back
        if (pendingTeleport == null) {
            if (controlTicks > holdTimeout.get()) releaseTeleport();
            return;
        }

        // Server moved us; keep us visually pinned where we were
        if (originPosition != null) {
            mc.player.setPos(originPosition.x, originPosition.y, originPosition.z);
        }
        mc.player.setDeltaMovement(0, 0, 0);

        Vec3 dest = pendingTeleport.change().position();

        if (smart.get()) {
            Entity target = TargetUtils.getPlayerTarget(16, SortPriority.LowestDistance);
            if (target == null) {
                releaseTeleport();
                return;
            }

            Vec3 destCenter = Vec3.atCenterOf(BlockPos.containing(dest));
            Vec3 targetCenter = target.getBoundingBox().getCenter();
            if (destCenter.distanceTo(targetCenter) >= smartRange.get()) {
                releaseTeleport();
                return;
            }
        }

        // Sneak (or death) commits the teleport
        if (mc.player.isShiftKeyDown() || !mc.player.isAlive()) {
            releaseTeleport();
        }
    }

    private void releaseTeleport() {
        controllingTeleport = false;

        Vec3 dest = pendingTeleport != null ? pendingTeleport.change().position() : null;
        pendingTeleport = null;

        if (dest != null) {
            mc.player.setPos(dest.x, dest.y, dest.z);
        }

        // Flush held packets: keep the teleport confirm and movement at the destination,
        // drop the stale movement packets that were built while we sat at the origin.
        while (!queuedPackets.isEmpty()) {
            Packet<?> packet = queuedPackets.poll();

            if (packet instanceof ServerboundMovePlayerPacket move) {
                if (dest == null || !move.hasPosition()) continue;
                Vec3 pos = new Vec3(move.getX(dest.x), move.getY(dest.y), move.getZ(dest.z));
                if (pos.distanceTo(dest) > 0.5) continue;
            }

            if (mc.getConnection() != null) mc.getConnection().send(packet);
        }

        if (dest != null && lockedEyePosition != null) {
            mc.player.setYRot(resolveYaw(dest, lockedEyePosition));
        }

        originPosition = null;
        controlTicks = 0;
    }

    private float resolveYaw(Vec3 destination, Vec3 eye) {
        if (yawMode.get() == YawMode.Keep) return mc.player.getYRot();

        double dx = destination.x - eye.x;
        double dz = destination.z - eye.z;
        float yaw = (float) Mth.wrapDegrees(Math.toDegrees(Math.atan2(dz, dx)) - 90.0);

        if (yawMode.get() == YawMode.Invert) yaw += 180.0F;
        return yaw;
    }

    // ───────────── Auto eat ─────────────
    private void tickEating() {
        boolean bindPressed = eatRequested;
        eatRequested = false;

        if (eating) {
            eatTicks++;

            boolean finished = eatTicks > 3 && !mc.player.isUsingItem();
            if (finished || eatTicks > 60) {
                stopEating();
                return;
            }

            mc.options.keyUse.setDown(true);
            return;
        }

        // Trap tracking
        if (isTrapped()) trappedFor++;
        else trappedFor = 0;

        if (controllingTeleport || cooldown > 0 || mc.player.isUsingItem()) return;

        boolean shouldEat = bindPressed;

        if (!shouldEat && autoEat.get() && trappedFor >= trapTicks.get()) {
            if (!requireEnemy.get()
                || TargetUtils.getPlayerTarget(enemyRange.get(), SortPriority.LowestDistance) != null) {
                shouldEat = true;
            }
        }

        if (shouldEat) startEating();
    }

    private void startEating() {
        FindItemResult chorus = InvUtils.find(stack -> stack.is(Items.CHORUS_FRUIT), 0, 8);
        boolean offhand = mc.player.getOffhandItem().is(Items.CHORUS_FRUIT);

        if (!offhand && !chorus.found()) return;

        if (!offhand) InvUtils.swap(chorus.slot(), true);

        eating = true;
        eatTicks = 0;
        cooldown = eatCooldown.get();
    }

    private void stopEating() {
        if (!eating) return;
        eating = false;
        eatTicks = 0;
        if (mc.options != null) mc.options.keyUse.setDown(false);
        InvUtils.swapBack();
    }

    private boolean isTrapped() {
        BlockPos feet = mc.player.blockPosition();
        BlockPos head = feet.above();

        for (BlockPos side : new BlockPos[]{feet.north(), feet.south(), feet.east(), feet.west()}) {
            if (!isBlocked(side)) return false;
        }

        if (trapMode.get() == TrapMode.Strict) {
            for (BlockPos side : new BlockPos[]{head.north(), head.south(), head.east(), head.west()}) {
                if (!isBlocked(side)) return false;
            }
            if (!isBlocked(head.above())) return false;
        }

        return true;
    }

    private boolean isBlocked(BlockPos pos) {
        return !mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty();
    }

    // ───────────── Render ─────────────
    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!render.get() || !controllingTeleport || pendingTeleport == null) return;

        Vec3 p = pendingTeleport.change().position();
        AABB box = new AABB(p.x - 0.3, p.y, p.z - 0.3, p.x + 0.3, p.y + 1.8, p.z + 0.3);

        event.renderer.box(box, sideColor.get(), lineColor.get(), shapeMode.get(), 0);
    }

    @Override
    public String getInfoString() {
        if (controllingTeleport) return "Holding";
        if (eating) return "Eating";
        return null;
    }
}
