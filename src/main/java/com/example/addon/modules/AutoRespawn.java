package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.waypoints.Waypoint;
import meteordevelopment.meteorclient.systems.waypoints.Waypoints;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.core.BlockPos;

public class AutoRespawn extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> deathCoords = sg.add(new BoolSetting.Builder()
        .name("death-coords").description("Prints death coordinates in chat.").defaultValue(true).build());

    private final Setting<Boolean> autoKit = sg.add(new BoolSetting.Builder()
        .name("auto-kit").description("Runs /kit after respawning.").defaultValue(false).build());

    private final Setting<String> kitName = sg.add(new StringSetting.Builder()
        .name("kit-name").defaultValue("kitname").visible(autoKit::get).build());

    private final Setting<Boolean> autoHome = sg.add(new BoolSetting.Builder()
        .name("auto-home").description("Runs /home after respawning.").defaultValue(false).build());

    private final Setting<Boolean> autoWaypoint = sg.add(new BoolSetting.Builder()
        .name("auto-waypoint").description("Creates a waypoint at your death position.").defaultValue(false).build());

    private final Setting<Integer> commandDelay = sg.add(new IntSetting.Builder()
        .name("command-delay").description("Ticks to wait before kit/home commands.")
        .defaultValue(20).min(0).sliderMax(100).build());

    private boolean flag;
    private int waypointCount, delay = -1;

    public AutoRespawn() {
        super(AddonTemplate.CATEGORY, "auto-respawn", "Automatically respawns and runs post-death actions.");
    }

    @Override
    public void onActivate() {
        flag = false;
        delay = -1;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.level == null) return;

        if (delay >= 0 && --delay < 0) {
            if (autoKit.get()) mc.player.connection.sendCommand("kit " + kitName.get());
            if (autoHome.get()) mc.player.connection.sendCommand("home");
        }

        if (!(mc.gui.screen() instanceof DeathScreen)) {
            flag = true;
            return;
        }
        if (!flag) return;
        flag = false;

        BlockPos pos = mc.player.blockPosition();

        if (deathCoords.get()) info("§6[PlayerDeath] §e%d %d %d", pos.getX(), pos.getY(), pos.getZ());

        if (autoWaypoint.get()) {
            Waypoints.get().add(new Waypoint.Builder()
                .name("Death #" + (++waypointCount))
                .pos(pos)
                .dimension(PlayerUtils.getDimension())
                .build());
        }

        mc.player.respawn();
        mc.setScreenAndShow(null);

        if (autoKit.get() || autoHome.get()) delay = commandDelay.get();
    }
}
