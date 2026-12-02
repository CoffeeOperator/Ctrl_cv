package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.mixin.ItemInHandRendererAccessor;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.combat.KillAura;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;

public class Animations extends Module {
    public enum Mode { Normal, Default, One, Two, Three, Four, Five, Six, Seven, Eight, Nine, Ten, Eleven, Twelve, Thirteen, Fourteen }

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Boolean> onlyAura = sg.add(new BoolSetting.Builder()
        .name("only-aura").defaultValue(false).build());
    private final Setting<Boolean> noSwapMain = sg.add(new BoolSetting.Builder()
        .name("disable-swap-main").defaultValue(true).build());
    private final Setting<Boolean> noSwapOff = sg.add(new BoolSetting.Builder()
        .name("disable-swap-off").defaultValue(true).build());
    private final Setting<Mode> mode = sg.add(new EnumSetting.Builder<Mode>()
        .name("mode").defaultValue(Mode.Default).build());
    private final Setting<Boolean> slow = sg.add(new BoolSetting.Builder()
        .name("slow-animation").defaultValue(true).build());
    private final Setting<Integer> slowValue = sg.add(new IntSetting.Builder()
        .name("slow-value").defaultValue(12).range(1, 50).sliderRange(1, 50)
        .visible(slow::get).build());

    private boolean flip;

    public Animations() {
        super(AddonTemplate.CATEGORY, "animations", "Custom first-person swing animations.");
    }

    private boolean auraOk() {
        if (!onlyAura.get()) return true;
        KillAura ka = Modules.get().get(KillAura.class);
        return ka.isActive() && ka.getTarget() != null;
    }

    public static boolean shouldAnimate() {
        Animations a = Modules.get().get(Animations.class);
        return a != null && a.isActive() && a.auraOk() && a.mode.get() != Mode.Normal;
    }

    public static int slowDuration() {
        Animations a = Modules.get().get(Animations.class);
        return a != null && a.isActive() && a.auraOk() && a.slow.get() ? a.slowValue.get() : 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;
        ItemInHandRendererAccessor r = (ItemInHandRendererAccessor) mc.getEntityRenderDispatcher().getItemInHandRenderer();
        if (noSwapMain.get()) {
            r.setMainHandHeight(1f);
            r.setMainHandItem(mc.player.getMainHandItem());
        }
        if (noSwapOff.get()) {
            r.setOffHandHeight(1f);
            r.setOffHandItem(mc.player.getOffhandItem());
        }
    }

    @EventHandler
    private void onSend(PacketEvent.Send event) {
        if (event.packet instanceof ServerboundSwingPacket) flip = !flip;
    }

    public static void apply(PoseStack m, HumanoidArm arm, float swing, float equip) {
        Animations a = Modules.get().get(Animations.class);
        if (a != null) a.animate(m, arm, swing, equip);
    }

    private void x(PoseStack m, float d) { m.mulPose(Axis.XP.rotationDegrees(d)); }
    private void y(PoseStack m, float d) { m.mulPose(Axis.YP.rotationDegrees(d)); }
    private void z(PoseStack m, float d) { m.mulPose(Axis.ZP.rotationDegrees(d)); }

    private void equipOffset(PoseStack m, HumanoidArm arm, float equip) {
        int i = arm == HumanoidArm.RIGHT ? 1 : -1;
        m.translate(i * 0.56f, -0.52f + equip * -0.6f, -0.72f);
    }

    private void swingOffset(PoseStack m, HumanoidArm arm, float swing) {
        int i = arm == HumanoidArm.RIGHT ? 1 : -1;
        float f = Mth.sin(swing * swing * Mth.PI);
        y(m, i * (45f + f * -20f));
        float g = Mth.sin(Mth.sqrt(swing) * Mth.PI);
        z(m, i * g * -20f);
        x(m, g * -80f);
        y(m, i * -45f);
    }

    private void animate(PoseStack m, HumanoidArm arm, float swing, float equip) {
        int i = arm == HumanoidArm.RIGHT ? 1 : -1;
        float sq = Mth.sqrt(swing);
        float g = Mth.sin(sq * Mth.PI);
        m.translate(-(i * -0.4f * g + i * 0.56f),
            -(0.2f * Mth.sin(sq * Mth.TWO_PI) - 0.52f - 0.6f * equip),
            -(-0.2f * Mth.sin(swing * Mth.PI) - 0.72f));

        Mode md = mode.get();
        if (arm == HumanoidArm.LEFT && (md == Mode.Eleven || md == Mode.Ten || md == Mode.Nine
            || md == Mode.Three || md == Mode.Thirteen || md == Mode.Fourteen)) {
            equipOffset(m, arm, equip);
            swingOffset(m, arm, swing);
            return;
        }

        switch (md) {
            case Default -> {
                equipOffset(m, arm, equip);
                swingOffset(m, arm, swing);
            }
            case One -> {
                equipOffset(m, arm, -0.4f * g);
                float f1 = Mth.sin(swing * swing * Mth.PI);
                y(m, i * (45f + f1 * -20f));
                z(m, i * g * -20f);
                y(m, i * -45f);
            }
            case Two -> equipOffset(m, arm, 0.2f * Mth.sin(sq * Mth.TWO_PI));
            case Three -> {
                equipOffset(m, arm, -0.4f * g);
                y(m, i * 45f);
                z(m, i * g * -70f);
                x(m, -70f);
                y(m, i * -45f);
            }
            case Four -> {
                equipOffset(m, arm, 0);
                x(m, swing > 0 ? -Mth.sin(swing * 13f) * 37f : 0);
            }
            case Five -> {
                equipOffset(m, arm, 0);
                z(m, i * g * -20f);
            }
            case Six -> {
                equipOffset(m, arm, equip);
                x(m, swing * (flip ? 360f : -360f));
            }
            case Seven -> {
                equipOffset(m, arm, equip);
                float s = -Mth.sin(swing * 3f) / 2f + 1f;
                m.scale(s, s, s);
            }
            case Eight -> {
                equipOffset(m, arm, equip);
                x(m, swing * -360f);
            }
            case Nine -> {
                equipOffset(m, arm, 0);
                x(m, 50f);
                y(m, -30f * (1f - g) - 30f);
                z(m, 110f);
            }
            case Ten -> {
                equipOffset(m, arm, 0);
                x(m, 50f);
                y(m, -60f * g - 50f);
                z(m, 110f);
            }
            case Eleven -> {
                equipOffset(m, arm, 0);
                x(m, 50f);
                y(m, -60f);
                z(m, 110f + 20f * g);
            }
            case Twelve -> {
                equipOffset(m, arm, 0);
                m.translate(0, 0, -g / 4f);
                x(m, -120f);
            }
            case Thirteen -> {
                equipOffset(m, arm, 0);
                x(m, -Mth.sin(swing * 3f) * 60f);
                z(m, -60f * g);
            }
            case Fourteen -> {
                if (swing > 0) {
                    m.translate(0.56f, equip * -0.2f - 0.5f, -0.7f);
                    y(m, 45f);
                    x(m, g * -85f);
                    m.translate(-0.1f, 0.28f, 0.2f);
                    x(m, -85f);
                } else {
                    equipOffset(m, arm, equip);
                    swingOffset(m, arm, swing);
                }
            }
            default -> {
                equipOffset(m, arm, equip);
                equipOffset(m, arm, equip);
                swingOffset(m, arm, swing);
            }
        }
    }
}
