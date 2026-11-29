package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;

public class FastLatency extends Module {
    private static final int ID = 1000;
    private static final long TIMEOUT_MS = 1000L;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> delay = sgGeneral.add(new DoubleSetting.Builder()
        .name("delay")
        .description("Milliseconds between latency checks.")
        .defaultValue(100.0)
        .min(0.0)
        .sliderMax(1000.0)
        .build()
    );

    private final Setting<Boolean> fastKeepAlive = sgGeneral.add(new BoolSetting.Builder()
        .name("fast-keep-alive")
        .description("Replies to keep-alive packets immediately instead of waiting for the main thread.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> spikeNotifier = sgGeneral.add(new BoolSetting.Builder()
        .name("spike-notifier")
        .description("Notifies you in chat whenever your ping spikes.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Double> threshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("threshold")
        .description("Ping increase in milliseconds required to notify.")
        .defaultValue(30.0)
        .min(0.0)
        .sliderMax(1000.0)
        .visible(spikeNotifier::get)
        .build()
    );

    private volatile long sentAt;
    private volatile boolean pending;
    private volatile int latency;

    public FastLatency() {
        super(AddonTemplate.CATEGORY, "fast-latency", "Measures round-trip latency and answers keep-alives instantly.");
    }

    @Override
    public void onActivate() {
        pending = false;
        latency = 0;
        sentAt = 0L;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.getConnection() == null) return;

        long now = System.nanoTime();
        long elapsed = (now - sentAt) / 1_000_000L;
        if (elapsed < (pending ? TIMEOUT_MS : delay.get().longValue())) return;

        sentAt = now;
        pending = true;
        mc.getConnection().send(new ServerboundCommandSuggestionPacket(ID, "/w "));
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (mc.getConnection() == null) return;

        if (fastKeepAlive.get() && event.packet instanceof ClientboundKeepAlivePacket keepAlive) {
            mc.getConnection().send(new ServerboundKeepAlivePacket(keepAlive.getId()));
            event.cancel();
            return;
        }
        if (!(event.packet instanceof ClientboundCommandSuggestionsPacket packet) || packet.id() != ID || !pending) return;

        int ping = (int) ((System.nanoTime() - sentAt) / 1_000_000L);
        pending = false;

        if (spikeNotifier.get() && latency > 0 && ping - latency > threshold.get()) {
            ChatUtils.info("Your ping has spiked to (highlight)%dms(default) from (highlight)%dms(default)!", ping, latency);
        }
        latency = ping;
    }

    @Override
    public String getInfoString() {
        return latency + "ms";
    }
}
