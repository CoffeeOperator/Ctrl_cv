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
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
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
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

public class SpeedMinev1 extends Module {
    public enum SwapMode {None, Normal, Silent}

    public enum RenderStyle {Grow, Static}

    public enum FilterMode {Off, Whitelist, Blacklist}

    public enum RebreakMode {Fast, Instant}

    private static final int LOCK_TICKS = 160;
    private static final int MAX_ATTEMPTS = 5;
    private static final int[][] STOPS = {{150, 0, 0}, {215, 90, 0}, {0, 155, 40}};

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
        .description("Max distance from your eyes to the block center. Mining pauses outside it.")
        .defaultValue(5.2)
        .min(1.0)
        .sliderMax(6.0)
        .build()
    );

    private final Setting<Integer> rangeGrace = sgGeneral.add(new IntSetting.Builder()
        .name("range-grace")
        .description("Ticks a target may stay out of range before it is dropped.")
        .defaultValue(40)
        .min(0)
        .sliderMax(200)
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

    private final Setting<Boolean> holdTarget = sgGeneral.add(new BoolSetting.Builder()
        .name("hold-target")
        .description("Targets added by other modules can't evict a block still on its first break. Your own clicks always can.")
        .defaultValue(true)
        .visible(antiQueue::get)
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

    private final Setting<Integer> stallTimeout = sgGeneral.add(new IntSetting.Builder()
        .name("stall-timeout")
        .description("Ticks after Stop with the block still standing before Start is resent to resync the server.")
        .defaultValue(30)
        .min(5)
        .sliderMax(100)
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
        .description("Won't swap (or send Stop) while using an item.")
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
        .description("Won't swap tools (or send Stop) at 4 health or less while holding a totem in the main hand.")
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
        .description("Grow expands a red-orange-green box from the center; Static draws a full block.")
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
        .defaultValue(new SettingColor(0, 155, 40, 25))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Setting<SettingColor> readyLineColor = sgRender.add(new ColorSetting.Builder()
        .name("ready-line-color")
        .description("Line color when ready.")
        .defaultValue(new SettingColor(0, 155, 40, 255))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .description("Side color while mining.")
        .defaultValue(new SettingColor(150, 0, 0, 25))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .description("Line color while mining.")
        .defaultValue(new SettingColor(150, 0, 0, 255))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Static)
        .build()
    );

    private final Pool<MyBlock> blockPool = new Pool<>(MyBlock::new);
    public final List<MyBlock> blocks = new ArrayList<>();
    public Consumer<BlockPos> beforeStop;
    private final ConcurrentLinkedQueue<BlockPos> airUpdates = new ConcurrentLinkedQueue<>();
    private volatile boolean resetPending;
    private boolean normalSwapped;
    private int lastStartEventTick = -1000;

    public SpeedMinev1() {
        super(AddonTemplate.CATEGORY, "speed-mine-v1", "Packet miner with early Stop, TPS sync, silent swap and instant rebreak.");
    }

    private static Color gradient(double t, int alpha) {
        double p = Mth.clamp(t, 0, 1) * (STOPS.length - 1);
        int i = Math.min((int) p, STOPS.length - 2);
        double f = p - i;
        int[] a = STOPS[i], b = STOPS[i + 1];
        return new Color(
            (int) (a[0] + (b[0] - a[0]) * f),
            (int) (a[1] + (b[1] - a[1]) * f),
            (int) (a[2] + (b[2] - a[2]) * f),
            Mth.clamp(alpha, 0, 255));
    }

    @Override
    public void onDeactivate() {
        clearTargets();
    }

    private void clearTargets() {
        blockPool.freeAll(blocks);
        blocks.clear();
        airUpdates.clear();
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
        if (event.packet instanceof ClientboundRespawnPacket) resetPending = true;
        else if (event.packet instanceof ClientboundBlockUpdatePacket p && p.getBlockState().isAir())
            airUpdates.add(p.getPos().immutable());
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

    private float scale() {
        return tpsSync.get() ? Mth.clamp(TickRate.INSTANCE.getTickRate() / 20f, 0.05f, 1f) : 1f;
    }

    private double anim; // animation clock, seconds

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

        addTarget(event.blockPos, event.direction, true);
    }

    public void addTarget(BlockPos pos, Direction direction) {
        addTarget(pos, direction, false);
    }

    public void addTarget(BlockPos pos, Direction direction, boolean force) {
        if (mc.level == null || mc.player == null) return;
        if (!BlockUtils.canBreak(pos) || isMiningBlock(pos) || !inRange(pos)) return;

        if (antiQueue.get()) {
            int max = extraBreak.get() ? 2 : 1;
            while (blocks.size() >= max) {
                MyBlock victim = null;
                for (MyBlock o : blocks) {
                    if (force || !holdTarget.get() || !o.isLocked()) {
                        victim = o;
                        break;
                    }
                }
                if (victim == null) return;
                blocks.remove(victim);
                blockPool.free(victim);
            }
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

        BlockPos air;
        while ((air = airUpdates.poll()) != null) {
            for (MyBlock b : blocks) if (b.mining && !b.broken && b.blockPos.equals(air)) b.breakPending = true;
        }

        blocks.removeIf(b -> {
            if (!b.shouldRemove()) return false;
            blockPool.free(b);
            return true;
        });

        swapBackIfDone();
        if (blocks.isEmpty()) return;

        float scale = scale();

        for (MyBlock b : new ArrayList<>(blocks)) {
            if (!inRange(b.blockPos)) {
                if (b.mining && !b.broken) b.tick(scale);
                continue;
            }

            b.mine();
            if (b.broken) {
                if (b.armed) b.tick(scale);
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

        if (sendStop(b)) b.stopSent = true;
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

    private boolean sendStop(MyBlock b) {
        b.refreshTool();

        SwapMode mode = swapMode.get();
        int selected = mc.player.getInventory().getSelectedSlot();
        boolean wantsSwap = mode != SwapMode.None && b.toolFound && b.toolSlot != selected;
        boolean swap = wantsSwap
            && (!mc.player.isUsingItem() || !notOnUse.get())
            && (!safeSwap.get() || !lowHealthTotem());

        if (wantsSwap && !swap) return false;

        if (beforeStop != null) beforeStop.accept(b.blockPos);
        b.lastStopTick = mc.player.tickCount;
        if (b.stopTick < 0) b.stopTick = mc.player.tickCount;

        if (swap) {
            if (mode == SwapMode.Silent) mc.player.connection.send(new ServerboundSetCarriedItemPacket(b.toolSlot));
            else if (InvUtils.swap(b.toolSlot, swapBack.get())) normalSwapped = true;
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
        return true;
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
        public int addedTick, stopTick = -1, rotateTick = -1, outTicks, attempts;
        public boolean mining, stopSent, toolFound, broken, delayed, armed, breakPending, everBroke;
        public double progress, shown;

        public MyBlock set(BlockPos pos, Direction dir) {
            blockPos = pos;
            direction = dir;
            everBroke = false;
            attempts = 0;
            shown = 0;
            addedTick = mc.player.tickCount;
            restart(mc.level.getBlockState(pos));
            return this;
        }

        public void restart(BlockState state) {
            blockState = state;
            block = state.getBlock();
            refreshTool();
            mining = false;
            stopSent = false;
            broken = false;
            delayed = false;
            armed = false;
            breakPending = false;
            lastStopTick = -1000;
            stopTick = -1;
            rotateTick = -1;
            outTicks = 0;
            progress = 0;
            timer = noBreakDelay.get() ? 0 : delay.get();
            startTime = mc.player.tickCount;
        }

        public void refreshTool() {
            FindItemResult fir = InvUtils.findFastestTool(blockState);
            toolFound = fir.found();
            toolSlot = toolFound ? fir.slot() : mc.player.getInventory().getSelectedSlot();
        }

        public boolean isLocked() {
            return !broken && !everBroke && mc.player.tickCount - addedTick < LOCK_TICKS;
        }

        public double target() {
            return delayed ? 1.0 : stopThreshold.get();
        }

        public void tick(float scale) {
            refreshTool();
            int slot = delayed || swapMode.get() == SwapMode.None || !toolFound
                ? mc.player.getInventory().getSelectedSlot() : toolSlot;
            progress += BlockUtils.getBreakDelta(slot, blockState) * scale;
        }

        private void resync() {
            mining = false;
            stopSent = false;
            broken = false;
            delayed = false;
            armed = false;
            breakPending = false;
            lastStopTick = -1000;
            stopTick = -1;
            rotateTick = -1;
            progress = 0;
            timer = 0;
            startTime = mc.player.tickCount;
        }

        private boolean stalled(int now) {
            if (!mining || !stopSent || stopTick < 0) return false;
            int limit = (int) (stallTimeout.get() / Math.max(0.25f, scale()));
            if (now - stopTick < limit) return false;
            if (++attempts > MAX_ATTEMPTS) return true;
            resync();
            return false;
        }

        public boolean shouldRemove() {
            int now = mc.player.tickCount;

            if (!inRange(blockPos)) return ++outTicks > rangeGrace.get();
            outTicks = 0;

            BlockState current = mc.level.getBlockState(blockPos);

            if (current.isAir()) {
                if (!broken) startTime = now;
                broken = true;
                everBroke = true;
                breakPending = false;
                attempts = 0;
                if (rebreakBind.get().isSet() && rebreakBind.get().isPressed()) {
                    startTime = now;
                    return false;
                }
                if (isInstant() && canRebreakNow()) return false;
                return now - startTime > (armed ? 200 : 70);
            }

            if (breakPending && isInstant()) {
                broken = true;
                everBroke = true;
                attempts = 0;
            }
            breakPending = false;

            if (broken) {
                if (canRebreakNow() && current.getBlock() == block && (armed || isInstant())) {
                    blockState = current;
                    if (isInstant()) progress = Math.max(progress, stopThreshold.get());
                    armed = false;
                    broken = false;
                    stopSent = false;
                    mining = true;
                    stopTick = -1;
                    startTime = now;
                    return false;
                }
                if (canRebreakNow() && current.getBlock() != block) {
                    restart(current);
                    return false;
                }
                return true;
            }

            if (current.getBlock() != block) {
                if (!canRebreakNow()) return true;
                restart(current);
                return false;
            }

            if (delayed) return now - startTime > 200;
            if (now - startTime > 800) return true;
            return stalled(now);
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

            int now = mc.player.tickCount;
            if (rotate.get()) {
                if (rotateTick < 0) rotateTick = now;
                if (now - rotateTick < 3) {
                    Rotations.rotate(Rotations.getYaw(blockPos), Rotations.getPitch(blockPos), 50, this::sendStart);
                    return;
                }
            }
            sendStart();
        }

        private void sendStart() {
            if (mining) return;

            mc.player.swing(InteractionHand.MAIN_HAND);
            parkOthers(this);
            startTime = mc.player.tickCount;
            rotateTick = -1;
            stopTick = -1;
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
                refreshTool();
                int slot = swapMode.get() == SwapMode.None || !toolFound
                    ? mc.player.getInventory().getSelectedSlot() : toolSlot;
                double delta = BlockUtils.getBreakDelta(slot, blockState);
                if (delta >= stopThreshold.get()) {
                    progress = delta;
                    if (sendStop(this)) stopSent = true;
                }
            }
        }

        private void sendAbort() {
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, blockPos, direction
            ));
        }

        @EventHandler
        public void render(Render3DEvent event) {
            anim += event.frameTime;

            if (renderStyle.get() == RenderStyle.Grow) {
                double goal = Math.min(1.0, progress / target());
                shown += (goal - shown) * Math.min(1.0, event.frameTime * 18);
                if (Math.abs(goal - shown) < 0.002) shown = goal;

                double x = blockPos.getX(), y = blockPos.getY(), z = blockPos.getZ();
                double cx = x + 0.5, cy = y + 0.5, cz = z + 0.5;

                // Ease-out so the growth snaps fast then settles
                double e = 1.0 - Math.pow(1.0 - shown, 3);
                boolean done = shown >= 0.999;

                // Pulse (0..1), faster once finished
                double pulse = 0.5 + 0.5 * Math.sin(anim * (done ? 14 : 6));

                Color base = gradient(shown, 255);
                Color lineCol = done ? lerp(base, new Color(255, 255, 255, 255), pulse) : base;

                // 1) Outer target wireframe: always full-size, high contrast, breathing alpha
                event.renderer.box(x, y, z, x + 1, y + 1, z + 1,
                    new Color(0, 0, 0, 0), a(base, (int) (110 + 100 * pulse)), ShapeMode.Lines, 0);

                // 2) Growing shell: bright outline + denser fill
                double half = Math.max(0.02, e / 2.0) - 0.002;
                event.renderer.box(cx - half, cy - half, cz - half, cx + half, cy + half, cz + half,
                    a(base, Math.min(255, growSideAlpha.get() + 40)), a(lineCol, 255),
                    shapeMode.get(), 0);

                // 3) Counter-pulsing inner core (opposite phase to the outer wireframe)
                double core = half * (0.45 + 0.15 * (1.0 - pulse));
                event.renderer.box(cx - core, cy - core, cz - core, cx + core, cy + core, cz + core,
                    a(base, Math.min(255, (int) (growSideAlpha.get() * 0.9))),
                    a(lineCol, 200), ShapeMode.Both, 0);

                // 4) Corner brackets on the growing shell (HUD / targeting look)
                double len = Math.max(0.04, half * 0.45);
                Color tick = a(lineCol, 255);
                for (int sx = -1; sx <= 1; sx += 2) {
                    for (int sy = -1; sy <= 1; sy += 2) {
                        for (int sz = -1; sz <= 1; sz += 2) {
                            double px = cx + sx * half, py = cy + sy * half, pz = cz + sz * half;
                            event.renderer.line(px, py, pz, px - sx * len, py, pz, tick);
                            event.renderer.line(px, py, pz, px, py - sy * len, pz, tick);
                            event.renderer.line(px, py, pz, px, py, pz - sz * len, tick);
                        }
                    }
                }

                // 5) Scan ring sweeping up the block while mining
                if (!done) {
                    double t = (anim * 1.6) % 1.0;
                    double ry = y + t;
                    int ringAlpha = (int) (255 * Math.sin(Math.PI * t));
                    Color ring = a(base, ringAlpha);
                    double e0 = 0.002, e1 = 1 - 0.002;
                    event.renderer.line(x + e0, ry, z + e0, x + e1, ry, z + e0, ring);
                    event.renderer.line(x + e1, ry, z + e0, x + e1, ry, z + e1, ring);
                    event.renderer.line(x + e1, ry, z + e1, x + e0, ry, z + e1, ring);
                    event.renderer.line(x + e0, ry, z + e1, x + e0, ry, z + e0, ring);
                }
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

            if (isReady())
                event.renderer.box(x1, y1, z1, x2, y2, z2, readySideColor.get(), readyLineColor.get(), shapeMode.get(), 0);
            else event.renderer.box(x1, y1, z1, x2, y2, z2, sideColor.get(), lineColor.get(), shapeMode.get(), 0);
        }


        private static Color a(Color c, int alpha) {
            return new Color(c.r, c.g, c.b, Math.max(0, Math.min(255, alpha)));
        }

        private static Color lerp(Color c1, Color c2, double t) {
            return new Color(
                (int) (c1.r + (c2.r - c1.r) * t),
                (int) (c1.g + (c2.g - c1.g) * t),
                (int) (c1.b + (c2.b - c1.b) * t),
                (int) (c1.a + (c2.a - c1.a) * t));
        }

    }

}
