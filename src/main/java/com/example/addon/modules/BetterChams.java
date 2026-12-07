package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.mixin.LevelRendererAccessor;
import com.example.addon.mixin.SubmitNodeStorageAccessor;
import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.mixininterface.ILevelRenderer;
import meteordevelopment.meteorclient.renderer.MeshRenderer;
import meteordevelopment.meteorclient.renderer.MeteorRenderPipelines;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.OutlineRenderCommandQueue;
import meteordevelopment.meteorclient.utils.render.WireframeEntityRenderer;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.render.postprocess.OutlineUniforms;
import meteordevelopment.meteorclient.utils.render.postprocess.PostProcessShader;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;

public class BetterChams extends Module {
    public enum Mode { Wireframe, Outline }
    public enum Tint { Static, Health, Rainbow }

    private static final int FULL_BRIGHT = 0xF000F0;
    private static final IVisible ALWAYS = () -> true;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgPlayers = settings.createGroup("Players");
    private final SettingGroup sgCrystals = settings.createGroup("Crystals");
    private final SettingGroup sgHeld = settings.createGroup("Held Items");
    private final SettingGroup sgHand = settings.createGroup("Hand");
    private final SettingGroup sgPerformance = settings.createGroup("Performance");

    private final Setting<Boolean> sync = bool(sgGeneral, "sync-settings", false, ALWAYS);

    private final Cfg players = new Cfg(sgPlayers, true, true, true, new SettingColor(255, 255, 255, 255));
    private final Cfg crystals = new Cfg(sgCrystals, true, true, false, new SettingColor(255, 255, 255, 255));
    private final Cfg held = new Cfg(sgHeld, false, false, false, new SettingColor(255, 60, 60, 255));
    private final Cfg hand = new Cfg(sgHand, false, false, false, new SettingColor(255, 60, 60, 255));
    private final Cfg[] all = {players, crystals, held, hand};

    private final Setting<Boolean> hostiles = bool(sgPlayers, "hostiles", false, ALWAYS);
    private final Setting<Boolean> passives = bool(sgPlayers, "passives", false, ALWAYS);
    private final Setting<SettingColor> friendColor = color(sgPlayers, "friend-color", new SettingColor(85, 255, 255, 255), ALWAYS);
    private final Setting<Boolean> damageModify = bool(sgPlayers, "damage-modify", false, ALWAYS);
    private final Setting<SettingColor> damageColor = color(sgPlayers, "damage-color", new SettingColor(255, 0, 0, 255), ALWAYS);

    private final Setting<Boolean> heldMain = bool(sgHeld, "main-hand", true, ALWAYS);
    private final Setting<Boolean> heldOff = bool(sgHeld, "off-hand", true, ALWAYS);

    private final Setting<Double> resolution = sgPerformance.add(new DoubleSetting.Builder().name("resolution-scale").description("Outline buffer scale. Lower is faster.").defaultValue(1.0).range(0.25, 1).sliderRange(0.25, 1).decimalPlaces(2).build());

    private FeatureRenderDispatcher dispatcher;

    public BetterChams() {
        super(AddonTemplate.CATEGORY, "better-chams", "Renders players, crystals, held items and hands with custom chams.");
    }

    private Setting<Boolean> bool(SettingGroup g, String n, boolean d, IVisible v) {
        return g.add(new BoolSetting.Builder().name(n).description(n).defaultValue(d).visible(v).build());
    }

    private Setting<SettingColor> color(SettingGroup g, String n, SettingColor d, IVisible v) {
        return g.add(new ColorSetting.Builder().name(n).description(n).defaultValue(d).visible(v).build());
    }

    private Setting<Double> dbl(SettingGroup g, String n, double d, double max, IVisible v) {
        return g.add(new DoubleSetting.Builder().name(n).description(n).defaultValue(d).range(0, max).sliderMax(max).visible(v).build());
    }

