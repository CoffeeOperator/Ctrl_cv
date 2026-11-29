package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class KillSay extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<List<String>> messages = sg.add(new StringListSetting.Builder()
        .name("messages").description("Use {name} for the victim's name.")
        .defaultValue(List.of("gg {name}")).build());
    private final Setting<Boolean> random = sg.add(new BoolSetting.Builder()
        .name("random").defaultValue(true).build());
    private final Setting<Boolean> whisper = sg.add(new BoolSetting.Builder()
        .name("whisper").defaultValue(false).build());
    private final Setting<String> whisperCommand = sg.add(new StringSetting.Builder()
        .name("whisper-command").defaultValue("w").visible(whisper::get).build());
    private final Setting<Boolean> ignoreFriends = sg.add(new BoolSetting.Builder()
        .name("ignore-friends").defaultValue(true).build());
    private final Setting<Integer> delay = sg.add(new IntSetting.Builder()
        .name("delay-ticks").defaultValue(0).min(0).sliderMax(100).build());
    private final Setting<Integer> window = sg.add(new IntSetting.Builder()
        .name("kill-window").description("Ticks after your last hit a death counts as your kill.")
        .defaultValue(100).min(5).sliderMax(200).build());

    private record Pending(int tick, String text, boolean isCommand) {}

    private final ArrayDeque<Pending> queue = new ArrayDeque<>();
    private final Map<UUID, Integer> targets = new HashMap<>();
    private int index, tickCount;

    public KillSay() {
        super(AddonTemplate.CATEGORY, "kill-say", "Sends a chat message when you kill a player.");
    }

    @Override
    public void onActivate() {
        queue.clear();
        targets.clear();
        index = tickCount = 0;
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        queue.clear();
        targets.clear();
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (!(event.entity instanceof Player p) || p == mc.player) return;
        if (ignoreFriends.get() && Friends.get().isFriend(p)) return;
        targets.put(p.getUUID(), tickCount);
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        tickCount++;
        if (mc.level == null || mc.player == null) return;

        targets.entrySet().removeIf(e -> {
            if (tickCount - e.getValue() > window.get()) return true;
            Player p = mc.level.getPlayerByUUID(e.getKey());
            if (p == null) return true;
            if (!p.isDeadOrDying()) return false;
            enqueue(p.getName().getString());
            return true;
        });

        while (!queue.isEmpty() && queue.peek().tick() <= tickCount) {
            Pending p = queue.poll();
            if (p.isCommand()) {
                if (mc.getConnection() != null) mc.getConnection().sendCommand(p.text());
            } else ChatUtils.sendPlayerMsg(p.text());
        }
    }

    private void enqueue(String name) {
        List<String> list = messages.get();
        if (list.isEmpty()) return;
        String line = random.get() ? list.get(ThreadLocalRandom.current().nextInt(list.size())) : list.get(index++ % list.size());
        String msg = line.replace("{name}", name);
        int when = tickCount + delay.get();

        if (whisper.get()) {
            String cmd = whisperCommand.get().trim();
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            queue.add(new Pending(when, cmd + " " + name + " " + msg, true));
        } else queue.add(new Pending(when, msg, false));
    }
}
