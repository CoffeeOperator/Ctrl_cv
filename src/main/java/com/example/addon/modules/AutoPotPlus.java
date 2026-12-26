package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.events.RotationRequestEvent;
import com.example.addon.managers.RotationManager;
import com.example.addon.managers.SwapManager;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

import java.util.ArrayList;
import java.util.List;

import static meteordevelopment.orbit.EventPriority.HIGHEST;

public class AutoPotPlus extends Module {
    public enum PotionType {
        Healing(MobEffects.INSTANT_HEALTH), Strength(MobEffects.STRENGTH), Speed(MobEffects.SPEED), Weaving(MobEffects.WEAVING);
        final Holder<MobEffect> effect;
        PotionType(Holder<MobEffect> effect) { this.effect = effect; }
    }

    public enum Prefer { Splash, Drink }
    public enum HandMode { Mainhand, Offhand }
    private enum State { IDLE, DRINK, DROP }

    private static final int ROTATION_PRIORITY = 50;
    private static final int MAX_THROW_TRIES = 5;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Prefer> prefer = sgGeneral.add(new EnumSetting.Builder<Prefer>()
        .name("prefer").description("Which form to use first when you have both. Falls back to the other.")
        .defaultValue(Prefer.Drink).build());

    private final Setting<HandMode> hand = sgGeneral.add(new EnumSetting.Builder<HandMode>()
        .name("hand").description("Mainhand swaps hotbar slot. Offhand lets AutoTotPlus refill the totem after.")
        .defaultValue(HandMode.Mainhand).build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay").description("Ticks between potion uses.")
        .defaultValue(4).min(0).sliderMax(20).build());