    private class Cfg {
        final boolean entity, root;
        final Setting<Boolean> on, pulse, wireGlow, full, glowOn;
        final Setting<Mode> mode;
        final Setting<Tint> tint;
        final Setting<ShapeMode> shape;
        final Setting<Double> opacity, glow, fade, wireGlowSize, wireGlowStrength;
        final Setting<Integer> width, wireGlowLayers, sharpness;
        final Setting<SettingColor> color;
        final OutlineRenderCommandQueue queue = new OutlineRenderCommandQueue();
        ChamsShader shader;
        boolean drew;
        int w, h;

        Cfg(SettingGroup g, boolean def, boolean entity, boolean root, SettingColor col) {
            this.entity = entity;
            this.root = root;
            IVisible v = () -> root || !sync.get();
            IVisible wire = () -> v.isVisible() && entity && !outline();
            IVisible wireGlowVis = () -> wire.isVisible() && wireGlowEnabled();
            IVisible outlineVis = () -> v.isVisible() && outline();
            IVisible glowVis = () -> outlineVis.isVisible() && glowEnabled();

            on = bool(g, "enabled", def, ALWAYS);
            full = bool(g, "fullbright", true, () -> !entity);
            mode = g.add(new EnumSetting.Builder<Mode>().name("mode").description("Wireframe draws model lines and fill. Outline traces the silhouette with a shader.").defaultValue(Mode.Wireframe).visible(() -> entity && v.isVisible()).build());
            tint = g.add(new EnumSetting.Builder<Tint>().name("color-mode").description("Static, health gradient or rainbow.").defaultValue(Tint.Static).visible(() -> entity && v.isVisible()).build());
            color = color(g, "color", col, v);
            shape = g.add(new EnumSetting.Builder<ShapeMode>().name("shape-mode").description("How the shapes are rendered.").defaultValue(ShapeMode.Both).visible(v).build());
            opacity = dbl(g, "fill-opacity", 0.3, 1, v);
            width = g.add(new IntSetting.Builder().name("outline-width").description("Outline width.").defaultValue(2).range(1, 10).sliderRange(1, 6).visible(outlineVis).build());

            // Outline-shader glow (used by outline mode, held items and hands)
            glowOn = bool(g, "glow", false, outlineVis);
            glow = g.add(new DoubleSetting.Builder().name("glow-multiplier").description("Glow intensity. Higher means the item/hand gives off more light.").defaultValue(3.0).min(0).sliderMax(10).decimalPlaces(2).visible(glowVis).build());

            // Wireframe glow + sharpening
            wireGlow = bool(g, "wire-glow", true, wire);
            wireGlowSize = g.add(new DoubleSetting.Builder().name("wire-glow-size").description("How far the wireframe glow extends (1.0 = model size).").defaultValue(1.08).range(1.01, 1.5).sliderRange(1.01, 1.3).decimalPlaces(3).visible(wireGlowVis).build());
            wireGlowStrength = g.add(new DoubleSetting.Builder().name("wire-glow-strength").description("Brightness of the wireframe glow.").defaultValue(0.35).range(0, 1).sliderMax(1).decimalPlaces(2).visible(wireGlowVis).build());
            wireGlowLayers = g.add(new IntSetting.Builder().name("wire-glow-layers").description("Number of glow layers. More is smoother but costs more.").defaultValue(2).range(1, 4).sliderRange(1, 4).visible(wireGlowVis).build());
            sharpness = g.add(new IntSetting.Builder().name("line-sharpness").description("Extra line passes that make wireframe lines crisper and brighter. 1 = off.").defaultValue(2).range(1, 4).sliderRange(1, 4).visible(wire).build());

            fade = dbl(g, "fade-distance", 0, 256, wire);
            pulse = bool(g, "pulse", false, v);
        }

        Cfg eff() {
            return root || !sync.get() ? this : players;
        }

        boolean outline() {
            return !entity || eff().mode.get() == Mode.Outline;
        }

        boolean glowEnabled() {
            return glowOn.get();
        }

