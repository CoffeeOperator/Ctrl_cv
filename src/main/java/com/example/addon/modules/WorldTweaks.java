package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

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

    public WorldTweaks() {
        super(AddonTemplate.CATEGORY, "world-tweaks", "Modifies fog and world time.");
    }

    public static long timeOverride(long original) {
        WorldTweaks m = Modules.get().get(WorldTweaks.class);
        return m != null && m.isActive() && m.changeTime.get() ? m.time.get() * 1000L : original;
    }
}
