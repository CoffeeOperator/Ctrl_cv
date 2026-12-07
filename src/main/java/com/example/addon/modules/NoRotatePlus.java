package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.managers.RotationManager;
import com.example.addon.mixin.PositionMoveRotationAccessor;
import com.example.addon.mixin.ServerboundMovePlayerPacketAccessor;
import com.example.addon.util.MovementInputProcessor;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Set;

public class NoRotatePlus extends Module {
    public enum InBlocksChoice { Off, Cancel, Spoof }

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<InBlocksChoice> inBlocks = sg.add(new EnumSetting.Builder<InBlocksChoice>()
        .name("in-blocks")
        .description("Off: nothing special. Cancel: stops move packets while standing still inside a block. Spoof: tells the server it kept its rotation.")
        .defaultValue(InBlocksChoice.Off)
        .build()
    );

    private final Setting<Boolean> debug = sg.add(new BoolSetting.Builder()
        .name("debug")
        .description("Prints what each server rotation packet tried to do.")
        .defaultValue(false)
        .build()
    );

    private volatile float spoofYaw;
    private volatile float spoofPitch;
    private volatile boolean spoofPending;

    public NoRotatePlus() {
        super(AddonTemplate.CATEGORY, "no-rotate-plus", "Prevents the server from forcing your rotation.");
    }

    @Override
    public void onDeactivate() {
        spoofPending = false;
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (event.packet instanceof ClientboundPlayerPositionPacket p) mc.execute(() -> handlePositionPacket(p));
        else if (event.packet instanceof ClientboundPlayerRotationPacket) mc.execute(this::handleRotationPacket);
    }

    private boolean shouldIgnore() {
        return mc.player == null || mc.level == null || mc.player.tickCount <= 20 || mc.isLocalServer();
    }

    private void handlePositionPacket(ClientboundPlayerPositionPacket packet) {
        if (!isActive() || shouldIgnore()) return;

        LocalPlayer player = mc.player;
        PositionMoveRotation change = packet.change();
        Set<Relative> relatives = packet.relatives();

        float yaw = relatives.contains(Relative.Y_ROT) ? 0.0F : player.getYRot();
        float pitch = relatives.contains(Relative.X_ROT) ? 0.0F : player.getXRot();

        PositionMoveRotation absolute = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player), change, relatives);

        if (debug.get()) {
            info("position packet: server wants yaw %.2f pitch %.2f (relative: %s), you are at yaw %.2f pitch %.2f",
                absolute.yRot(), absolute.xRot(), relatives, player.getYRot(), player.getXRot());
        }

        PositionMoveRotationAccessor accessor = (PositionMoveRotationAccessor) (Object) change;
        accessor.addon$setYRot(yaw);
        accessor.addon$setXRot(pitch);

        if (inBlocks.get() == InBlocksChoice.Spoof || RotationManager.isMovementSyncEnabled()) {
            spoofYaw = absolute.yRot();
            spoofPitch = absolute.xRot();
            spoofPending = true;
        }
    }

    private void handleRotationPacket() {
        if (!isActive() || shouldIgnore()) return;

        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();

        mc.execute(() -> {
            if (mc.player == null) return;

            if (debug.get()) {
                info("rotation packet: moved yaw %+.2f, pitch %+.2f",
                    Mth.wrapDegrees(mc.player.getYRot() - yaw), mc.player.getXRot() - pitch);
            }

            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
        });
    }

    @EventHandler
    private void onPacketSend(PacketEvent.Send event) {
        if (!(event.packet instanceof ServerboundMovePlayerPacket movePacket)) return;

        if (inBlocks.get() == InBlocksChoice.Cancel
            && mc.player != null && mc.level != null
            && !MovementInputProcessor.isLocalPlayerMoving()
            && isInsideBlockingShape()) {
            event.cancel();
            return;
        }

        if (spoofPending && movePacket.hasRotation()) {
            ServerboundMovePlayerPacketAccessor accessor = (ServerboundMovePlayerPacketAccessor) movePacket;
            accessor.addon$setYRot(spoofYaw);
            accessor.addon$setXRot(spoofPitch);
            spoofPending = false;

            if (debug.get()) info("spoofed outgoing rotation: yaw %.2f pitch %.2f", spoofYaw, spoofPitch);
        }
    }

    private boolean isInsideBlockingShape() {
        LocalPlayer player = mc.player;
        if (player.isSuppressingSlidingDownLadder()) return false;

        BlockPos pos = player.blockPosition();
        BlockState state = mc.level.getBlockState(pos);

        if (state.is(Blocks.COBWEB) || state.getBlock() instanceof FallingBlock) return false;

        VoxelShape shape = state.getCollisionShape(mc.level, BlockPos.ZERO);
        if (shape.isEmpty()) return false;

        AABB bounds = shape.bounds();
        if (player.getY() - pos.getY() >= bounds.maxY) return false;

        return bounds.move(pos).intersects(player.getBoundingBox().inflate(-0.05D));
    }
}
