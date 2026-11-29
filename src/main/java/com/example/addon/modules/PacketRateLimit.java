package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;

import java.util.ArrayDeque;
import java.util.Deque;

public class PacketRateLimit extends Module {
    public static volatile boolean bypass;

    private final SettingGroup sg = settings.getDefaultGroup();
    private final Setting<Integer> globalLimit = sg.add(new IntSetting.Builder()
        .name("global-limit").defaultValue(280).range(50, 1000).sliderMax(500).build());
    private final Setting<Integer> globalImportant = sg.add(new IntSetting.Builder()
        .name("global-important-limit").defaultValue(320).range(50, 1000).sliderMax(500).build());
    private final Setting<Integer> interactLimit = sg.add(new IntSetting.Builder()
        .name("interact-limit").defaultValue(90).range(20, 500).sliderMax(200).build());
    private final Setting<Integer> interactImportant = sg.add(new IntSetting.Builder()
        .name("interact-important-limit").defaultValue(100).range(20, 500).sliderMax(200).build());

    private final Deque<Long> global = new ArrayDeque<>();
    private final Deque<Long> interacts = new ArrayDeque<>();

    public PacketRateLimit() {
        super(AddonTemplate.CATEGORY, "packet-rate-limit", "Cancels outgoing packets that would exceed server rate limits.");
    }

    @Override
    public void onDeactivate() {
        synchronized (this) { global.clear(); interacts.clear(); }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private void onSend(PacketEvent.Send e) {
        Packet<?> p = e.packet;
        if (e.isCancelled() || bypass
            || p instanceof ServerboundMovePlayerPacket
            || p instanceof ServerboundKeepAlivePacket
            || p instanceof ServerboundAcceptTeleportationPacket
            || p instanceof ServerboundContainerClosePacket) return;

        long now = System.currentTimeMillis();
        boolean imp = isImportant(p), g = isGlobal(p), i = isInteract(p);

        synchronized (this) {
            int gc = count(global, now), ic = count(interacts, now);
            if (p instanceof ServerboundSwingPacket && ic >= interactLimit.get()) { e.cancel(); return; }
            if ((g && gc >= (imp ? globalImportant.get() : globalLimit.get()))
                || (i && ic >= (imp ? interactImportant.get() : interactLimit.get()))) { e.cancel(); return; }
            if (g) global.addLast(now);
            if (i) interacts.addLast(now);
        }
    }

    private static int count(Deque<Long> d, long now) {
        while (!d.isEmpty() && now - d.peekFirst() > 1000L) d.pollFirst();
        return d.size();
    }

    private static boolean isImportant(Packet<?> p) {
        if (p instanceof ServerboundPlayerActionPacket a) {
            Action act = a.getAction();
            return act == Action.ABORT_DESTROY_BLOCK || act == Action.START_DESTROY_BLOCK || act == Action.SWAP_ITEM_WITH_OFFHAND;
        }
        return p instanceof ServerboundPongPacket;
    }

    private static boolean isInteract(Packet<?> p) {
        return p instanceof ServerboundInteractPacket || p instanceof ServerboundPlayerActionPacket;
    }

    private static boolean isGlobal(Packet<?> p) {
        return p instanceof ServerboundInteractPacket
            || p instanceof ServerboundUseItemPacket
            || p instanceof ServerboundUseItemOnPacket
            || p instanceof ServerboundPlayerActionPacket
            || p instanceof ServerboundPongPacket;
    }
}
