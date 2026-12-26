package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.pathing.PathManagers;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

public class AuraPlus extends Module {
    public enum Sort { Distance, Health, Angle }
    public enum WeaponMode { Require, Swap, None }
    public enum SwapMode { Normal, SwapBack, Silent }

    private static final int ROTATION_PRIORITY = 80;
    private static final int MAGNET_PRIORITY = 110;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgWeapons = settings.createGroup("Weapons");
    private final SettingGroup sgTargets = settings.createGroup("Targets");
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Sort> sorting = sgGeneral.add(new EnumSetting.Builder<Sort>().name("sorting").description("sorting").defaultValue(Sort.Distance).build());
    private final Setting<Double> fov = dbl(sgGeneral, "fov", 180, 0, 180, () -> true);
    private final Setting<Double> delay = dbl(sgGeneral, "delay", 1, 0, 1, () -> true);
    private final Setting<Double> range = dbl(sgGeneral, "range", 4.5, 1, 6.5, () -> true);
    private final Setting<Double> wallRange = dbl(sgGeneral, "wall-range", 3.5, 0, 6.5, () -> true);
    private final Setting<Boolean> tpsSync = bool(sgGeneral, "tps-sync", false, () -> true);
    private final Setting<Boolean> swing = bool(sgGeneral, "swing", true, () -> true);
    private final Setting<Boolean> pauseBaritone = bool(sgGeneral, "pause-baritone", false, () -> true);
    private final Setting<Boolean> crits = bool(sgGeneral, "crits", true, () -> true);
    private final Setting<Boolean> critsSwordOnly = bool(sgGeneral, "crits-sword-only", false, crits::get);
    private final Setting<Boolean> strict = bool(sgGeneral, "strict", true, () -> true);
    private final Setting<Boolean> rotate = bool(sgGeneral, "rotate", true, () -> true);
    private final Setting<Boolean> silent = bool(sgGeneral, "silent-rotate", true, rotate::get);
    private final Setting<Boolean> magnet = bool(sgGeneral, "magnet", false, rotate::get);
    private final Setting<Double> offset = dbl(sgGeneral, "offset", 180, -90, 180, () -> rotate.get() && magnet.get());

    private final Setting<WeaponMode> weapon = sgWeapons.add(new EnumSetting.Builder<WeaponMode>().name("weapon").description("weapon").defaultValue(WeaponMode.Require).build());
    private final Setting<SwapMode> swap = sgWeapons.add(new EnumSetting.Builder<SwapMode>().name("swap").description("swap").defaultValue(SwapMode.Silent).visible(() -> weapon.get() == WeaponMode.Swap).build());
    private final Setting<Boolean> mace = bool(sgWeapons, "mace", false, () -> true);
    private final Setting<Double> maceFall = dbl(sgWeapons, "mace-fall", 1.5, 0, 10, mace::get);

    private final Setting<Boolean> players = bool(sgTargets, "players", true, () -> true);
    private final Setting<Boolean> invisible = bool(sgTargets, "invisible", true, () -> true);
    private final Setting<Boolean> ignoreFriends = bool(sgTargets, "ignore-friends", true, players::get);
    private final Setting<Boolean> ignoreNakeds = bool(sgTargets, "ignore-nakeds", false, players::get);
    private final Setting<Boolean> animals = bool(sgTargets, "animals", false, () -> true);
    private final Setting<Boolean> villagers = bool(sgTargets, "villagers", false, () -> true);
    private final Setting<Boolean> hostiles = bool(sgTargets, "hostiles", true, () -> true);
    private final Setting<Boolean> neutrals = bool(sgTargets, "neutrals", false, () -> true);
    private final Setting<Boolean> crystals = bool(sgTargets, "crystals", false, () -> true);
    private final Setting<Boolean> projectiles = bool(sgTargets, "projectiles", false, () -> true);
    private final Setting<Boolean> vehicles = bool(sgTargets, "vehicles", false, () -> true);
    private final Setting<Boolean> ignoreNamed = bool(sgTargets, "ignore-named", false, () -> true);

    private final Setting<Boolean> render = bool(sgRender, "render", false, () -> true);
    private final Setting<SettingColor> fill = sgRender.add(new ColorSetting.Builder().name("fill").description("fill").defaultValue(new SettingColor(255, 0, 0, 40)).visible(render::get).build());
    private final Setting<SettingColor> outline = sgRender.add(new ColorSetting.Builder().name("outline").description("outline").defaultValue(new SettingColor(255, 0, 0, 200)).visible(render::get).build());

    private Entity target;
    private FindItemResult slot;
    private boolean macing, paused, actPending;
    private int cooldownTicks;
    private float serverYaw, serverPitch;

    public AuraPlus() {
        super(AddonTemplate.CATEGORY, "aura-plus", "Attacks entities nearby.");
    }

    private Setting<Boolean> bool(SettingGroup g, String n, boolean d, IVisible v) {
        return g.add(new BoolSetting.Builder().name(n).description(n).defaultValue(d).visible(v).build());
    }

