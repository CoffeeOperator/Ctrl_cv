package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixininterface.IVec3;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.entity.SortPriority;
import meteordevelopment.meteorclient.utils.entity.TargetUtils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.atomic.AtomicInteger;

public class AutoWaspPlus extends Module {
    public enum Action {
        TOGGLE("Toggle module"), CHOOSE_NEW_TARGET("Choose new target"), DISCONNECT("Disconnect");
        private final String title;
        Action(String title) { this.title = title; }
        @Override public String toString() { return title; }
    }

    public enum FlightMode {
        Velocity, // overrides movement directly (old behaviour)
        Fireworks // rotates toward the target and flies with rockets
    }

    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final double SAFE_SWAP_HEIGHT = 6;

    private final SettingGroup sg = settings.getDefaultGroup();
    private final SettingGroup sgTarget = settings.createGroup("Targeting");
    private final SettingGroup sgElytra = settings.createGroup("Elytra");
    private final SettingGroup sgFireworks = settings.createGroup("Fireworks");
    private final SettingGroup sgChase = settings.createGroup("Ground Chase");
    private final SettingGroup sgSafety = settings.createGroup("Safety");

    // General (flight-mode must stay first: other settings reference it in lambdas)
    private final Setting<FlightMode> mode = sg.add(new EnumSetting.Builder<FlightMode>().name("flight-mode").description("Velocity: override movement directly. Fireworks: steer by rotation and fire rockets.").defaultValue(FlightMode.Velocity).build());
    private final Setting<Double> hSpeed = sg.add(new DoubleSetting.Builder().name("horizontal-speed").description("Horizontal elytra speed.").defaultValue(2).visible(() -> mode.get() == FlightMode.Velocity).build());
    private final Setting<Double> vSpeed = sg.add(new DoubleSetting.Builder().name("vertical-speed").description("Vertical elytra speed.").defaultValue(3).visible(() -> mode.get() == FlightMode.Velocity).build());
    private final Setting<Boolean> avoidLanding = sg.add(new BoolSetting.Builder().name("avoid-landing").description("Hovers above the ground if the target is on the ground.").defaultValue(true).build());
    private final Setting<Boolean> predict = sg.add(new BoolSetting.Builder().name("predict-movement").description("Predicts the target's position.").defaultValue(false).build());
    private final Setting<Boolean> onlyFriends = sg.add(new BoolSetting.Builder().name("only-friends").description("Only follow friends.").defaultValue(false).build());
    private final Setting<Boolean> ignoreFriends = sg.add(new BoolSetting.Builder().name("ignore-friends").description("Never target friends (unless only-friends is on).").defaultValue(true).build());
    private final Setting<Boolean> ignoreNakeds = sg.add(new BoolSetting.Builder().name("ignore-nakeds").description("Never target players wearing no armor.").defaultValue(false).build());
    private final Setting<Action> action = sg.add(new EnumSetting.Builder<Action>().name("action-on-target-loss").description("What to do if you lose the target.").defaultValue(Action.TOGGLE).build());
    private final Setting<org.joml.Vector3d> offset = sg.add(new Vector3dSetting.Builder().name("offset").description("Blocks offset from the target.").defaultValue(0, 0, 0).build());

    // Targeting
    private final Setting<SortPriority> sortPriority = sgTarget.add(new EnumSetting.Builder<SortPriority>().name("sort-priority").description("How to choose between several valid targets.").defaultValue(SortPriority.LowestDistance).build());
    private final Setting<Double> maxRange = sgTarget.add(new DoubleSetting.Builder().name("max-range").description("Maximum distance to pick a target at. 0 = unlimited.").defaultValue(0).min(0).sliderMax(500).build());
    private final Setting<String> targetName = sgTarget.add(new StringSetting.Builder().name("target-name").description("Only target the player with this name. Empty = any.").defaultValue("").build());

