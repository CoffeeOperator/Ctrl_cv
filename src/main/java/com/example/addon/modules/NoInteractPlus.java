package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.player.InteractBlockEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.ModuleListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.combat.KillAura;
import meteordevelopment.orbit.EventHandler;

import java.util.List;

public class NoInteractPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgAutoDisable = settings.createGroup("Auto Disable");

    private final Setting<Boolean> onlyAura = sgGeneral.add(new BoolSetting.Builder()
        .name("only-aura")
        .description("Only blocks interactions while Kill Aura is active.")
        .defaultValue(false)
        .build()
    );

    private final Setting<List<Module>> disableModules = sgAutoDisable.add(new ModuleListSetting.Builder()
        .name("disable-when-active")
        .description("This module turns itself off while any of these modules are active.")
        .build()
    );

    private final Setting<Boolean> reEnable = sgAutoDisable.add(new BoolSetting.Builder()
        .name("re-enable")
        .description("Turns this module back on after the selected modules are all turned off.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> reEnableDelay = sgAutoDisable.add(new IntSetting.Builder()
        .name("re-enable-delay")
        .description("Ticks to wait after the last selected module turns off before re-enabling.")
        .defaultValue(10)
        .min(0)
        .sliderMax(200)
        .visible(reEnable::get)
        .build()
    );

    // true only when this module was turned off by one of the selected modules
    private boolean disabledByModule;
    private int timer;

    public NoInteractPlus() {
        super(AddonTemplate.CATEGORY, "no-interact-plus", "Cancels block interactions, and can pause itself while other modules run.");

        // A disabled module is unsubscribed from the event bus, so a separate
        // object watches the selected modules and can turn this one back on.
        MeteorClient.EVENT_BUS.subscribe(new Watcher());
    }

    @Override
    public void onActivate() {
        // manually enabled (or re-enabled by us), so the pause flag no longer applies
        disabledByModule = false;
        timer = 0;
    }

    @EventHandler
    private void onInteractBlock(InteractBlockEvent event) {
        if (onlyAura.get() && !Modules.get().isActive(KillAura.class)) return;
        event.cancel();
    }

    private boolean anySelectedActive() {
        for (Module module : disableModules.get()) {
            if (module != this && module.isActive()) return true;
        }
        return false;
    }

    private void watch() {
        if (mc.player == null || mc.level == null) return;

        boolean blocked = anySelectedActive();

        if (isActive()) {
            if (blocked) {
                disabledByModule = true;
                timer = 0;
                toggle();
            }
            return;
        }

        if (!disabledByModule) return;

        if (!reEnable.get()) {
            disabledByModule = false;
            return;
        }

        if (blocked) {
            timer = 0;
            return;
        }

        if (++timer >= reEnableDelay.get()) {
            disabledByModule = false;
            timer = 0;
            toggle();
        }
    }

    private class Watcher {
        @EventHandler
        private void onTick(TickEvent.Post event) {
            watch();
        }
    }
}
