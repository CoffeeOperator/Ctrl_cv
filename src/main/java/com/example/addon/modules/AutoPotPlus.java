package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

import static meteordevelopment.orbit.EventPriority.HIGHEST;

public class AutoPotPlus extends Module {
    public enum PotionType {
        Healing(MobEffects.INSTANT_HEALTH), Strength(MobEffects.STRENGTH), Speed(MobEffects.SPEED), Weaving(MobEffects.WEAVING);
        final Holder<MobEffect> effect;
        PotionType(Holder<MobEffect> effect) { this.effect = effect; }
    }

    public enum Prefer { Splash, Drink }
    public enum HandMode { Mainhand, Offhand }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgPotions = settings.createGroup("Potions");

    private final Setting<Prefer> prefer = sgGeneral.add(new EnumSetting.Builder<Prefer>()
        .name("prefer").description("Preferred potion form. Falls back to the other if missing.")
        .defaultValue(Prefer.Splash).build());

    private final Setting<HandMode> hand = sgGeneral.add(new EnumSetting.Builder<HandMode>()
        .name("hand").description("Mainhand swaps hotbar slot. Offhand lets AutoTotPlus refill the totem after.")
        .defaultValue(HandMode.Mainhand).build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay").description("Ticks between potion uses.")
        .defaultValue(4).min(0).sliderMax(20).build());

    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").description("Rotate to throw splash potions.")
        .defaultValue(true).build());

    private final Setting<Double> safeHealth = sgGeneral.add(new DoubleSetting.Builder()
        .name("safe-health").description("Skip buff potions at or below this health.")
        .defaultValue(8).range(0, 36).sliderRange(0, 36).build());

    private final Setting<Boolean> healing = sgPotions.add(new BoolSetting.Builder().name("healing").defaultValue(true).build());
    private final Setting<Double> healHealth = sgPotions.add(new DoubleSetting.Builder()
        .name("heal-health").description("Use healing at or below this health.")
        .defaultValue(10).range(0, 36).sliderRange(0, 36).visible(healing::get).build());
    private final Setting<Boolean> strength = sgPotions.add(new BoolSetting.Builder().name("strength").defaultValue(true).build());
    private final Setting<Boolean> speed = sgPotions.add(new BoolSetting.Builder().name("speed").defaultValue(true).build());
    private final Setting<Boolean> weaving = sgPotions.add(new BoolSetting.Builder().name("weaving").description("Web potion thrown at nearby enemies.").defaultValue(false).build());
    private final Setting<Double> webRange = sgPotions.add(new DoubleSetting.Builder()
        .name("web-range").defaultValue(6).range(1, 12).sliderRange(1, 12).visible(weaving::get).build());

    private int cd, webCd, dTicks;
    private boolean drinking, dSwap;
    private Player target;

    public AutoPotPlus() {
        super(AddonTemplate.CATEGORY, "auto-pot-plus", "Throws or drinks speed, strength, healing and weaving potions.");
    }

    @Override
    public void onActivate() {
        cd = webCd = 0;
        drinking = false;
    }

    @Override
    public void onDeactivate() {
        if (drinking) finishDrink();
    }

    @EventHandler(priority = HIGHEST + 500)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        if (webCd > 0) webCd--;

        if (drinking) {
            pauseTot(3);
            mc.options.keyUse.setDown(true);
            if ((++dTicks > 3 && !mc.player.isUsingItem()) || dTicks > 50) finishDrink();
            return;
        }
        if (cd > 0) { cd--; return; }
        if (mc.player.isUsingItem() || mc.player.containerMenu != mc.player.inventoryMenu
            || !mc.player.containerMenu.getCarried().isEmpty()) return;

        for (PotionType t : PotionType.values()) {
            if (enabled(t) && needed(t) && use(t)) { cd = delay.get(); return; }
        }
    }

    private boolean enabled(PotionType t) {
        return switch (t) {
            case Healing -> healing.get();
            case Strength -> strength.get();
            case Speed -> speed.get();
            case Weaving -> weaving.get();
        };
    }

    private boolean needed(PotionType t) {
        double hp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        switch (t) {
            case Healing: return hp <= healHealth.get();
            case Weaving:
                if (webCd > 0 || mc.player.hasEffect(t.effect)) return false;
                target = null;
                double best = webRange.get();
                for (Player p : mc.level.players()) {
                    if (p == mc.player || Friends.get().isFriend(p)) continue;
                    double d = p.distanceTo(mc.player);
                    if (d <= best) { best = d; target = p; }
                }
                return target != null;
            default: return hp > safeHealth.get() && !mc.player.hasEffect(t.effect);
        }
    }

    private boolean match(ItemStack s, PotionType t, boolean splash) {
        if (!s.is(splash ? Items.SPLASH_POTION : Items.POTION)) return false;
        PotionContents c = s.get(DataComponents.POTION_CONTENTS);
        if (c == null) return false;
        for (MobEffectInstance e : c.getAllEffects()) if (e.getEffect().equals(t.effect)) return true;
        return false;
    }

    private boolean use(PotionType t) {
        boolean[] order = t == PotionType.Weaving ? new boolean[]{true}
            : prefer.get() == Prefer.Splash ? new boolean[]{true, false} : new boolean[]{false, true};

        for (boolean splash : order) {
            FindItemResult r = InvUtils.find(s -> match(s, t, splash));
            if (!r.found()) continue;

            InteractionHand h;
            boolean swapped = false;
            if (r.isOffhand()) h = InteractionHand.OFF_HAND;
            else if (hand.get() == HandMode.Mainhand && r.isHotbar()) {
                pauseTot(splash ? 2 : 3);
                InvUtils.swap(r.slot(), true);
                h = InteractionHand.MAIN_HAND;
                swapped = true;
            } else {
                InvUtils.move().from(r.slot()).toOffhand();
                h = InteractionHand.OFF_HAND;
            }

            if (splash) {
                final boolean sw = swapped;
                final InteractionHand hh = h;
                Runnable throwIt = () -> {
                    mc.gameMode.useItem(mc.player, hh);
                    mc.player.swing(hh);
                    if (sw) InvUtils.swapBack();
                };
                if (t == PotionType.Weaving) webCd = 60;
                if (rotate.get()) {
                    float yaw = mc.player.getYRot(), pitch = 90;
                    if (t == PotionType.Weaving && target != null) {
                        yaw = (float) Rotations.getYaw(target.position());
                        pitch = (float) Rotations.getPitch(target.position());
                    }
                    Rotations.rotate(yaw, pitch, 50, throwIt);
                } else throwIt.run();
            } else {
                mc.gameMode.useItem(mc.player, h);
                mc.options.keyUse.setDown(true);
                drinking = true;
                dSwap = swapped;
                dTicks = 0;
            }
            return true;
        }
        return false;
    }

    private void finishDrink() {
        mc.options.keyUse.setDown(false);
        if (dSwap) InvUtils.swapBack();
        drinking = false;
        cd = delay.get();
    }

    private void pauseTot(int ticks) {
        AutoTotPlus tot = Modules.get().get(AutoTotPlus.class);
        if (tot != null) tot.pause = ticks;
    }

    @Override
    public String getInfoString() {
        return prefer.get().name();
    }
}