        boolean wireGlowEnabled() {
            return wireGlow.get();
        }

        void flush() {
            if (submits(queue).isEmpty()) return;

            int nw = scaled(mc.getWindow().getWidth()), nh = scaled(mc.getWindow().getHeight());

            if (shader == null) {
                shader = new ChamsShader(this);
                shader.onResized(nw, nh);
                w = nw;
                h = nh;
                shader.clearTexture();
            } else if (nw != w || nh != h) {
                shader.onResized(nw, nh);
                w = nw;
                h = nh;
            }

            if (dispatcher == null) {
                dispatcher = new FeatureRenderDispatcher(
                    ((LevelRendererAccessor) mc.levelRenderer).getRenderBuffers(),
                    mc.getModelManager(), mc.getAtlasManager(), mc.font, mc.gameRenderer.gameRenderState()
                );
            }

            ILevelRenderer lr = (ILevelRenderer) mc.levelRenderer;
            lr.meteor$pushEntityOutlineFramebuffer(shader.framebuffer);
            try (var frame = dispatcher.prepareFrame(queue)) {
                frame.executeOutline();
            } finally {
                submits(queue).clear();
                lr.meteor$popEntityOutlineFramebuffer();
            }

            drew = true;
        }
    }

    @Override
    public void onDeactivate() {
        for (Cfg c : all) c.drew = false;
    }

    private Cfg target(Entity e) {
        if (!isActive() || mc.player == null || e == null) return null;
        if (e == mc.player && mc.options.getCameraType().isFirstPerson()) return null;
        if (e instanceof EndCrystal) return crystals.on.get() ? crystals : null;
        return e instanceof LivingEntity l && valid(l) ? players : null;
    }

    private boolean valid(LivingEntity e) {
        MobCategory c = e.getType().getCategory();
        if (e instanceof Player) return players.on.get();
        if (hostiles.get() && c == MobCategory.MONSTER) return true;
        return passives.get() && (c == MobCategory.CREATURE || c == MobCategory.WATER_CREATURE || c == MobCategory.WATER_AMBIENT
            || c == MobCategory.UNDERGROUND_WATER_CREATURE || c == MobCategory.AXOLOTLS);
    }

