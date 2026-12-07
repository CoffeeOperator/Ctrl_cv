package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

public class AntiTrap extends Module {
    public enum Mode {
        Crystal(v(1,0,0), v(0,0,1), v(-1,0,0), v(0,0,-1), v(1,0,-1), v(1,0,1), v(-1,0,-1), v(-1,0,1),
            v(1,1,0), v(0,1,1), v(-1,1,0), v(0,1,-1), v(1,1,-1), v(1,1,1), v(-1,1,-1), v(-1,1,1)),
        FacePlace(v(1,1,0), v(0,1,1), v(-1,1,0), v(0,1,-1), v(1,2,0), v(0,2,1), v(-1,2,0), v(0,2,-1)),
        Bomb(v(0,3,0)),
        Fill(v(2,0,0), v(0,0,2), v(-2,0,0), v(0,0,-2), v(2,1,0), v(0,1,2), v(-2,1,0), v(0,1,-2));

        final Vec3i[] offsets;
        Mode(Vec3i... offsets) { this.offsets = offsets; }
        private static Vec3i v(int x, int y, int z) { return new Vec3i(x, y, z); }
    }

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Mode> mode = sg.add(new EnumSetting.Builder<Mode>()
        .name("mode").description("Crystal blocks with a crystal, FacePlace/Fill/Bomb use obsidian.")
        .defaultValue(Mode.Crystal).build());
    private final Setting<Boolean> expand = sg.add(new BoolSetting.Builder()
        .name("expand").description("Cover your whole hitbox when you are not centered on a block.")
        .defaultValue(true).build());
    private final Setting<Boolean> opening = sg.add(new BoolSetting.Builder()
        .name("crystal-opening").description("FacePlace/Fill: leave a gap on the side facing the nearest enemy.")
        .defaultValue(false).build());
    private final Setting<Boolean> silentSwap = sg.add(new BoolSetting.Builder()
        .name("silent-swap").description("Swap back to your previous slot after placing.").defaultValue(true).build());
    private final Setting<Integer> blocks = sg.add(new IntSetting.Builder()
        .name("blocks-per-tick").defaultValue(1).range(1, 8).sliderRange(1, 8).build());
    private final Setting<Integer> confirm = sg.add(new IntSetting.Builder()
        .name("confirm-ms").description("Time for the server to confirm placements.")
        .defaultValue(100).range(0, 1000).sliderRange(0, 1000).build());
    private final Setting<Integer> timeOut = sg.add(new IntSetting.Builder()
        .name("toggle-timeout").description("Minimum ms between activations.")
        .defaultValue(400).range(0, 1000).sliderRange(0, 1000).build());
    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder().name("rotate").defaultValue(true).build());
    private final Setting<Boolean> swing = sg.add(new BoolSetting.Builder().name("swing").defaultValue(false).build());
    private final Setting<Boolean> keepSearching = sg.add(new BoolSetting.Builder()
        .name("keep-searching").description("Crystal: stay on until a position is found.").defaultValue(true).build());
    private final Setting<Boolean> highFill = sg.add(new BoolSetting.Builder()
        .name("high-fill").description("Fill: also fill positions above feet level.").defaultValue(false).build());
    private final Setting<Boolean> highFacePlace = sg.add(new BoolSetting.Builder()
        .name("high-face-place").description("FacePlace: include the highest layer.").defaultValue(false).build());
    private final Setting<Boolean> autoOff = sg.add(new BoolSetting.Builder()
        .name("auto-off").description("Disable when you move to another block.").defaultValue(true).build());

    private final Map<BlockPos, Long> placed = new HashMap<>();
    private BlockPos startPos;
    private long lastToggle;
    private int minX, maxX, minZ, maxZ, baseY;

    public AntiTrap() {
        super(AddonTemplate.CATEGORY, "anti-trap", "Blocks possible AutoTrap positions around you.");
    }

    @Override
    public void onActivate() {
        long now = System.currentTimeMillis();
        if (mc.player == null || mc.level == null || now - lastToggle < timeOut.get()) {
            toggle();
            return;
        }
        lastToggle = now;
        startPos = mc.player.blockPosition();
        placed.clear();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (autoOff.get() && !mc.player.blockPosition().equals(startPos)) {
            toggle();
            return;
        }
        updateFootprint();
        if (mode.get() == Mode.Crystal) doCrystal();
        else doBlocks();
    }

    private void updateFootprint() {
        BlockPos p = mc.player.blockPosition();
        baseY = p.getY();
        if (expand.get()) {
            AABB bb = mc.player.getBoundingBox();
            minX = Mth.floor(bb.minX);
            maxX = Math.max(minX, Mth.floor(bb.maxX - 1.0E-4));
            minZ = Mth.floor(bb.minZ);
            maxZ = Math.max(minZ, Mth.floor(bb.maxZ - 1.0E-4));
        } else {
            minX = maxX = p.getX();
            minZ = maxZ = p.getZ();
        }
    }

    private List<BlockPos> positionsFor(Vec3i o) {
        int x0 = o.getX() > 0 ? maxX + o.getX() : o.getX() < 0 ? minX + o.getX() : minX;
        int x1 = o.getX() == 0 ? maxX : x0;
        int z0 = o.getZ() > 0 ? maxZ + o.getZ() : o.getZ() < 0 ? minZ + o.getZ() : minZ;
        int z1 = o.getZ() == 0 ? maxZ : z0;
        List<BlockPos> list = new ArrayList<>();
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) list.add(new BlockPos(x, baseY + o.getY(), z));
        }
        return list;
    }

    private void doBlocks() {
        FindItemResult obby = InvUtils.findInHotbar(Items.OBSIDIAN);
        if (!obby.found()) {
            error("No obsidian found.");
            toggle();
            return;
        }

        long now = System.currentTimeMillis();
        placed.values().removeIf(t -> now - t > confirm.get());

        if (!silentSwap.get() && !obby.isOffhand()) InvUtils.swap(obby.slot(), false);

        final Player foe = opening.get() ? TargetUtils.getPlayerTarget(12, SortPriority.LowestDistance) : null;
        Direction gap = null;
        if (foe != null) {
            double dx = foe.getX() - mc.player.getX(), dz = foe.getZ() - mc.player.getZ();
            gap = Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
        }

        int count = 0;
        for (Vec3i o : mode.get().offsets) {
            if (count >= blocks.get()) break;
            List<BlockPos> list = positionsFor(o);

            if (gap != null && (o.getX() == 0 || o.getZ() == 0) && o.getX() * gap.getStepX() + o.getZ() * gap.getStepZ() > 0) {
                list.stream().min(Comparator.comparingDouble(p -> foe.distanceToSqr(Vec3.atCenterOf(p)))).ifPresent(list::remove);
            }

            for (BlockPos pos : list) {
                if (count >= blocks.get()) break;
                if (mode.get() == Mode.Fill) {
                    if (mc.level.getBlockState(pos.offset(-Integer.signum(o.getX()), 0, -Integer.signum(o.getZ()))).is(Blocks.BEDROCK)) continue;
                    if (!highFill.get() && pos.getY() > baseY) continue;
                }
                if (mode.get() == Mode.FacePlace && !highFacePlace.get() && pos.getY() > baseY + 1) continue;
                if (placed.containsKey(pos)) continue;

                if (BlockUtils.place(pos, obby, rotate.get(), 10, swing.get(), true)) {
                    placed.put(pos, now);
                    count++;
                }
            }
        }
    }

    private void doCrystal() {
        if (!mc.level.getEntitiesOfClass(EndCrystal.class,
            new AABB(minX, baseY, minZ, maxX + 1, baseY + 3, maxZ + 1)).isEmpty()) {
            toggle();
            return;
        }

        Set<BlockPos> candidates = new LinkedHashSet<>();
        for (Vec3i o : Mode.Crystal.offsets) candidates.addAll(positionsFor(o));

        List<BlockPos> positions = new ArrayList<>();
        for (BlockPos base : candidates) {
            var state = mc.level.getBlockState(base);
            if ((state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK))
                && mc.level.getBlockState(base.above()).isAir()
                && mc.level.getEntities((Entity) null, new AABB(base.above()), e -> !e.isSpectator()).isEmpty()) {
                positions.add(base);
            }
        }

        if (positions.isEmpty()) {
            if (!keepSearching.get()) toggle();
            return;
        }

        FindItemResult crystal = InvUtils.findInHotbar(Items.END_CRYSTAL);
        if (!crystal.found()) {
            error("No crystals found.");
            toggle();
            return;
        }

        Player target = TargetUtils.getPlayerTarget(12, SortPriority.LowestDistance);
        if (target != null) {
            positions.sort(Comparator.comparingDouble(p -> target.distanceToSqr(Vec3.atCenterOf(p))));
        }

        BlockPos base = positions.get(positions.size() - 1);
        Vec3 hit = Vec3.atCenterOf(base).add(0, 0.5, 0);

        if (rotate.get()) {
            Rotations.rotate(Rotations.getYaw(hit), Rotations.getPitch(hit), 50, () -> placeCrystal(base, hit, crystal));
        } else {
            placeCrystal(base, hit, crystal);
        }
    }

    private void placeCrystal(BlockPos base, Vec3 hit, FindItemResult crystal) {
        boolean offhand = crystal.isOffhand();
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (!offhand) InvUtils.swap(crystal.slot(), silentSwap.get());

        mc.gameMode.useItemOn(mc.player, hand, new BlockHitResult(hit, Direction.UP, base, false));
        if (swing.get()) mc.player.swing(hand);
        else mc.getConnection().send(new ServerboundSwingPacket(hand));

        if (!offhand && silentSwap.get()) InvUtils.swapBack();
        toggle();
    }

    @Override
    public String getInfoString() {
        return mode.get().name();
    }
}
