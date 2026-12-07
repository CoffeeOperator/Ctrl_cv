package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.util.ProtocolCompat;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;

import static meteordevelopment.meteorclient.MeteorClient.mc;

public class AntiCheat extends Module {
    public enum RotationsChoice {
        Motion,
        Silent
    }

    public static final float ROTATION_JITTER_STEP;

    static {
        // Same formula as Zio's AntiCheatModule (about 0.0086)
        double base = 0.20000000298023224D;
        ROTATION_JITTER_STEP = (float) (Math.pow(base, 3.0D) * 8.0D * 0.15D - 0.001D);
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> mode2b2t = sgGeneral.add(new BoolSetting.Builder()
        .name("2b2t-mode")
        .description("Skips rotation requests while a container screen is open.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> movementSync = sgGeneral.add(new BoolSetting.Builder()
        .name("movement-sync")
        .description("Rewrites your movement inputs so your movement matches the rotated yaw.")
        .defaultValue(false)
        .onChanged(value -> warnIfSilentUnsupported())
        .build()
    );

    private final Setting<RotationsChoice> rotations = sgGeneral.add(new EnumSetting.Builder<RotationsChoice>()
        .name("rotations")
        .description("Motion: one rotation per tick. Silent: a packet per request (only works on 1.17 - 1.20.6 servers).")
        .defaultValue(RotationsChoice.Motion)
        .visible(movementSync::get)
        .onChanged(value -> warnIfSilentUnsupported())
        .build()
    );

    private final Setting<Boolean> showVersion = sgGeneral.add(new BoolSetting.Builder()
        .name("show-version")
        .description("Turn on while connected to print the server protocol version ViaFabricPlus reports.")
        .defaultValue(false)
        .onChanged(value -> {
            if (value) printVersion();
        })
        .build()
    );

    public AntiCheat() {
        super(AddonTemplate.CATEGORY, "anti-cheat", "Global anticheat settings used by the managers.");
    }

    public boolean is2b2tEnabled() {
        return mode2b2t.get();
    }

    public boolean isMovementSyncEnabled() {
        return movementSync.get();
    }

    public boolean isSilentRotations() {
        return movementSync.get() && rotations.get() == RotationsChoice.Silent;
    }

    private void printVersion() {
        int protocol = ProtocolCompat.getTargetProtocol();

        if (protocol == Integer.MAX_VALUE) {
            info("No ViaFabricPlus target found, treating the server as native 26.2.");
        } else {
            info("ViaFabricPlus target protocol: %d (769 = 1.21.4, 766 = 1.20.6).", protocol);
        }
    }

    private void warnIfSilentUnsupported() {
        if (!isSilentRotations() || mc.player == null) return;
        if (ProtocolCompat.olderEq1_20_6()) return;

        warning("Silent rotations only work with ViaFabricPlus set to 1.17 - 1.20.6.");
    }
}
