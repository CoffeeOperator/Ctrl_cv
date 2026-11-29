package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import io.netty.handler.codec.http.multipart.AbstractDiskHttpData;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixininterface.IOptionInstance;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.Fullbright;
import meteordevelopment.meteorclient.systems.modules.world.Ambience;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;

import java.util.Calendar;
import java.util.Map;

public class BetterAmbience extends Module {
    public enum Brightness { Gamma, Potion, Luminance, None }
    public enum Weather { Vanilla, Clear, Rain, Thunder }

    private static final int MARK = 68;

    private final SettingGroup sgBright = settings.createGroup("Brightness");
    private final SettingGroup sgSky = settings.createGroup("Sky");
    private final SettingGroup sgTime = settings.createGroup("Time");
    private final SettingGroup sgWeather = settings.createGroup("Weather");

    private final Setting<Brightness> brightness = sgBright.add(new EnumSetting.Builder<Brightness>()
        .name("brightness").description("How to light the world.").defaultValue(Brightness.Gamma)
        .onChanged(v -> apply()).build());
    private final Setting<Integer> ambientLight = sgBright.add(new IntSetting.Builder()
        .name("ambient-light").description("Minimum block light level.").defaultValue(8).range(0, 15).sliderRange(0, 15)
        .visible(() -> brightness.get() == Brightness.Luminance).onChanged(v -> apply()).build());

    private final Setting<Boolean> customSky = sgSky.add(new BoolSetting.Builder()
        .name("custom-sky").description("Recolor the sky.").defaultValue(false).onChanged(v -> apply()).build());
    private final Setting<SettingColor> skyColor = sgSky.add(new ColorSetting.Builder()
        .name("sky-color").description("Sky color.").defaultValue(new SettingColor(120, 80, 255, 255))
        .visible(customSky::get).onChanged(v -> apply()).build());
    private final Setting<Boolean> endSky = sgSky.add(new BoolSetting.Builder()
        .name("end-sky").description("End-style sky.").defaultValue(false).onChanged(v -> apply()).build());
    private final Setting<Boolean> customClouds = sgSky.add(new BoolSetting.Builder()
        .name("custom-clouds").description("Recolor clouds.").defaultValue(false).onChanged(v -> apply()).build());
    private final Setting<SettingColor> cloudColor = sgSky.add(new ColorSetting.Builder()
        .name("cloud-color").description("Cloud color.").defaultValue(new SettingColor(255, 150, 220, 255))
        .visible(customClouds::get).onChanged(v -> apply()).build());
    private final Setting<Boolean> customFog = sgSky.add(new BoolSetting.Builder()
        .name("custom-fog").description("Recolor fog.").defaultValue(false).onChanged(v -> apply()).build());
    private final Setting<SettingColor> fogColor = sgSky.add(new ColorSetting.Builder()
        .name("fog-color").description("Fog color.").defaultValue(new SettingColor(120, 80, 255, 255))
        .visible(customFog::get).onChanged(v -> apply()).build());

    private final Setting<Boolean> worldTime = sgTime.add(new BoolSetting.Builder()
        .name("world-time").description("Override the client world time.").defaultValue(false).build());
    private final Setting<Boolean> sync = sgTime.add(new BoolSetting.Builder()
        .name("sync").description("Use your real clock.").defaultValue(false).visible(worldTime::get).build());
    private final Setting<Double> time = sgTime.add(new DoubleSetting.Builder()
        .name("time").description("Hour of day.").defaultValue(12).range(0, 24).sliderRange(0, 24)
        .visible(() -> worldTime.get() && !sync.get()).build());

    private final Setting<Weather> weather = sgWeather.add(new EnumSetting.Builder<Weather>()
        .name("weather").description("Client weather.").defaultValue(Weather.Clear).build());
    private final Setting<Integer> intensity = sgWeather.add(new IntSetting.Builder()
        .name("intensity").description("Rain strength in percent.").defaultValue(100).range(0, 100).sliderRange(0, 100)
        .visible(() -> weather.get() == Weather.Rain || weather.get() == Weather.Thunder).build());

    private double savedGamma;
    private boolean gammaForced, timeOverridden, ambOwned, fbOwned;
    private long oldTime;

    public BetterAmbience() {
        super(AddonTemplate.CATEGORY, "better-ambience", "Brightness, sky, world time and weather control.");
    }

