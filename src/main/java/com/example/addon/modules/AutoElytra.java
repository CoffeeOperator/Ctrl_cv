package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Fireworks;

public class AutoElytra extends Module {
    public enum Takeoff {
        Off,
        Velocity, // sets Y velocity to 0.42 + sprint (same as a jump, no jump-key needed)
        Vanilla   // calls the normal jump
    }

    private final SettingGroup sg = settings.getDefaultGroup();
    private final SettingGroup sgFireworks = settings.createGroup("Fireworks");
    private final SettingGroup sgFly = settings.createGroup("Elytra Fly");

    // ---- original settings ----
    private final Setting<Integer> window = sg.add(new IntSetting.Builder()
        .name("tap-window").description("Max ms between taps.").defaultValue(350).range(100, 1000).sliderMax(600).build());
    private final Setting<Integer> cooldown = sg.add(new IntSetting.Builder()
        .name("cooldown").description("Ticks between swaps.").defaultValue(5).range(1, 20).sliderMax(10).build());
    private final Setting<Integer> groundTicks = sg.add(new IntSetting.Builder()
        .name("ground-ticks").description("Ticks on ground before swapping back.").defaultValue(3).range(1, 20).sliderMax(10).build());
    private final Setting<Item> chestplate = sg.add(new ItemSetting.Builder()
        .name("chestplate").defaultValue(Items.NETHERITE_CHESTPLATE).build());
    private final Setting<Boolean> start = sg.add(new BoolSetting.Builder()
        .name("start-flying").defaultValue(true).build());

    // ---- ElytraDash: ground takeoff ----
    private final Setting<Takeoff> takeoff = sg.add(new EnumSetting.Builder<Takeoff>()
        .name("ground-takeoff").description("Lets the double-tap work while standing on the ground: equips, jumps, then starts flying. Needs start-flying on.")
        .defaultValue(Takeoff.Off).build());

    // ---- ElytraDash: auto fireworks ----
    private final Setting<Boolean> fireworks = sgFireworks.add(new BoolSetting.Builder()
        .name("fireworks").description("Auto-fire fireworks while flying. Turn off for plain elytra flight. Hover needs this on.")
        .defaultValue(true).build());
    private final Setting<Integer> minBoostTicks = sgFireworks.add(new IntSetting.Builder()
        .name("min-boost-ticks").description("Fire the next rocket once the current boost has this many ticks or fewer left.")
        .defaultValue(3).range(0, 20).sliderMax(20).visible(fireworks::get).build());

    // ---- ElytraFly: WASD steering ----
    private final Setting<Boolean> steer = sgFly.add(new BoolSetting.Builder()
        .name("steer").description("Steer the elytra with WASD / jump / sneak (Homovore ElytraFly).")
        .defaultValue(true).build());
    private final Setting<Boolean> silentCamera = sgFly.add(new BoolSetting.Builder()
        .name("silent-camera").description("Only change the rotation used for flight physics; your camera stays where you aim.")
        .defaultValue(true).visible(steer::get).build());
    private final Setting<Boolean> lockPitch = sgFly.add(new BoolSetting.Builder()
        .name("lock-pitch").description("Hold a fixed pitch while moving with WASD.")
        .defaultValue(true).visible(steer::get).build());
    private final Setting<Double> pitch = sgFly.add(new DoubleSetting.Builder()
        .name("pitch").description("Pitch held while moving.")
        .defaultValue(0).range(-45, 45).sliderRange(-45, 45).visible(() -> steer.get() && lockPitch.get()).build());
    private final Setting<Double> climbPitch = sgFly.add(new DoubleSetting.Builder()
        .name("climb-pitch").description("Pitch used when holding jump (up) or sneak (down) while moving.")
        .defaultValue(45).range(15, 89).sliderRange(15, 89).visible(steer::get).build());
    private final Setting<Boolean> hover = sgFly.add(new BoolSetting.Builder()
        .name("hover").description("Hover in place with rockets when no keys are pressed (needs fireworks on).")
        .defaultValue(false).visible(steer::get).build());
    private final Setting<Double> hoverPitch = sgFly.add(new DoubleSetting.Builder()
        .name("hover-pitch").description("Pitch used while hovering.")
        .defaultValue(-1.3).range(-45, 0).sliderRange(-45, 0).visible(() -> steer.get() && hover.get()).build());

    private boolean wasDown, swapped, pendingStart, hovering, ignoreTakeoffJump;
    private long lastPress;
    private int wait, ground, takeoffTicks, idlePhase, tick, boostEnd, takeoffGrace;

