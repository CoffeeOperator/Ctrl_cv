package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.entity.player.StartBreakingBlockEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.BreakIndicators;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.misc.Pool;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class SpeedMinev1 extends Module {
    public enum SwapMode { None, Normal, Silent }
    public enum RenderStyle { Grow, Static }
    public enum FilterMode { Off, Whitelist, Blacklist }
    public enum RebreakMode { Fast, Instant }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgSwap = settings.createGroup("Swap");
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Double> stopThreshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("stop-threshold")
        .description("Progress at which Stop is sent. Vanilla servers accept ~0.7.")
        .defaultValue(0.7)
        .min(0.7)
        .max(1.0)
        .sliderMax(1.0)
        .build()
    );

    private final Setting<Boolean> tpsSync = sgGeneral.add(new BoolSetting.Builder()
        .name("tps-sync")
        .description("Scales progress by server TPS to avoid early Stop on lag.")
        .defaultValue(true)
        .build()
    );

    private final Setting<FilterMode> filterMode = sgGeneral.add(new EnumSetting.Builder<FilterMode>()
        .name("block-filter")
        .description("Only packet-mine listed blocks (Whitelist) or skip them (Blacklist). Other blocks mine like vanilla.")
        .defaultValue(FilterMode.Off)
        .build()
    );

    private final Setting<List<Block>> filterBlocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("blocks")
        .description("Blocks used by the filter.")
        .defaultValue(Blocks.OBSIDIAN, Blocks.ENDER_CHEST)
        .visible(() -> filterMode.get() != FilterMode.Off)
        .build()
    );

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("range")
        .description("Max distance from your eyes to the block center. Targets outside it are dropped.")
        .defaultValue(5.2)
        .min(1.0)
        .sliderMax(6.0)
        .build()
    );

    private final Setting<Boolean> instantBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("instant-break")
        .description("If one tick of progress already reaches the stop threshold, sends Start+Stop in the same tick.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> grim = sgGeneral.add(new BoolSetting.Builder()
        .name("grim")
        .description("Sends an extra Start packet far above the target after each Start (Grim-style servers only).")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> noBreakDelay = sgGeneral.add(new BoolSetting.Builder()
        .name("no-break-delay")
        .description("Skips the delay between blocks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Delay between blocks in ticks.")
        .defaultValue(1)
        .min(0)
        .visible(() -> !noBreakDelay.get())
        .build()
    );

    private final Setting<Boolean> extraBreak = sgGeneral.add(new BoolSetting.Builder()
        .name("extra-break")
        .description("Mines two blocks at once using the server's delayed-destroy slot.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> antiQueue = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-queue")
        .description("Caps targets (1, or 2 with extra-break) by dropping the oldest.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> rebreak = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-rebreak")
        .description("Re-mines when the block type changes.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Keybind> rebreakBind = sgGeneral.add(new KeybindSetting.Builder()
        .name("rebreak-bind")
        .description("Hold this key to rebreak. If bound, rebreaking only triggers while held.")
        .defaultValue(Keybind.none())
        .visible(rebreak::get)
        .build()
    );

    private final Setting<RebreakMode> rebreakMode = sgGeneral.add(new EnumSetting.Builder<RebreakMode>()
        .name("rebreak-mode")
        .description("Instant: keeps the target and sends Stop the moment the block is back. Fast: re-arms the server with Abort+Stop+Start and counts progress while the block is gone.")
        .defaultValue(RebreakMode.Instant)
        .visible(rebreak::get)
        .build()
    );

    private final Setting<Double> instantDelay = sgGeneral.add(new DoubleSetting.Builder()
        .name("instant-delay")
        .description("Minimum seconds between Stop packets in Instant mode. 0 = every tick.")
        .defaultValue(0.0)
        .min(0.0)
        .sliderMax(2.0)
        .visible(() -> rebreak.get() && rebreakMode.get() == RebreakMode.Instant)
        .build()
    );

    private final Setting<Boolean> async = sgGeneral.add(new BoolSetting.Builder()
        .name("async")
        .description("Instant mode: keeps sending Stop while the block is gone so it lands the tick the server puts the block back, without waiting for your client to see it.")
        .defaultValue(false)
        .visible(() -> rebreak.get() && rebreakMode.get() == RebreakMode.Instant)
        .build()
    );

    private final Setting<Boolean> retryStop = sgGeneral.add(new BoolSetting.Builder()
        .name("retry-stop")
        .description("Resends Stop every tick until the block breaks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Rotates toward the block before starting.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> obscure = sgGeneral.add(new BoolSetting.Builder()
        .name("obscure-breaking-progress")
        .description("Spams abort packets to hide progress.")
        .defaultValue(false)
        .build()
    );

    private final Setting<SwapMode> swapMode = sgSwap.add(new EnumSetting.Builder<SwapMode>()
        .name("swap-mode")
        .description("How the best tool is selected for Stop.")
        .defaultValue(SwapMode.Silent)
        .build()
    );

    private final Setting<Boolean> notOnUse = sgSwap.add(new BoolSetting.Builder()
        .name("not-on-use")
        .description("Won't swap while using an item.")
        .defaultValue(true)
        .visible(() -> swapMode.get() != SwapMode.None)
        .build()
    );

    private final Setting<Boolean> swapBack = sgSwap.add(new BoolSetting.Builder()
        .name("swap-back")
        .description("Normal swap: stay on the tool while mining, return to your previous slot once the block is done.")
        .defaultValue(true)
        .visible(() -> swapMode.get() == SwapMode.Normal)
        .build()
    );

    private final Setting<Boolean> safeSwap = sgSwap.add(new BoolSetting.Builder()
        .name("safe-swap")
        .description("Won't swap tools at 4 health or less while holding a totem in the main hand.")
        .defaultValue(true)
        .visible(() -> swapMode.get() != SwapMode.None)
        .build()
    );

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render")
        .description("Renders mined blocks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<RenderStyle> renderStyle = sgRender.add(new EnumSetting.Builder<RenderStyle>()
        .name("render-style")
        .description("Grow expands a red-to-green box from the center; Static draws a full block.")
        .defaultValue(RenderStyle.Grow)
        .visible(render::get)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How shapes are rendered.")
        .defaultValue(ShapeMode.Both)
        .visible(render::get)
        .build()
    );

    private final Setting<Integer> growSideAlpha = sgRender.add(new IntSetting.Builder()
        .name("grow-side-alpha")
        .description("Side alpha opacity for the expanding gradient box.")
        .defaultValue(75)
        .range(0, 255)
        .sliderRange(0, 255)
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Grow)
        .build()
    );

    private final Setting<Integer> growLineAlpha = sgRender.add(new IntSetting.Builder()
        .name("grow-line-alpha")
        .description("Line alpha opacity for the expanding gradient box.")
        .defaultValue(235)
        .range(0, 255)
        .sliderRange(0, 255)
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Grow)
        .build()
    );

    private final Setting<SettingColor> readySideColor = sgRender.add(new ColorSetting.Builder()
        .name("ready-side-color")
        .description("Side color when ready.")
        .defaultValue(new SettingColor(0, 204, 0, 10))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Setting<SettingColor> readyLineColor = sgRender.add(new ColorSetting.Builder()
        .name("ready-line-color")
        .description("Line color when ready.")
        .defaultValue(new SettingColor(0, 204, 0, 255))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .description("Side color while mining.")
        .defaultValue(new SettingColor(204, 0, 0, 10))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .description("Line color while mining.")
        .defaultValue(new SettingColor(204, 0, 0, 255))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Pool<MyBlock> blockPool = new Pool<>(MyBlock::new);
    public final List<MyBlock> blocks = new ArrayList<>();
    public Consumer<BlockPos> beforeStop;
    private volatile boolean resetPending;
    private boolean normalSwapped;
    private int lastStartEventTick = -1000;

    public SpeedMinev1() {
        super(AddonTemplate.CATEGORY, "speed-mine-v1", "Packet miner with early Stop, TPS sync, silent swap and instant rebreak.");
    }

    @Override
    public void onDeactivate() {
        clearTargets();
    }

    private void clearTargets() {
        blockPool.freeAll(blocks);
        blocks.clear();
        if (normalSwapped) {
            normalSwapped = false;
            if (swapBack.get() && mc.player != null) InvUtils.swapBack();
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        clearTargets();
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        // Packet thread: only flag it, the tick handler does the actual clear.
        if (event.packet instanceof ClientboundRespawnPacket) resetPending = true;
    }

    public boolean isAllowed(BlockPos pos) {
        FilterMode mode = filterMode.get();
        if (mode == FilterMode.Off) return true;
        boolean listed = filterBlocks.get().contains(mc.level.getBlockState(pos).getBlock());
        return mode == FilterMode.Whitelist ? listed : !listed;
    }

    private boolean inRange(BlockPos pos) {
        double r = range.get();
        return mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= r * r;
    }

    private boolean lowHealthTotem() {
        return mc.player.getHealth() + mc.player.getAbsorptionAmount() <= 4f
            && mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
    }

    public boolean isExtraBreak() {
        return extraBreak.get();
    }

    private boolean isInstant() {
        return rebreak.get() && rebreakMode.get() == RebreakMode.Instant;
    }

    private boolean isFast() {
        return rebreak.get() && rebreakMode.get() == RebreakMode.Fast;
    }

    private boolean canRebreakNow() {
        if (!rebreak.get()) return false;
        if (rebreakBind.get().isSet()) return rebreakBind.get().isPressed();
        return true;
    }

    @EventHandler
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (mc.player.isCreative() || mc.player.isSpectator()) return;
        if (!isAllowed(event.blockPos) || !BlockUtils.canBreak(event.blockPos)) return;
        event.cancel();

        int now = mc.player.tickCount;
        boolean freshClick = now - lastStartEventTick > 2;
        lastStartEventTick = now;
        if (freshClick && isMiningBlock(event.blockPos)) removeTarget(event.blockPos);

        addTarget(event.blockPos, event.direction);
    }

    public void addTarget(BlockPos pos, Direction direction) {
        if (mc.level == null || mc.player == null) return;
        if (!BlockUtils.canBreak(pos) || isMiningBlock(pos) || !inRange(pos)) return;

        if (antiQueue.get()) {
            int max = extraBreak.get() ? 2 : 1;
            while (blocks.size() >= max) blockPool.free(blocks.remove(0));
        }

        blocks.add(blockPool.get().set(pos, direction));
    }

    public void removeTarget(BlockPos pos) {
        blocks.removeIf(b -> {
            if (!b.blockPos.equals(pos)) return false;
            blockPool.free(b);
            return true;
        });
    }

    public boolean isMiningBlock(BlockPos pos) {
        for (MyBlock b : blocks) if (b.blockPos.equals(pos)) return true;
        return false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (resetPending) {
            resetPending = false;
            clearTargets();
            return;
        }
        if (mc.player == null || mc.level == null) return;

        blocks.removeIf(b -> {
            if (!b.shouldRemove()) return false;
            blockPool.free(b);
            return true;
        });

        swapBackIfDone();
        if (blocks.isEmpty()) return;

        float scale = tpsSync.get() ? Mth.clamp(TickRate.INSTANCE.getTickRate() / 20f, 0.05f, 1f) : 1f;

        for (MyBlock b : new ArrayList<>(blocks)) {
            b.mine();
            if (b.broken) {
                if (b.armed) b.tick(scale); // block is gone, server clock is still running
                else if (b.mining && isInstant() && async.get() && canRebreakNow()) trySendStop(b, true);
                continue;
            }
            if (!b.mining) continue;
            b.tick(scale);
            trySendStop(b, false);
        }
    }

    private void swapBackIfDone() {
        if (!normalSwapped) return;
        for (MyBlock b : blocks) if (b.mining && !b.broken) return;
        normalSwapped = false;
        if (swapBack.get()) InvUtils.swapBack();
    }

    private void trySendStop(MyBlock b, boolean blind) {
        if ((b.broken && !blind) || b.delayed || b.progress < stopThreshold.get()) return;

        if (isInstant() && canRebreakNow()) {
            long gap = Math.round(instantDelay.get() * 20);
            if (mc.player.tickCount - b.lastStopTick < gap) return;
        } else if (b.stopSent && !retryStop.get()) return;

        sendStop(b);
        b.stopSent = true;
    }

    private void parkOthers(MyBlock except) {
        if (!extraBreak.get()) return;
        int selected = mc.player.getInventory().getSelectedSlot();
        for (MyBlock o : blocks) {
            if (o == except || !o.mining || o.delayed || o.stopSent || o.broken) continue;
            mc.player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, o.blockPos, o.direction));
            o.delayed = true;
            o.progress = BlockUtils.getBreakDelta(selected, o.blockState) * (mc.player.tickCount - o.startTime + 1);
        }
    }

    private void sendStop(MyBlock b) {
        if (beforeStop != null) beforeStop.accept(b.blockPos);
        b.lastStopTick = mc.player.tickCount;

        SwapMode mode = swapMode.get();
        int selected = mc.player.getInventory().getSelectedSlot();
        boolean swap = mode != SwapMode.None && b.toolFound && b.toolSlot != selected
            && (!mc.player.isUsingItem() || !notOnUse.get())
            && (!safeSwap.get() || !lowHealthTotem());

        if (swap) {
            if (mode == SwapMode.Silent) mc.player.connection.send(new ServerboundSetCarriedItemPacket(b.toolSlot));
            else if (InvUtils.swap(b.toolSlot, swapBack.get())) normalSwapped = true; // stays on the tool until the block is done
        }

        mc.player.connection.send(new ServerboundPlayerActionPacket(
            ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, b.blockPos, b.direction));

        if (isFast() && canRebreakNow()) {
            mc.player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, b.blockPos, b.direction));
            mc.player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, b.blockPos, b.direction));
            mc.player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, b.blockPos, b.direction));
            b.armed = true;
            b.progress = 0;
            b.startTime = mc.player.tickCount;
        }

        if (swap && mode == SwapMode.Silent) mc.player.connection.send(new ServerboundSetCarriedItemPacket(selected));
    }

    @Override
    public String getInfoString() {
        if (blocks.isEmpty()) return null;
        MyBlock b = blocks.get(0);
        return String.format("%.2f", Math.min(1.0, b.progress / b.target()));
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get()) return;

        BreakIndicators indicators = Modules.get().get(BreakIndicators.class);
        boolean hide = indicators != null && indicators.isActive() && indicators.packetMine.get();

        for (MyBlock b : blocks) if (!hide || !b.mining) b.render(event);
    }

    public class MyBlock {
        public BlockPos blockPos;
        public BlockState blockState;
        public Block block;
        public Direction direction;

        public int timer, startTime, toolSlot, lastStopTick = -1000;
        public boolean mining, stopSent, toolFound, broken, delayed, armed;
        public double progress;

        public MyBlock set(BlockPos pos, Direction dir) {
            blockPos = pos;
            direction = dir;
            restart(mc.level.getBlockState(pos));
            return this;
        }

        public void restart(BlockState state) {
            blockState = state;
            block = state.getBlock();
            FindItemResult fir = InvUtils.findFastestTool(state);
            toolFound = fir.found();
            toolSlot = toolFound ? fir.slot() : mc.player.getInventory().getSelectedSlot();
            mining = false;
            stopSent = false;
            broken = false;
            delayed = false;
            armed = false;
            lastStopTick = -1000;
            progress = 0;
            timer = noBreakDelay.get() ? 0 : delay.get();
            startTime = mc.player.tickCount;
        }

        public double target() {
            return delayed ? 1.0 : stopThreshold.get();
        }

        public void tick(float scale) {
            int slot = delayed || swapMode.get() == SwapMode.None || !toolFound
                ? mc.player.getInventory().getSelectedSlot() : toolSlot;
            progress += BlockUtils.getBreakDelta(slot, blockState) * scale;
        }

        public boolean shouldRemove() {
            if (!inRange(blockPos)) return true;

            BlockState current = mc.level.getBlockState(blockPos);

            if (current.isAir()) {
                broken = true;
                if (rebreakBind.get().isSet() && rebreakBind.get().isPressed()) {
                    startTime = mc.player.tickCount;
                    return false;
                }
                // Instant keeps the target until you leave range, click another block or re-click this one.
                if (isInstant() && canRebreakNow()) return false;
                return mc.player.tickCount - startTime > (armed ? 200 : 70);
            }

            if (broken && canRebreakNow() && current.getBlock() == block && (armed || isInstant())) {
                // Block is back. Progress was kept (Instant) or counted while it was gone (Fast): straight to Stop.
                blockState = current;
                if (isInstant()) progress = Math.max(progress, stopThreshold.get());
                armed = false;
                broken = false;
                stopSent = false;
                mining = true;
                startTime = mc.player.tickCount;
                return false;
            }

            if (canRebreakNow() && current.getBlock() != block) {
                restart(current);
                return false;
            }

            return progress > 2 && mc.player.tickCount - startTime > 60;
        }

        public boolean isReady() {
            return progress >= target();
        }

        public void mine() {
            if (mining) {
                if (obscure.get() && !armed) sendAbort();
                return;
            }

            if (timer > 0) {
                timer--;
                return;
            }

            if (rotate.get()) Rotations.rotate(Rotations.getYaw(blockPos), Rotations.getPitch(blockPos), 50, this::sendStart);
            else sendStart();
        }

        private void sendStart() {
            if (mining) return;

            mc.player.swing(InteractionHand.MAIN_HAND);
            parkOthers(this);
            startTime = mc.player.tickCount;
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, blockPos, direction
            ));
            if (grim.get()) {
                mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, blockPos.above(1420), direction
                ));
            }
            mining = true;

            if (instantBreak.get() && !delayed) {
                int slot = swapMode.get() == SwapMode.None || !toolFound
                    ? mc.player.getInventory().getSelectedSlot() : toolSlot;
                double delta = BlockUtils.getBreakDelta(slot, blockState);
                if (delta >= stopThreshold.get()) {
                    progress = delta;
                    sendStop(this);
                    stopSent = true;
                }
            }
        }

        private void sendAbort() {
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, blockPos, direction
            ));
        }

        public void render(Render3DEvent event) {
            if (renderStyle.get() == RenderStyle.Grow) {
                double size = Math.min(1.0, progress / target());
                int red = (int) ((1.0 - size) * 255);
                int green = (int) (size * 255);

                Color renderSide = new Color(red, green, 0, growSideAlpha.get());
                Color renderLine = new Color(red, green, 0, growLineAlpha.get());

                double half = size / 2.0;
                double cx = blockPos.getX() + 0.5;
                double cy = blockPos.getY() + 0.5;
                double cz = blockPos.getZ() + 0.5;

                event.renderer.box(
                    cx - half, cy - half, cz - half,
                    cx + half, cy + half, cz + half,
                    renderSide, renderLine, shapeMode.get(), 0
                );
                return;
            }

            VoxelShape shape = mc.level.getBlockState(blockPos).getShape(mc.level, blockPos);

            double x1 = blockPos.getX(), y1 = blockPos.getY(), z1 = blockPos.getZ();
            double x2 = x1 + 1, y2 = y1 + 1, z2 = z1 + 1;

            if (!shape.isEmpty()) {
                x1 += shape.min(Direction.Axis.X);
                y1 += shape.min(Direction.Axis.Y);
                z1 += shape.min(Direction.Axis.Z);
                x2 = blockPos.getX() + shape.max(Direction.Axis.X);
                y2 = blockPos.getY() + shape.max(Direction.Axis.Y);
                z2 = blockPos.getZ() + shape.max(Direction.Axis.Z);
            }

            if (isReady()) event.renderer.box(x1, y1, z1, x2, y2, z2, readySideColor.get(), readyLineColor.get(), shapeMode.get(), 0);
            else event.renderer.box(x1, y1, z1, x2, y2, z2, sideColor.get(), lineColor.get(), shapeMode.get(), 0);
        }
    }
}
