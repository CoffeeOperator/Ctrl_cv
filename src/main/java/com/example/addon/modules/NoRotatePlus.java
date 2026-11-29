package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

public class NoRotatePlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> inBlocks = sg.add(new BoolSetting.Builder()
        .name("in-blocks").description("Also applies while inside blocks.").defaultValue(false).build());
    private final Setting<Boolean> spoof = sg.add(new BoolSetting.Builder()
        .name("spoof").description("Tells the server your real rotation after the reset.").defaultValue(false).build());

    public NoRotatePlus() {
        super(AddonTemplate.CATEGORY, "no-rotate-plus", "Prevents the server from forcing your rotation.");
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundPlayerPositionPacket)) return;
        if (mc.player == null || mc.level == null) return;
        if (!inBlocks.get() && !mc.level.getBlockState(mc.player.blockPosition()).canBeReplaced()) return;

        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();

        mc.execute(() -> mc.execute(() -> {
            if (mc.player == null) return;
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.player.yRotO = yaw;
            mc.player.xRotO = pitch;
            if (spoof.get() && mc.getConnection() != null) {
                mc.getConnection().send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, mc.player.onGround(), false));
            }
        }));
    }
}