    // rotation we overwrote this tick, so Post can put the camera back
    private boolean rotated;
    private float savedYaw, savedPitch;

    public AutoElytra() {
        super(AddonTemplate.CATEGORY, "auto-elytra", "Double-tap jump to equip elytra, swaps back on ground. Optional auto fireworks and WASD elytra steering.");
    }

    @Override
    public void onActivate() {
        wasDown = swapped = pendingStart = hovering = ignoreTakeoffJump = rotated = false;
        lastPress = 0;
        wait = ground = takeoffTicks = idlePhase = 0;
        tick = boostEnd = takeoffGrace = 0;
    }

    @Override
    public void onDeactivate() {
        restoreCamera();
        if (swapped && mc.player != null && mc.player.containerMenu == mc.player.inventoryMenu
            && !mc.player.isFallFlying() && mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            FindItemResult plate = InvUtils.find(s -> s.is(chestplate.get()), 0, 35);
            if (plate.found()) InvUtils.move().from(plate.slot()).toArmor(2);
        }
        swapped = pendingStart = hovering = ignoreTakeoffJump = false;
    }

    @Override
    public String getInfoString() {
        return hovering ? "Hover" : null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        rotated = false;
        if (mc.player == null || mc.player.containerMenu != mc.player.inventoryMenu) return;

        tick++;

        boolean down = mc.options.keyJump.isDown();
        boolean press = down && !wasDown;
        wasDown = down;

        // Release the takeoff jump lock once spacebar is let go or 4 ticks pass
        if (!down || takeoffGrace <= 0) {
            ignoreTakeoffJump = false;
        } else {
            takeoffGrace--;
        }

        if (wait > 0) wait--;
        ground = mc.player.onGround() ? ground + 1 : 0;

        if (pendingStart && wait == 0) handleStart();

        if (press) {
            long now = System.currentTimeMillis();
            boolean canTrigger = !mc.player.onGround() || takeoff.get() != Takeoff.Off;
            if (canTrigger && wait == 0 && now - lastPress <= window.get()
                && !mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                FindItemResult ely = InvUtils.find(s -> s.is(Items.ELYTRA), 0, 35);
                if (ely.found()) {
                    InvUtils.move().from(ely.slot()).toArmor(2);
                    swapped = true;
                    pendingStart = start.get();
                    takeoffTicks = 0;
                    wait = cooldown.get();
                    ignoreTakeoffJump = true;
                    takeoffGrace = 4;
                    now = 0;
                }
            }
            lastPress = now;
        }

        // don't swap back while we're still waiting to take off
        if (swapped && !pendingStart && wait == 0 && ground >= groundTicks.get() && !mc.player.isFallFlying()) {
            FindItemResult plate = InvUtils.find(s -> s.is(chestplate.get()), 0, 35);
            if (plate.found()) {
                InvUtils.move().from(plate.slot()).toArmor(2);
                wait = cooldown.get();
            }
            swapped = false;
        }

        if (mc.player.isFallFlying()) {
            AutoWaspPlus wasp = Modules.get().get(AutoWaspPlus.class);
            if (wasp != null && wasp.controlsFlight()) {
                // Auto Wasp Plus is flying: don't steer or fire rockets
                hovering = false;
            } else {
                // steer first so the rotation is already set when the rocket is used
                if (steer.get()) steerFromInput();
                else hovering = false;

                if (fireworks.get() && boostEnd - tick <= minBoostTicks.get()) fireRocket();
            }
        } else {
            boostEnd = 0;
            idlePhase = 0;
            hovering = false;
        }
    }

