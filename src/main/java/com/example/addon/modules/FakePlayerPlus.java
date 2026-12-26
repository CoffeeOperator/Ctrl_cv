package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.mojang.authlib.GameProfile;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.combat.Criticals;
import meteordevelopment.meteorclient.utils.entity.DamageUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class FakePlayerPlus extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<String> name = sgGeneral.add(new StringSetting.Builder()
        .name("name")
        .description("Name of the fake player (applied when the module is enabled).")
        .defaultValue("Hell_Raider")
        .build()
    );

    private final Setting<Boolean> copyInventory = sgGeneral.add(new BoolSetting.Builder()
        .name("copy-inventory")
        .description("Copies your armor and hand items onto the fake player.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> autoTotem = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-totem")
        .description("Keeps a totem in the fake player's offhand.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> record = sgGeneral.add(new BoolSetting.Builder()
        .name("record")
        .description("Records your movement.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> play = sgGeneral.add(new BoolSetting.Builder()
        .name("play")
        .description("Replays the recorded movement on the fake player.")
        .defaultValue(false)
        .build()
    );

    public static RemotePlayer fakePlayer;

    private final List<PlayerState> positions = new ArrayList<>();
    private int movementTick, deathTime;

    public FakePlayerPlus() {
        super(AddonTemplate.CATEGORY, "fake-player-plus", "Spawns a fake player you can hit, crystal and record movement for.");
    }

    @Override
    public void onActivate() {
        if (mc.level == null || mc.player == null) {
            toggle();
            return;
        }

        fakePlayer = new RemotePlayer(mc.level, new GameProfile(UUID.fromString("66123666-6666-6666-6666-666666666600"), name.get()));
        fakePlayer.copyPosition(mc.player);

        if (copyInventory.get()) {
            for (EquipmentSlot slot : new EquipmentSlot[]{
                EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
            }) {
                fakePlayer.setItemSlot(slot, mc.player.getItemBySlot(slot).copy());
            }
        }

        if (autoTotem.get()) {
            fakePlayer.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        }

        mc.level.addEntity(fakePlayer);
        fakePlayer.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 9999, 2));
        fakePlayer.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 9999, 4));
        fakePlayer.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 9999, 1));

        movementTick = 0;
        deathTime = 0;
    }

    @Override
    public void onDeactivate() {
        if (fakePlayer != null && mc.level != null) {
            mc.level.removeEntity(fakePlayer.getId(), Entity.RemovalReason.DISCARDED);
        }
        fakePlayer = null;
        positions.clear();
        movementTick = 0;
        deathTime = 0;
    }

    @EventHandler
    private void onPacketReceive(PacketEvent.Receive event) {
        if (fakePlayer == null || mc.level == null) return;
        if (!(event.packet instanceof ClientboundExplodePacket explosion)) return;

        Vec3 center = explosion.center();

        // packet events can run off the main thread, so do the entity work on it
        mc.execute(() -> {
            if (fakePlayer == null || mc.level == null) return;
            if (fakePlayer.hurtTime != 0) return;

            double damage = DamageUtils.crystalDamage(
                fakePlayer,
                fakePlayer.position(),
                fakePlayer.getBoundingBox(),
                center,
                DamageUtils.HIT_FACTORY
            );
            applyDamage(damage);
        });
    }

    @EventHandler
    private void onAttack(AttackEntityEvent event) {
        if (fakePlayer == null || mc.level == null || mc.player == null) return;
        if (event.entity != fakePlayer || fakePlayer.hurtTime != 0) return;

        mc.level.playSound(mc.player, fakePlayer.getX(), fakePlayer.getY(), fakePlayer.getZ(),
            SoundEvents.PLAYER_HURT, SoundSource.PLAYERS, 1f, 1f);

        if (mc.player.fallDistance > 0 || Modules.get().isActive(Criticals.class)) {
            mc.level.playSound(mc.player, fakePlayer.getX(), fakePlayer.getY(), fakePlayer.getZ(),
                SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 1f, 1f);
        }

        if (mc.player.getAttackStrengthScale(0.5f) >= 0.85f) {
            applyDamage(DamageUtils.getAttackDamage(mc.player, fakePlayer));
        } else {
            applyDamage(1f);
        }
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;

        if (record.get()) {
            positions.add(new PlayerState(mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getYRot(), mc.player.getXRot()));
            return;
        }

        if (fakePlayer == null) return;

        if (play.get() && !positions.isEmpty()) {
            movementTick++;

            if (movementTick >= positions.size()) {
                movementTick = 0;
                return;
            }

            PlayerState p = positions.get(movementTick);

            // store old pos/rot so the client interpolates smoothly between ticks
            fakePlayer.setOldPosAndRot();
            fakePlayer.setPos(p.x, p.y, p.z);
            fakePlayer.setYRot(p.yaw);
            fakePlayer.setXRot(p.pitch);
            fakePlayer.setYHeadRot(p.yaw);
            fakePlayer.setYBodyRot(p.yaw);
        } else {
            movementTick = 0;
        }

        if (autoTotem.get() && !fakePlayer.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            fakePlayer.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        }

        if (fakePlayer.isDeadOrDying()) {
            deathTime++;
            if (deathTime > 10) toggle();
        }
    }

    private void applyDamage(double amount) {
        fakePlayer.handleDamageEvent(mc.level.damageSources().generic());
        fakePlayer.setHealth((float) (fakePlayer.getHealth() + fakePlayer.getAbsorptionAmount() - amount));

        if (fakePlayer.isDeadOrDying()) tryUseTotem();
    }

    // LivingEntity#checkTotemDeathProtection is private, so do it by hand
    private void tryUseTotem() {
        EquipmentSlot slot;
        if (fakePlayer.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) slot = EquipmentSlot.OFFHAND;
        else if (fakePlayer.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) slot = EquipmentSlot.MAINHAND;
        else return;

        fakePlayer.setItemSlot(slot, ItemStack.EMPTY);
        fakePlayer.setHealth(10f);

        sendPopPacket();
    }

    /**
     * Handles the same "totem used" status packet (event 35) a real server sends,
     * so the client plays the particles and sound the normal way.
     */
    private void sendPopPacket() {
        ClientPacketListener listener = mc.getConnection();
        if (listener == null) {
            fakePlayer.handleEntityEvent((byte) 35);
            return;
        }

        ClientboundEntityEventPacket packet = new ClientboundEntityEventPacket(fakePlayer, (byte) 35);
        packet.handle(listener);
    }

    private record PlayerState(double x, double y, double z, float yaw, float pitch) {
    }
}
