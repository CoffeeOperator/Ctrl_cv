// modules/TpsSync.java
package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.world.TickRate;

public class TpsSync extends Module {
    public final Setting<Boolean> attack = settings.getDefaultGroup().add(new BoolSetting.Builder()
        .name("attack").description("Syncs attack cooldown with server TPS.").defaultValue(true).build());
    public final Setting<Boolean> mine = settings.getDefaultGroup().add(new BoolSetting.Builder()
        .name("mine").description("Syncs block breaking progress with server TPS.").defaultValue(true).build());

    public TpsSync() {
        super(AddonTemplate.CATEGORY, "tps-sync", "Syncs your actions with the server's TPS.");
    }

    public static float factor() {
        return Math.max(0.05f, Math.min(1f, TickRate.INSTANCE.getTickRate() / 20f));
    }

    public static TpsSync get() {
        return Modules.get().get(TpsSync.class);
    }

    public static int scale(int ticks) {
        TpsSync m = get();
        return m != null && m.isActive() ? Math.round(ticks / factor()) : ticks;
    }

    public static double scale(double ticks) {
        TpsSync m = get();
        return m != null && m.isActive() ? ticks / factor() : ticks;
    }
}
