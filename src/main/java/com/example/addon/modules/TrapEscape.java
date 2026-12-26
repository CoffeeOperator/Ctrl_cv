package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import com.example.addon.managers.SwapManager;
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

    // CHANGED: new setting. Normal = swap to the trapdoor and stay. Silent = swap in, place, swap back.
    private final Setting<SwapManager.Mode> swapMode = sg.add(new EnumSetting.Builder<SwapManager.Mode>()
        .name("swap-mode").description("Normal stays on the trapdoor after swapping. Silent swaps in, places, and swaps back.")
        .defaultValue(SwapManager.Mode.Silent).build());

    private final Setting<Integer> delay = sg.add(new IntSetting.Builder()
        .name("delay").description("Ticks between actions.").defaultValue(1).min(0).sliderMax(10).build());

    private record Placement(BlockPos neighbour, Direction face, Vec3 hit) {
    }

    private int timer;
    private boolean actPending;

    public TrapEscape() {
        super(AddonTemplate.CATEGORY, "trap-escape", "Mines webs, then places a trapdoor above you to force crawling.");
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

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending) return;
        actPending = false;

        if (mc.player == null || mc.level == null) return;

        BlockPos feet = mc.player.blockPosition();
        BlockPos head = feet.above();
        BlockState state = mc.level.getBlockState(head);

        if (state.getBlock() instanceof TrapDoorBlock && !state.getValue(BlockStateProperties.OPEN)) {
            info("Trapdoor closed, crawling.");
            toggle();
            return;
        }

        timer = delay.get();

        if (isWeb(feet)) { BlockUtils.breakBlock(feet, true); return; }
        if (isWeb(head)) { BlockUtils.breakBlock(head, true); return; }

        if (state.getBlock() instanceof TrapDoorBlock) {
            Vec3 hitPos = Vec3.atCenterOf(head);
            if (rotate.get() && !look(hitPos)) return;

            BlockUtils.interact(new BlockHitResult(hitPos, Direction.UP, head, false), InteractionHand.MAIN_HAND, true);
            return;
        }

        if (!state.canBeReplaced()) {
            warning("Head block is blocked.");
            toggle();
            return;
        }

        FindItemResult trapdoor = InvUtils.findInHotbar(s -> s.getItem() instanceof BlockItem b && b.getBlock() instanceof TrapDoorBlock);
        if (!trapdoor.found()) {
            warning("No trapdoor in hotbar.");
            toggle();
            return;
        }

        Placement placement = findPlacement(head);
        if (placement == null) {
            warning("No side block to place against.");
            toggle();
            return;
        }

        if (rotate.get() && !look(placement.hit())) return;

        InteractionHand hand = trapdoor.isOffhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

        // CHANGED: SwapManager does the swap. If it can't bring the trapdoor into use, nothing is placed.
        SwapManager.get().run(trapdoor, swapMode.get(), () -> {
            mc.gameMode.useItemOn(mc.player, hand, new BlockHitResult(
                placement.hit(), placement.face(), placement.neighbour(), false
            ));
            mc.player.swing(hand);
        });
    }

    private boolean look(Vec3 hit) {
        if (RotationManager.get().requestRotation(RotationManager.getRotationsToPosition(hit), ROTATION_PRIORITY)) return true;

        timer = 0;
        return false;
    }

    private Placement findPlacement(BlockPos head) {
        BlockPos cap = head.above();
        BlockState capState = mc.level.getBlockState(cap);

        if (!capState.canBeReplaced() && !isClickable(capState)) {
            return new Placement(cap, Direction.DOWN, new Vec3(head.getX() + 0.5, head.getY() + 1.0, head.getZ() + 0.5));
        }

        Vec3 eyes = mc.player.getEyePosition();
        Placement best = null;
        double bestDistance = Double.MAX_VALUE;

        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos neighbour = head.relative(d);
            BlockState state = mc.level.getBlockState(neighbour);
            if (state.canBeReplaced() || isClickable(state)) continue;

            Vec3 hit = new Vec3(head.getX() + 0.5 + d.getStepX() * 0.5, head.getY() + 0.25, head.getZ() + 0.5 + d.getStepZ() * 0.5);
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
}
