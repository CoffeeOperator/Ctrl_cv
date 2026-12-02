package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.entity.EntityAddedEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class AutoTrapPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> range = sg.add(new DoubleSetting.Builder().name("range").defaultValue(5).min(1).sliderMax(6.5).build());
    private final Setting<Integer> blocksPerTick = sg.add(new IntSetting.Builder().name("blocks-per-tick").defaultValue(2).min(1).sliderMax(8).build());
    private final Setting<Integer> delay = sg.add(new IntSetting.Builder().name("delay").defaultValue(0).min(0).sliderMax(10).build());
    private final Setting<Boolean> sequential = sg.add(new BoolSetting.Builder().name("sequential").defaultValue(false).build());
    private final Setting<Boolean> head = sg.add(new BoolSetting.Builder().name("head").defaultValue(true).build());
    private final Setting<Boolean> face = sg.add(new BoolSetting.Builder().name("face").defaultValue(true).build());
    private final Setting<Boolean> legs = sg.add(new BoolSetting.Builder().name("legs").defaultValue(false).build());
    private final Setting<Boolean> below = sg.add(new BoolSetting.Builder().name("below").defaultValue(false).build());
    private final Setting<Boolean> antiStep = sg.add(new BoolSetting.Builder().name("anti-step").defaultValue(false).build());
    private final Setting<Boolean> onlyPhased = sg.add(new BoolSetting.Builder().name("only-phased").defaultValue(false).build());
    private final Setting<Boolean> ignoreNakeds = sg.add(new BoolSetting.Builder().name("ignore-nakeds").defaultValue(false).build());
    private final Setting<Boolean> ignoreCrawl = sg.add(new BoolSetting.Builder().name("ignore-crawl").defaultValue(false).build());
    private final Setting<Boolean> stationaryOnly = sg.add(new BoolSetting.Builder().name("stationary-only").defaultValue(false).build());
    private final Setting<Boolean> logouts = sg.add(new BoolSetting.Builder().name("logouts").defaultValue(false).build());
    private final Setting<Boolean> predict = sg.add(new BoolSetting.Builder().name("prediction").defaultValue(true).build());
    private final Setting<Boolean> onlyObby = sg.add(new BoolSetting.Builder().name("only-obby").defaultValue(false).build());
    private final Setting<Boolean> airPlace = sg.add(new BoolSetting.Builder().name("air-place").defaultValue(false).build());
    private final Setting<Boolean> raytrace = sg.add(new BoolSetting.Builder().name("raytrace-sort").defaultValue(false).build());
    private final Setting<Boolean> attack = sg.add(new BoolSetting.Builder().name("attack-crystals").defaultValue(false).build());
    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder().name("rotate").defaultValue(true).build());
    private final Setting<Boolean> autoDisable = sg.add(new BoolSetting.Builder().name("complete-disable").defaultValue(false).build());

    private final Map<UUID, Player> seen = new HashMap<>();
    private final Map<UUID, Player> ghosts = new HashMap<>();
    private DimensionType lastDimension;
    private Player target;
    private int timer;
    private boolean handled;

    public AutoTrapPlus() {
        super(AddonTemplate.CATEGORY, "auto-trap-plus", "Traps your enemies with obsidian.");
    }

    @Override
    public void onActivate() {
        timer = 0;
        target = null;
        handled = false;
        seen.clear();
        ghosts.clear();
        lastDimension = mc.level.dimensionType();
    }

    @Override
    public void onDeactivate() {
        seen.clear();
        ghosts.clear();
    }

    @Override
    public String getInfoString() {
        return target == null ? null : target.getGameProfile().name();
    }

    @EventHandler
    private void onEntityAdded(EntityAddedEvent event) {
        if (event.entity instanceof Player) ghosts.remove(event.entity.getUUID());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        trackLogouts();
        handled = false;
        target = findTarget();
        if (target == null || timer++ < delay.get()) return;
        if (cycle()) timer = 0;
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (!sequential.get() || !(event.packet instanceof ClientboundBlockUpdatePacket)) return;
        mc.execute(() -> {
            if (isActive() && target != null && !handled) handled = cycle();
        });
    }

    private void trackLogouts() {
        DimensionType dimension = mc.level.dimensionType();
        if (dimension != lastDimension) {
            seen.clear();
            ghosts.clear();
        }
        lastDimension = dimension;

        Set<UUID> online = new HashSet<>();
        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) online.add(info.getProfile().id());

        for (Map.Entry<UUID, Player> e : seen.entrySet()) {
            if (online.contains(e.getKey())) continue;
            Player last = e.getValue();
            RemotePlayer ghost = new RemotePlayer(mc.level, last.getGameProfile());
            ghost.setPos(last.getX(), last.getY(), last.getZ());
            ghost.setYRot(last.getYRot());
            ghost.setOldPosAndRot();
            ghosts.put(e.getKey(), ghost);
        }

        seen.keySet().removeIf(id -> !online.contains(id));
        for (Player p : mc.level.players()) {
            if (p != mc.player) seen.put(p.getUUID(), p);
        }
    }

    private boolean cycle() {
        List<BlockPos> positions = getPositions();
        if (positions.isEmpty()) {
            if (autoDisable.get()) toggle();
            return false;
        }

        FindItemResult item = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!item.found() && !onlyObby.get()) item = InvUtils.findInHotbar(Items.CRYING_OBSIDIAN, Items.ENDER_CHEST);
        if (!item.found()) return false;

        int placed = 0;
        for (BlockPos pos : positions) {
            if (placed >= blocksPerTick.get()) break;
            if (attack.get()) {
                for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, new AABB(pos))) {
                    mc.gameMode.attack(mc.player, crystal);
                    mc.player.swing(InteractionHand.MAIN_HAND);
                }
            }
            if (BlockUtils.place(pos, item, rotate.get(), 150, true, false)) placed++;
        }
        return placed > 0;
    }

    private List<BlockPos> getPositions() {
        List<BlockPos> positions = collect(new HashSet<>(), BlockPos.containing(targetPos(target)));
        positions.removeIf(this::shouldSkip);
        sort(positions);

        AABB top = topBounds(target);
        for (BlockPos p : positions) {
            if (top.contains(Vec3.atCenterOf(p))) {
                positions.remove(p);
                positions.addFirst(p);
                break;
            }
        }
        return positions;
    }

    private List<BlockPos> collect(Set<BlockPos> visited, BlockPos origin) {
        List<BlockPos> out = new ArrayList<>();
        visited.add(origin);
        int h = (int) Math.ceil(target.getBbHeight());

        List<int[]> offsets = new ArrayList<>();
        if (below.get()) offsets.add(new int[]{0, -1, 0});
        for (int y = 0; y < h; y++) {
            boolean legLevel = y == 0 && h > 1;
            if (legLevel ? !legs.get() : !face.get()) continue;
            for (Direction d : Direction.Plane.HORIZONTAL) offsets.add(new int[]{d.getStepX(), y, d.getStepZ()});
        }
        if (head.get()) offsets.add(new int[]{0, h, 0});
        if (antiStep.get()) offsets.add(new int[]{0, h + 1, 0});

        for (int[] o : offsets) {
            BlockPos p = origin.offset(o[0], o[1], o[2]);
            if (!mc.level.getBlockState(p).canBeReplaced()) continue;

            if (o[1] == 0 && !visited.contains(p) && !mc.level.getEntitiesOfClass(Player.class, new AABB(p)).isEmpty()) {
                out.addAll(collect(visited, p));
                continue;
            }

            if (!airPlace.get() && !supported(p, out)) {
                BlockPos support = Arrays.stream(Direction.values())
                    .map(p::relative)
                    .sorted(Comparator.comparingDouble(this::supportKey))
                    .filter(n -> canPlaceAt(n) && supported(n, out))
                    .findFirst().orElse(null);
                if (support != null) out.add(support);
            }
            out.add(p);
        }

        if (h > 1 && !legs.get() && !(head.get() && !face.get())) {
            int baseY = target.blockPosition().getY();
            out.removeIf(p -> p.getY() == baseY);
        }
        out.remove(origin);
        return out;
    }

    private boolean shouldSkip(BlockPos p) {
        if (!canPlaceAt(p)) return true;
        for (EndCrystal c : mc.level.getEntitiesOfClass(EndCrystal.class, new AABB(p.above()))) {
            if (c.blockPosition().equals(p.above())) return true;
        }
        if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(p)) > range.get()) return true;
        if (!legs.get() && target.getBbHeight() > 1f && p.getY() == target.blockPosition().getY()) {
            return !mc.level.getBlockState(p.above()).canBeReplaced();
        }
        return false;
    }

    private boolean canPlaceAt(BlockPos p) {
        if (!BlockUtils.canPlace(p, false)) return false;
        return mc.level.getEntities((Entity) null, new AABB(p),
            e -> e.isAlive() && !e.isSpectator() && !(e instanceof ItemEntity) && !(attack.get() && e instanceof EndCrystal)).isEmpty();
    }

    private boolean supported(BlockPos pos, Collection<BlockPos> planned) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            if (planned.contains(n) || !mc.level.getBlockState(n).canBeReplaced()) return true;
        }
        return false;
    }

    private double supportKey(BlockPos p) {
        return raytrace.get() ? -mc.player.position().distanceToSqr(Vec3.atCenterOf(p)) : p.getY();
    }

    private void sort(List<BlockPos> list) {
        if (predict.get()) {
            if (target.isFallFlying()) {
                Vec3 move = new Vec3(target.getX() - target.xo, target.getY() - target.yo, target.getZ() - target.zo).normalize();
                Vec3 predicted = target.position().add(move.scale(8));
                list.sort(Comparator.comparingDouble(p -> Vec3.atCenterOf(p).distanceToSqr(predicted)));
            } else {
                float yaw = target.getYRot();
                list.sort(Comparator.comparingDouble(p -> Mth.degreesDifferenceAbs(yaw, (float) Rotations.getYaw(Vec3.atCenterOf(p)))));
            }
        } else {
            list.sort(Comparator.comparingInt(p -> -p.getY()));
            if (raytrace.get()) list.sort(Comparator.comparingDouble(p -> -mc.player.position().distanceTo(Vec3.atCenterOf(p))));
        }
    }

    private AABB topBounds(Entity e) {
        double minY = Math.ceil(e.getY() + e.getBbHeight()) + 1;
        return e.getBoundingBox().setMinY(minY).setMaxY(minY + 1);
    }

    private Vec3 targetPos(Player p) {
        if (!predict.get() || ghosts.containsValue(p) || mc.getConnection() == null) return p.position();
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        int ticks = info == null ? 0 : Mth.clamp(info.getLatency() / 50, 0, 5);
        return p.position().add((p.getX() - p.xo) * ticks, 0, (p.getZ() - p.zo) * ticks);
    }

    private Player findTarget() {
        List<Player> candidates = new ArrayList<>(mc.level.players());
        if (logouts.get()) candidates.addAll(ghosts.values());

        Player best = null;
        float bestDiff = Float.MAX_VALUE;
        for (Player p : candidates) {
            if (!valid(p)) continue;
            float diff = Mth.degreesDifferenceAbs(mc.player.getYRot(), (float) Rotations.getYaw(p));
            if (diff < bestDiff) {
                best = p;
                bestDiff = diff;
            }
        }
        return best;
    }

    private boolean valid(Player p) {
        if (p == mc.player || !p.isAlive() || p.isDeadOrDying() || Friends.get().isFriend(p)) return false;
        if (ignoreNakeds.get() && naked(p)) return false;
        if (onlyPhased.get() && !phased(p)) return false;
        if (ignoreCrawl.get() && p.getBbHeight() <= 1f && !p.isFallFlying()) return false;

        if (stationaryOnly.get() && !ghosts.containsValue(p)) {
            double speed = Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) * 20 * 3.6;
            if (speed > 20 || !p.onGround() || Math.abs(p.yo - p.getY()) > 0.6) return false;
        }

        double max = p.isFallFlying() ? 14 : range.get() + 2;
        return targetPos(p).distanceTo(mc.player.getEyePosition()) <= max;
    }

    private boolean naked(Player p) {
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            if (!p.getItemBySlot(s).isEmpty()) return false;
        }
        return true;
    }

    private boolean phased(Player p) {
        if (p.isFallFlying()) return false;
        BlockPos bp = BlockPos.containing(p.getX(), p.getY() + 0.1, p.getZ());
        return !mc.level.getBlockState(bp).getCollisionShape(mc.level, bp).isEmpty();
    }
}
