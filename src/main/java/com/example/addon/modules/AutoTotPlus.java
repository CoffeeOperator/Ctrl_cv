package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.managers.HoldingManager;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import static meteordevelopment.orbit.EventPriority.HIGHEST;

public class AutoTotPlus extends Module {
    public enum Mode { Totem, CC }

    public enum GapType {
        Enchanted(Items.ENCHANTED_GOLDEN_APPLE), Regular(Items.GOLDEN_APPLE);
        final Item item;
        GapType(Item item) { this.item = item; }
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgDanger = settings.createGroup("Danger");

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode").description("Totem keeps a totem in the offhand. CC keeps crystals there until you're in danger.")
        .defaultValue(Mode.Totem).build());

    private final Setting<Integer> totemSlot = sgGeneral.add(new IntSetting.Builder()
        .name("totem-slot").description("Hotbar slot (1-9) kept stocked with a second totem.")
        .defaultValue(2).range(1, 9).sliderRange(1, 9).build());

    private final Setting<GapType> gapType = sgGeneral.add(new EnumSetting.Builder<GapType>()
        .name("gap").description("Apple moved to the offhand while right click is held.")
        .defaultValue(GapType.Enchanted).build());

    private final Setting<Boolean> swordGap = sgGeneral.add(new BoolSetting.Builder()
        .name("sword-gap").description("CC mode: right click with a sword to get a gap in the offhand.")
        .defaultValue(true).visible(() -> mode.get() == Mode.CC).build());

    private final Setting<Integer> refillDelay = sgGeneral.add(new IntSetting.Builder()
        .name("refill-delay").description("Idle ticks between inventory actions. Higher is safer against desync.")
        .defaultValue(1).min(0).sliderMax(10).build());

    private final Setting<Boolean> alwaysHold = sgDanger.add(new BoolSetting.Builder()
        .name("always-hold").description("Always hold a totem.")
        .defaultValue(false).build());

    private final Setting<Double> minHealth = sgDanger.add(new DoubleSetting.Builder()
        .name("min-health").description("Hold a totem at or below this health.")
        .defaultValue(10).range(0, 36).sliderRange(0, 36).build());

    private final Setting<Boolean> elytra = sgDanger.add(new BoolSetting.Builder()
        .name("elytra").description("Hold a totem while elytra flying.")
        .defaultValue(false).build());

    private final Setting<Boolean> falling = sgDanger.add(new BoolSetting.Builder()
        .name("falling").description("Account for fall damage.")
        .defaultValue(false).build());

    private final Setting<Boolean> explosion = sgDanger.add(new BoolSetting.Builder()
        .name("explosion").description("Account for explosion damage.")
        .defaultValue(true).build());

    private int cd, saved = -1;
    public int pause;

    public AutoTotPlus() {
        super(AddonTemplate.CATEGORY, "auto-tot-plus", "Manages totems, crystals and gaps in your offhand.");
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

    @EventHandler(priority = HIGHEST + 999)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (pause > 0) { pause--; return; }
        int slot = totemSlot.get() - 1;
        var inv = mc.player.getInventory();
        boolean cc = mode.get() == Mode.CC;

        boolean low = mc.player.getHealth() + mc.player.getAbsorptionAmount()
            - PlayerUtils.possibleHealthReductions(explosion.get(), falling.get()) <= minHealth.get();
        boolean ely = elytra.get() && mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) && mc.player.isFallFlying();
        boolean danger = alwaysHold.get() || low || ely;

        if (!cc && danger && inv.getItem(slot).is(Items.TOTEM_OF_UNDYING)) {
            if (inv.getSelectedSlot() != slot) {
                if (saved == -1) saved = inv.getSelectedSlot();
                inv.setSelectedSlot(slot);
            }
        } else restoreSlot();

        boolean urgent = cc && danger && !mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        if (cd > 0) {
            cd--;
            if (!urgent) return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu || !mc.player.containerMenu.getCarried().isEmpty()) return;

        Item gap = gapType.get().item;
        boolean gapTrigger = cc
            ? swordGap.get() && !danger && mc.player.getMainHandItem().is(ItemTags.SWORDS)
            : HoldingManager.get().isHolding(Items.TOTEM_OF_UNDYING);
        boolean wantGap = gapTrigger && mc.options.keyUse.isDown() && has(gap, slot);

        Item want = Items.TOTEM_OF_UNDYING;
        if (wantGap) want = gap;
        else if (cc && !danger && has(Items.END_CRYSTAL, slot)) want = Items.END_CRYSTAL;

        boolean offOk = mc.player.getOffhandItem().is(want);
        boolean mainOk = inv.getItem(slot).is(Items.TOTEM_OF_UNDYING);
        boolean eating = mc.player.isUsingItem() && !mc.player.getOffhandItem().isEmpty();

        boolean acted = false;
        if (urgent) acted = fill(want, -1, find(want, slot) == -1 ? -1 : slot);
        else if (!offOk && !wantGap && !eating) acted = fill(want, -1, slot);
        else if (!mainOk) acted = fill(Items.TOTEM_OF_UNDYING, slot, slot);
        else if (!offOk && !eating) acted = fill(want, -1, slot);

        if (acted) cd = refillDelay.get();
    }

    private boolean has(Item item, int exclude) {
        return mc.player.getOffhandItem().is(item) || find(item, exclude) != -1;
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
        return mode.get() == Mode.CC ? "CC" : gapType.get().name();
    }
}
