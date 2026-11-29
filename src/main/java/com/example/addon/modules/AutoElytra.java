package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

public class AutoElytra extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();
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

    private boolean wasDown, swapped, pendingStart;
    private long lastPress;
    private int wait, ground;

    public AutoElytra() {
        super(AddonTemplate.CATEGORY, "auto-elytra", "Double-tap jump in air to equip elytra, swaps back on ground.");
    }

    @Override
    public void onActivate() {
        wasDown = swapped = pendingStart = false;
        lastPress = 0;
        wait = ground = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.player.containerMenu != mc.player.inventoryMenu) return;

        boolean down = mc.options.keyJump.isDown();
        boolean press = down && !wasDown;
        wasDown = down;

        if (wait > 0) wait--;
        ground = mc.player.onGround() ? ground + 1 : 0;

        if (pendingStart && wait == 0) {
            pendingStart = false;
            if (mc.player.tryToStartFallFlying())
                mc.player.connection.send(new ServerboundPlayerCommandPacket(mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }

        if (press) {
            long now = System.currentTimeMillis();
            if (!mc.player.onGround() && wait == 0 && now - lastPress <= window.get()
                && !mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                FindItemResult ely = InvUtils.find(s -> s.is(Items.ELYTRA), 0, 35);
                if (ely.found()) {
                    InvUtils.move().from(ely.slot()).toArmor(2);
                    swapped = true;
                    pendingStart = start.get();
                    wait = cooldown.get();
                    now = 0;
                }
            }
            lastPress = now;
        }

        if (swapped && wait == 0 && ground >= groundTicks.get() && !mc.player.isFallFlying()) {
            FindItemResult plate = InvUtils.find(s -> s.is(chestplate.get()), 0, 35);
            if (plate.found()) {
                InvUtils.move().from(plate.slot()).toArmor(2);
                wait = cooldown.get();
            }
            swapped = false;
        }
    }
}
