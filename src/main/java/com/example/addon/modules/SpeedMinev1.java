package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import com.example.addon.managers.SwapManager;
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
import meteordevelopment.meteorclient.systems.modules.world.Timer;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.misc.Pool;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

public class SpeedMinev1 extends Module {
    public enum SwapMode {None, Normal, Silent}

    public enum RenderStyle {Grow, Smooth, Static}

    public enum SmoothColorMode {Gradient, Custom}

    public enum FilterMode {Off, Whitelist, Blacklist}

    public enum RebreakMode {Fast, Instant}

    public enum HoldMode {Off, Tick}

    public enum GrimMode {Off, Grim, OldGrim}

    public enum PauseHand {MainHand, OffHand, Both}

    private static final int LOCK_TICKS = 160;
    private static final int MAX_ATTEMPTS = 5;
    private static final int ROTATION_PRIORITY = 150;
    /** Ticks a silent tool hold may live without a Stop going out before it is released. */
    private static final int HOLD_TIMEOUT = 3;
    private static final int[][] STOPS = {{150, 0, 0}, {215, 90, 0}, {0, 155, 40}};
    /** This file's existing OldGrim offset - kept as-is, not changed to match other codebases. */
    private static final int OLD_GRIM_Y_OFFSET = 1420;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgSwap = settings.createGroup("Swap");
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Double> stopThreshold = sgGeneral.add(new DoubleSetting.Builder()
        .name("stop-threshold")
        .description("Progress at which Stop is sent. Servers cut off at ~0.7, so 1.0 leaves a safety margin for ping/TPS jitter (like Zio's Damage).")
        .defaultValue(1.0)
        .min(0.6)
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

    private final Setting<Boolean> crystalWait = sgGeneral.add(new BoolSetting.Builder()
        .name("crystal-wait")
        .description("Obsidian only: if an enemy is next to the block and no end crystal is on it, wait ~1s between Stop attempts (Zio's crystal pacing).")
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

    private final Setting<GrimMode> grimMode = sgGeneral.add(new EnumSetting.Builder<GrimMode>()
        .name("grim-mode")
        .description("Grim: sends Stop before every Start. OldGrim: an extra Start far above the block after each Start (Grim-style servers only).")
        .defaultValue(GrimMode.Off)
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

    private final Setting<Double> rotateLimit = sgGeneral.add(new DoubleSetting.Builder()
        .name("rotate-limit")
        .description("Keep rotating toward the block while mining once progress passes this fraction, and always right before Stop. 0 = rotate the whole time.")
        .defaultValue(0.9)
        .min(0.0)
        .max(1.0)
        .sliderMax(1.0)
        .visible(rotate::get)
        .build()
    );

    private final Setting<Boolean> obscure = sgGeneral.add(new BoolSetting.Builder()
        .name("obscure-breaking-progress")
        .description("Spams abort packets to hide progress.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> debug = sgGeneral.add(new BoolSetting.Builder()
        .name("debug")
        .description("Logs mining behaviour to chat.")
        .defaultValue(false)
        .build()
    );

    private final Setting<SwapMode> swapMode = sgSwap.add(new EnumSetting.Builder<SwapMode>()
        .name("swap-mode")
        .description("How the best tool is selected for Stop.")
        .defaultValue(SwapMode.Silent)
        .build()
    );

    private final Setting<Boolean> packetHold = sgSwap.add(new BoolSetting.Builder()
        .name("packet-hold")
        .description("Multitask: server keeps holding the mining tool while you use other items (e.g. offhand eating) without changing your visible slot. Overrides swap-mode's own swapping.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> packetHoldDelay = sgSwap.add(new IntSetting.Builder()
        .name("packet-hold-delay")
        .description("Diagnostic: ticks to wait after Start before engaging packet-hold's phantom slot swap. If strict servers correct your position right as blocks start mining, try raising this to 1-2.")
        .defaultValue(0)
        .min(0)
        .sliderMax(5)
        .visible(packetHold::get)
        .build()
    );

    private final Setting<HoldMode> hold121 = sgSwap.add(new EnumSetting.Builder<HoldMode>()
        .name("silent-hold")
        .description("Silent swap on 1.21+: swap to the tool one tick BEFORE Stop and hold it across a server tick so its enchantments count, then swap back. Off = swap, Stop and swap back inside the same tick.")
        .defaultValue(HoldMode.Tick)
        .visible(() -> swapMode.get() == SwapMode.Silent)
        .build()
    );

    private final Setting<Boolean> notOnUse = sgSwap.add(new BoolSetting.Builder()
        .name("not-on-use")
        .description("Won't swap (or send Stop) while using an item in the hand(s) chosen below.")
        .defaultValue(true)
        .visible(() -> swapMode.get() != SwapMode.None)
        .build()
    );

    private final Setting<PauseHand> pauseHand = sgSwap.add(new EnumSetting.Builder<PauseHand>()
        .name("pause-hand")
        .description("Which hand's item-use pauses swapping. MainHand: only pause for main-hand use. OffHand: only pause for offhand use (e.g. eating). Both: pause for either.")
        .defaultValue(PauseHand.MainHand)
        .visible(notOnUse::get)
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

    // ── Render settings ───────────────────────────────────────────────────────

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render")
        .description("Renders mined blocks.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> respectBreakIndicators = sgRender.add(new BoolSetting.Builder()
        .name("respect-break-indicators")
        .description("Hides this render while Meteor's Break Indicators has packet-mine on. Turn off if blocks aren't drawn when it's active.")
        .defaultValue(true)
        .visible(render::get)
        .build()
    );

    private final Setting<RenderStyle> renderStyle = sgRender.add(new EnumSetting.Builder<RenderStyle>()
        .name("render-style")
        .description("Grow: animated HUD-style box. Smooth: box that eases out from the center with fill and color settings. Static: a full block.")
        .defaultValue(RenderStyle.Smooth)
        .visible(render::get)
        .build()
    );

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .description("How shapes are rendered (sides = fill, lines = outline).")
        .defaultValue(ShapeMode.Both)
        .visible(render::get)
        .build()
    );

    private final Setting<Integer> growSideAlpha = sgRender.add(new IntSetting.Builder()
        .name("grow-side-alpha")
        .description("Fill opacity for Grow and Smooth gradient colors.")
        .defaultValue(75)
        .range(0, 255)
        .sliderRange(0, 255)
        .visible(() -> render.get() && renderStyle.get() != RenderStyle.Static)
        .build()
    );

    private final Setting<Integer> growLineAlpha = sgRender.add(new IntSetting.Builder()
        .name("grow-line-alpha")
        .description("Outline opacity for Grow and Smooth gradient colors.")
        .defaultValue(235)
        .range(0, 255)
        .sliderRange(0, 255)
        .visible(() -> render.get() && renderStyle.get() != RenderStyle.Static)
        .build()
    );

    private final Setting<SmoothColorMode> smoothColorMode = sgRender.add(new EnumSetting.Builder<SmoothColorMode>()
        .name("smooth-color-mode")
        .description("Gradient: red-orange-green by progress. Custom: blends between your start and end colors.")
        .defaultValue(SmoothColorMode.Gradient)
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Smooth)
        .build()
    );

    private final Setting<SettingColor> smoothStartSide = sgRender.add(new ColorSetting.Builder()
        .name("smooth-start-side-color")
        .description("Fill color at 0% progress.")
        .defaultValue(new SettingColor(150, 0, 0, 60))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Smooth && smoothColorMode.get() == SmoothColorMode.Custom)
        .build()
    );

    private final Setting<SettingColor> smoothStartLine = sgRender.add(new ColorSetting.Builder()
        .name("smooth-start-line-color")
        .description("Outline color at 0% progress.")
        .defaultValue(new SettingColor(150, 0, 0, 255))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Smooth && smoothColorMode.get() == SmoothColorMode.Custom)
        .build()
    );

    private final Setting<SettingColor> smoothEndSide = sgRender.add(new ColorSetting.Builder()
        .name("smooth-end-side-color")
        .description("Fill color at 100% progress.")
        .defaultValue(new SettingColor(0, 155, 40, 60))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Smooth && smoothColorMode.get() == SmoothColorMode.Custom)
        .build()
    );

    private final Setting<SettingColor> smoothEndLine = sgRender.add(new ColorSetting.Builder()
        .name("smooth-end-line-color")
        .description("Outline color at 100% progress.")
        .defaultValue(new SettingColor(0, 155, 40, 255))
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Smooth && smoothColorMode.get() == SmoothColorMode.Custom)
        .build()
    );