    // Elytra
    private final Setting<Boolean> autoElytra = sgElytra.add(new BoolSetting.Builder().name("auto-elytra").description("Equips an elytra on toggle.").defaultValue(true).build());
    private final Setting<Boolean> autoTakeoff = sgElytra.add(new BoolSetting.Builder().name("auto-takeoff").description("Jumps and double-jumps to start flying.").defaultValue(true).build());
    private final Setting<Boolean> swapBack = sgElytra.add(new BoolSetting.Builder().name("swap-back").description("Re-equips a chestplate on disable (skipped if you are gliding high above the ground).").defaultValue(true).build());
    private final Setting<Integer> swapDelay = sgElytra.add(new IntSetting.Builder().name("swap-delay").description("Ticks after a swap.").defaultValue(2).min(0).sliderMax(10).build());
    private final Setting<Boolean> groundStop = sgElytra.add(new BoolSetting.Builder().name("ground-stop").description("Disables when descending near the ground.").defaultValue(true).build());
    private final Setting<Double> groundDistance = sgElytra.add(new DoubleSetting.Builder().name("ground-distance").description("Blocks above ground to disable at.").defaultValue(3).min(1).sliderMax(10).visible(groundStop::get).build());

    // Fireworks
    private final Setting<Integer> minBoostTicks = sgFireworks.add(new IntSetting.Builder().name("min-boost-ticks").description("Fire the next rocket once the current boost has this many ticks or fewer left.").defaultValue(3).range(0, 20).sliderMax(20).visible(() -> mode.get() == FlightMode.Fireworks).build());
    private final Setting<Double> maxSpeed = sgFireworks.add(new DoubleSetting.Builder().name("max-speed").description("Don't fire rockets above this speed (blocks per tick). 0 = off. Saves fireworks.").defaultValue(0).min(0).sliderMax(5).visible(() -> mode.get() == FlightMode.Fireworks).build());
    private final Setting<Double> rocketClimbPitch = sgFireworks.add(new DoubleSetting.Builder().name("climb-pitch").description("Pitch used while climbing over an obstacle.").defaultValue(60).range(15, 89).sliderRange(15, 89).visible(() -> mode.get() == FlightMode.Fireworks).build());
    private final Setting<Boolean> silentCamera = sgFireworks.add(new BoolSetting.Builder().name("silent-camera").description("Only change the rotation used for flight physics; your camera stays where you aim.").defaultValue(true).visible(() -> mode.get() == FlightMode.Fireworks).build());

    // Ground chase
    private final Setting<Boolean> groundChase = sgChase.add(new BoolSetting.Builder().name("ground-chase").description("Predicts terrain and climbs over anything blocking the path.").defaultValue(true).build());
    private final Setting<Double> lookahead = sgChase.add(new DoubleSetting.Builder().name("terrain-lookahead").description("Blocks along the path to scan for terrain.").defaultValue(48).min(8).sliderMax(96).visible(groundChase::get).build());
    private final Setting<Double> clearance = sgChase.add(new DoubleSetting.Builder().name("terrain-clearance").description("Blocks to stay above the highest terrain ahead.").defaultValue(6).min(2).sliderMax(15).visible(groundChase::get).build());
    private final Setting<Boolean> stopOnReach = sgChase.add(new BoolSetting.Builder().name("stop-on-reach").description("Disables when close to a grounded target.").defaultValue(true).build());
    private final Setting<Double> stopDistance = sgChase.add(new DoubleSetting.Builder().name("stop-distance").description("Horizontal distance to a grounded target at which to disable.").defaultValue(8).min(1).sliderMax(50).visible(stopOnReach::get).build());
    private final Setting<Double> hoverDistance = sgChase.add(new DoubleSetting.Builder().name("hover-distance").description("Stops pushing toward the target within this many blocks (no movement in Velocity mode, no rockets in Fireworks mode). 0 = off.").defaultValue(0).min(0).sliderMax(30).build());

    // Safety
    private final Setting<Boolean> antiRubberband = sgSafety.add(new BoolSetting.Builder().name("anti-rubberband").description("Pauses on a server position correction, then resumes.").defaultValue(true).build());
    private final Setting<Integer> rubberbandDelay = sgSafety.add(new IntSetting.Builder().name("rubberband-delay").description("Ticks to pause after a rubberband.").defaultValue(10).min(1).sliderMax(60).visible(antiRubberband::get).build());
    private final Setting<Integer> minHealth = sgSafety.add(new IntSetting.Builder().name("min-health").description("Disables at or below this health. 0 = off.").defaultValue(0).min(0).sliderMax(20).build());
    private final Setting<Integer> minDurability = sgSafety.add(new IntSetting.Builder().name("min-elytra-durability").description("Disables when the worn elytra has this much durability or less left. 0 = off.").defaultValue(0).min(0).sliderMax(100).build());

    private Player target;
    private boolean swapped, hasFlown, rotated;
    private int delay, flightTicks, airTicks, climbTicks, terrainAge, tick, boostEnd;
    private double cachedTerrain;
    private float savedYaw, savedPitch;
    private final AtomicInteger pauseTicks = new AtomicInteger();

