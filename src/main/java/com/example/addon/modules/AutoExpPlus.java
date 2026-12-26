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
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Meteor port of Zio's AutoExp: throws XP bottles at your feet to mend gear.
 * Other modules (SpeedMine etc.) can check isActive(), stopped and isSilent().
 */
public class AutoExpPlus extends Module {
    public enum SwapMode { Normal, Silent }

    private static final EquipmentSlot[] ARMOR = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final int ROTATION_PRIORITY = 10;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgStop = settings.createGroup("Stop");

    private final Setting<SwapMode> mode = sgGeneral.add(new EnumSetting.Builder<SwapMode>()
        .name("mode")
        .description("Silent swaps to the bottles, throws and swaps back in the same tick. Normal stays on them until you disable the module.")
        .defaultValue(SwapMode.Silent)
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Ticks between throws.")
        .defaultValue(2)
        .range(0, 5)
        .sliderRange(0, 5)
        .build()
    );

    private final Setting<Integer> frequency = sgGeneral.add(new IntSetting.Builder()
        .name("frequency")
        .description("Bottles thrown per throw.")
        .defaultValue(1)
        .range(1, 16)
        .sliderRange(1, 16)
        .build()
    );

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Looks straight down when throwing so the orbs land on you.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> air = sgGeneral.add(new BoolSetting.Builder()
        .name("air")
        .description("Throw even when you aren't looking at a solid block. Off pauses while looking at air or a replaceable block.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> inventory = sgGeneral.add(new BoolSetting.Builder()
        .name("inventory")
        .description("If there are no bottles in your hotbar, swaps a stack in from your inventory. Swapped back when the module is disabled.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> pauseOnElytra = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-elytra")
        .description("Doesn't throw while gliding.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> stop = sgStop.add(new BoolSetting.Builder()
        .name("stop")
        .description("Stops throwing once your mending gear is repaired, or when you run out of bottles.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> stopAt = sgStop.add(new IntSetting.Builder()
        .name("stop-at")
        .description("Durability percent at which a mending item counts as repaired.")
        .defaultValue(100)
        .range(80, 100)
        .sliderRange(80, 100)
        .visible(stop::get)
        .build()
    );

    private final Setting<Boolean> autoDisable = sgStop.add(new BoolSetting.Builder()
        .name("auto-disable")
        .description("Turns the module off when it stops.")
        .defaultValue(false)
        .visible(stop::get)
        .build()
    );

    private final Setting<Boolean> tools = sgStop.add(new BoolSetting.Builder()
        .name("tools")
        .description("Also keeps going while your main hand or offhand item needs mending.")
        .defaultValue(false)
        .visible(stop::get)
        .build()
    );

    private int swappedInventorySlot = -1;
    private int swappedHotbarSlot = -1;
    private int originalSlot;
    private int ticksSinceThrow;
    private int pendingSlot = -1;
    private InteractionHand pendingHand;
    private boolean throwPending;
    private boolean active;
    public boolean stopped;

    public AutoExpPlus() {
        super(AddonTemplate.CATEGORY, "auto-exp-plus", "Mends your armor by throwing XP bottles at your feet.");
    }

    public boolean isActive() {
        return active;
    }

    public boolean isSilent() {
        return mode.get() == SwapMode.Silent;
    }

    @Override
    public void onActivate() {
        stopped = false;
        throwPending = false;
        pendingHand = null;
        pendingSlot = -1;
        ticksSinceThrow = rotate.get() ? 0 : 99;
        if (mc.player != null) originalSlot = mc.player.getInventory().getSelectedSlot();
    }

    @Override
    public void onDeactivate() {
        active = false;
        throwPending = false;
        if (mc.player == null || mc.level == null) {
            swappedInventorySlot = -1;
            swappedHotbarSlot = -1;
            return;
        }

        restoreInventorySwap();

        if (mode.get() == SwapMode.Normal && mc.player.getInventory().getSelectedSlot() != originalSlot) {
            // CHANGED: through SwapManager so the HoldingManager stays in sync
            SwapManager.get().swap(originalSlot, false);
        }
    }

    @Override
    public String getInfoString() {
        if (mc.player == null) return null;
        if (stopped) return "Stopped";
        return String.valueOf(countBottles());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        active = false;
        throwPending = false;
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        ticksSinceThrow++;
        if (shouldPause()) return;

        // Find the bottles: main hand, offhand, hotbar, then (optionally) inventory.
        InteractionHand hand = null;
        int slot = -1;
        int selected = mc.player.getInventory().getSelectedSlot();

        if (mc.player.getMainHandItem().is(Items.EXPERIENCE_BOTTLE)) {
            hand = InteractionHand.MAIN_HAND;
            slot = selected;
        } else if (mc.player.getOffhandItem().is(Items.EXPERIENCE_BOTTLE)) {
            hand = InteractionHand.OFF_HAND;
        } else {
            slot = findHotbarBottles();
            if (slot != -1) {
                hand = InteractionHand.MAIN_HAND;
            } else if (inventory.get() && swapBottlesFromInventory()) {
                hand = InteractionHand.MAIN_HAND;
                slot = selected;
            }
        }

        boolean haveBottles = hand != null;

        if (stop.get() && (!haveBottles || !anyNeedsMending())) {
            stopped = true;
            if (autoDisable.get()) toggle();
            return;
        }

        stopped = false;

        if (haveBottles && ticksSinceThrow >= delay.get()) {
            throwPending = true;
            pendingHand = hand;
            pendingSlot = slot;
        }

        active = true;
    }

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (!throwPending) return;
        throwPending = false;

        if (mc.player == null || mc.level == null || mc.gameMode == null || pendingHand == null) return;

        if (rotate.get()) {
            float[] down = {mc.player.getYRot(), 90f};
            if (!RotationManager.get().requestRotation(down, ROTATION_PRIORITY)) return;
        }

        ticksSinceThrow = 0;
        throwBottles(pendingHand, pendingSlot);
        // CHANGED: the rotation flush now happens inside throwBottles, while the bottles are still swapped in.
    }

    private void throwBottles(InteractionHand hand, int slot) {
        Runnable throwAll = () -> {
            for (int i = 0; i < frequency.get(); i++) mc.gameMode.useItem(mc.player, hand);
            mc.player.swing(hand);

            // Flush while the bottles are still held, so the queued action goes out with the right item.
            if (rotate.get() && RotationManager.isSilentRotationMode()) RotationManager.get().flushActions();
        };

        // CHANGED: all swapping goes through SwapManager; the old HoldingManager check is gone.
        if (hand == InteractionHand.MAIN_HAND && slot != -1) {
            SwapManager.Mode swap = mode.get() == SwapMode.Silent ? SwapManager.Mode.Silent : SwapManager.Mode.Normal;
            SwapManager.get().run(new FindItemResult(slot, 1), swap, throwAll);
            return;
        }

        throwAll.run();
    }

    private boolean shouldPause() {
        if (!air.get()) {
            HitResult hit = mc.hitResult;
            if (hit == null || hit.getType() == HitResult.Type.MISS) return true;
            if (hit instanceof BlockHitResult blockHit && mc.level.getBlockState(blockHit.getBlockPos()).canBeReplaced()) return true;
        }

        return pauseOnElytra.get() && mc.player.isFallFlying();
    }

    private boolean anyNeedsMending() {
        for (EquipmentSlot armorSlot : ARMOR) {
            if (needsMending(mc.player.getItemBySlot(armorSlot))) return true;
        }

        return tools.get() && (needsMending(mc.player.getMainHandItem()) || needsMending(mc.player.getOffhandItem()));
    }

    private boolean needsMending(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageableItem() || !hasMending(stack)) return false;

        int max = stack.getMaxDamage();
        int percent = (max - stack.getDamageValue()) * 100 / max;
        return percent < stopAt.get();
    }

    private boolean hasMending(ItemStack stack) {
        return mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
            .get(Enchantments.MENDING)
            .map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, stack) > 0)
            .orElse(false);
    }

    private int findHotbarBottles() {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).is(Items.EXPERIENCE_BOTTLE)) return i;
        }
        return -1;
    }

    private int countBottles() {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(Items.EXPERIENCE_BOTTLE)) count += stack.getCount();
        }

        ItemStack offhand = mc.player.getOffhandItem();
        if (offhand.is(Items.EXPERIENCE_BOTTLE)) count += offhand.getCount();
        return count;
    }

    // Uses Meteor's own click helper so it survives Mojang renaming the container click method.
    private boolean swapBottlesFromInventory() {
        for (int i = 9; i < 36; i++) {
            if (!mc.player.getInventory().getItem(i).is(Items.EXPERIENCE_BOTTLE)) continue;

            int hotbarSlot = mc.player.getInventory().getSelectedSlot();
            InvUtils.quickSwap().fromId(hotbarSlot).to(i);
            swappedInventorySlot = i;
            swappedHotbarSlot = hotbarSlot;
            return true;
        }

        return false;
    }

    private void restoreInventorySwap() {
        if (swappedInventorySlot == -1) return;

        InvUtils.quickSwap().fromId(swappedHotbarSlot).to(swappedInventorySlot);
        swappedInventorySlot = -1;
        swappedHotbarSlot = -1;
    }
}
