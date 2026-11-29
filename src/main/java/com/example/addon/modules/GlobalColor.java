package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.hud.Hud;
import meteordevelopment.meteorclient.systems.hud.HudElement;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.Nametags;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;

import java.util.LinkedHashMap;
import java.util.Map;

public class GlobalColor extends Module {
    private final SettingGroup sgTargets = settings.createGroup("Targets");
    private final SettingGroup sgColors = settings.getDefaultGroup();

    private final Setting<Boolean> modules = sgTargets.add(new BoolSetting.Builder()
        .name("modules").description("Recolor non-render module settings.")
        .defaultValue(true).onChanged(v -> apply()).build());

    private final Setting<Boolean> hud = sgTargets.add(new BoolSetting.Builder()
        .name("hud").description("Recolor HUD elements.")
        .defaultValue(true).onChanged(v -> apply()).build());

    private final Setting<Boolean> world = sgTargets.add(new BoolSetting.Builder()
        .name("world").description("Recolor Render/World category modules (ESP, tracers, etc.).")
        .defaultValue(true).onChanged(v -> apply()).build());

    private final Setting<Boolean> skipNametags = sgTargets.add(new BoolSetting.Builder()
        .name("ignore-nametags").description("Leave Nametags colors untouched.")
        .defaultValue(true).onChanged(v -> apply()).build());

    private final Setting<SettingColor> color = sgColors.add(new ColorSetting.Builder()
        .name("color").description("Main color.")
        .defaultValue(new SettingColor(255, 0, 0, 255)).onChanged(c -> apply()).build());

    private final Setting<SettingColor> sideColor = sgColors.add(new ColorSetting.Builder()
        .name("side-color").description("Applied to side/fill color settings.")
        .defaultValue(new SettingColor(255, 0, 0, 75)).onChanged(c -> apply()).build());

    private final Setting<SettingColor> lineColor = sgColors.add(new ColorSetting.Builder()
        .name("line-color").description("Applied to line/outline color settings.")
        .defaultValue(new SettingColor(255, 0, 0, 255)).onChanged(c -> apply()).build());

    private record Entry(Object owner, SettingColor original) {}

    private final Map<ColorSetting, Entry> backup = new LinkedHashMap<>();

    public GlobalColor() {
        super(AddonTemplate.CATEGORY, "global-color", "Sets color settings across modules, HUD and world at once.");
    }

    @Override
    public void onActivate() {
        backup.clear();
        for (Module m : Modules.get().getAll()) {
            if (m != this) collect(m.settings, m);
        }
        for (HudElement e : Hud.get()) collect(e.settings, e);
        apply();
    }

    @Override
    public void onDeactivate() {
        backup.forEach((cs, e) -> cs.set(new SettingColor(e.original())));
        backup.clear();
    }

    private void collect(Settings s, Object owner) {
        for (SettingGroup g : s) {
            for (Setting<?> st : g) {
                if (st instanceof ColorSetting cs) backup.put(cs, new Entry(owner, new SettingColor(cs.get())));
            }
        }
    }

    private boolean targeted(Object owner) {
        if (owner instanceof HudElement) return hud.get();
        if (!(owner instanceof Module m)) return false;
        if (skipNametags.get() && m instanceof Nametags) return false;
        boolean isWorld = m.category == Categories.Render || m.category == Categories.World;
        return isWorld ? world.get() : modules.get();
    }

    private SettingColor pick(ColorSetting cs) {
        String n = cs.name.toLowerCase();
        if (n.contains("side") || n.contains("fill")) return sideColor.get();
        if (n.contains("line") || n.contains("outline")) return lineColor.get();
        return color.get();
    }

    private void apply() {
        if (!isActive()) return;
        backup.forEach((cs, e) -> cs.set(new SettingColor(targeted(e.owner()) ? pick(cs) : e.original())));
    }
}
