package com.example.addon.util;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.level.block.state.BlockState;

public final class HoleUtils {
    private static final Minecraft mc = Minecraft.getInstance();

    public record Hole(boolean safe, boolean trapped, BlockPos pos, Direction doubleDir) {}

    private HoleUtils() {}

    public static Hole classify(BlockPos pos) {
        return classify(pos, null);
    }

    public static boolean inHole(BlockPos pos) {
        return classify(pos, null) != null;
    }

    private static Hole classify(BlockPos pos, Direction from) {
        BlockState self = mc.level.getBlockState(pos);
        if (blocking(self) && !(self.getBlock() instanceof CarpetBlock)) return null;

        BlockPos floorPos = pos.below();
        BlockState floor = mc.level.getBlockState(floorPos);
        if (!blocking(floor) || floor.getBlock() instanceof Portal || floor.getBlock() instanceof LiquidBlock) return null;

        if (blocking(mc.level.getBlockState(pos.above()))) return null;
        boolean trapped = blocking(mc.level.getBlockState(pos.above(2)));

        boolean safe = unbreakableResistant(floorPos, floor);
        Direction dbl = null;

        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (from == d.getOpposite()) continue;
            BlockPos sidePos = pos.relative(d);
            BlockState side = mc.level.getBlockState(sidePos);
            if (!blocking(side)) {
                if (dbl != null || from != null) return null;
                Hole adj = classify(sidePos, d);
                if (adj == null) return null;
                if (!adj.trapped) trapped = false;
                if (safe) safe = adj.safe;
                dbl = d;
                continue;
            }
            if (side.is(Blocks.RESPAWN_ANCHOR) && !mc.level.dimension().equals(net.minecraft.world.level.Level.NETHER)) return null;
            if (weak(sidePos, side)) return null;
            if (resistant(side) && !unbreakableResistant(sidePos, side)) safe = false;
        }
        return new Hole(safe, trapped, pos.immutable(), dbl);
    }

    private static boolean blocking(BlockState s) {
        return !s.isAir() && !s.canBeReplaced() && !s.getCollisionShape(mc.level, BlockPos.ZERO).isEmpty();
    }

    private static boolean resistant(BlockState s) {
        return s.getBlock().getExplosionResistance() >= 600f;
    }

    private static boolean unbreakableResistant(BlockPos p, BlockState s) {
        return resistant(s) && s.getDestroySpeed(mc.level, p) == -1.0f;
    }

    private static boolean weak(BlockPos p, BlockState s) {
        return s.getBlock().getExplosionResistance() < 3f || s.getDestroySpeed(mc.level, p) == 0f;
    }
}
