package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import static meteordevelopment.orbit.EventPriority.HIGHEST;

public class AutoTotPlus extends Module {
    public enum GapType {
        Enchanted(Items.ENCHANTED_GOLDEN_APPLE), Regular(Items.GOLDEN_APPLE);
        final Item item;
        GapType(Item item) { this.item = item; }
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDanger = settings.createGroup("Danger");

    private final Setting<Integer> totemSlot = sgGeneral.add(new IntSetting.Builder()
        .name("totem-slot").description("Hotbar slot (1-9) kept stocked with a second totem.")
        .defaultValue(2).range(1, 9).sliderRange(1, 9).build());

    private final Setting<GapType> gapType = sgGeneral.add(new EnumSetting.Builder<GapType>()
        .name("gap").description("Apple moved to the offhand while right click is held with a totem in your main hand.")
        .defaultValue(GapType.Enchanted).build());

    private final Setting<Integer> refillDelay = sgGeneral.add(new IntSetting.Builder()
        .name("refill-delay").description("Idle ticks between inventory actions. Higher is safer against desync.")
        .defaultValue(1).min(0).sliderMax(10).build());

    private final Setting<Boolean> alwaysHold = sgDanger.add(new BoolSetting.Builder()
        .name("always-hold").description("Always hold the totem slot.")
        .defaultValue(false).build());

    private final Setting<Double> minHealth = sgDanger.add(new DoubleSetting.Builder()
        .name("min-health").description("Hold the totem slot at or below this health.")
        .defaultValue(10).range(0, 36).sliderRange(0, 36).build());

    private final Setting<Boolean> elytra = sgDanger.add(new BoolSetting.Builder()
        .name("elytra").description("Hold the totem slot while elytra flying.")
        .defaultValue(false).build());

    private final Setting<Boolean> falling = sgDanger.add(new BoolSetting.Builder()
        .name("falling").description("Account for fall damage.")
        .defaultValue(false).build());

    private final Setting<Boolean> explosion = sgDanger.add(new BoolSetting.Builder()
        .name("explosion").description("Account for explosion damage.")
        .defaultValue(true).build());

    private int cd, saved = -1;

    public AutoTotPlus() {
        super(AddonTemplate.CATEGORY, "auto-tot-plus", "Keeps totems in the offhand and a hotbar slot, with gap in offhand while eating.");
    }


    @Override
    public void onActivate() {
        cd = 0;
        saved = -1;
    }

    @Override
    public void onDeactivate() {
        restoreSlot();
    }

    public int pause;

    @EventHandler(priority = HIGHEST + 999)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (pause > 0) { pause--; return; }
        int slot = totemSlot.get() - 1;
        var inv = mc.player.getInventory();

        boolean low = mc.player.getHealth() + mc.player.getAbsorptionAmount()
            - PlayerUtils.possibleHealthReductions(explosion.get(), falling.get()) <= minHealth.get();
        boolean ely = elytra.get() && mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) && mc.player.isFallFlying();

        if ((alwaysHold.get() || low || ely) && inv.getItem(slot).is(Items.TOTEM_OF_UNDYING)) {
            if (inv.getSelectedSlot() != slot) {
                if (saved == -1) saved = inv.getSelectedSlot();
                inv.setSelectedSlot(slot);
            }
        } else restoreSlot();

        if (cd > 0) {
            cd--;
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty()) return;

        boolean wantGap = mc.options.keyUse.isDown()
            && mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING) && find(gapType.get().item, slot) != -1;
        Item want = wantGap ? gapType.get().item : Items.TOTEM_OF_UNDYING;

        boolean offOk = mc.player.getOffhandItem().is(want);
        boolean mainOk = inv.getItem(slot).is(Items.TOTEM_OF_UNDYING);
        boolean eating = mc.player.isUsingItem() && !mc.player.getOffhandItem().isEmpty();

        boolean acted;
        if (!offOk && !wantGap && !eating) acted = fill(want, -1, slot);
        else if (!mainOk) acted = fill(Items.TOTEM_OF_UNDYING, slot, slot);
        else if (!offOk && !eating) acted = fill(want, -1, slot);
        else acted = false;

        if (acted) cd = refillDelay.get();
    }

    private boolean fill(Item item, int dest, int exclude) {
        int from = find(item, exclude);
        if (from == -1) return false;

        if (dest == -1) InvUtils.move().from(from).toOffhand();
        else InvUtils.move().from(from).toHotbar(dest);
        return true;
    }

    private int find(Item item, int exclude) {
        var inv = mc.player.getInventory();
        for (int i = 9; i < 36; i++) if (i != exclude && inv.getItem(i).is(item)) return i;
        for (int i = 0; i < 9; i++) if (i != exclude && inv.getItem(i).is(item)) return i;
        return -1;
    }

    private void restoreSlot() {
        if (saved != -1 && mc.player != null) mc.player.getInventory().setSelectedSlot(saved);
        saved = -1;
    }

    @Override
    public String getInfoString() {
        return gapType.get().name();
    }
}
