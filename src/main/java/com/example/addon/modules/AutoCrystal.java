// File: AutoCrystal.java (replaces the whole file)
package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import com.example.addon.managers.HoldingManager;
import com.example.addon.managers.MovementPredictionManager;
import com.example.addon.managers.SwapManager;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AutoCrystal extends Module {
    public enum MineSync { Off, Priority, Only }

    public enum CrystalHand { Auto, Main, Offhand }

    private enum Lethality { None, Pop, Kill }

    private record Eval(LivingEntity target, double damage, Lethality lethality, double bias) {
        Eval(LivingEntity target, double damage, Lethality lethality) {
            this(target, damage, lethality, 0);
        }

        Eval biased(double b) {
            return new Eval(target, damage, lethality, b);
        }

        boolean better(Eval other) {
            return other == null || lethality.ordinal() > other.lethality.ordinal()
                || (lethality == other.lethality && damage + bias > other.damage + other.bias);
        }
    }

    private record Pick(BlockPos base, BlockHitResult hit, Eval eval) {}
    private record ExpKey(int id, Vec3 center) {}

    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final Direction[] SUPPORT = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static final int ROTATION_PRIORITY = 130;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgPlace = settings.createGroup("Place");
    private final SettingGroup sgBreak = settings.createGroup("Break");
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Double> targetRange = sgGeneral.add(new DoubleSetting.Builder()
        .name("target-range").description("Radius to scan for targets.")
        .defaultValue(10.0).min(1.0).sliderMax(15.0).build());

    private final Setting<Integer> maxTargets = sgGeneral.add(new IntSetting.Builder()
        .name("max-targets").description("Closest players scored for every spot. Lower it if FPS drops.")
        .defaultValue(3).range(1, 6).sliderRange(1, 6).build());

    private final Setting<Boolean> predict = sgGeneral.add(new BoolSetting.Builder()
        .name("prediction").description("Scores crystals against where targets are predicted to be.")
        .defaultValue(true).build());

    private final Setting<Integer> predictTicks = sgGeneral.add(new IntSetting.Builder()
        .name("prediction-ticks").description("Ticks ahead to predict. 0 = auto (based on your ping).")
        .defaultValue(2).min(0).sliderMax(8).visible(predict::get).build());

    private final Setting<Boolean> pauseEating = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-eating").description("Pauses while using an item.")
        .defaultValue(true).build());

    private final Setting<Boolean> pauseOnLag = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-lag").description("Pauses while the server is lagging or TPS is low.")
        .defaultValue(true).build());

    private final Setting<Double> minTps = sgGeneral.add(new DoubleSetting.Builder()
        .name("min-tps").description("Pauses below this TPS. 0 disables the TPS check.")
        .defaultValue(14.0).min(0).sliderMax(20).visible(pauseOnLag::get).build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").description("Rotates toward placements and crystals.")
        .defaultValue(false).build());

    private final Setting<CrystalHand> crystalHand = sgGeneral.add(new EnumSetting.Builder<CrystalHand>()
        .name("crystal-hand").description("Hand used to place and break crystals. Auto uses offhand if it holds a crystal, otherwise mainhand.")
        .defaultValue(CrystalHand.Auto).build());

    private final Setting<Boolean> antiSuicide = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-suicide").description("Never acts if the blast would kill you, unless it kills and you hold a totem.")
        .defaultValue(true).build());

    private final Setting<Boolean> antiFriendKill = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-friend-kill").description("Rejects any crystal that would kill a friend.")
        .defaultValue(true).build());

    private final Setting<MineSync> mineSync = sgGeneral.add(new EnumSetting.Builder<MineSync>()
        .name("mine-sync").description("Places at the surround block AutoMine just broke. Only skips normal placements.")
        .defaultValue(MineSync.Priority).build());

    private final Setting<Double> mineMinDamage = sgGeneral.add(new DoubleSetting.Builder()
        .name("mine-min-damage").description("Minimum damage for a crystal placed in a mined surround spot.")
        .defaultValue(2.0).min(0).sliderMax(10).visible(() -> mineSync.get() != MineSync.Off).build());

    private final Setting<Boolean> mineIgnore = sgGeneral.add(new BoolSetting.Builder()
        .name("mine-ignore").description("Skips crystal bases SpeedMinev1 is currently mining.")
        .defaultValue(true).build());

    private final Setting<Boolean> place = sgPlace.add(new BoolSetting.Builder()
        .name("place").description("Places crystals.").defaultValue(true).build());

    private final Setting<Integer> placeDelay = sgPlace.add(new IntSetting.Builder()
        .name("place-delay").description("Ticks between placements.")
        .defaultValue(0).min(0).sliderMax(10).visible(place::get).build());

    private final Setting<Double> placeRange = sgPlace.add(new DoubleSetting.Builder()
        .name("place-range").description("Maximum placement reach.")
        .defaultValue(4.5).min(1.0).sliderMax(6.0).visible(place::get).build());

    private final Setting<Double> minPlaceDamage = sgPlace.add(new DoubleSetting.Builder()
        .name("min-place-damage").description("Minimum damage to a target. Capped at the target's health.")
        .defaultValue(4.0).min(0).sliderMax(20).visible(place::get).build());

    private final Setting<Double> maxPlaceSelf = sgPlace.add(new DoubleSetting.Builder()
        .name("max-place-self").description("Maximum damage to you.")
        .defaultValue(6.0).min(0).sliderMax(20).visible(place::get).build());

    private final Setting<Double> damageRatio = sgPlace.add(new DoubleSetting.Builder()
        .name("damage-ratio").description("Minimum target damage divided by self damage for placements.")
        .defaultValue(1.0).min(0).sliderMax(5).visible(place::get).build());

    private final Setting<Double> facePenalty = sgPlace.add(new DoubleSetting.Builder()
        .name("face-penalty").description("Damage handicap for crystals above the target's feet, so feet spots win ties.")
        .defaultValue(2.0).min(0).sliderMax(10).visible(place::get).build());

    private final Setting<Boolean> support = sgPlace.add(new BoolSetting.Builder()
        .name("support").description("Places obsidian when no existing base can hold a crystal.")
        .defaultValue(true).visible(place::get).build());

    private final Setting<Integer> supportDelay = sgPlace.add(new IntSetting.Builder()
        .name("support-delay").description("Ticks to wait after obsidian before the crystal. 0 places both at once.")
        .defaultValue(1).min(0).sliderMax(5).visible(() -> place.get() && support.get()).build());

    private final Setting<Boolean> airPlace = sgPlace.add(new BoolSetting.Builder()
        .name("air-place").description("Places obsidian in midair by clicking an air block's face. Works on webbed targets.")
        .defaultValue(true).visible(() -> place.get() && support.get()).build());

    private final Setting<Boolean> facePlace = sgPlace.add(new BoolSetting.Builder()
        .name("face-place").description("Drops minimum damage to 0.6 on low health, weak armor or portals.")
        .defaultValue(true).build());

    private final Setting<Double> facePlaceHealth = sgPlace.add(new DoubleSetting.Builder()
        .name("face-place-health").description("Target health that triggers face place.")
        .defaultValue(8.0).min(1).sliderMax(36).visible(facePlace::get).build());

    private final Setting<Integer> facePlaceArmor = sgPlace.add(new IntSetting.Builder()
        .name("face-place-armor").description("Armor durability percent that triggers face place.")
        .defaultValue(20).range(0, 100).sliderRange(0, 100).visible(facePlace::get).build());

    private final Setting<Boolean> breakCrystals = sgBreak.add(new BoolSetting.Builder()
        .name("break").description("Breaks crystals.").defaultValue(true).build());

    private final Setting<Integer> breakDelay = sgBreak.add(new IntSetting.Builder()
        .name("break-delay").description("Ticks between attacks.")
        .defaultValue(0).min(0).sliderMax(10).visible(breakCrystals::get).build());

    private final Setting<Double> breakRange = sgBreak.add(new DoubleSetting.Builder()
        .name("break-range").description("Maximum attack reach.")
        .defaultValue(4.5).min(1.0).sliderMax(6.0).visible(breakCrystals::get).build());

    private final Setting<Double> minBreakDamage = sgBreak.add(new DoubleSetting.Builder()
        .name("min-break-damage").description("Minimum damage to a target. Capped at the target's health.")
        .defaultValue(2.0).min(0).sliderMax(20).visible(breakCrystals::get).build());

    private final Setting<Double> maxBreakSelf = sgBreak.add(new DoubleSetting.Builder()
        .name("max-break-self").description("Maximum damage to you.")
        .defaultValue(8.0).min(0).sliderMax(20).visible(breakCrystals::get).build());

    private final Setting<Boolean> instant = sgBreak.add(new BoolSetting.Builder()
        .name("instant").description("Attacks a crystal the moment its spawn packet arrives.")
        .defaultValue(true).visible(breakCrystals::get).build());

    private final Setting<Integer> ticksExisted = sgBreak.add(new IntSetting.Builder()
        .name("ticks-existed").description("Crystal age in ticks before it can be broken.")
        .defaultValue(0).min(0).sliderMax(5).visible(breakCrystals::get).build());

    private final Setting<Boolean> render = sgRender.add(new BoolSetting.Builder()
        .name("render").description("Renders the last placement.").defaultValue(true).build());

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode").description("How shapes are rendered.")
        .defaultValue(ShapeMode.Both).visible(render::get).build());

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color").description("Side color.")
        .defaultValue(new SettingColor(255, 0, 255, 40)).visible(render::get).build());

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color").description("Line color.")
        .defaultValue(new SettingColor(255, 0, 255, 255)).visible(render::get).build());

    private final Setting<Boolean> debug = sgGeneral.add(new BoolSetting.Builder()
        .name("debug").description("Prints why nothing was placed.")
        .defaultValue(false).build());

    private final Map<Integer, Integer> broken = new HashMap<>();
    private final Map<ExpKey, Double> exposureCache = new HashMap<>();
    private final Map<BlockPos, Integer> ownPlaced = new HashMap<>();
    private final List<LivingEntity> targets = new ArrayList<>();
    private final List<Player> friends = new ArrayList<>();
    private final List<Integer> instantQueue = new ArrayList<>();
    private LivingEntity forcedTarget;
    private BlockPos forcedPos, renderPos, placingPos;
    private int ticks, lastPlace, lastBreak, forcedTick, lastForced, renderTick, placingTimer, rotated;
    private boolean placing, actPending, reactPending;
    private BlockPos lastMined;
    private Player lastMineTarget;
    private int lastMineTick;
    private String why = "none";
    private int predTicks;

    public AutoCrystal() {
        super(AddonTemplate.CATEGORY, "auto-crystal", "Places and breaks crystals with kill, pop and friend awareness, and fires the moment AutoMine breaks a surround block.");
    }

    @Override
    public void onActivate() {
        broken.clear();
        ownPlaced.clear();
        targets.clear();
        friends.clear();
        instantQueue.clear();
        exposureCache.clear();
        forcedTarget = null;
        forcedPos = renderPos = placingPos = null;
        lastMined = null;
        lastMineTarget = null;
        placing = actPending = reactPending = false;
        why = "none";
        ticks = lastPlace = lastBreak = forcedTick = lastForced = renderTick = lastMineTick = placingTimer = rotated = 0;
    }

    @Override
    public void onDeactivate() {
        actPending = reactPending = false;
        instantQueue.clear();
        ownPlaced.clear();
    }

    public void onSurroundBroken(BlockPos pos, Player player) {
        if (mc.player == null || mc.level == null || mineSync.get() == MineSync.Off || lagging()) return;
        if (pos.equals(forcedPos) && ticks - forcedTick < 5) return;

        refreshTargets();
        forcedPos = pos.immutable();
        forcedTarget = player;
        forcedTick = ticks;

        if (rotate.get()) reactPending = true;
        else handleForced();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        actPending = false;
        if (mc.player == null || mc.level == null) return;

        ticks++;
        exposureCache.clear();
        broken.values().removeIf(t -> ticks - t >= 3);
        ownPlaced.values().removeIf(t -> ticks - t > 40);
        if (placing && --placingTimer <= 0) placing = false;
        trackMine();

        if (lagging() || (pauseEating.get() && mc.player.isUsingItem())) return;

        refreshTargets();
        actPending = true;
    }

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending && !reactPending) return;

        boolean full = actPending;
        actPending = false;
        reactPending = false;
        rotated = 0;

        if (mc.player == null || mc.level == null) {
            instantQueue.clear();
            return;
        }

        if (lagging() || (pauseEating.get() && mc.player.isUsingItem())) {
            instantQueue.clear();
            return;
        }

        List<Integer> ids = new ArrayList<>(instantQueue);
        instantQueue.clear();
        for (int id : ids) instantBreak(id);

        if (forcedPos != null) handleForced();

        if (!full || targets.isEmpty()) return;

        if (breakCrystals.get() && ticks - lastBreak >= TpsSync.scale(breakDelay.get())) breakBest();
        if (place.get() && mineSync.get() != MineSync.Only && !placing
            && ticks - lastPlace >= TpsSync.scale(placeDelay.get())
            && !(breakCrystals.get() && hasBreakable())) placeBest();
    }

    @EventHandler
    private void onReceive(PacketEvent.Receive event) {
        if (mc.player == null || mc.level == null) return;
        Packet<?> packet = event.packet;

        if (packet instanceof ClientboundAddEntityPacket spawn) {
            int id = spawn.getId();
            later(() -> {
                if (!(mc.level.getEntity(id) instanceof EndCrystal crystal)) return;
                if (placing && placingPos != null && crystal.blockPosition().equals(placingPos)) placing = false;
                if (!instant.get()) return;

                if (rotate.get()) {
                    instantQueue.add(id);
                    reactPending = true;
                } else {
                    instantBreak(id);
                }
            });
        } else if (packet instanceof ClientboundBlockUpdatePacket update && mineSync.get() != MineSync.Off) {
            BlockPos pos = update.getPos().immutable();
            if (!update.getBlockState().isAir()) return;

            later(() -> {
                AutoMine am = Modules.get().get(AutoMine.class);
                if (am == null || !am.isActive()) return;
                if (pos.equals(am.getMinedPos())) onSurroundBroken(pos, am.getMineTarget());
                else if (pos.equals(lastMined) && ticks - lastMineTick <= 40) onSurroundBroken(pos, lastMineTarget);
            });
        }
    }

    private void later(Runnable runnable) {
        mc.execute(() -> mc.execute(() -> {
            if (isActive() && mc.player != null && mc.level != null) runnable.run();
        }));
    }

    private boolean canRotateAgain() {
        return !rotate.get() || RotationManager.isSilentRotationMode() || rotated == 0;
    }

    private boolean rotateTo(float[] angles) {
        if (!rotate.get()) return true;
        if (!canRotateAgain()) return false;
        if (!RotationManager.get().requestRotation(angles, ROTATION_PRIORITY)) return false;

        rotated++;
        return true;
    }

    private void afterAction() {
        if (rotate.get() && RotationManager.isSilentRotationMode()) RotationManager.get().flushActions();
    }

    private boolean lagging() {
        if (!pauseOnLag.get()) return false;

        double tps = TickRate.INSTANCE.getTickRate();
        return TickRate.INSTANCE.getTimeSinceLastTick() >= 1.0f || (tps > 0 && tps < minTps.get());
    }

    private boolean wasBroken(int id) {
        Integer t = broken.get(id);
        return t != null && ticks - t < 3;
    }

    private void trackMine() {
        AutoMine am = Modules.get().get(AutoMine.class);
        if (am == null || !am.isActive() || am.getMinedPos() == null) return;

        lastMined = am.getMinedPos().immutable();
        lastMineTarget = am.getMineTarget();
        lastMineTick = ticks;
    }

    private void refreshTargets() {
        targets.clear();
        friends.clear();
        predTicks = predict.get() ? predictionTicks() : 0;

        List<Player> candidates = new ArrayList<>();

        for (Player p : mc.level.players()) {
            if (p == mc.player || !p.isAlive() || p.isSpectator()) continue;

            double dist = p.distanceTo(mc.player);
            if (Friends.get().isFriend(p)) {
                if (dist <= 20) friends.add(p);
            } else if (dist <= targetRange.get()) {
                candidates.add(p);
            }
        }

        candidates.sort(Comparator.comparingDouble(p -> p.distanceToSqr(mc.player)));

        if (mineSync.get() != MineSync.Off) {
            AutoMine autoMine = Modules.get().get(AutoMine.class);
            Player mined = autoMine != null && autoMine.isActive() ? autoMine.getMineTarget() : null;
            if (mined != null && candidates.remove(mined)) targets.add(mined);
        }

        for (Player p : candidates) {
            if (targets.size() >= maxTargets.get()) break;
            targets.add(p);
        }
    }

    private void handleForced() {
        if (ticks - forcedTick > 10 || crystalAt(forcedPos) != null) {
            forcedPos = null;
            return;
        }

        BlockPos base = forcedPos.below();
        if (placing || ticks - lastForced < 2 || !canPlace(base)) return;

        BlockHitResult hit = null;
        if (!isBase(base)) {
            if (!support.get() || !InvUtils.findInHotbar(Items.OBSIDIAN).found()) return;
            hit = supportHit(base, mc.player.getEyePosition());
            if (hit == null) return;
        }

        LivingEntity only = forcedTarget != null && forcedTarget.isAlive() ? forcedTarget : null;
        if (evaluate(crystalCenter(base), true, mineMinDamage.get(), only) == null) return;

        if (placeCrystal(base, hit)) lastForced = ticks;
    }

    private void placeBest() {
        Vec3 eye = mc.player.getEyePosition();
        why = "none";

        Pick pick = scan(eye, false);
        if (pick == null && support.get() && InvUtils.findInHotbar(Items.OBSIDIAN).found()) pick = scan(eye, true);

        if (pick != null) {
            if (placeCrystal(pick.base(), pick.hit())) lastPlace = ticks;
        } else if (debug.get() && ticks % 20 == 0) {
            info("no spot, last reject: %s", why);
        }
    }

    private Pick scan(Vec3 eye, boolean sup) {
        BlockPos origin = BlockPos.containing(eye);
        int r = (int) Math.ceil(placeRange.get());
        Pick best = null;

        for (int x = -r; x <= r; x++) {
            for (int y = -r; y <= r; y++) {
                for (int z = -r; z <= r; z++) {
                    BlockPos base = origin.offset(x, y, z);
                    if (sup ? !(mc.level.getBlockState(base).canBeReplaced() && nearFeet(base)) : !isBase(base)) continue;
                    if (eye.distanceTo(Vec3.atCenterOf(base).add(0, 0.5, 0)) > placeRange.get()) continue;

                    Vec3 center = crystalCenter(base);
                    if (!nearTarget(center) || !canPlace(base)) continue;

                    BlockHitResult hit = null;
                    if (sup && (hit = supportHit(base, eye)) == null) continue;

                    Eval eval = evaluate(center, true, Double.NaN, null);
                    if (eval == null) continue;
                    if (center.y > eval.target().getY() + 0.5) eval = eval.biased(-facePenalty.get());

                    if (best == null || eval.better(best.eval())) best = new Pick(base, hit, eval);
                }
            }
        }

        return best;
    }

    private List<EndCrystal> crystals() {
        return mc.level.getEntitiesOfClass(EndCrystal.class, mc.player.getBoundingBox().inflate(breakRange.get() + 1));
    }

    private void breakBest() {
        EndCrystal best = null;
        Eval bestEval = null;

        for (EndCrystal c : crystals()) {
            Eval eval = breakEval(c);
            if (eval != null && eval.better(bestEval)) {
                best = c;
                bestEval = eval;
            }
        }

        if (best != null) attack(best);
    }

    private boolean hasBreakable() {
        for (EndCrystal c : crystals()) {
            if (breakEval(c) != null) return true;
        }
        return false;
    }

    private void instantBreak(int id) {
        if (!breakCrystals.get() || targets.isEmpty() || lagging() || !(mc.level.getEntity(id) instanceof EndCrystal crystal)) return;
        if (pauseEating.get() && mc.player.isUsingItem()) return;

        if (breakEval(crystal) != null) attack(crystal);
    }

    private Eval breakEval(EndCrystal c) {
        if (!c.isAlive() || wasBroken(c.getId()) || c.tickCount < ticksExisted.get()) return null;
        if (mc.player.getEyePosition().distanceTo(c.position()) > breakRange.get()) return null;

        boolean own = ownPlaced.containsKey(c.blockPosition());
        return evaluate(c.position(), false, own ? 0.0 : Double.NaN, null);
    }

    private Eval evaluate(Vec3 center, boolean placing, double minOverride, LivingEntity only) {
        List<LivingEntity> pool = only != null ? List.of(only) : targets;
        List<Eval> candidates = new ArrayList<>();

        for (LivingEntity t : pool) {
            if (!t.isAlive() || t.distanceToSqr(center) > 100) continue;

            double td = damage(t, center);
            Lethality lethality = classify(t, td);

            if (lethality != Lethality.None || td >= minFor(t, placing, minOverride)) {
                candidates.add(new Eval(t, td, lethality));
            }
        }

        if (candidates.isEmpty()) {
            why = "min";
            return null;
        }
        if (antiFriendKill.get() && friendWouldDie(center)) {
            why = "friend";
            return null;
        }

        double self = damage(mc.player, center);
        Eval best = null;

        for (Eval e : candidates) {
            if (reject(self, e.damage(), e.lethality(), placing, !Double.isNaN(minOverride), minFor(e.target(), placing, minOverride))) continue;
            if (e.better(best)) best = e;
        }

        return best;
    }

    private boolean reject(double self, double td, Lethality lethality, boolean placing, boolean forced, double min) {
        double myHealth = mc.player.getHealth() + mc.player.getAbsorptionAmount();

        if (antiSuicide.get() && self >= myHealth
            && !(lethality == Lethality.Kill && mc.player.isHolding(Items.TOTEM_OF_UNDYING))) return no("suicide");

        if (lethality == Lethality.Kill) return false;

        if (placing && !forced && self > 0 && lethality != Lethality.Pop && td / self < damageRatio.get()) return no("ratio");
        if (self > (placing ? maxPlaceSelf.get() : maxBreakSelf.get())) return no("self");

        return lethality != Lethality.Pop && td < min && no("min");
    }

    private boolean no(String reason) {
        why = reason;
        return true;
    }

    private double minFor(LivingEntity t, boolean placing, double override) {
        double min = Double.isNaN(override) ? (placing ? minPlaceDamage.get() : minBreakDamage.get()) : override;

        if (Double.isNaN(override) && facePlaceActive(t)) min = Math.min(min, 0.6);
        return Math.min(min, health(t));
    }

    private Lethality classify(LivingEntity t, double damage) {
        if (damage < health(t)) return Lethality.None;

        boolean totem = t.getOffhandItem().is(Items.TOTEM_OF_UNDYING) || t.getMainHandItem().is(Items.TOTEM_OF_UNDYING);
        return totem ? Lethality.Pop : Lethality.Kill;
    }

    private boolean friendWouldDie(Vec3 center) {
        for (Player f : friends) {
            if (f.distanceToSqr(center) <= 144 && damage(f, center) >= health(f)) return true;
        }
        return false;
    }

    private boolean nearTarget(Vec3 center) {
        for (LivingEntity t : targets) {
            if (t.distanceToSqr(center) <= 100) return true;
        }
        return false;
    }

    private boolean nearFeet(BlockPos base) {
        for (LivingEntity t : targets) {
            BlockPos p = t.blockPosition();
            int dy = base.getY() - p.getY();
            if (dy >= -2 && dy <= 1 && Math.abs(base.getX() - p.getX()) <= 3 && Math.abs(base.getZ() - p.getZ()) <= 3) return true;
        }
        return false;
    }

    private double health(LivingEntity e) {
        return e.getHealth() + e.getAbsorptionAmount();
    }

    private boolean facePlaceActive(LivingEntity t) {
        if (!facePlace.get()) return false;
        if (health(t) <= facePlaceHealth.get()) return true;
        if (mc.level.getBlockState(t.blockPosition()).is(Blocks.NETHER_PORTAL)) return true;

        for (EquipmentSlot slot : ARMOR) {
            ItemStack stack = t.getItemBySlot(slot);
            if (stack.isDamageableItem()
                && 100.0 * (stack.getMaxDamage() - stack.getDamageValue()) / stack.getMaxDamage() <= facePlaceArmor.get()) {
                return true;
            }
        }

        return false;
    }

    private InteractionHand crystalSwingHand() {
        return switch (crystalHand.get()) {
            case Main -> InteractionHand.MAIN_HAND;
            case Offhand -> InteractionHand.OFF_HAND;
            case Auto -> mc.player.getOffhandItem().is(Items.END_CRYSTAL) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        };
    }

    private boolean attack(EndCrystal crystal) {
        if (!rotateTo(RotationManager.getRotationsToEntity(crystal))) return false;

        broken.put(crystal.getId(), ticks);
        lastBreak = ticks;

        mc.gameMode.attack(mc.player, crystal);
        mc.player.swing(crystalSwingHand());

        afterAction();
        return true;
    }

    private Runnable useAction(Item item, BlockHitResult hit, CrystalHand mode) {
        InteractionHand hand = InteractionHand.MAIN_HAND;
        int slot = -1;

        boolean offhandHas = mc.player.getOffhandItem().is(item);

        if (mode == CrystalHand.Offhand) {
            if (!offhandHas) return null;
            hand = InteractionHand.OFF_HAND;
        } else if (mode == CrystalHand.Auto && offhandHas) {
            hand = InteractionHand.OFF_HAND;
        } else if (!HoldingManager.get().isHolding(item)) {
            FindItemResult found = InvUtils.findInHotbar(item);
            if (!found.found()) return null;
            slot = found.slot();
        }

        int swapSlot = slot;
        InteractionHand useHand = hand;

        return () -> {
            if (swapSlot == -1 && mc.player.getItemInHand(useHand).is(item)) {
                mc.gameMode.useItemOn(mc.player, useHand, hit);
                mc.player.swing(useHand);
                return;
            }

            Runnable sendPlace = () -> {
                mc.player.connection.send(new ServerboundUseItemOnPacket(useHand, hit, 0));
                mc.player.connection.send(new ServerboundSwingPacket(useHand));
            };

            if (swapSlot != -1) SwapManager.get().runPacket(swapSlot, sendPlace);
            else sendPlace.run();
        };
    }

    private boolean placeCrystal(BlockPos base, BlockHitResult supportHit) {
        BlockHitResult crystalHit = crystalHit(base);
        Runnable crystal = useAction(Items.END_CRYSTAL, crystalHit, crystalHand.get());
        if (crystal == null) return false;

        boolean sequential = supportHit != null && supportDelay.get() > 0;
        Runnable action = crystal;

        if (supportHit != null) {
            Runnable obby = useAction(Items.OBSIDIAN, supportHit, CrystalHand.Auto);
            if (obby == null) return false;
            action = sequential ? obby : () -> {
                obby.run();
                crystal.run();
            };
        }

        Vec3 aim = supportHit != null ? supportHit.getLocation() : crystalHit.getLocation();
        if (!rotateTo(RotationManager.getRotationsToPosition(aim))) return false;

        action.run();
        afterAction();

        placing = true;
        placingTimer = sequential ? supportDelay.get() : 2;
        placingPos = sequential ? null : base.above();

        if (!sequential) {
            ownPlaced.put(base.above(), ticks);
            renderPos = base.above();
            renderTick = ticks;
        }
        return true;
    }

    private BlockHitResult crystalHit(BlockPos base) {
        Vec3 eye = mc.player.getEyePosition();
        double dx = eye.x - (base.getX() + 0.5);
        double dz = eye.z - (base.getZ() + 0.5);

        Direction face;
        if (eye.y > base.getY() + 1) face = Direction.UP;
        else if (eye.y < base.getY()) face = Direction.DOWN;
        else if (Math.abs(dx) > Math.abs(dz)) face = dx > 0 ? Direction.EAST : Direction.WEST;
        else face = dz > 0 ? Direction.SOUTH : Direction.NORTH;

        return new BlockHitResult(Vec3.atCenterOf(base).relative(face, 0.5), face, base, false);
    }

    private BlockHitResult supportHit(BlockPos pos, Vec3 eye) {
        if (!mc.level.getBlockState(pos).canBeReplaced()) return null;
        if (!mc.level.getEntities((Entity) null, new AABB(pos)).isEmpty()) return null;

        for (Direction d : SUPPORT) {
            BlockPos neighbor = pos.relative(d);
            BlockState state = mc.level.getBlockState(neighbor);
            if (state.isAir() || state.canBeReplaced()) continue;

            Vec3 loc = Vec3.atCenterOf(neighbor).relative(d.getOpposite(), 0.5);
            if (eye.distanceTo(loc) <= placeRange.get()) return new BlockHitResult(loc, d.getOpposite(), neighbor, false);
        }

        if (!airPlace.get()) return null;

        for (Direction d : SUPPORT) {
            BlockPos neighbor = pos.relative(d);
            Vec3 loc = Vec3.atCenterOf(neighbor).relative(d.getOpposite(), 0.5);
            if (eye.distanceTo(loc) <= placeRange.get()) return new BlockHitResult(loc, d.getOpposite(), neighbor, false);
        }

        return null;
    }

    private boolean isBase(BlockPos base) {
        BlockState state = mc.level.getBlockState(base);
        if (!state.is(Blocks.OBSIDIAN) && !state.is(Blocks.BEDROCK)) return false;

        if (mineIgnore.get()) {
            SpeedMinev1 speedMine = Modules.get().get(SpeedMinev1.class);
            if (speedMine != null && speedMine.isActive() && speedMine.isMiningBlock(base)) return false;
        }

        return true;
    }

    private boolean canPlace(BlockPos base) {
        BlockPos up = base.above();
        if (!mc.level.getBlockState(up).isAir()) return false;

        AABB box = new AABB(up.getX(), up.getY(), up.getZ(), up.getX() + 1, up.getY() + 2, up.getZ() + 1);
        return mc.level.getEntities((Entity) null, box, e -> !e.isSpectator() && !(e instanceof EndCrystal && wasBroken(e.getId()))).isEmpty();
    }

    private EndCrystal crystalAt(BlockPos pos) {
        return mc.level.getEntitiesOfClass(EndCrystal.class, new AABB(pos)).stream().findFirst().orElse(null);
    }

    private Vec3 crystalCenter(BlockPos base) {
        return new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
    }

    private double damage(LivingEntity e, Vec3 center) {
        AABB bb = boundsOf(e);
        double dist = new Vec3((bb.minX + bb.maxX) / 2.0, bb.minY, (bb.minZ + bb.maxZ) / 2.0).distanceTo(center) / 12.0;
        if (dist > 1.0) return 0;

        double impact = (1.0 - dist) * exposure(e, bb, center);
        double dmg = (impact * impact + impact) / 2.0 * 84.0 + 1.0;

        Difficulty difficulty = mc.level.getDifficulty();
        if (difficulty == Difficulty.PEACEFUL) return 0;
        if (difficulty == Difficulty.EASY) dmg = Math.min(dmg / 2.0 + 1.0, dmg);
        else if (difficulty == Difficulty.HARD) dmg *= 1.5;

        double armor = e.getArmorValue();
        double toughness = e.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        return dmg * (1.0 - Mth.clamp(Math.max(armor / 5.0, armor - dmg / (2.0 + toughness / 4.0)), 0, 20) / 25.0);
    }

    private double exposure(LivingEntity e, AABB bb, Vec3 center) {
        return exposureCache.computeIfAbsent(new ExpKey(e.getId(), center), k -> rayExposure(e, bb, center));
    }

    private double rayExposure(LivingEntity e, AABB bb, Vec3 center) {
        int seen = 0, total = 0;

        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 4; j++) {
                for (int k = 0; k < 3; k++) {
                    Vec3 point = new Vec3(
                        Mth.lerp(i / 2.0, bb.minX, bb.maxX),
                        Mth.lerp(j / 3.0, bb.minY, bb.maxY),
                        Mth.lerp(k / 2.0, bb.minZ, bb.maxZ)
                    );

                    total++;
                    if (mc.level.clip(new ClipContext(point, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, e)).getType() == HitResult.Type.MISS) seen++;
                }
            }
        }

        return (double) seen / total;
    }

    private int predictionTicks() {
        int t = predictTicks.get();
        if (t > 0) return t;

        var info = mc.getConnection() != null ? mc.getConnection().getPlayerInfo(mc.player.getUUID()) : null;
        return Mth.clamp(info != null ? info.getLatency() / 50 : 0, 0, 8);
    }

    private AABB boundsOf(LivingEntity e) {
        if (predTicks > 0 && e instanceof Player p && p != mc.player) {
            return MovementPredictionManager.get().getPredictedBoundingBox(p, predTicks - 1);
        }
        return e.getBoundingBox();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || renderPos == null || ticks - renderTick > 15) return;
        event.renderer.box(renderPos, sideColor.get(), lineColor.get(), shapeMode.get(), 0);
    }

    @Override
    public String getInfoString() {
        return targets.isEmpty() ? null : targets.get(0).getName().getString();
    }
}