    private SettingColor tint(Cfg c, Entity e) {
        Cfg s = c.eff();
        SettingColor base = s.color.get();

        if (e instanceof LivingEntity l) {
            if (damageModify.get() && l.hurtTime > 0) return damageColor.get();
            if (l instanceof Player p && Friends.get().isFriend(p)) return friendColor.get();

            if (s.tint.get() == Tint.Health) {
                float t = Mth.clamp(l.getHealth() / l.getMaxHealth(), 0f, 1f);
                return new SettingColor((int) (255 * (1 - t)), (int) (255 * t), 0, base.a);
            }
            if (s.tint.get() == Tint.Rainbow) {
                int rgb = Mth.hsvToRgb(((System.currentTimeMillis() % 4000L) / 4000f + e.getId() * 0.07f) % 1f, 0.8f, 1f);
                return new SettingColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, base.a);
            }
        }
        return base;
    }

    private double pulse(Cfg s) {
        return s.pulse.get() ? 0.5 + 0.5 * Math.sin(System.currentTimeMillis() / 250.0) : 1;
    }

    private double fade(Cfg s, Entity e) {
        double d = s.fade.get();
        return d <= 0 ? 1 : Mth.clamp(1 - mc.player.distanceTo(e) / d, 0.1, 1);
    }

    private SettingColor shade(SettingColor c, double f, double a) {
        return new SettingColor((int) (c.r * f), (int) (c.g * f), (int) (c.b * f), (int) (c.a * a));
    }

    public int outlineColor(Entity entity) {
        Cfg c = target(entity);
        if (c == null || !c.outline()) return -1;
        SettingColor col = tint(c, entity);
        return ((col.r & 0xFF) << 16) | ((col.g & 0xFF) << 8) | (col.b & 0xFF);
    }

    public OutlineRenderCommandQueue queueFor(Entity e) {
        Cfg c = target(e);
        if (c == null || !c.outline()) return null;
        c.queue.setColor(shade(tint(c, e), pulse(c.eff()), 1));
        return c.queue;
    }

    private OutlineRenderCommandQueue itemQueue(Cfg c) {
        Cfg s = c.eff();
        c.queue.setColor(shade(s.color.get(), pulse(s), 1));
        return c.queue;
    }

    public boolean wantsHand(InteractionHand h) {
        return isActive() && held.on.get() && (h == InteractionHand.MAIN_HAND ? heldMain.get() : heldOff.get());
    }

    public OutlineRenderCommandQueue handQueue() {
        return itemQueue(held);
    }

    public int handLight(int original) {
        return held.full.get() ? FULL_BRIGHT : original;
    }

    public boolean wantsArm() {
        return isActive() && hand.on.get();
    }

    public OutlineRenderCommandQueue armQueue() {
        return itemQueue(hand);
    }

    public int armLight(int original) {
        return hand.full.get() ? FULL_BRIGHT : original;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.level == null) return;

        for (Entity e : mc.level.entitiesForRendering()) {
            Cfg c = target(e);
            if (c == null) continue;

            Cfg s = c.eff();
            if (c.outline()) continue;

            double fa = fade(s, e);
            SettingColor col = tint(c, e);
            double f = pulse(s);

            // Glow: stacked, slightly enlarged line-only layers that fade out with distance from the model
            if (s.wireGlow.get()) {
                int layers = s.wireGlowLayers.get();
                double size = s.wireGlowSize.get();
                double strength = s.wireGlowStrength.get();

                for (int i = 1; i <= layers; i++) {
                    double scale = 1 + (size - 1) * i / layers;
                    double a = strength * fa * (1.0 - (i - 1.0) / layers);
                    WireframeEntityRenderer.render(event, e, scale, shade(col, f, 0), shade(col, f, a), ShapeMode.Lines);
                }
            }

            // Main wireframe (fill + lines)
            WireframeEntityRenderer.render(event, e, 1, shade(col, f, fa * s.opacity.get()), shade(col, f, fa), s.shape.get());

            // Sharpening: extra full-opacity line passes with a tiny offset so edges are crisper and brighter
            if (s.shape.get() != ShapeMode.Sides) {
                int passes = s.sharpness.get();
                for (int i = 1; i < passes; i++) {
                    WireframeEntityRenderer.render(event, e, 1 + i * 0.003, shade(col, f, 0), shade(col, f, fa), ShapeMode.Lines);
                }
            }
        }
    }

    private Int2ObjectAVLTreeMap<?> submits(OutlineRenderCommandQueue q) {
        return ((SubmitNodeStorageAccessor) q).getSubmitsPerOrder();
    }

    private int scaled(int size) {
        return Math.max(1, (int) (size * resolution.get()));
    }

    public void flush() {
        for (Cfg c : all) c.flush();
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        for (Cfg c : all) {
            if (!c.drew || c.shader == null) continue;
            c.drew = false;
            c.shader.render();
            c.shader.clearTexture();
        }
    }

    private class ChamsShader extends PostProcessShader {
        private final Cfg c;

        ChamsShader(Cfg c) {
            super(MeteorRenderPipelines.POST_OUTLINE);
            this.c = c;
        }

        @Override
        protected boolean shouldDraw() {
            return isActive();
        }

        @Override
        protected void setupPass(MeshRenderer renderer) {
            Cfg s = c.eff();
            renderer.uniform("OutlineData", OutlineUniforms.write(
                Math.max(1, Math.round(s.width.get() * resolution.get().floatValue())),
                s.opacity.get().floatValue(),
                s.shape.get().ordinal(),
                s.glowOn.get() ? s.glow.get().floatValue() : 0f
            ));
        }
    }
}