    private final Setting<Boolean> smoothOutline = sgRender.add(new BoolSetting.Builder()
        .name("smooth-outline")
        .description("Draws a faint full-size outline around the block while it grows.")
        .defaultValue(true)
        .visible(() -> render.get() && renderStyle.get() == RenderStyle.Smooth)
        .build()
    );

    private final Setting<Double> smoothSpeed = sgRender.add(new DoubleSetting.Builder()
        .name("smooth-speed")
        .description("How quickly the box catches up to real progress. Higher = snappier.")
        .defaultValue(18.0)
        .min(1.0)
        .sliderRange(1.0, 40.0)
        .visible(() -> render.get() && renderStyle.get() != RenderStyle.Static)
        .build()
    );

    private final Setting<Boolean> renderPunch = sgRender.add(new BoolSetting.Builder()
        .name("render-punch")
        .description("On mining start, the box flashes oversized, zooms down small, then grows with real progress.")
        .defaultValue(true)
        .visible(() -> render.get() && renderStyle.get() != RenderStyle.Static)
        .build()
    );

    private final Setting<Double> punchScale = sgRender.add(new DoubleSetting.Builder()
        .name("punch-scale")
        .description("How oversized the initial flash is, as a multiple of a full block.")
        .defaultValue(1.4)
        .min(1.0)
        .sliderRange(1.0, 2.5)
        .visible(() -> render.get() && renderStyle.get() != RenderStyle.Static && renderPunch.get())
        .build()
    );

