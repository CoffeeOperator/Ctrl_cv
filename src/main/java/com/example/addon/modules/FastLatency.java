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
    private static final long TIMEOUT_MS = 1000L;
    private static final int BASE_ID = 1000;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Double> delay = sgGeneral.add(new DoubleSetting.Builder()
        .name("delay")
        .description("Milliseconds between latency checks. Low values can get you kicked.")
        .defaultValue(1000.0)
        .min(100.0)
        .sliderMax(5000.0)
        .build()
    );

    private final Setting<Boolean> fastKeepAlive = sgGeneral.add(new BoolSetting.Builder()
        .name("fast-keep-alive")
        .description("Replies to keep-alive packets immediately instead of waiting for the main thread.")
        .defaultValue(false)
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
    private volatile int currentId = BASE_ID;

    public FastLatency() {
        super(AddonTemplate.CATEGORY, "fast-latency", "Measures round-trip latency and answers keep-alives instantly.");
    }

    @Override
    public void onActivate() {
        pending = false;
        latency = 0;
        sentAt = 0L;
        currentId = BASE_ID;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.getConnection() == null) return;

        long now = System.nanoTime();
        long elapsed = (now - sentAt) / 1_000_000L;
        if (elapsed < (pending ? TIMEOUT_MS : delay.get().longValue())) return;

        sentAt = now;
        pending = true;
        currentId++;
        mc.getConnection().send(new ServerboundCommandSuggestionPacket(currentId, "/w "));
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (mc.getConnection() == null) return;

        if (fastKeepAlive.get() && event.packet instanceof ClientboundKeepAlivePacket keepAlive) {
            mc.getConnection().send(new ServerboundKeepAlivePacket(keepAlive.getId()));
            event.cancel();
            return;
        }

        if (!(event.packet instanceof ClientboundCommandSuggestionsPacket packet)) return;
        if (!pending || packet.id() != currentId) return;

        int ping = (int) ((System.nanoTime() - sentAt) / 1_000_000L);
        pending = false;
        event.cancel();

        int previous = latency;
        latency = ping;

        if (spikeNotifier.get() && previous > 0 && ping - previous > threshold.get()) {
            mc.execute(() -> ChatUtils.info("Your ping has spiked to (highlight)%dms(default) from (highlight)%dms(default)!", ping, previous));
        }
    }

    @Override
    public String getInfoString() {
        return latency + "ms";
    }
}
