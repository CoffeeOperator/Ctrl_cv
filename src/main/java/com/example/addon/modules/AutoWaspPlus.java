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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public class AutoWaspPlus extends Module {
    public enum Action {
        TOGGLE("Toggle module"), CHOOSE_NEW_TARGET("Choose new target"), DISCONNECT("Disconnect");
        private final String title;
        Action(String title) { this.title = title; }
        @Override public String toString() { return title; }
    }

    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final SettingGroup sg = settings.getDefaultGroup();
    private final SettingGroup sgElytra = settings.createGroup("Elytra");
    private final SettingGroup sgChase = settings.createGroup("Ground Chase");
    private final SettingGroup sgSafety = settings.createGroup("Safety");

    private final Setting<Double> hSpeed = sg.add(new DoubleSetting.Builder().name("horizontal-speed").description("Horizontal elytra speed.").defaultValue(2).build());
    private final Setting<Double> vSpeed = sg.add(new DoubleSetting.Builder().name("vertical-speed").description("Vertical elytra speed.").defaultValue(3).build());
    private final Setting<Boolean> avoidLanding = sg.add(new BoolSetting.Builder().name("avoid-landing").description("Hovers above the ground if the target is on the ground.").defaultValue(true).build());
    private final Setting<Boolean> predict = sg.add(new BoolSetting.Builder().name("predict-movement").description("Predicts the target's position.").defaultValue(false).build());
    private final Setting<Boolean> onlyFriends = sg.add(new BoolSetting.Builder().name("only-friends").description("Only follow friends.").defaultValue(false).build());
    private final Setting<Boolean> ignoreFriends = sg.add(new BoolSetting.Builder().name("ignore-friends").description("Never target friends (unless only-friends is on).").defaultValue(true).build());
    private final Setting<Boolean> ignoreNakeds = sg.add(new BoolSetting.Builder().name("ignore-nakeds").description("Never target players wearing no armor.").defaultValue(false).build());
    private final Setting<Action> action = sg.add(new EnumSetting.Builder<Action>().name("action-on-target-loss").description("What to do if you lose the target.").defaultValue(Action.TOGGLE).build());
    private final Setting<org.joml.Vector3d> offset = sg.add(new Vector3dSetting.Builder().name("offset").description("Blocks offset from the target.").defaultValue(0, 0, 0).build());

    private final Setting<Boolean> autoElytra = sgElytra.add(new BoolSetting.Builder().name("auto-elytra").description("Equips an elytra on toggle.").defaultValue(true).build());
    private final Setting<Boolean> autoTakeoff = sgElytra.add(new BoolSetting.Builder().name("auto-takeoff").description("Jumps and double-jumps to start flying.").defaultValue(true).build());
    private final Setting<Boolean> swapBack = sgElytra.add(new BoolSetting.Builder().name("swap-back").description("Re-equips a chestplate on disable.").defaultValue(true).build());
    private final Setting<Integer> swapDelay = sgElytra.add(new IntSetting.Builder().name("swap-delay").description("Ticks after a swap.").defaultValue(2).min(0).sliderMax(10).build());
    private final Setting<Boolean> groundStop = sgElytra.add(new BoolSetting.Builder().name("ground-stop").description("Disables when descending near the ground.").defaultValue(true).build());
    private final Setting<Double> groundDistance = sgElytra.add(new DoubleSetting.Builder().name("ground-distance").description("Blocks above ground to disable at.").defaultValue(3).min(1).sliderMax(10).visible(groundStop::get).build());

    private final Setting<Boolean> groundChase = sgChase.add(new BoolSetting.Builder().name("ground-chase").description("Predicts terrain and climbs over anything blocking the path.").defaultValue(true).build());
    private final Setting<Double> lookahead = sgChase.add(new DoubleSetting.Builder().name("terrain-lookahead").description("Blocks along the path to scan for terrain.").defaultValue(48).min(8).sliderMax(96).visible(groundChase::get).build());
    private final Setting<Double> clearance = sgChase.add(new DoubleSetting.Builder().name("terrain-clearance").description("Blocks to stay above the highest terrain ahead.").defaultValue(6).min(2).sliderMax(15).visible(groundChase::get).build());
    private final Setting<Boolean> stopOnReach = sgChase.add(new BoolSetting.Builder().name("stop-on-reach").description("Disables when close to a grounded target.").defaultValue(true).build());
    private final Setting<Double> stopDistance = sgChase.add(new DoubleSetting.Builder().name("stop-distance").description("Horizontal distance to a grounded target at which to disable.").defaultValue(8).min(1).sliderMax(50).visible(stopOnReach::get).build());

    private final Setting<Boolean> antiRubberband = sgSafety.add(new BoolSetting.Builder().name("anti-rubberband").description("Pauses on a server position correction, then resumes.").defaultValue(true).build());
    private final Setting<Integer> rubberbandDelay = sgSafety.add(new IntSetting.Builder().name("rubberband-delay").description("Ticks to pause after a rubberband.").defaultValue(10).min(1).sliderMax(60).visible(antiRubberband::get).build());

    private Player target;
    private boolean swapped, hasFlown;
    private int delay, flightTicks, airTicks, climbTicks;
    private volatile int pauseTicks;

    public AutoWaspPlus() {
        super(AddonTemplate.CATEGORY, "auto-wasp-plus", "Auto Wasp with auto elytra, takeoff, ground chase and safety.");
    }

    @Override
    public void onActivate() {
        swapped = hasFlown = false;
        delay = flightTicks = airTicks = pauseTicks = climbTicks = 0;
        if (!pickTarget()) toggle();
    }

    @Override
    public void onDeactivate() {
        if (swapBack.get() && swapped && mc.player != null && glider(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
            FindItemResult plate = InvUtils.find(s -> s.is(ItemTags.CHEST_ARMOR) && !glider(s));
            if (plate.found()) InvUtils.move().from(plate.slot()).toArmor(2);
        }
        target = null;
    }

    private static boolean naked(Player p) {
        for (EquipmentSlot s : ARMOR) if (!p.getItemBySlot(s).isEmpty()) return false;
        return true;
    }

    private boolean pickTarget() {
        target = (Player) TargetUtils.get(e -> e instanceof Player p && p != mc.player && !p.isDeadOrDying() && p.getHealth() > 0
            && (!onlyFriends.get() || Friends.get().get(p) != null)
            && (onlyFriends.get() || !ignoreFriends.get() || Friends.get().get(p) == null)
            && (!ignoreNakeds.get() || !naked(p)), SortPriority.LowestDistance);
        if (target == null) { error("No valid targets."); return false; }
        info(target.getName().getString() + " set as target.");
        return true;
    }

    private static boolean glider(ItemStack s) { return s.has(DataComponents.GLIDER); }

    private boolean nearGround() {
        if (mc.player.getDeltaMovement().y >= -0.05) return false;
        Vec3 from = mc.player.position().add(0, 0.1, 0);
        Vec3 to = from.add(0, -groundDistance.get(), 0);
        return mc.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player)).getType() != HitResult.Type.MISS;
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

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (antiRubberband.get() && event.packet instanceof ClientboundPlayerPositionPacket) pauseTicks = rubberbandDelay.get();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (target == null || target.isRemoved() || target.isDeadOrDying()) {
            switch (action.get()) {
                case TOGGLE -> { warning("Lost target!"); toggle(); }
                case CHOOSE_NEW_TARGET -> { if (!pickTarget()) toggle(); }
                case DISCONNECT -> mc.getConnection().handleDisconnect(new ClientboundDisconnectPacket(Component.literal("[Auto Wasp Plus] Lost target.")));
            }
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
        if (gliding) { hasFlown = true; flightTicks++; } else flightTicks = 0;

        if (groundStop.get() && hasFlown && ((gliding && flightTicks > 5 && nearGround()) || (!gliding && mc.player.onGround()))) {
            info("Near ground, disabling.");
            toggle();
            return;
        }

        if (pauseTicks > 0) { pauseTicks--; return; }
        if (delay > 0) { delay--; return; }
        if (gliding) return;

        if (!glider(mc.player.getItemBySlot(EquipmentSlot.CHEST))) {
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

    @EventHandler
    private void onMove(PlayerMoveEvent event) {
        if (target == null || pauseTicks > 0 || !mc.player.isFallFlying()) return;

        Vec3 t = target.position();
        if (predict.get()) t = t.add(target.getDeltaMovement());
        t = t.add(offset.get().x, offset.get().y, offset.get().z);
        if (avoidLanding.get() && target.onGround()) t = t.add(0, Math.max(2, groundStop.get() ? groundDistance.get() + 1 : 2), 0);

        double dx0 = t.x - mc.player.getX(), dz0 = t.z - mc.player.getZ();
        double flat = Math.sqrt(dx0 * dx0 + dz0 * dz0);

        if (groundChase.get() && flat > 6) {
            double need = terrainHeight(mc.player.position(), t) + clearance.get();
            if (t.y < need) t = new Vec3(t.x, need, t.z);
        }

        double dx = t.x - mc.player.getX(), dy = t.y - mc.player.getY(), dz = t.z - mc.player.getZ();
        double diag = Math.sqrt(dx * dx + dz * dz);
        double xVel = 0, zVel = 0;
        if (diag > 0.001) {
            double s = Math.min(hSpeed.get(), diag);
            xVel = dx / diag * s;
            zVel = dz / diag * s;
        }
        double yVel = Math.signum(dy) * Math.min(vSpeed.get(), Math.abs(dy));

        if (groundChase.get() && flat > 4) {
            double horiz = Math.max(Math.sqrt(xVel * xVel + zVel * zVel), 0.1);
            int steps = (int) Math.min(20, Math.ceil(Math.min(flat, lookahead.get()) / horiz));
            AABB box = mc.player.getBoundingBox().inflate(0.25);
            boolean blocked = false;
            for (int i = 1; i <= steps && !blocked; i++) {
                if (!mc.level.noCollision(mc.player, box.move(xVel * i, yVel * i, zVel * i))) blocked = true;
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