    private final Setting<Double> punchDuration = sgRender.add(new DoubleSetting.Builder()
        .name("punch-duration")
        .description("Seconds for the initial flash to decay down to the normal growth curve.")
        .defaultValue(0.18)
        .min(0.05)
        .sliderRange(0.05, 0.6)
        .visible(() -> render.get() && renderStyle.get() != RenderStyle.Static && renderPunch.get())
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
    private final Map<BlockPos, Integer> startTicks = new HashMap<>();
    private float sentYaw, sentPitch;
    private volatile boolean resetPending;
    private boolean normalSwapped;
    private boolean actPending;
    private int rotated;
    private int lastStartEventTick = -1000;
    private int lastAttemptTick = -1000;

    // Silent tool hold (server-side slot differs from the client slot until released)
    private int holdSlot = -1;
    private int holdTick;
    private int holdRelease;

    // packet-hold phantom slot tracking
    private int serverSlot = -1;
    private int spoofSlot = -1;

    private double anim; // animation clock, seconds (advanced once per frame)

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

    private static Color withAlpha(Color c, int alpha) {
        return new Color(c.r, c.g, c.b, Math.max(0, Math.min(255, alpha)));
    }

    private static Color lerp(Color c1, Color c2, double t) {
        return new Color(
            (int) (c1.r + (c2.r - c1.r) * t),
            (int) (c1.g + (c2.g - c1.g) * t),
            (int) (c1.b + (c2.b - c1.b) * t),
            (int) (c1.a + (c2.a - c1.a) * t));
    }

    @Override
    public void onDeactivate() {
        actPending = false;
        clearTargets();
    }

    private void clearTargets() {
        unspoof();
        serverSlot = -1;
        releaseHold();
        blockPool.freeAll(blocks);
        blocks.clear();
        airUpdates.clear();
        startTicks.clear();
        if (normalSwapped) {
            normalSwapped = false;
            // CHANGED: through SwapManager so the HoldingManager stays in sync
            if (swapBack.get() && mc.player != null) SwapManager.get().swapBack();
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        clearTargets();
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (event.packet instanceof ClientboundRespawnPacket) resetPending = true;
        else if (event.packet instanceof ClientboundPlayerPositionPacket) log("§cSETBACK/teleport");
        else if (event.packet instanceof ClientboundBlockUpdatePacket p && p.getBlockState().isAir())
            airUpdates.add(p.getPos().immutable());
    }

    @EventHandler
    private void onPacketSend(PacketEvent.Send event) {
        if (event.packet instanceof ServerboundMovePlayerPacket m && m.hasRotation()) {
            sentYaw = m.getYRot(sentYaw);
            sentPitch = m.getXRot(sentPitch);
        } else if (event.packet instanceof ServerboundSetCarriedItemPacket c) {
            serverSlot = c.getSlot();
        } else if (spoofSlot != -1 && serverSlot == spoofSlot && needsRealSlot(event.packet)) {
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(mc.player.getInventory().getSelectedSlot()));
        }
    }

    private void log(String msg) {
        if (!debug.get()) return;
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendSystemMessage(Component.literal("§b[SM " + mc.player.tickCount + "]§r " + msg));
        });
    }

    private void debugStop(MyBlock b) {
        int now = mc.player.tickCount;
        if (!debug.get() || (b.stopTick != now && now % 10 != 0)) return;

        int slot = mc.player.getInventory().getSelectedSlot();
        int tool = swapMode.get() == SwapMode.None || !b.toolFound ? slot : b.toolSlot;
        double delta = BlockUtils.getBreakDelta(tool, b.blockState);

        log(String.format("STOP ticks=%d need=%d prog=%.2f slot=%d tool=%d tps=%.1f",
            now - startTicks.getOrDefault(b.blockPos, now),
            (int) Math.ceil(1 / delta),
            b.progress, slot, tool,
            TickRate.INSTANCE.getTickRate()));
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

    // Hard mechanical check: phantom-swapping the slot while you're genuinely using your
    // MAIN hand would interrupt that use server-side. Not configurable - always main-hand.
    private boolean usingMainHand() {
        return mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND;
    }

    // Configurable pause check for normal/silent swapping, per pause-hand setting.
    private boolean blockingUse() {
        if (!mc.player.isUsingItem()) return false;
        InteractionHand hand = mc.player.getUsedItemHand();
        return switch (pauseHand.get()) {
            case MainHand -> hand == InteractionHand.MAIN_HAND;
            case OffHand -> hand == InteractionHand.OFF_HAND;
            case Both -> true;
        };
    }

    public boolean isExtraBreak() {
        return extraBreak.get();
    }

    public boolean isRebreakHeld() {
        return rebreak.get() && rebreakBind.get().isSet() && rebreakBind.get().isPressed();
    }

    public boolean canRebreak() {
        return canRebreakNow();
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

    private float tpsScale() {
        return tpsSync.get() ? Mth.clamp(TickRate.INSTANCE.getTickRate() / 20f, 0.05f, 1f) : 1f;
    }

    /** Meteor's Timer speeds up / slows down client ticks; progress per client tick must follow. */
    private double timerMultiplier() {
        Timer timer = Modules.get().get(Timer.class);
        if (timer == null || !timer.isActive()) return 1.0;
        return Mth.clamp(timer.getMultiplier(), 0.1, 10.0);
    }

    private float scale() {
        return (float) (tpsScale() / timerMultiplier());
    }

    private boolean canRotateAgain() {
        return RotationManager.isSilentRotationMode() || rotated == 0;
    }

    private void afterAction() {
        if (rotate.get() && RotationManager.isSilentRotationMode()) RotationManager.get().flushActions();
    }

    private boolean noSwap() {
        return swapMode.get() == SwapMode.None && !packetHold.get();
    }

    private boolean spoof(int slot) {
        if (usingMainHand()) return false;
        if (safeSwap.get() && lowHealthTotem()) {
            unspoof();
            return false;
        }
        int current = serverSlot == -1 ? mc.player.getInventory().getSelectedSlot() : serverSlot;
        spoofSlot = slot;
        if (current != slot) mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        return true;
    }

    private void unspoof() {
        if (spoofSlot == -1) return;
        boolean active = serverSlot == spoofSlot;
        spoofSlot = -1;
        if (active && mc.player != null && mc.getConnection() != null)
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(mc.player.getInventory().getSelectedSlot()));
    }

    private boolean needsRealSlot(Packet<?> packet) {
        if (packet instanceof ServerboundPlayerActionPacket a) {
            return switch (a.getAction()) {
                case START_DESTROY_BLOCK, STOP_DESTROY_BLOCK, ABORT_DESTROY_BLOCK -> false;
                default -> true;
            };
        }
        return packet instanceof ServerboundUseItemOnPacket
            || packet instanceof ServerboundUseItemPacket
            || packet instanceof ServerboundInteractPacket;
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
        actPending = false;

        if (resetPending) {
            resetPending = false;
            clearTargets();
            return;
        }
        if (mc.player == null || mc.level == null) return;

        if (holdSlot != -1 && mc.player.tickCount >= holdRelease) releaseHold();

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
        actPending = !blocks.isEmpty();
    }

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending) return;
        actPending = false;

        if (mc.player == null || mc.level == null || blocks.isEmpty()) return;

        rotated = 0;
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
            holdTool(b);
            b.tick(scale);

            if (b.delayed) {
                finishDelayed(b);
                continue;
            }

            if (rotate.get() && b.progress / b.target() >= rotateLimit.get()) rotateFor(b);
            prepareHold(b);
            trySendStop(b, false);
        }
    }

    /** packet-hold's continuous server-side hold. No-op unless packet-hold is on. */
    private void holdTool(MyBlock b) {
        if (!packetHold.get()) {
            unspoof();
            return;
        }
        if (b.broken) return;
        if (mc.player.tickCount - b.startTime < packetHoldDelay.get()) {
            unspoof();
            return;
        }
        b.refreshTool();
        if (b.toolFound) spoof(b.toolSlot);
    }

    private void swapBackIfDone() {
        for (MyBlock b : blocks) {
            if (b.mining && (!b.broken || (isInstant() && async.get() && canRebreakNow()))) return;
        }
        unspoof();
        if (!normalSwapped) return;
        normalSwapped = false;
        // CHANGED: through SwapManager so the HoldingManager stays in sync
        if (swapBack.get()) SwapManager.get().swapBack();
    }

    private void trySendStop(MyBlock b, boolean blind) {
        if ((b.broken && !blind) || b.delayed || b.progress < stopThreshold.get()) return;

        if (isInstant() && canRebreakNow()) {
            long gap = Math.round(instantDelay.get() * 20);
            if (mc.player.tickCount - b.lastStopTick < gap) return;
        } else if (b.stopSent && !retryStop.get()) return;

        if (!canBreakNearCrystal(b)) return;

        rotateFor(b);
        if (sendStop(b)) {
            b.stopSent = true;
            afterAction();
        }
    }

    private void sendSwing() {
        mc.player.connection.send(new net.minecraft.network.protocol.game.ServerboundSwingPacket(InteractionHand.MAIN_HAND));
    }

    private void sendAction(ServerboundPlayerActionPacket.Action action, BlockPos pos, Direction direction) {
        mc.player.connection.send(new ServerboundPlayerActionPacket(action, pos, direction));
    }

    private void sendStartPackets(BlockPos pos, Direction direction) {
        startTicks.put(pos.immutable(), mc.player.tickCount);
        GrimMode gm = grimMode.get();
        log("START " + pos.toShortString() + " grim=" + gm);
        if (gm == GrimMode.Grim) sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, direction);
        sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, direction);
        if (gm == GrimMode.OldGrim) sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos.above(OLD_GRIM_Y_OFFSET), direction);
    }

    private void rotateFor(MyBlock b) {
        if (!rotate.get() || !canRotateAgain()) return;
        if (RotationManager.get().requestRotation(RotationManager.getRotationsToBlock(b.blockPos), ROTATION_PRIORITY)) rotated++;
    }

    /** Zio's crystal pacing: don't spam Stop on obsidian next to an enemy when no crystal is ready. */
    private boolean canBreakNearCrystal(MyBlock b) {
        if (!crystalWait.get()) return true;

        BlockState st = mc.level.getBlockState(b.blockPos);
        if (st.getBlock() != Blocks.OBSIDIAN && !st.isAir()) return true;

        AABB box = new AABB(b.blockPos);
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof EndCrystal && e.getBoundingBox().inflate(0.0, 0.25, 0.0).intersects(box)) return true;
        }

        if (!enemyNextTo(b.blockPos, box)) return true;

        int wait = Math.round(20f / tpsScale());
        return mc.player.tickCount - lastAttemptTick >= wait;
    }

    private boolean enemyNextTo(BlockPos pos, AABB box) {
        for (Player p : mc.level.players()) {
            if (p == mc.player) continue;
            AABB pb = p.getBoundingBox().expandTowards(0.0, 1.0, 0.0);
            if (pb.inflate(1.0, 0.0, 1.0).intersects(box) && pos.getY() - p.getBlockY() > 0) return true;
        }
        return false;
    }

    // ── Silent tool hold (normal/silent swap-mode) ───────────────────────────

    private boolean holding() {
        return holdSlot != -1;
    }

    /** Swaps to the tool by packet and keeps it there until releaseHold(). */
    private void beginHold(int toolSlot, int ticks) {
        if (holdSlot == toolSlot) return;
        if (holdSlot != -1) releaseHold();
        holdSlot = toolSlot;
        holdTick = mc.player.tickCount;
        holdRelease = holdTick + ticks;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(toolSlot));
    }

    private void releaseHold() {
        if (holdSlot == -1) return;
        holdSlot = -1;
        if (mc.player == null || mc.getConnection() == null) return;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(mc.player.getInventory().getSelectedSlot()));
    }

    /** Swap one tick early so the tool has been held through a server tick when Stop goes out. */
    private void prepareHold(MyBlock b) {
        if (packetHold.get()) return;
        if (swapMode.get() != SwapMode.Silent || hold121.get() != HoldMode.Tick) return;
        if (holding() || b.delayed || b.broken || !b.mining) return;

        double thr = stopThreshold.get();
        if (b.progress >= thr || b.progress + b.lastDelta < thr) return;

        b.refreshTool();
        if (!b.toolFound || b.toolSlot == mc.player.getInventory().getSelectedSlot()) return;
        if (notOnUse.get() && blockingUse()) return;
        if (safeSwap.get() && lowHealthTotem()) return;

        beginHold(b.toolSlot, HOLD_TIMEOUT);
    }

    /**
     * Extra-break: the parked block is finished by the server itself, using whatever is in the main hand
     * on its tick. Once it should be ready, put the best tool in the hand for a couple of ticks.
     */
    private void finishDelayed(MyBlock b) {
        if (packetHold.get()) return;
        if (b.progress < 1.0 || swapMode.get() == SwapMode.None) return;

        b.refreshTool();
        if (!b.toolFound || b.toolSlot == mc.player.getInventory().getSelectedSlot()) return;
        if (notOnUse.get() && blockingUse()) return;
        if (safeSwap.get() && lowHealthTotem()) return;

        if (swapMode.get() == SwapMode.Silent) {
            if (!holding()) beginHold(b.toolSlot, HOLD_TIMEOUT);
        } else if (SwapManager.get().swap(b.toolSlot, swapBack.get())) {
            normalSwapped = true;
        }
    }

    private void parkOthers(MyBlock except) {
        if (!extraBreak.get()) return;
        int selected = mc.player.getInventory().getSelectedSlot();
        for (MyBlock o : blocks) {
            if (o == except || !o.mining || o.delayed || o.stopSent || o.broken) continue;
            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, o.blockPos, o.direction);
            o.delayed = true;
            o.refreshTool();
            int slot = noSwap() || !o.toolFound ? selected : o.toolSlot;
            o.progress = BlockUtils.getBreakDelta(slot, o.blockState) * (mc.player.tickCount - o.startTime + 1);
        }
    }

    private boolean sendStop(MyBlock b) {
        b.refreshTool();

        if (packetHold.get()) {
            int sel = mc.player.getInventory().getSelectedSlot();
            // Mechanical check, not a preference: genuine main-hand use must get a real swap, not a phantom one.
            boolean eating = usingMainHand();

            if (b.toolFound && b.toolSlot != sel && eating) {
                if (safeSwap.get() && lowHealthTotem()) return false;
                markStop(b);
                return SwapManager.get().runPacket(b.toolSlot, () -> sendStopPackets(b));
            }
            if (b.toolFound && !spoof(b.toolSlot)) return false;
            markStop(b);
            sendStopPackets(b);
            return true;
        }

        SwapMode mode = swapMode.get();
        int selected = mc.player.getInventory().getSelectedSlot();
        boolean wantsSwap = mode != SwapMode.None && b.toolFound && b.toolSlot != selected;
        boolean swap = wantsSwap
            && (!blockingUse() || !notOnUse.get())
            && (!safeSwap.get() || !lowHealthTotem());

        if (wantsSwap && !swap) return false;

        // 1.21 silent swap: the tool must already have been held through a server tick, otherwise the
        // server computes the break without it. First call only starts the hold; Stop goes out next tick.
        if (swap && mode == SwapMode.Silent && hold121.get() == HoldMode.Tick) {
            if (holdSlot != b.toolSlot) {
                beginHold(b.toolSlot, HOLD_TIMEOUT);
                return false;
            }
            if (mc.player.tickCount <= holdTick) return false;

            markStop(b);
            sendStopPackets(b);
            releaseHold();
            return true;
        }

        markStop(b);

        if (swap && mode == SwapMode.Silent) {
            // Server-only swap by packet: swap to the tool, send the Stop packets, swap back.
            return SwapManager.get().runPacket(b.toolSlot, () -> sendStopPackets(b));
        }

        if (swap && mode == SwapMode.Normal) {
            if (!SwapManager.get().swap(b.toolSlot, swapBack.get())) return false;
            normalSwapped = true;
        }

        sendStopPackets(b);
        return true;
    }

    private void markStop(MyBlock b) {
        if (beforeStop != null) beforeStop.accept(b.blockPos);
        b.lastStopTick = mc.player.tickCount;
        if (b.stopTick < 0) b.stopTick = mc.player.tickCount;
        if (!mc.level.getBlockState(b.blockPos).isAir()) lastAttemptTick = mc.player.tickCount;
    }

    /** The packets of a Stop (plus the Fast-rebreak re-arm). Runs while the right tool is held server-side. */
    private void sendStopPackets(MyBlock b) {
        debugStop(b);
        sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, b.blockPos, b.direction);
        sendSwing();

        if (isFast() && canRebreakNow()) {
            sendAction(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, b.blockPos, b.direction);
            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, b.blockPos, b.direction);
            sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, b.blockPos, b.direction);
            b.armed = true;
            b.progress = 0;
            b.startTime = mc.player.tickCount;
        }
    }

    @Override
    public String getInfoString() {
        if (blocks.isEmpty()) return null;
        MyBlock b = blocks.get(0);
        return String.format("%.2f", Math.min(1.0, b.progress / b.target()));
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || mc.level == null || mc.player == null) return;

        // Advance the shared animation clock once per frame, not once per block.
        anim += event.frameTime;

        boolean hide = false;
        if (respectBreakIndicators.get()) {
            BreakIndicators indicators = Modules.get().get(BreakIndicators.class);
            hide = indicators != null && indicators.isActive() && indicators.packetMine.get();
        }

        for (MyBlock b : new ArrayList<>(blocks)) {
            if (hide && b.mining) continue;
            b.render(event);
        }
    }

    public class MyBlock {
        public BlockPos blockPos;
        public BlockState blockState;
        public Block block;
        public Direction direction;

        public int timer, startTime, toolSlot, lastStopTick = -1000;
        public int addedTick, stopTick = -1, outTicks, attempts;
        public boolean mining, stopSent, toolFound, broken, delayed, armed, breakPending, everBroke;
        public double progress, shown;

        // Render smoothing: last per-tick gain and when it was applied
        private double lastDelta;
        private long lastTickNs;
        private long spawnNs = Long.MIN_VALUE;

        public MyBlock set(BlockPos pos, Direction dir) {
            blockPos = pos;
            direction = dir;
            everBroke = false;
            attempts = 0;
            shown = 0;
            lastDelta = 0;
            lastTickNs = 0;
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
            outTicks = 0;
            progress = 0;
            lastDelta = 0;
            lastTickNs = 0;
            spawnNs = Long.MIN_VALUE;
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
            int slot = noSwap() || !toolFound
                ? mc.player.getInventory().getSelectedSlot() : toolSlot;
            double gain = BlockUtils.getBreakDelta(slot, blockState) * scale;
            progress += gain;
            lastDelta = gain;
            lastTickNs = System.nanoTime();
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
            progress = 0;
            lastDelta = 0;
            lastTickNs = 0;
            timer = 0;
            startTime = mc.player.tickCount;
        }

        private boolean stalled(int now) {
            if (!mining || !stopSent || stopTick < 0) return false;
            int limit = (int) (stallTimeout.get() / Math.max(0.25f, scale()));
            if (now - stopTick < limit) return false;
            if (++attempts > MAX_ATTEMPTS) return true;
            log("§eRETRY #" + attempts);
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
                    spawnNs = System.nanoTime();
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

            if (rotate.get()) {
                if (!canRotateAgain()) return;
                if (!RotationManager.get().requestRotation(RotationManager.getRotationsToBlock(blockPos), ROTATION_PRIORITY)) return;
                rotated++;
            }
            sendStart();
            afterAction();
        }

        private void sendStart() {
            if (mining) return;

            parkOthers(this);
            startTime = mc.player.tickCount;
            stopTick = -1;
            sendStartPackets(blockPos, direction);
            mc.player.swing(InteractionHand.MAIN_HAND);
            mining = true;
            spawnNs = System.nanoTime();
            // packet-hold's phantom swap runs AFTER the real Start packet, not before - the real
            // Start should go out while you're still genuinely on your visible slot.
            holdTool(this);

            if (instantBreak.get() && !delayed) {
                refreshTool();
                int slot = noSwap() || !toolFound
                    ? mc.player.getInventory().getSelectedSlot() : toolSlot;
                double delta = BlockUtils.getBreakDelta(slot, blockState);
                if (delta >= stopThreshold.get()) {
                    progress = delta;
                    if (delta >= 1.0) stopSent = true;
                    else if (sendStop(this)) stopSent = true;
                }
            }
        }

        private void sendAbort() {
            sendAction(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, blockPos, direction);
        }

        /** Progress 0..1 toward this block's own target, extrapolated up to one tick ahead. */
        private double displayFraction() {
            double p = progress;
            if (mining && !broken && lastTickNs != 0) {
                double part = Mth.clamp((System.nanoTime() - lastTickNs) / 50_000_000.0, 0, 1);
                p += lastDelta * part;
            }
            return Mth.clamp(p / target(), 0, 1);
        }

        private void updateShown(Render3DEvent event) {
            double goal = displayFraction();
            shown += (goal - shown) * Math.min(1.0, event.frameTime * smoothSpeed.get());
            if (Math.abs(goal - shown) < 0.002) shown = goal;
        }

        // Overlay: on mining start, flashes oversized then decays fast toward 0. The real
        // progress-based half keeps rising underneath, so whichever is bigger wins - giving
        // a big -> small -> grow-with-progress look, with no discontinuity.
        private double punchHalf(double normalHalf) {
            if (!renderPunch.get() || spawnNs == Long.MIN_VALUE) return normalHalf;
            double t = (System.nanoTime() - spawnNs) / 1_000_000_000.0;
            double dur = punchDuration.get();
            if (t < 0 || t >= dur) return normalHalf;
            double frac = t / dur;
            double decay = 1.0 - (frac * frac * frac);
            double big = 0.5 * punchScale.get();
            return Math.max(big * decay, normalHalf);
        }

        public void render(Render3DEvent event) {
            RenderStyle style = renderStyle.get();

            if (style == RenderStyle.Grow) {
                renderGrow(event);
                return;
            }
            if (style == RenderStyle.Smooth) {
                renderSmooth(event);
                return;
            }
            renderStatic(event);
        }

        private void renderSmooth(Render3DEvent event) {
            updateShown(event);

            double x = blockPos.getX(), y = blockPos.getY(), z = blockPos.getZ();
            double cx = x + 0.5, cy = y + 0.5, cz = z + 0.5;

            Color sideCol, lineCol;
            if (smoothColorMode.get() == SmoothColorMode.Custom) {
                sideCol = lerp(smoothStartSide.get(), smoothEndSide.get(), shown);
                lineCol = lerp(smoothStartLine.get(), smoothEndLine.get(), shown);
            } else {
                sideCol = gradient(shown, growSideAlpha.get());
                lineCol = gradient(shown, growLineAlpha.get());
            }

            if (smoothOutline.get()) {
                event.renderer.box(x, y, z, x + 1, y + 1, z + 1,
                    new Color(0, 0, 0, 0), withAlpha(lineCol, Math.max(30, lineCol.a / 3)), ShapeMode.Lines, 0);
            }

            // Ease-out so growth is fast at first, then settles
            double e = 1.0 - Math.pow(1.0 - shown, 3);
            double half = punchHalf(Math.max(0.02, e / 2.0) - 0.002);

            event.renderer.box(cx - half, cy - half, cz - half, cx + half, cy + half, cz + half,
                sideCol, lineCol, shapeMode.get(), 0);
        }

        private void renderGrow(Render3DEvent event) {
            updateShown(event);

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
                new Color(0, 0, 0, 0), withAlpha(base, (int) (110 + 100 * pulse)), ShapeMode.Lines, 0);

            // 2) Growing shell: bright outline + denser fill
            double half = punchHalf(Math.max(0.02, e / 2.0) - 0.002);
            event.renderer.box(cx - half, cy - half, cz - half, cx + half, cy + half, cz + half,
                withAlpha(base, Math.min(255, growSideAlpha.get() + 40)), withAlpha(lineCol, 255),
                shapeMode.get(), 0);

            // 3) Counter-pulsing inner core (opposite phase to the outer wireframe)
            double core = half * (0.45 + 0.15 * (1.0 - pulse));
            event.renderer.box(cx - core, cy - core, cz - core, cx + core, cy + core, cz + core,
                withAlpha(base, Math.min(255, (int) (growSideAlpha.get() * 0.9))),
                withAlpha(lineCol, 200), ShapeMode.Both, 0);

            // 4) Corner brackets on the growing shell (HUD / targeting look)
            double len = Math.max(0.04, half * 0.45);
            Color tick = withAlpha(lineCol, 255);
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
                Color ring = withAlpha(base, ringAlpha);
                double e0 = 0.002, e1 = 1 - 0.002;
                event.renderer.line(x + e0, ry, z + e0, x + e1, ry, z + e0, ring);
                event.renderer.line(x + e1, ry, z + e0, x + e1, ry, z + e1, ring);
                event.renderer.line(x + e1, ry, z + e1, x + e0, ry, z + e1, ring);
                event.renderer.line(x + e0, ry, z + e1, x + e0, ry, z + e0, ring);
            }
        }

        private void renderStatic(Render3DEvent event) {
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
    }

}