    // Runs after the player has ticked (physics + position packet are done), puts the camera back.
    @EventHandler
    private void onTickPost(TickEvent.Post event) {
        restoreCamera();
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

    // ---------------------------------------------------------------- takeoff (ElytraDash.tickTakeoff)

    private void handleStart() {
        if (!mc.player.onGround()) {
            pendingStart = false;
            takeoffTicks = 0;
            ignoreTakeoffJump = true;
            takeoffGrace = 4;
            if (mc.player.tryToStartFallFlying()) {
                mc.player.connection.send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            }
            return;
        }

        // still on the ground: jump (if enabled) and start flying on a following tick once airborne
        if (takeoff.get() == Takeoff.Off || ++takeoffTicks > 10) {
            pendingStart = false;
            takeoffTicks = 0;
            return;
        }

        if (takeoff.get() == Takeoff.Velocity) {
            var v = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(v.x, 0.42, v.z);
            mc.player.setSprinting(true);
        } else {
            mc.player.jumpFromGround();
        }
    }

    // ---------------------------------------------------------------- fireworks (ElytraDash.tickFly / ElytraFly.tryAutoRocket)

    private void fireRocket() {
        ItemStack off = mc.player.getOffhandItem();
        if (off.is(Items.FIREWORK_ROCKET)) {
            int life = lifetimeOf(off);
            mc.gameMode.useItem(mc.player, InteractionHand.OFF_HAND);
            boostEnd = tick + life;
            return;
        }

        FindItemResult rocket = InvUtils.find(s -> s.is(Items.FIREWORK_ROCKET), 0, 35);
        if (!rocket.found()) return;

        int slot = rocket.slot();
        int life = lifetimeOf(mc.player.getInventory().getItem(slot)); // read before it's used up

        if (slot <= 8) {
            // hotbar: silent swap, use, swap back
            if (!InvUtils.swap(slot, true)) return;
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            InvUtils.swapBack();
        } else {
            // main inventory: bring it into the selected hotbar slot, use, put it back
            int sel = mc.player.getInventory().getSelectedSlot();
            InvUtils.move().from(slot).toHotbar(sel);
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
            InvUtils.move().from(sel).to(slot);
        }

        boostEnd = tick + life;
    }

    private int lifetimeOf(ItemStack stack) {
        Fireworks f = stack.get(DataComponents.FIREWORKS);
        int duration = f != null ? f.flightDuration() : 1;
        return 10 * (duration + 1);
    }

    // ---------------------------------------------------------------- steering (ElytraFly.onPreTick)

    private void steerFromInput() {
        boolean fwd = mc.options.keyUp.isDown();
        boolean back = mc.options.keyDown.isDown();
        boolean left = mc.options.keyLeft.isDown();
        boolean right = mc.options.keyRight.isDown();
        // Ignore the spacebar press that triggered takeoff so you don't snap straight up
        boolean jump = mc.options.keyJump.isDown() && !ignoreTakeoffJump;
        boolean sneak = mc.options.keyShift.isDown();

        float yaw = mc.player.getYRot();
        float strafe = (right ? 1f : 0f) - (left ? 1f : 0f);
        float forward = (fwd ? 1f : 0f) - (back ? 1f : 0f);

        boolean moving = strafe != 0 || forward != 0;
        boolean up = jump && !sneak;
        boolean dive = sneak && !jump;

        hovering = false;
        if (moving || up || dive) idlePhase = 0;

        if (moving) {
            float heading = headingFromInput(yaw, strafe, forward);
            float p;
            if (up) p = -climbPitch.get().floatValue();
            else if (dive) p = climbPitch.get().floatValue();
            else p = lockPitch.get() ? pitch.get().floatValue() : mc.player.getXRot();
            steerTo(heading, p);
            return;
        }

        if (up) {
            steerTo(yaw, -90f);
            return;
        }

        if (dive) {
            steerTo(yaw, 90f);
            return;
        }

        if (hover.get()) {
            // flip yaw 180 every other tick so the rocket thrust cancels out
            boolean flip = (idlePhase++ & 1) == 1;
            steerTo(flip ? Mth.wrapDegrees(yaw + 180f) : yaw, hoverPitch.get().floatValue());
            hovering = true;
        }
    }

    private float headingFromInput(float yaw, float strafe, float forward) {
        double r = Math.toRadians(yaw);
        double fx = -Math.sin(r);
        double fz = Math.cos(r);
        double sx = -Math.sin(r + Math.PI / 2);
        double sz = Math.cos(r + Math.PI / 2);

        double x = fx * forward + sx * strafe;
        double z = fz * forward + sz * strafe;
        return (float) Math.toDegrees(Math.atan2(z, x)) - 90f;
    }

    /**
     * Sets the player's real rotation for this tick so the client flight physics, the rocket and the
     * rotation packet all use it. With silent-camera on, onTickPost puts the camera back afterwards.
     */
    private void steerTo(float yaw, float pitch) {
        if (!rotated) {
            savedYaw = mc.player.getYRot();
            savedPitch = mc.player.getXRot();
            rotated = silentCamera.get();
        }
        mc.player.setYRot(yaw);
        mc.player.setXRot(Mth.clamp(pitch, -90f, 90f));
    }
}