    public AutoWaspPlus() {
        super(AddonTemplate.CATEGORY, "auto-wasp-plus", "Auto Wasp with auto elytra, takeoff, ground chase, fireworks and safety.");
    }

    /** Used by AutoElytra so it stands down (no steering / rockets) while this module is flying. */
    public boolean controlsFlight() {
        return isActive() && target != null;
    }

    @Override
    public void onActivate() {
        swapped = hasFlown = rotated = false;
        delay = flightTicks = airTicks = climbTicks = terrainAge = tick = boostEnd = 0;
        cachedTerrain = 0;
        pauseTicks.set(0);
        if (!pickTarget()) toggle();
    }

    @Override
    public void onDeactivate() {
        restoreCamera();
        if (swapBack.get() && swapped && mc.player != null && mc.level != null && glider(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
            if (mc.player.isFallFlying() && !groundBelow(SAFE_SWAP_HEIGHT)) {
                warning("Skipped swap-back: you are gliding high above the ground.");
            } else {
                FindItemResult plate = InvUtils.find(s -> s.is(ItemTags.CHEST_ARMOR) && !glider(s));
                if (plate.found()) InvUtils.move().from(plate.slot()).toArmor(2);
            }
        }
        target = null;
    }

    private static boolean naked(Player p) {
        for (EquipmentSlot s : ARMOR) if (!p.getItemBySlot(s).isEmpty()) return false;
        return true;
    }

    private boolean pickTarget() {
        String name = targetName.get().trim();
        double range = maxRange.get();

        target = (Player) TargetUtils.get(e -> e instanceof Player p && p != mc.player && !p.isSpectator() && !p.isDeadOrDying() && p.getHealth() > 0
            && (range <= 0 || mc.player.distanceTo(p) <= range)
            && (name.isEmpty() || p.getName().getString().equalsIgnoreCase(name))
            && (!onlyFriends.get() || Friends.get().get(p) != null)
            && (onlyFriends.get() || !ignoreFriends.get() || Friends.get().get(p) == null)
            && (!ignoreNakeds.get() || !naked(p)), sortPriority.get());
        if (target == null) { error("No valid targets."); return false; }
        info(target.getName().getString() + " set as target.");
        return true;
    }

    private static boolean glider(ItemStack s) { return s.has(DataComponents.GLIDER); }

    private boolean groundBelow(double dist) {
        Vec3 from = mc.player.position().add(0, 0.1, 0);
        Vec3 to = from.add(0, -dist, 0);
        return mc.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player)).getType() != HitResult.Type.MISS;
    }

    private boolean nearGround() {
        if (mc.player.getDeltaMovement().y >= -0.05) return false;
        return groundBelow(groundDistance.get());
    }

    private double terrainHeight(Vec3 from, Vec3 to) {
        double dx = to.x - from.x, dz = to.z - from.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        double reach = Math.min(dist, lookahead.get());
        int py = (int) Math.floor(from.y);
        int minY = mc.level.getMinY();
        int top = Math.min(mc.level.getMaxY(), py + (mc.level.dimensionType().hasCeiling() ? 6 : 96));
        double max = py - 8;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        double nx = dist > 0 ? -dz / dist : 0, nz = dist > 0 ? dx / dist : 0;

        for (double d = 0; ; d += 2) {
            boolean last = d >= reach;
            if (last) d = reach;
            double f = dist > 0 ? d / dist : 0;
            for (int side = -1; side <= 1; side++) {
                int x = (int) Math.floor(from.x + dx * f + nx * side), z = (int) Math.floor(from.z + dz * f + nz * side);
                for (int y = top; y >= minY; y--) {
                    if (mc.level.getBlockState(p.set(x, y, z)).blocksMotion()) { max = Math.max(max, y + 1); break; }
                }
            }
            if (last) break;
        }
        return max;
    }

    /** The point we want to fly to: prediction, offset, landing avoidance and terrain clearance applied. */
    private Vec3 goal() {
        Vec3 t = target.position();
        if (predict.get()) t = t.add(target.getDeltaMovement());
        t = t.add(offset.get().x, offset.get().y, offset.get().z);
        if (avoidLanding.get() && target.onGround()) t = t.add(0, Math.max(2, groundStop.get() ? groundDistance.get() + 1 : 2), 0);

        double dx = t.x - mc.player.getX(), dz = t.z - mc.player.getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);

        if (groundChase.get() && flat > 6) {
            if (terrainAge++ % 3 == 0) cachedTerrain = terrainHeight(mc.player.position(), t);
            double need = cachedTerrain + clearance.get();
            if (t.y < need) t = new Vec3(t.x, need, t.z);
        }
        return t;
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (antiRubberband.get() && event.packet instanceof ClientboundPlayerPositionPacket) pauseTicks.set(rubberbandDelay.get());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        rotated = false;
        tick++;

        if (target == null || target.isRemoved() || target.isDeadOrDying()) {
            switch (action.get()) {
                case TOGGLE -> { warning("Lost target!"); toggle(); }
                case CHOOSE_NEW_TARGET -> { if (!pickTarget()) toggle(); }
                case DISCONNECT -> {
                    toggle();
                    mc.getConnection().handleDisconnect(new ClientboundDisconnectPacket(Component.literal("[Auto Wasp Plus] Lost target.")));
                }
            }
            return;
        }

        if (minHealth.get() > 0 && mc.player.getHealth() <= minHealth.get()) {
            warning("Health too low, disabling.");
            toggle();
            return;
        }

        ItemStack chest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (minDurability.get() > 0 && glider(chest) && chest.getMaxDamage() - chest.getDamageValue() <= minDurability.get()) {
            warning("Elytra durability too low, disabling.");
            toggle();
            return;
        }

        if (stopOnReach.get() && target.onGround()) {
            double dx = target.getX() - mc.player.getX(), dz = target.getZ() - mc.player.getZ();
            if (Math.sqrt(dx * dx + dz * dz) <= stopDistance.get()) {
                info("Reached target, disabling.");
                toggle();
                return;
            }
        }

        boolean gliding = mc.player.isFallFlying();
        if (gliding) { hasFlown = true; flightTicks++; } else { flightTicks = 0; boostEnd = 0; }

        if (groundStop.get() && hasFlown && ((gliding && flightTicks > 5 && nearGround()) || (!gliding && mc.player.onGround()))) {
            info("Near ground, disabling.");
            toggle();
            return;
        }

        int paused = pauseTicks.get();
        if (paused > 0) { pauseTicks.compareAndSet(paused, paused - 1); return; }
        if (delay > 0) { delay--; return; }

        if (gliding) {
            if (mode.get() == FlightMode.Fireworks) flyWithRockets();
            return;
        }

        if (!glider(chest)) {
            if (!autoElytra.get()) return;
            FindItemResult elytra = InvUtils.find(s -> glider(s) && s.getDamageValue() < s.getMaxDamage() - 1);
            if (!elytra.found()) { error("No elytra found."); toggle(); return; }
            InvUtils.move().from(elytra.slot()).toArmor(2);
            swapped = true;
            delay = swapDelay.get();
            return;
        }

        if (!autoTakeoff.get()) return;
        if (mc.player.onGround()) {
            airTicks = 0;
            Vec3 v = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(v.x, 0.42, v.z);
        } else if (++airTicks >= 3 && mc.player.tryToStartFallFlying()) {
            mc.getConnection().send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }
    }

    // Runs after the player has ticked (physics + position packet are done), puts the camera back.
    @EventHandler
    private void onTickPost(TickEvent.Post event) {
        restoreCamera();
    }

    // ---------------------------------------------------------------- fireworks mode

    private void flyWithRockets() {
        Vec3 t = goal();
        Vec3 eye = mc.player.getEyePosition();
        double dx = t.x - eye.x, dy = t.y - eye.y, dz = t.z - eye.z;
        double flat = Math.sqrt(dx * dx + dz * dz);
        double len = Math.sqrt(flat * flat + dy * dy);

        float yaw = flat < 0.5 ? mc.player.getYRot() : (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, flat));

        // obstacle check along the line to the goal, sampled every block so thin walls can't be skipped
        boolean blocked = false;
        if (groundChase.get() && flat > 4 && len > 0.01) {
            double ux = dx / len, uy = dy / len, uz = dz / len;
            int steps = (int) Math.ceil(Math.min(Math.min(len, lookahead.get()), 48));
            AABB box = mc.player.getBoundingBox().inflate(0.25);
            for (int i = 1; i <= steps && !blocked; i++) {
                if (!mc.level.noCollision(mc.player, box.move(ux * i, uy * i, uz * i))) blocked = true;
            }
        }
        if (blocked) climbTicks = 8;
        if (climbTicks > 0) {
            climbTicks--;
            pitch = -rocketClimbPitch.get().floatValue();
        }

        steerTo(yaw, pitch);

        if (mc.player.containerMenu != mc.player.inventoryMenu) return;
        boolean close = hoverDistance.get() > 0 && flat < hoverDistance.get();
        boolean fast = maxSpeed.get() > 0 && mc.player.getDeltaMovement().length() >= maxSpeed.get();
        if (close || fast || boostEnd - tick > minBoostTicks.get()) return;

        if (!fireRocket() && boostEnd - tick <= 0) {
            error("No fireworks found.");
            toggle();
        }
    }

    private boolean fireRocket() {
        ItemStack off = mc.player.getOffhandItem();
        if (off.is(Items.FIREWORK_ROCKET)) {
            int life = lifetimeOf(off);
            mc.gameMode.useItem(mc.player, InteractionHand.OFF_HAND);
            boostEnd = tick + life;
            return true;
        }

        FindItemResult rocket = InvUtils.find(s -> s.is(Items.FIREWORK_ROCKET), 0, 35);
        if (!rocket.found()) return false;

        int slot = rocket.slot();
        int life = lifetimeOf(mc.player.getInventory().getItem(slot)); // read before it's used up

        if (slot <= 8) {
            if (!InvUtils.swap(slot, true)) return false;
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            InvUtils.swapBack();
        } else {
            int sel = mc.player.getInventory().getSelectedSlot();
            InvUtils.move().from(slot).toHotbar(sel);
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            InvUtils.move().from(sel).to(slot);
        }

        boostEnd = tick + life;
        return true;
    }

    private int lifetimeOf(ItemStack stack) {
        Fireworks f = stack.get(DataComponents.FIREWORKS);
        int duration = f != null ? f.flightDuration() : 1;
        return 10 * (duration + 1);
    }

    private void steerTo(float yaw, float pitch) {
        if (!rotated) {
            savedYaw = mc.player.getYRot();
            savedPitch = mc.player.getXRot();
            rotated = silentCamera.get();
        }
        mc.player.setYRot(yaw);
        mc.player.setXRot(Mth.clamp(pitch, -90f, 90f));
    }

    private void restoreCamera() {
        if (!rotated || mc.player == null) {
            rotated = false;
            return;
        }
        mc.player.setYRot(savedYaw);
        mc.player.setXRot(savedPitch);
        mc.player.yRotO = savedYaw;
        mc.player.xRotO = savedPitch;
        rotated = false;
    }

    // ---------------------------------------------------------------- velocity mode

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (mode.get() != FlightMode.Velocity || target == null || pauseTicks.get() > 0 || !mc.player.isFallFlying()) return;

        Vec3 t = goal();
        double dx0 = t.x - mc.player.getX(), dz0 = t.z - mc.player.getZ();
        double flat = Math.sqrt(dx0 * dx0 + dz0 * dz0);

        double dx = dx0, dy = t.y - mc.player.getY(), dz = dz0;
        double diag = flat;
        double xVel = 0, zVel = 0;
        if (diag > 0.001) {
            double s = Math.min(hSpeed.get(), diag);
            xVel = dx / diag * s;
            zVel = dz / diag * s;
        }
        double yVel = Math.signum(dy) * Math.min(vSpeed.get(), Math.abs(dy));

        if (hoverDistance.get() > 0 && flat < hoverDistance.get()) {
            xVel = 0;
            zVel = 0;
        }

        if (groundChase.get() && flat > 4) {
            double speed = Math.sqrt(xVel * xVel + yVel * yVel + zVel * zVel);
            boolean blocked = false;
            if (speed > 0.01) {
                double ux = xVel / speed, uy = yVel / speed, uz = zVel / speed;
                int steps = (int) Math.ceil(Math.min(Math.min(flat, lookahead.get()), 48));
                AABB box = mc.player.getBoundingBox().inflate(0.25);
                for (int i = 1; i <= steps && !blocked; i++) {
                    if (!mc.level.noCollision(mc.player, box.move(ux * i, uy * i, uz * i))) blocked = true;
                }
            }
            if (blocked) climbTicks = 8;
            if (climbTicks > 0) {
                climbTicks--;
                double k = blocked ? 0.2 : 0.6;
                xVel *= k;
                zVel *= k;
                yVel = vSpeed.get();
            }
        }

        ((IVec3) event.movement).meteor$set(xVel, yVel, zVel);
    }
}