    private Setting<Double> dbl(SettingGroup g, String n, double d, double min, double max, IVisible v) {
        return g.add(new DoubleSetting.Builder().name(n).description(n).defaultValue(d).range(min, max).sliderRange(min, max).visible(v).build());
    }

    @Override
    public void onActivate() {
        actPending = false;
        cooldownTicks = 0;
        if (mc.player != null) {
            serverYaw = mc.player.getYRot();
            serverPitch = mc.player.getXRot();
        }
    }

    @Override
    public void onDeactivate() {
        target = null;
        actPending = false;
        if (swap.get() == SwapMode.SwapBack) InvUtils.swapBack();
        resume();
    }

    @Override
    public String getInfoString() {
        return target instanceof Player p ? p.getName().getString() : null;
    }

    @EventHandler
    private void onPacketSent(PacketEvent.Sent event) {
        if (event.packet instanceof ServerboundMovePlayerPacket p && p.hasRotation()) {
            serverYaw = p.getYRot(serverYaw);
            serverPitch = p.getXRot(serverPitch);
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        actPending = false;
        if (cooldownTicks > 0) cooldownTicks--;

        if (mc.player == null || mc.level == null || !mc.player.isAlive()) { target = null; return; }
        if (weapon.get() == WeaponMode.Require && !isWeapon(mc.player.getMainHandItem())) { target = null; resume(); return; }

        target = findTarget();
        if (target == null) {
            resume();
            if (swap.get() == SwapMode.SwapBack) InvUtils.swapBack();
            return;
        }
        if (pauseBaritone.get() && !paused) { PathManagers.get().pause(); paused = true; }

        slot = findSlot();
        macing = slot != null && slot.found() && mc.player.getInventory().getItem(slot.slot()).is(Items.MACE);

        if (!rotate.get()) { if (ready()) attack(); return; }
        actPending = true;
    }

    @EventHandler(priority = EventPriority.LOW)
    private void onRotationRequest(RotationRequestEvent event) {
        if (!actPending) return;
        actPending = false;

        if (target == null || !target.isAlive() || mc.player == null || mc.level == null) return;
        if (!ready()) return;

        float[] angles = angles(target);

        if (silent.get()) {
            if (!RotationManager.get().requestRotation(angles, ROTATION_PRIORITY)) return;
        } else {
            mc.player.setYRot(angles[0]);
            mc.player.setXRot(angles[1]);
        }

        if (strict.get() && !aims(target)) return;
        attack();
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (render.get() && target != null)
            event.renderer.box(target.getBoundingBox(), fill.get(), outline.get(), ShapeMode.Both, 0);
    }

    private boolean ready() {
        return cooldownTicks <= 0 && !mc.player.isUsingItem() && critReady();
    }

    private ItemStack weaponStack() {
        return slot != null && slot.found() ? mc.player.getInventory().getItem(slot.slot()) : mc.player.getMainHandItem();
    }

    private boolean critReady() {
        if (!crits.get() || macing || !(target instanceof LivingEntity)) return true;
        if (critsSwordOnly.get() && !weaponStack().is(ItemTags.SWORDS)) return true;
        return canCrit() || phased();
    }

    private boolean canCrit() {
        Player p = mc.player;
        return p.fallDistance > 0 && !p.onGround() && !p.onClimbable() && !p.isInWater() && !p.isInLava()
            && !p.isPassenger() && !p.hasEffect(MobEffects.BLINDNESS);
    }

    private boolean phased() {
        AABB bb = mc.player.getBoundingBox();
        double y = mc.player.getEyeY();
        return !mc.level.noCollision(mc.player, new AABB(bb.minX, y - 0.1, bb.minZ, bb.maxX, y + 0.1, bb.maxZ));
    }

    private int cooldownFor(ItemStack s) {
        if (macing) return 3;
        double speed = s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
            .compute(Attributes.ATTACK_SPEED, 4.0, EquipmentSlot.MAINHAND);
        if (speed <= 0) speed = 4.0;
        double tps = tpsSync.get() ? Mth.clamp(TickRate.INSTANCE.getTickRate(), 1, 20) : 20;
        return (int) Math.ceil(20 / speed * 20 / tps * delay.get());
    }

    private boolean aims(Entity e) {
        Vec3 eye = mc.player.getEyePosition();
        AABB bb = e.getBoundingBox();
        if (bb.contains(eye)) return true;
        double reach = mc.player.hasLineOfSight(e) ? range.get() : wallRange.get();
        Vec3 end = eye.add(Vec3.directionFromRotation(serverPitch, serverYaw).scale(reach));
        return bb.clip(eye, end).isPresent();
    }

    private void attack() {
        if (target == null || !inRange(target)) return;
        Entity t = target;
        String tid = id(t);
        ItemStack stack = weaponStack();
        boolean swapped = slot != null && slot.found() && slot.slot() != mc.player.getInventory().getSelectedSlot();
        boolean silentSwap = macing || swap.get() == SwapMode.Silent;
        if (swapped) InvUtils.swap(slot.slot(), swap.get() != SwapMode.Normal || macing);

        boolean sprint = mc.player.isSprinting() && !tid.equals("end_crystal");
        if (sprint) mc.getConnection().send(new ServerboundPlayerCommandPacket(mc.player, Action.STOP_SPRINTING));
        mc.gameMode.attack(mc.player, t);
        if (swing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
        if (sprint) mc.getConnection().send(new ServerboundPlayerCommandPacket(mc.player, Action.START_SPRINTING));

        if (swapped && silentSwap) InvUtils.swapBack();
        cooldownTicks = cooldownFor(stack);

        if (rotate.get() && RotationManager.isSilentRotationMode()) RotationManager.get().flushActions();

        if (rotate.get() && silent.get() && magnet.get() && RotationManager.isSilentRotationMode()
            && !tid.equals("creeper") && !tid.equals("end_crystal")) {
            float[] r = angles(t);
            RotationManager.get().requestRotation(
                new float[]{Mth.wrapDegrees(r[0] + offset.get().floatValue()), r[1]}, MAGNET_PRIORITY
            );
        }
    }

    private float[] angles(Entity e) {
        Vec3 eye = mc.player.getEyePosition();
        AABB bb = e.getBoundingBox();
        Vec3 aim = bb.contains(eye) ? bb.getCenter() : new Vec3(
            inset(eye.x, bb.minX, bb.maxX), Mth.clamp(eye.y, bb.minY, bb.maxY), inset(eye.z, bb.minZ, bb.maxZ));
        return RotationManager.getRotationsToPosition(aim);
    }

    private double inset(double value, double min, double max) {
        double v = Mth.clamp(value, min, max);
        if (v - min < 1.0E-9) return Math.min(min + 0.0625, max - 1.0E-9);
        if (max - v < 1.0E-9) return Math.max(max - 0.0625, min + 1.0E-9);
        return v;
    }

    private FindItemResult findSlot() {
        if (mace.get() && !mc.player.isFallFlying() && mc.player.fallDistance > maceFall.get()) {
            FindItemResult m = InvUtils.findInHotbar(Items.MACE);
            if (m.found()) return m;
        }
        return weapon.get() == WeaponMode.Swap ? InvUtils.findInHotbar(this::isWeapon) : null;
    }

    private Entity findTarget() {
        Entity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!valid(e)) continue;
            double score = switch (sorting.get()) {
                case Distance -> mc.player.distanceToSqr(e);
                case Health -> e instanceof LivingEntity l ? l.getHealth() + l.getAbsorptionAmount() : 1000;
                case Angle -> Math.abs(Mth.degreesDifferenceAbs(angles(e)[0], mc.player.getYRot()));
            };
            if (score < bestScore) { bestScore = score; best = e; }
        }
        return best;
    }