    @Override
    public void onActivate() {
        savedGamma = mc.options.gamma().get();
        gammaForced = false;
        timeOverridden = false;
        apply();
    }

    @Override
    public void onDeactivate() {
        restoreGamma();
        removePotion();
        restoreTime();
        Ambience a = Modules.get().get(Ambience.class);
        if (ambOwned && a.isActive()) a.toggle();
        Fullbright f = Modules.get().get(Fullbright.class);
        if (fbOwned && f.isActive()) f.toggle();
        ambOwned = fbOwned = false;
    }

    @SuppressWarnings("unchecked")
    private void apply() {
        if (!isActive()) return;

        Ambience a = Modules.get().get(Ambience.class);
        a.endSky.set(endSky.get());
        a.customSkyColor.set(customSky.get());
        a.customCloudColor.set(customClouds.get());
        a.customFogColor.set(customFog.get());
        if (customSky.get()) {
            SettingColor c = copy(skyColor.get());
            a.overworldSkyColor.set(c);
            a.netherSkyColor.set(copy(c));
            a.endSkyColor.set(copy(c));
        }
        if (customClouds.get()) a.cloudColor.set(copy(cloudColor.get()));
        if (customFog.get()) a.fogColor.set(copy(fogColor.get()));
        boolean needAmb = endSky.get() || customSky.get() || customClouds.get() || customFog.get();
        if (needAmb && !a.isActive()) { a.toggle(); ambOwned = true; }
        else if (!needAmb && ambOwned && a.isActive()) { a.toggle(); ambOwned = false; }

        Fullbright f = Modules.get().get(Fullbright.class);
        if (brightness.get() == Brightness.Luminance) {
            f.mode.set(Fullbright.Mode.Luminance);
            f.lightType.set(LightLayer.BLOCK);
            ((Setting<Integer>) f.settings.get("minimum-light-level")).set(ambientLight.get());
            if (!f.isActive()) { f.toggle(); fbOwned = true; }
        } else if (fbOwned && f.isActive()) {
            f.toggle();
            fbOwned = false;
        }
    }

    private static SettingColor copy(Color c) {
        return new SettingColor(c.r, c.g, c.b, c.a);
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null) return;

        if (worldTime.get()) {
            if (!timeOverridden) {
                oldTime = mc.level.getDefaultClockTime();
                timeOverridden = true;
            }
            applyClock(timeTicks(), 0f);
        } else restoreTime();

        switch (brightness.get()) {
            case Gamma -> {
                if (!gammaForced) savedGamma = mc.options.gamma().get();
                setGamma(1000);
                gammaForced = true;
                removePotion();
            }
            case Potion -> {
                restoreGamma();
                if (!mc.player.hasEffect(MobEffects.NIGHT_VISION)) {
                    mc.player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, MARK));
                }
            }
            case Luminance, None -> {
                restoreGamma();
                removePotion();
            }
        }

        Weather w = weather.get();
        if (w != Weather.Vanilla) {
            float rain = w == Weather.Clear ? 0 : intensity.get() / 100f;
            mc.level.setRainLevel(rain);
            mc.level.setThunderLevel(w == Weather.Thunder ? rain : 0);
        }
    }

    private void applyClock(long ticks, float rate) {
        mc.level.dimensionType().defaultClock().ifPresent(clock -> {
            mc.level.clockManager().handleUpdates(mc.level.getGameTime(), Map.of(clock, new ClockNetworkState(ticks, 0f, rate)));
            mc.level.environmentAttributes().invalidateTickCache();
        });
    }

    private void restoreTime() {
        if (!timeOverridden) return;
        timeOverridden = false;
        if (mc.level != null) applyClock(oldTime, 1f);
    }

    private long timeTicks() {
        float h;
        if (sync.get()) {
            Calendar c = Calendar.getInstance();
            h = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f;
        } else h = time.get().floatValue();
        return (long) (h * 1000f + 18000f);
    }

    private void setGamma(double v) {
        ((IOptionInstance) (Object) mc.options.gamma()).meteor$set(v);
    }

    private void restoreGamma() {
        if (!gammaForced) return;
        setGamma(savedGamma);
        gammaForced = false;
    }

    private void removePotion() {
        if (mc.player == null) return;
        MobEffectInstance e = mc.player.getEffect(MobEffects.NIGHT_VISION);
        if (e != null && e.getAmplifier() == MARK) mc.player.removeEffect(MobEffects.NIGHT_VISION);
    }
}
