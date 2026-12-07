package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.render.SkyboxRenderer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;

public class Skybox extends Module {
    public enum Style {
        Dusk,
        Aurora,
        Day,
        Galaxy,
        Eclipse
    }

    public enum Quality {
        Low,
        Medium,
        High,
        Ultra
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgShader = settings.createGroup("Shader");
    private final SettingGroup sgDims = settings.createGroup("Dimensions");

    private final Setting<Boolean> sky = sgGeneral.add(new BoolSetting.Builder().name("sky").defaultValue(true).build());
    private final Setting<SettingColor> skyColor = sgGeneral.add(new ColorSetting.Builder().name("sky-color").defaultValue(new SettingColor(140, 170, 255, 255)).visible(sky::get).build());
    private final Setting<Boolean> fog = sgGeneral.add(new BoolSetting.Builder().name("fog").defaultValue(true).build());
    private final Setting<SettingColor> fogColor = sgGeneral.add(new ColorSetting.Builder().name("fog-color").defaultValue(new SettingColor(190, 205, 255, 255)).visible(fog::get).build());
    private final Setting<Boolean> clouds = sgGeneral.add(new BoolSetting.Builder().name("clouds").defaultValue(false).build());
    private final Setting<SettingColor> cloudColor = sgGeneral.add(new ColorSetting.Builder().name("cloud-color").defaultValue(new SettingColor(255, 255, 255, 255)).visible(clouds::get).build());
    private final Setting<Double> cloudHeight = sgGeneral.add(new DoubleSetting.Builder().name("cloud-height").defaultValue(192).sliderRange(0, 256).visible(clouds::get).build());

    private final Setting<Boolean> shader = sgShader.add(new BoolSetting.Builder().name("shader").description("Draws the animated shader sky.").defaultValue(true).build());
    private final Setting<Style> style = sgShader.add(new EnumSetting.Builder<Style>().name("style").description("Which shader sky to draw.").defaultValue(Style.Dusk).visible(shader::get).build());
    private final Setting<Quality> quality = sgShader.add(new EnumSetting.Builder<Quality>().name("quality").description("Lower quality runs much faster, especially for Galaxy.").defaultValue(Quality.Medium).visible(shader::get).build());
    private final Setting<SettingColor> shaderTint = sgShader.add(new ColorSetting.Builder().name("shader-tint").defaultValue(new SettingColor(255, 255, 255, 255)).visible(shader::get).build());
    private final Setting<Double> shaderSpeed = sgShader.add(new DoubleSetting.Builder().name("shader-speed").defaultValue(1.0).sliderRange(0, 5).visible(shader::get).build());

    private final Setting<Boolean> overworld = sgDims.add(new BoolSetting.Builder().name("overworld").defaultValue(true).build());
    private final Setting<Boolean> nether = sgDims.add(new BoolSetting.Builder().name("nether").defaultValue(true).build());
    private final Setting<Boolean> end = sgDims.add(new BoolSetting.Builder().name("end").defaultValue(true).build());

    public Skybox() {
        super(AddonTemplate.CATEGORY, "skybox", "Overrides sky, fog and cloud environment attributes.");
    }

    /** Called from SkyRendererMixin. Returns true if the shader drew the sky (vanilla's is then cancelled). */
    public boolean drawShader(RenderTarget target) {
        if (!isActive() || !shader.get() || mc.level == null || !dimensionEnabled()) return false;
        SettingColor c = shaderTint.get();
        SkyboxRenderer.draw(target, c.r / 255f, c.g / 255f, c.b / 255f, shaderSpeed.get().floatValue(), style.get().ordinal(), quality.get().ordinal());
        return true;
    }

    public Object override(EnvironmentAttribute<?> attr) {
        if (mc.level == null || !dimensionEnabled()) return null;
        if (attr == EnvironmentAttributes.SKY_COLOR && sky.get()) return skyColor.get().getPacked();
        if (attr == EnvironmentAttributes.FOG_COLOR && fog.get()) return fogColor.get().getPacked();
        if (attr == EnvironmentAttributes.CLOUD_COLOR && clouds.get()) return cloudColor.get().getPacked();
        if (attr == EnvironmentAttributes.CLOUD_HEIGHT && clouds.get()) return cloudHeight.get().floatValue();
        return null;
    }

    private boolean dimensionEnabled() {
        var dim = mc.level.dimension();
        if (dim == Level.OVERWORLD) return overworld.get();
        if (dim == Level.NETHER) return nether.get();
        return end.get();
    }
}
