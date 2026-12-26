package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;

public class VelocityModule extends Module {
    public enum Mode { Plain, Grim }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgSources = settings.createGroup("Sources");

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode").description("Plain scales knockback. Grim cancels it and sends block compensation packets.")
        .defaultValue(Mode.Plain).build());
    private final Setting<Boolean> phaseOnly = sgGeneral.add(new BoolSetting.Builder()
        .name("phase-only").description("Only work while your hitbox is inside a block.")
        .defaultValue(true).build());
    private final Setting<Double> horizontal = sgGeneral.add(new DoubleSetting.Builder()
        .name("horizontal").description("Percent of horizontal knockback to keep.")
        .defaultValue(0).min(0).max(100).sliderMax(100)
        .visible(() -> mode.get() == Mode.Plain).build());
    private final Setting<Double> vertical = sgGeneral.add(new DoubleSetting.Builder()
        .name("vertical").description("Percent of vertical knockback to keep.")
        .defaultValue(0).min(0).max(100).sliderMax(100)
        .visible(() -> mode.get() == Mode.Plain).build());
    private final Setting<Boolean> inverse = sgGeneral.add(new BoolSetting.Builder()
        .name("inverse").description("Flip horizontal knockback.").defaultValue(false)
        .visible(() -> mode.get() == Mode.Plain).build());
    private final Setting<Boolean> reduce = sgGeneral.add(new BoolSetting.Builder()
        .name("reduce").description("Only compensate after velocity was actually cancelled (Grim), or skip cancelling right after a setback (Plain + movement sync).")
        .defaultValue(false)
        .visible(() -> mode.get() == Mode.Grim || movementSync()).build());

    private final Setting<Boolean> knockback = sgSources.add(new BoolSetting.Builder()
        .name("knockback").description("Apply velocity handling to knockback.").defaultValue(true).build());
    private final Setting<Boolean> explosions = sgSources.add(new BoolSetting.Builder()
        .name("explosions").description("Apply velocity handling to explosion knockback.").defaultValue(true).build());
    private final Setting<Boolean> entityPush = sgSources.add(new BoolSetting.Builder()
        .name("entity-push").description("Cancel entity push.").defaultValue(true).build());
    private final Setting<Boolean> blockPush = sgSources.add(new BoolSetting.Builder()
        .name("block-push").description("Cancel block push.").defaultValue(true).build());

    private boolean compensationPending;
    private boolean lungeMotionPending;
    private float lastSentYaw;
    private float lastSentPitch;
    private long lastSetbackMs;

    public VelocityModule() {
        super(AddonTemplate.CATEGORY, "velocity-plus", "Cancels knockback, explosions, and entity/block push.");
    }

    @Override
    public String getInfoString() {
        if (mode.get() != Mode.Plain) return mode.get().name();
        return String.format("H%.0f%% V%.0f%%", horizontal.get(), vertical.get());
    }

    @Override
    public void onActivate() {
        compensationPending = false;
        lungeMotionPending = false;
        if (mc.player != null) {
            lastSentYaw = mc.player.getYRot();
            lastSentPitch = mc.player.getXRot();
        }
    }

    private boolean phaseMet() {
        if (!phaseOnly.get()) return true;
        if (mc.player == null || mc.level == null) return false;
        return mc.level.getBlockCollisions(mc.player, mc.player.getBoundingBox()).iterator().hasNext();
    }

    public boolean shouldCancelEntityPush() {
        return isActive() && entityPush.get() && phaseMet();
    }

    public boolean shouldCancelBlockPush() {
        return isActive() && blockPush.get() && phaseMet();
    }

    public boolean onEntityMotion(ClientboundSetEntityMotionPacket packet) {
        if (!isActive() || mc.player == null || mc.level == null) return false;
        if (packet.id() != mc.player.getId()) return false;
        if (!knockback.get() || !phaseMet()) return false;

        if (mode.get() == Mode.Grim) {
            if (grimShouldLeaveMotion()) return false;
            compensationPending = true;
            return true;
        }

        Vec3 velocity = packet.movement();
        if (plainShouldLeaveMotion((float) velocity.length())) return false;
        if (movementSync() && velocity.x == 0.0 && velocity.z == 0.0 && Math.abs(velocity.y) < 0.0788D) return false;

        double h = horizontal.get() * 0.01;
        double v = vertical.get() * 0.01;
        int sign = inverse.get() ? -1 : 1;

        if (h > 0.0 || v > 0.0) {
            mc.player.setDeltaMovement(velocity.multiply(h * sign, v, h * sign));
        }
        return true;
    }

    public Vec3 modifyExplosionMotion(Vec3 before, Vec3 after) {
        if (!isActive() || !explosions.get() || mc.player == null || mc.level == null || !phaseMet()) return after;
        Vec3 added = after.subtract(before);
        if (added.lengthSqr() == 0.0) return after;

        if (mode.get() == Mode.Grim) {
            if (grimShouldLeaveMotion()) return after;
            compensationPending = true;
            return before;
        }

        double h = horizontal.get() * 0.01;
        double v = vertical.get() * 0.01;
        int sign = inverse.get() ? -1 : 1;
        return before.add(added.multiply(h * sign, v, h * sign));
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (event.packet instanceof ClientboundPlayerPositionPacket) {
            lastSetbackMs = System.currentTimeMillis();
        }
    }

    @EventHandler
    private void onPacketSend(PacketEvent.Send event) {
        if (mc.player == null || mc.level == null) return;

        if (event.packet instanceof ServerboundMovePlayerPacket move && move.hasRotation()) {
            lastSentYaw = move.getYRot(0.0F);
            lastSentPitch = move.getXRot(0.0F);
        }
        if (event.packet instanceof ServerboundPlayerActionPacket action
            && action.getAction() == Action.STAB && holdingLunge()) {
            lungeMotionPending = true;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mode.get() != Mode.Grim) return;
        if (!compensationPending && !phaseMet()) return;
        if (mc.player.tickCount > 20 && !grimShouldLeaveMotion()) sendBlockCompensation();
    }

    private boolean plainShouldLeaveMotion(float motionLength) {
        if (lungeMotionPending && motionLength > 0.458F) {
            lungeMotionPending = false;
            return true;
        }
        long window = motionLength <= 0.3D ? 200L : 100L;
        return movementSync() && reduce.get() && !hasElapsedSinceSetback(window);
    }

    private boolean holdingLunge() {
        var enchantments = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        return EnchantmentHelper.getItemEnchantmentLevel(
            enchantments.getOrThrow(Enchantments.LUNGE), mc.player.getMainHandItem()) > 0;
    }

    private boolean grimShouldLeaveMotion() {
        return mc.player.isFallFlying()
            || inCobweb()
            || findCompensationBlock() == null
            || !hasElapsedSinceSetback(100L);
    }

    private void sendBlockCompensation() {
        BlockPos target = findCompensationBlock();
        if (target == null || (!compensationPending && reduce.get())) return;
        if (mc.getConnection() == null) return;

        compensationPending = false;
        var p = mc.player;
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            p.getX(), p.getY(), p.getZ(), lastSentYaw, lastSentPitch, p.onGround(), p.horizontalCollision));
        mc.getConnection().send(new ServerboundPlayerActionPacket(Action.STOP_DESTROY_BLOCK, target, Direction.DOWN));
    }

    private BlockPos findCompensationBlock() {
        AABB box = mc.player.getBoundingBox();
        BlockPos air = BlockPos.betweenClosedStream(box)
            .map(BlockPos::immutable)
            .filter(pos -> mc.level.getBlockState(pos).isAir()
                || (reduce.get() && !mc.level.getFluidState(pos).isEmpty()))
            .max(Comparator.comparingDouble(this::intersectionSize))
            .orElse(null);
        if (air != null || !intersectsNonEmptyBlock()) return air;

        return BlockPos.betweenClosedStream(box)
            .map(BlockPos::immutable)
            .max(Comparator.comparingDouble(this::intersectionSize))
            .orElse(null);
    }

    private boolean intersectsNonEmptyBlock() {
        return BlockPos.betweenClosedStream(mc.player.getBoundingBox())
            .anyMatch(pos -> !mc.level.isEmptyBlock(pos));
    }

    private double intersectionSize(BlockPos pos) {
        return mc.player.getBoundingBox().intersect(new AABB(pos)).getSize();
    }

    private boolean inCobweb() {
        return BlockPos.betweenClosedStream(mc.player.getBoundingBox())
            .anyMatch(pos -> mc.level.getBlockState(pos).is(Blocks.COBWEB));
    }

    private boolean hasElapsedSinceSetback(long ms) {
        return System.currentTimeMillis() - lastSetbackMs >= ms;
    }

    private boolean movementSync() {
        return false;
    }
}
