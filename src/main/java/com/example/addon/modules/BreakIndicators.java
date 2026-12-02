package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class BreakIndicators extends Module {
    private static final double BREAK_TIME_MS = 2500;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Boolean> doublemine = sgGeneral.add(new BoolSetting.Builder().name("doublemine-prediction").description("Marks a player's newest block as the rebreak when they mine two.").defaultValue(false).build());
    private final Setting<Double> rebreakCompletion = sgGeneral.add(new DoubleSetting.Builder().name("rebreak-completion").defaultValue(0.7).min(0).sliderMax(1.5).build());
    private final Setting<Double> completion = sgGeneral.add(new DoubleSetting.Builder().name("full-completion").defaultValue(1.0).min(0).sliderMax(1.5).build());
    private final Setting<Double> removeCompletion = sgGeneral.add(new DoubleSetting.Builder().name("force-remove-completion").defaultValue(1.3).min(0).sliderMax(1.5).build());
    private final Setting<Boolean> ignoreFriends = sgGeneral.add(new BoolSetting.Builder().name("ignore-friends").defaultValue(false).build());
    private final Setting<Boolean> holdRebreak = sgGeneral.add(new BoolSetting.Builder().name("hold-rebreak").description("Keeps finished blocks marked until that player mines another.").defaultValue(true).build());

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder().name("render").defaultValue(true).build());
    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>().name("shape-mode").defaultValue(ShapeMode.Both).visible(render::get).build());
    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder().name("side-color").defaultValue(new SettingColor(255, 0, 80, 10)).visible(() -> render.get() && shapeMode.get().sides()).build());
    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder().name("line-color").defaultValue(new SettingColor(255, 255, 255, 40)).visible(() -> render.get() && shapeMode.get().lines()).build());

    private final Map<BlockPos, Entry> breaks = new ConcurrentHashMap<>();

    public BreakIndicators() {
        super(AddonTemplate.CATEGORY, "break-indicators", "Tracks and renders blocks other players are breaking.");
    }

    @Override
    public void onActivate() {
        breaks.clear();
    }

    @Override
    public void onDeactivate() {
        breaks.clear();
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (mc.level == null || mc.player == null || !(event.packet instanceof ClientboundBlockDestructionPacket packet)) return;

        BlockPos pos = packet.getPos().immutable();
        int id = packet.getId();
        int stage = packet.getProgress();
        Entry existing = breaks.get(pos);

        if (stage < 0 || stage > 9) {
            if (existing != null && !existing.held && existing.entityId == id && !mc.level.getBlockState(pos).isAir()) breaks.remove(pos);
            return;
        }

        if (!BlockUtils.canBreak(pos, mc.level.getBlockState(pos))) return;

        long now = System.currentTimeMillis();
        if (holdRebreak.get()) breaks.values().removeIf(b -> b.held && b.entityId == id && !b.pos.equals(pos));

        if (existing != null) {
            if (existing.held) {
                existing.held = false;
                existing.startMs = now;
            }
            return;
        }

        Entity entity = mc.level.getEntity(id);
        if (doublemine.get() && entity instanceof Player) {
            List<Entry> mine = breaks.values().stream()
                .filter(b -> b.entityId == id && !b.held)
                .sorted(Comparator.comparingLong(b -> b.startMs))
                .toList();
            if (mine.size() >= 2) breaks.remove(mine.getLast().pos);
        }

        breaks.put(pos, new Entry(pos, id, entity, now));
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.level == null || mc.player == null) return;

        long now = System.currentTimeMillis();
        Iterator<Entry> it = breaks.values().iterator();
        while (it.hasNext()) {
            Entry e = it.next();
            if (e.held) continue;

            BlockState state = mc.level.getBlockState(e.pos);
            if (state.isAir() || e.progress(now) > removeCompletion.get() || !BlockUtils.canBreak(e.pos, state)) {
                if (holdRebreak.get()) e.held = true;
                else it.remove();
            }
        }

        if (!doublemine.get()) return;
        breaks.values().stream()
            .filter(e -> e.entity instanceof Player)
            .sorted(Comparator.comparingLong(e -> e.startMs))
            .collect(Collectors.groupingBy(e -> e.entityId))
            .values()
            .forEach(list -> {
                list.forEach(e -> e.rebreak = false);
                if (list.size() >= 2) list.getLast().rebreak = true;
            });
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || mc.level == null) return;

        long now = System.currentTimeMillis();
        for (Entry e : breaks.values()) {
            if (ignoreFriends.get() && e.entity instanceof Player p && Friends.get().isFriend(p)) continue;

            AABB shape = mc.level.getBlockState(e.pos).getShape(mc.level, e.pos).isEmpty()
                ? new AABB(0, 0, 0, 1, 1, 1)
                : mc.level.getBlockState(e.pos).getShape(mc.level, e.pos).bounds();

            double target = e.rebreak ? rebreakCompletion.get() : completion.get();
            double scale = e.held || target <= 0 ? 1 : Math.clamp(e.progress(now) / target, 0, 1);

            double cx = e.pos.getX() + (shape.minX + shape.maxX) / 2;
            double cy = e.pos.getY() + (shape.minY + shape.maxY) / 2;
            double cz = e.pos.getZ() + (shape.minZ + shape.maxZ) / 2;
            double hx = shape.getXsize() * scale / 2, hy = shape.getYsize() * scale / 2, hz = shape.getZsize() * scale / 2;

            event.renderer.box(cx - hx, cy - hy, cz - hz, cx + hx, cy + hy, cz + hz, sideColor.get(), lineColor.get(), shapeMode.get(), 0);
        }
    }

    public boolean isBreaking(BlockPos pos) {
        return breaks.containsKey(pos);
    }

    public boolean isBreakingByOther(BlockPos pos) {
        Entry e = breaks.get(pos);
        return e != null && mc.player != null && e.entityId != mc.player.getId();
    }

    public double getProgress(BlockPos pos) {
        Entry e = breaks.get(pos);
        if (e == null) return 0;
        return e.held ? 1 : Math.clamp(e.progress(System.currentTimeMillis()), 0, 1);
    }

    @Override
    public String getInfoString() {
        return String.valueOf(breaks.size());
    }

    private static final class Entry {
        final BlockPos pos;
        final int entityId;
        final Entity entity;
        long startMs;
        boolean rebreak, held;

        Entry(BlockPos pos, int entityId, Entity entity, long startMs) {
            this.pos = pos;
            this.entityId = entityId;
            this.entity = entity;
            this.startMs = startMs;
        }

        double progress(long now) {
            return (now - startMs) / BREAK_TIME_MS;
        }
    }
}
