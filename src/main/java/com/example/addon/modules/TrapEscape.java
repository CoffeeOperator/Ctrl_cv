package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public class TrapEscape extends Module {
    private static final int ROTATION_PRIORITY = 170;

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> rotate = sg.add(new BoolSetting.Builder()
        .name("rotate").description("Rotate when placing and interacting.").defaultValue(true).build());

    private final Setting<Boolean> onlyTrapped = sg.add(new BoolSetting.Builder()
        .name("only-trapped").description("Only run when webbed or capped.").defaultValue(true).build());

    private final Setting<Integer> delay = sg.add(new IntSetting.Builder()
        .name("delay").description("Ticks between actions.").defaultValue(1).min(0).sliderMax(10).build());

    private record Placement(BlockPos neighbour, Direction face, Vec3 hit) {
    }

    private int timer;
    private boolean actPending;

    public TrapEscape() {
        super(AddonTemplate.CATEGORY, "trap-escape", "Mines webs and places a trapdoor to force crawling out of a hole.");
    }

    @Override
    public void onActivate() {
        timer = 0;
        actPending = false;
    }

    @Override
    public void onDeactivate() {
        actPending = false;
    }

    // Planning: only decides whether this is an action tick
    @EventHandler
    private void onTick(TickEvent.Pre event) {
        actPending = false;
        if (mc.player == null || mc.level == null) return;

        if (timer > 0) {
            timer--;
            return;
        }

        actPending = true;
    }

    // Acting: rotation and placement happen here so the manager can order them
    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending) return;
        actPending = false;

        if (mc.player == null || mc.level == null) return;

        BlockPos feet = mc.player.blockPosition();
        BlockPos eye = BlockPos.containing(mc.player.getEyePosition());

        if (!inHole(feet)) return;

        boolean feetWeb = isWeb(feet), eyeWeb = isWeb(eye);
        boolean capped = !mc.level.getBlockState(eye.above()).isAir();
        if (onlyTrapped.get() && !feetWeb && !eyeWeb && !capped) return;

        timer = delay.get();

        // Breaking never rotated before, so it still doesn't
        if (feetWeb) { BlockUtils.breakBlock(feet, true); return; }
        if (eyeWeb) { BlockUtils.breakBlock(eye, true); return; }

        BlockState state = mc.level.getBlockState(eye);
        if (state.getBlock() instanceof TrapDoorBlock) {
            if (state.getValue(BlockStateProperties.OPEN)) {
                Vec3 hitPos = Vec3.atCenterOf(eye);

                if (rotate.get() && !look(hitPos)) return;

                BlockUtils.interact(new BlockHitResult(hitPos, Direction.UP, eye, false), InteractionHand.MAIN_HAND, true);
            }
            return;
        }

        if (!state.canBeReplaced()) return;

        FindItemResult trapdoor = InvUtils.findInHotbar(s -> s.getItem() instanceof BlockItem b && b.getBlock() instanceof TrapDoorBlock);
        if (!trapdoor.found()) return;

        Placement placement = findPlacement(eye);
        if (placement == null) return;

        if (rotate.get() && !look(placement.hit())) return;

        boolean offhand = trapdoor.isOffhand();
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

        if (!offhand) InvUtils.swap(trapdoor.slot(), true);

        mc.gameMode.useItemOn(mc.player, hand, new BlockHitResult(
            placement.hit(), placement.face(), placement.neighbour(), false
        ));
        mc.player.swing(hand);

        if (!offhand) InvUtils.swapBack();
    }

    /** Returns false if a higher priority module owns this tick's rotation; retries next tick without the delay. */
    private boolean look(Vec3 hit) {
        if (RotationManager.get().requestRotation(RotationManager.getRotationsToPosition(hit), ROTATION_PRIORITY)) return true;

        timer = 0;
        return false;
    }

    private Placement findPlacement(BlockPos pos) {
        Vec3 eyes = mc.player.getEyePosition();
        Placement best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Direction d : Direction.values()) {
            BlockPos neighbour = pos.relative(d);
            BlockState state = mc.level.getBlockState(neighbour);
            if (state.canBeReplaced() || isClickable(state)) continue;

            // The face of pos that touches the neighbour is also the neighbour's opposite face
            Vec3 hit = Vec3.atCenterOf(pos).add(d.getStepX() * 0.5, d.getStepY() * 0.5, d.getStepZ() * 0.5);
            double distance = eyes.distanceToSqr(hit);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = new Placement(neighbour, d.getOpposite(), hit);
            }
        }

        return best;
    }

    private boolean isClickable(BlockState state) {
        Block block = state.getBlock();
        return block instanceof EntityBlock
            || block instanceof CraftingTableBlock
            || block instanceof AnvilBlock
            || block instanceof DoorBlock
            || block instanceof TrapDoorBlock
            || block instanceof FenceGateBlock
            || block instanceof ButtonBlock
            || block instanceof LeverBlock;
    }

    private boolean isWeb(BlockPos pos) {
        return mc.level.getBlockState(pos).is(Blocks.COBWEB);
    }

    private boolean inHole(BlockPos pos) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (mc.level.getBlockState(pos.relative(d)).getCollisionShape(mc.level, pos.relative(d)).isEmpty()) return false;
        }
        return true;
    }
}