    private boolean valid(Entity e) {
        if (e == mc.player || !e.isAlive() || !e.isAttackable() || !inRange(e) || !inFov(e)) return false;
        if (ignoreNamed.get() && e.hasCustomName()) return false;
        if (e.isInvisible() && !invisible.get()) return false;
        if (e instanceof Player p) {
            if (!players.get() || p.isCreative() || p.isSpectator()) return false;
            if (ignoreFriends.get() && Friends.get().isFriend(p)) return false;
            return !(ignoreNakeds.get() && naked(p));
        }
        String id = id(e);
        if (id.equals("end_crystal")) return crystals.get();
        if (e instanceof Projectile) return projectiles.get();
        if (e instanceof VehicleEntity) return vehicles.get();
        if (id.equals("villager") || id.equals("wandering_trader")) return villagers.get();
        if (e instanceof NeutralMob) return neutrals.get();
        MobCategory c = e.getType().getCategory();
        if (c == MobCategory.MONSTER) return hostiles.get();
        return animals.get() && e instanceof LivingEntity && c != MobCategory.MISC;
    }

    private String id(Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
    }

    private boolean inRange(Entity e) {
        double d = Math.sqrt(e.getBoundingBox().distanceToSqr(mc.player.getEyePosition()));
        return d <= (mc.player.hasLineOfSight(e) ? range.get() : wallRange.get());
    }

    private boolean inFov(Entity e) {
        if (fov.get() <= 0) return mc.hitResult instanceof EntityHitResult h && h.getEntity() == e;
        float[] a = angles(e);
        return Mth.degreesDifferenceAbs(a[0], mc.player.getYRot()) <= fov.get()
            && Math.abs(mc.player.getXRot() - a[1]) <= fov.get();
    }

    private boolean naked(Player p) {
        return p.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && p.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            && p.getItemBySlot(EquipmentSlot.LEGS).isEmpty() && p.getItemBySlot(EquipmentSlot.FEET).isEmpty();
    }

    private boolean isWeapon(ItemStack s) {
        return s.is(ItemTags.SWORDS) || s.is(ItemTags.AXES) || s.is(ItemTags.SPEARS) || s.is(Items.MACE) || s.is(Items.TRIDENT);
    }

    private void resume() {
        if (paused) { PathManagers.get().resume(); paused = false; }
    }
}