    // CHANGED: new setting, since throwing now goes through the RotationManager
    private final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate").description("Look straight down when throwing splash potions, through the RotationManager.")
        .defaultValue(true).build());

    private final Setting<Boolean> dropBottle = sgGeneral.add(new BoolSetting.Builder()
        .name("drop-bottle").description("Drop the empty glass bottle after drinking a potion.")
        .defaultValue(true).build());

    private final Setting<Double> safeHealth = sgGeneral.add(new DoubleSetting.Builder()
        .name("safe-health").description("Auto mode skips buff potions at or below this health.")
        .defaultValue(8).range(0, 36).sliderRange(0, 36).build());

    private final Setting<Double> healHealth = sgGeneral.add(new DoubleSetting.Builder()
        .name("heal-health").description("Auto healing triggers at or below this health.")
        .defaultValue(10).range(0, 36).sliderRange(0, 36).build());

    private final Setting<Double> refreshSeconds = sgGeneral.add(new DoubleSetting.Builder()
        .name("refresh-seconds").description("Auto buffs re-drink when this many seconds or less are left. 0 = when it runs out.")
        .defaultValue(0).min(0).sliderMax(30).build());

    private final List<Pot> pots = new ArrayList<>();

    private State state = State.IDLE;
    private PotionType pending;
    private int cd, dTicks, wait, dSlot;
    private boolean dSwap, pendingWarn;

    // A splash throw waiting for the RotationManager (looks down first, then throws)
    private FindItemResult throwItem;
    private int throwTries;

    private class Pot {
        final PotionType type;
        final Setting<Keybind> bind;
        final Setting<Boolean> auto; // null for potions without auto mode
        boolean wasDown;

        Pot(PotionType type) {
            this.type = type;
            String n = type.name().toLowerCase();
            SettingGroup g = settings.createGroup(type.name());

            bind = g.add(new KeybindSetting.Builder()
                .name(n + "-bind").description("Press to use a " + n + " potion now.")
                .defaultValue(Keybind.none()).build());

            if (type == PotionType.Weaving) auto = null;
            else auto = g.add(new BoolSetting.Builder()
                .name(n + "-auto")
                .description(type == PotionType.Healing ? "Auto use at or below heal-health." : "Auto drink when the effect runs out.")
                .defaultValue(false).build());
        }
    }

    public AutoPotPlus() {
        super(AddonTemplate.CATEGORY, "auto-pot-plus", "Bind per potion, drinks then drops the bottle or throws splash at your feet. Optional auto drink.");
        for (PotionType t : PotionType.values()) pots.add(new Pot(t));
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        if (mc.options != null) mc.options.keyUse.setDown(false);
        if (dSwap) SwapManager.get().swapBack(); // CHANGED: through SwapManager so the HoldingManager stays in sync
        reset();
    }

    private void reset() {
        state = State.IDLE;
        pending = null;
        cd = dTicks = wait = 0;
        dSlot = -1;
        dSwap = false;
        throwItem = null;
        throwTries = 0;
        for (Pot p : pots) p.wasDown = false;
    }

    // ------------------------------------------------------------------
    // Planning (every tick): binds, auto triggers, and the drink / drop state machine
    // ------------------------------------------------------------------

    @EventHandler(priority = HIGHEST + 500)
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // Read binds (edge detect so holding the key only triggers once)
        for (Pot p : pots) {
            Keybind k = p.bind.get();
            boolean down = mc.gui.screen() == null && k.isSet() && k.isPressed();
            if (down && !p.wasDown) {
                pending = p.type;
                pendingWarn = true;
            }
            p.wasDown = down;
        }

        switch (state) {
            case DRINK -> tickDrink();
            case DROP -> tickDrop();
            case IDLE -> tickIdle();
        }
    }

    // ------------------------------------------------------------------
    // Acting: splash throws happen here so the RotationManager can order them
    // ------------------------------------------------------------------

    @EventHandler
    private void onRotationRequest(RotationRequestEvent event) {
        if (throwItem == null) return;

        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            throwItem = null;
            return;
        }

        if (rotate.get()) {
            float[] down = {mc.player.getYRot(), 90f};
            if (!RotationManager.get().requestRotation(down, ROTATION_PRIORITY)) {
                // Rejected this tick: try again next tick, but don't retry forever
                if (++throwTries > MAX_THROW_TRIES) throwItem = null;
                return;
            }
        }

        FindItemResult item = throwItem;
        throwItem = null;
        throwTries = 0;

        boolean swapMain = !item.isOffhand() && hand.get() == HandMode.Mainhand && item.isHotbar();

        if (swapMain) {
            // Swap in, throw, swap back (one swap, flush while still holding the potion)
            SwapManager.get().run(item, SwapManager.Mode.Silent, () -> throwPotion(InteractionHand.MAIN_HAND));
            return;
        }

        if (!item.isOffhand()) InvUtils.move().from(item.slot()).toOffhand();
        throwPotion(InteractionHand.OFF_HAND);
    }

    private void throwPotion(InteractionHand throwHand) {
        mc.gameMode.useItem(mc.player, throwHand);
        mc.player.swing(throwHand);

        if (rotate.get() && RotationManager.isSilentRotationMode()) RotationManager.get().flushActions();
    }

    private void tickIdle() {
        if (cd > 0) { cd--; return; }
        if (throwItem != null) return; // a throw is still waiting for the RotationManager
        if (mc.player.isUsingItem() || mc.player.containerMenu != mc.player.inventoryMenu
            || !mc.player.containerMenu.getCarried().isEmpty()) return;

        // Manual bind first
        if (pending != null) {
            PotionType t = pending;
            pending = null;
            if (use(t)) cd = delay.get();
            else if (pendingWarn) warning("No %s potion found.", t.name());
            return;
        }

        // Then auto
        for (Pot p : pots) {
            if (p.auto == null || !p.auto.get() || !needed(p.type)) continue;
            if (!use(p.type)) cd = 20; // none in inventory, don't search every tick
            else cd = delay.get();
            return;
        }
    }

    private boolean needed(PotionType t) {
        double hp = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        if (t == PotionType.Healing) return hp <= healHealth.get();
        if (hp <= safeHealth.get()) return false;

        MobEffectInstance e = mc.player.getEffect(t.effect);
        if (e == null) return true;
        if (e.isInfiniteDuration()) return false;
        return e.getDuration() <= refreshSeconds.get() * 20;
    }

    private boolean match(ItemStack s, PotionType t, boolean splash) {
        if (!s.is(splash ? Items.SPLASH_POTION : Items.POTION)) return false;
        PotionContents c = s.get(DataComponents.POTION_CONTENTS);
        if (c == null) return false;
        for (MobEffectInstance e : c.getAllEffects()) if (e.getEffect().equals(t.effect)) return true;
        return false;
    }

    private boolean use(PotionType t) {
        boolean[] order = prefer.get() == Prefer.Splash ? new boolean[]{true, false} : new boolean[]{false, true};

        for (boolean splash : order) {
            FindItemResult r = InvUtils.find(s -> match(s, t, splash));
            if (!r.found()) continue;

            int slot = r.slot();
            boolean swapMain = !r.isOffhand() && hand.get() == HandMode.Mainhand && r.isHotbar();

            if (splash) {
                // CHANGED: the throw itself happens in onRotationRequest (look down, swap, throw, swap back)
                if (swapMain) pauseTot(2);
                throwItem = r;
                throwTries = 0;
                return true;
            }

            InteractionHand h;
            boolean swapped = false;

            if (r.isOffhand()) {
                h = InteractionHand.OFF_HAND;
            } else if (swapMain) {
                pauseTot(3);
                // Drinking takes several ticks, so this swap stays until endDrink() swaps back
                if (!SwapManager.get().swap(slot, true)) return false;
                h = InteractionHand.MAIN_HAND;
                swapped = true;
            } else {
                InvUtils.move().from(slot).toOffhand();
                h = InteractionHand.OFF_HAND;
            }

            mc.gameMode.useItem(mc.player, h);
            mc.options.keyUse.setDown(true);
            state = State.DRINK;
            dTicks = 0;
            dSwap = swapped;
            dSlot = swapped ? slot : -1; // -1 means the bottle ends up in the offhand
            return true;
        }
        return false;
    }

    private void tickDrink() {
        pauseTot(3);
        mc.options.keyUse.setDown(true);
        dTicks++;

        if ((dTicks > 3 && !mc.player.isUsingItem()) || dTicks > 50) {
            mc.options.keyUse.setDown(false);
            if (dropBottle.get()) {
                state = State.DROP;
                wait = 0;
            } else {
                endDrink();
            }
        }
    }

    private void tickDrop() {
        pauseTot(3);
        ItemStack st = dSlot >= 0 ? mc.player.getInventory().getItem(dSlot) : mc.player.getOffhandItem();

        if (st.is(Items.GLASS_BOTTLE)) {
            if (dSlot >= 0) InvUtils.drop().slot(dSlot);
            else InvUtils.drop().slotOffhand();
            endDrink();
        } else if (++wait > 10) {
            endDrink(); // bottle never showed up (drink was interrupted), don't drop anything
        }
    }

    private void endDrink() {
        if (dSwap) SwapManager.get().swapBack(); // CHANGED: through SwapManager so the HoldingManager stays in sync
        dSwap = false;
        state = State.IDLE;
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
