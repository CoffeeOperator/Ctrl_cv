package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class KillEffects extends Module {
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> lightning = sg.add(new BoolSetting.Builder()
        .name("lightning").description("Strikes lightning where the target died.").defaultValue(true).build());

    private final Setting<Integer> bolts = sg.add(new IntSetting.Builder()
        .name("bolts").description("Lightning bolts per kill.").defaultValue(1).range(1, 4).sliderRange(1, 4)
        .visible(lightning::get).build());

    private final Setting<List<ParticleType<?>>> particles = sg.add(new ParticleTypeListSetting.Builder()
        .name("particles").description("Particles spawned on kill.").defaultValue(ParticleTypes.FLAME).build());

    private final Setting<Integer> particleCount = sg.add(new IntSetting.Builder()
        .name("particle-count").description("Particles per kill.").defaultValue(30).range(0, 200).sliderRange(0, 100).build());

    private final Setting<Boolean> crystals = sg.add(new BoolSetting.Builder()
        .name("crystals").description("Credits kills from end crystals you detonate.").defaultValue(true).build());

    private final Setting<Double> crystalRange = sg.add(new DoubleSetting.Builder()
        .name("crystal-range").description("Players this close to a crystal you hit are tracked.").defaultValue(12).range(1, 12).sliderRange(1, 12)
        .visible(crystals::get).build());

    private final Setting<Boolean> ignoreNakeds = sg.add(new BoolSetting.Builder()
        .name("ignore-nakeds").description("Ignores players wearing no armor.").defaultValue(true).build());

    private final Setting<Boolean> self = sg.add(new BoolSetting.Builder()
        .name("self").description("Also plays effects when you die.").defaultValue(false).build());

    private final Map<UUID, Integer> targets = new HashMap<>();
    private boolean selfDied;

    public KillEffects() {
        super(AddonTemplate.CATEGORY, "kill-effects", "Does various things when someone dies.");
    }

    @Override
    public void onActivate() {
        targets.clear();
        selfDied = false;
    }

    private void track(Player p) {
        if (p == mc.player || Friends.get().isFriend(p)) return;
        if (ignoreNakeds.get() && isNaked(p)) return;
        targets.put(p.getUUID(), mc.player.tickCount);
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (mc.player == null || mc.level == null) return;

        if (event.entity instanceof Player p) {
            track(p);
        } else if (crystals.get() && event.entity instanceof EndCrystal c) {
            double r = crystalRange.get() * crystalRange.get();
            for (Player p : mc.level.players()) {
                if (p.distanceToSqr(c) <= r) track(p);
            }
        }
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (event.packet instanceof ClientboundPlayerCombatKillPacket) {
            selfDied = true;
        } else if (event.packet instanceof ClientboundEntityEventPacket packet && packet.getEventId() == 3) {
            mc.execute(() -> {
                if (mc.level == null) return;
                if (packet.getEntity(mc.level) instanceof Player p && p != mc.player && targets.remove(p.getUUID()) != null) {
                    trigger(p.position());
                }
            });
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        targets.clear();
        selfDied = false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null) return;

        if (selfDied) {
            selfDied = false;
            if (self.get()) trigger(mc.player.position());
        }

        int now = mc.player.tickCount;
        targets.entrySet().removeIf(e -> {
            if (Math.abs(now - e.getValue()) > 200) return true;
            Player p = mc.level.getPlayerByUUID(e.getKey());
            if (p == null) return true;
            if (!p.isDeadOrDying()) return false;
            trigger(p.position());
            return true;
        });
    }

    @SuppressWarnings("unchecked")
    private void trigger(Vec3 pos) {
        info("Kill effect fired at %.1f %.1f %.1f", pos.x, pos.y, pos.z);
        if (lightning.get()) {
            EntityType<? extends LightningBolt> type = (EntityType<? extends LightningBolt>)
                BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("lightning_bolt"));
            for (int i = 0; i < bolts.get(); i++) {
                LightningBolt bolt = new LightningBolt(type, mc.level);
                bolt.snapTo(pos);
                bolt.setVisualOnly(true);
                mc.level.addEntity(bolt);
            }
        }

        List<ParticleOptions> opts = particles.get().stream()
            .filter(t -> t instanceof ParticleOptions)
            .map(t -> (ParticleOptions) t)
            .toList();
        if (opts.isEmpty()) return;

        var rnd = mc.player.getRandom();
        for (int i = 0; i < particleCount.get(); i++) {
            mc.level.addParticle(opts.get(rnd.nextInt(opts.size())),
                pos.x + rnd.nextGaussian() * 0.4,
                pos.y + rnd.nextDouble() * 2,
                pos.z + rnd.nextGaussian() * 0.4,
                0, 0.1, 0);
        }
    }

    private boolean isNaked(Player p) {
        for (EquipmentSlot s : ARMOR) if (!p.getItemBySlot(s).isEmpty()) return false;
        return true;
    }
}
