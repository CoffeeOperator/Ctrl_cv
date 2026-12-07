package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClock;
import org.joml.Vector4f;

import java.util.HashMap;
import java.util.Map;

public class WorldTweaks extends Module {
    private final SettingGroup sgFog = settings.createGroup("Fog");
    private final SettingGroup sgTime = settings.createGroup("Time");

    public final Setting<Boolean> fogModify = sgFog.add(new BoolSetting.Builder()
        .name("fog-modify").defaultValue(true).build());

    public final Setting<Integer> fogStart = sgFog.add(new IntSetting.Builder()
        .name("fog-start").defaultValue(0).range(0, 256).sliderRange(0, 256)
        .visible(fogModify::get).build());

    public final Setting<Integer> fogEnd = sgFog.add(new IntSetting.Builder()
        .name("fog-end").defaultValue(64).range(10, 256).sliderRange(10, 256)
        .visible(fogModify::get).build());

    public final Setting<SettingColor> fogColor = sgFog.add(new ColorSetting.Builder()
        .name("fog-color").defaultValue(new SettingColor(0xA9, 0x00, 0xFF, 255))
        .visible(fogModify::get).build());

    public final Setting<Boolean> changeTime = sgTime.add(new BoolSetting.Builder()
        .name("change-time").defaultValue(false).build());

    public final Setting<Integer> time = sgTime.add(new IntSetting.Builder()
        .name("time").defaultValue(21).range(0, 23).sliderRange(0, 23)
        .visible(changeTime::get).build());

    private ClientboundSetTimePacket last;

    public WorldTweaks() {
        super(AddonTemplate.CATEGORY, "world-tweaks", "Modifies fog and world time.");
    }

    @Override
    public void onDeactivate() {
        if (last != null && mc.level != null && mc.getConnection() != null)
            new ClientboundSetTimePacket(mc.level.getGameTime(), last.clockUpdates()).handle(mc.getConnection());
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundSetTimePacket p)) return;
        last = p;
        if (!changeTime.get()) return;
        event.cancel();
        apply(p.gameTime());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (changeTime.get() && mc.level != null) apply(mc.level.getGameTime());
    }

    private void apply(long gameTime) {
        if (last == null || mc.getConnection() == null) return;
        Map<Holder<WorldClock>, ClockNetworkState> map = new HashMap<>();
        long t = time.get() * 1000L;
        for (Holder<WorldClock> k : last.clockUpdates().keySet()) map.put(k, new ClockNetworkState(t, 0f, 0f));
        new ClientboundSetTimePacket(gameTime, map).handle(mc.getConnection());
    }

    public static float fog(float original, boolean start) {
        WorldTweaks m = Modules.get() == null ? null : Modules.get().get(WorldTweaks.class);
        if (m == null || !m.isActive() || !m.fogModify.get()) return original;
        return start ? m.fogStart.get() : m.fogEnd.get();
    }

    public static Vector4f fogColor(Vector4f original) {
        WorldTweaks m = Modules.get() == null ? null : Modules.get().get(WorldTweaks.class);
        if (m == null || !m.isActive() || !m.fogModify.get()) return original;
        SettingColor c = m.fogColor.get();
        return new Vector4f(c.r / 255f, c.g / 255f, c.b / 255f, original.w);
    }
}

