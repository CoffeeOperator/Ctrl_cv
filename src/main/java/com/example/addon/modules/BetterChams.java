// com/example/addon/modules/BetterChams.java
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;

public class BetterChams extends Module {
    public enum Mode {
        Wireframe,
        Outline
    }

    private static final int FULL_BRIGHT = 0xF000F0;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEntities = settings.createGroup("Entities");
    private final SettingGroup sgCrystals = settings.createGroup("Crystals");
    private final SettingGroup sgHeld = settings.createGroup("Held Items");
    private final SettingGroup sgPerformance = settings.createGroup("Performance");

    private final Setting<Boolean> heldItems = bool(sgHeld, "held-items", false);

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>().name("mode").description("Wireframe draws the full model lines and fill. Outline traces the silhouette with a shader.").defaultValue(Mode.Wireframe).build());
    private final Setting<ShapeMode> shapeMode = sgGeneral.add(new EnumSetting.Builder<ShapeMode>().name("shape-mode").description("How the shapes are rendered.").defaultValue(ShapeMode.Both).build());
    private final Setting<Double> fillOpacity = sgGeneral.add(new DoubleSetting.Builder().name("fill-opacity").description("The opacity of the fill.").defaultValue(0.3).range(0, 1).sliderMax(1).build());
    private final Setting<Integer> outlineWidth = sgGeneral.add(new IntSetting.Builder().name("outline-width").description("The width of the outline. Outline mode and held items.").defaultValue(2).range(1, 10).sliderRange(1, 6).visible(this::usesShader).build());
    private final Setting<Double> glowMultiplier = sgGeneral.add(new DoubleSetting.Builder().name("glow-multiplier").description("Glow intensity. Outline mode and held items.").defaultValue(0.0).min(0).sliderMax(10).decimalPlaces(2).visible(this::usesShader).build());

    private final Setting<Boolean> players = bool(sgEntities, "players", true);
    private final Setting<Boolean> hostiles = bool(sgEntities, "hostiles", false);
    private final Setting<Boolean> passives = bool(sgEntities, "passives", false);
    private final Setting<Boolean> entityPulse = bool(sgEntities, "pulse", false);
    private final Setting<SettingColor> entityColor = color(sgEntities, "color", new SettingColor(255, 255, 255, 255));
    private final Setting<SettingColor> friendColor = color(sgEntities, "friend-color", new SettingColor(85, 255, 255, 255));
    private final Setting<Boolean> damageModify = bool(sgEntities, "damage-modify", false);
    private final Setting<SettingColor> damageColor = color(sgEntities, "damage-color", new SettingColor(255, 0, 0, 255));

    private final Setting<Boolean> crystals = bool(sgCrystals, "crystals", true);
    private final Setting<Boolean> crystalPulse = bool(sgCrystals, "pulse", false);
    private final Setting<SettingColor> crystalColor = color(sgCrystals, "color", new SettingColor(255, 255, 255, 255));

    private final Setting<Boolean> heldMain = bool(sgHeld, "main-hand", true);
    private final Setting<Boolean> heldOff = bool(sgHeld, "off-hand", true);
    private final Setting<Boolean> heldFullbright = bool(sgHeld, "fullbright", true);
    private final Setting<SettingColor> heldColor = color(sgHeld, "color", new SettingColor(255, 60, 60, 255));

    private final Setting<Double> resolution = sgPerformance.add(new DoubleSetting.Builder().name("resolution-scale").description("Outline buffer scale. Lower is faster. Outline mode and held items.").defaultValue(1.0).range(0.25, 1).sliderRange(0.25, 1).decimalPlaces(2).visible(this::usesShader).build());

    private final OutlineRenderCommandQueue queue = new OutlineRenderCommandQueue();
    private ChamsShader shader;
    private FeatureRenderDispatcher dispatcher;
    private boolean drew;
    private int width, height;

    public BetterChams() {
        super(AddonTemplate.CATEGORY, "better-chams", "Renders entity models, crystals and held items with custom colors.");
    }

    private Setting<Boolean> bool(SettingGroup g, String name, boolean def) {
        return g.add(new BoolSetting.Builder().name(name).description(name).defaultValue(def).build());
    }

    private Setting<SettingColor> color(SettingGroup g, String name, SettingColor def) {
        return g.add(new ColorSetting.Builder().name(name).description(name).defaultValue(def).build());
    }

    @Override
    public void onDeactivate() {
        drew = false;
    }

    private boolean wireframe() {
        return mode.get() == Mode.Wireframe;
    }

    /** True when the shader outline is in use: Outline mode, or held items are on. */
    private boolean usesShader() {
        return mode.get() == Mode.Outline || heldItems.get();
    }

    /** Shared rules: which entities get rendered, and with what base color. Null = skipped. */
    private SettingColor baseColor(Entity e) {
        if (!isActive() || mc.player == null || e == null) return null;
        if (e == mc.player && mc.options.getCameraType().isFirstPerson()) return null;

        if (e instanceof LivingEntity living && valid(living)) {
            SettingColor c = entityColor.get();
            if (living instanceof Player p && Friends.get().isFriend(p)) c = friendColor.get();
            if (damageModify.get() && living.hurtTime > 0) c = damageColor.get();
            return c;
        }

        if (crystals.get() && e instanceof EndCrystal) return crystalColor.get();

        return null;
    }

    /** Used by the vanilla glow mixins (Outline mode only). RGB int, or -1 if not outlined. */
    public int outlineColor(Entity entity) {
        if (wireframe()) return -1;
        SettingColor c = baseColor(entity);
        if (c == null) return -1;
        return ((c.r & 0xFF) << 16) | ((c.g & 0xFF) << 8) | (c.b & 0xFF);
    }

    /** Pulse brightness factor for this entity, 1 when pulse is off. */
    private double pulseFactor(Entity e) {
        boolean pulse = e instanceof EndCrystal ? crystalPulse.get() : entityPulse.get();
        return pulse ? 0.5 + 0.5 * Math.sin(System.currentTimeMillis() / 250.0) : 1;
    }

    public OutlineRenderCommandQueue queueFor(Entity e) {
        if (wireframe()) return null;

        SettingColor c = baseColor(e);
        if (c == null) return null;

        double f = pulseFactor(e);
        queue.setColor(new SettingColor((int) (c.r * f), (int) (c.g * f), (int) (c.b * f), c.a));
        return queue;
    }

    /** Used by ItemInHandRendererMixin: should this hand's item be outlined? */
    public boolean wantsHand(InteractionHand hand) {
        return isActive() && heldItems.get() && (hand == InteractionHand.MAIN_HAND ? heldMain.get() : heldOff.get());
    }

    /** Used by ItemInHandRendererMixin: queue for held items, colored with the held-item color. */
    public OutlineRenderCommandQueue handQueue() {
        queue.setColor(heldColor.get());
        return queue;
    }

    public int handLight(int original) {
        return heldFullbright.get() ? FULL_BRIGHT : original;
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (!wireframe() || mc.level == null) return;

        for (Entity e : mc.level.entitiesForRendering()) {
            SettingColor c = baseColor(e);
            if (c == null) continue;

            double f = pulseFactor(e);
            int r = (int) (c.r * f), g = (int) (c.g * f), b = (int) (c.b * f);
            SettingColor line = new SettingColor(r, g, b, c.a);
            SettingColor side = new SettingColor(r, g, b, (int) (c.a * fillOpacity.get()));

            WireframeEntityRenderer.render(event, e, 1, side, line, shapeMode.get());
        }
    }

    private boolean valid(LivingEntity e) {
        MobCategory c = e.getType().getCategory();
        if (players.get() && e instanceof Player) return true;
        if (hostiles.get() && c == MobCategory.MONSTER) return true;
        return passives.get() && (c == MobCategory.CREATURE || c == MobCategory.WATER_CREATURE || c == MobCategory.WATER_AMBIENT
            || c == MobCategory.UNDERGROUND_WATER_CREATURE || c == MobCategory.AXOLOTLS);
    }

    private Int2ObjectAVLTreeMap<?> submits() {
        return ((SubmitNodeStorageAccessor) queue).getSubmitsPerOrder();
    }

    private int scaled(int size) {
        return Math.max(1, (int) (size * resolution.get()));
    }

    /** Draws whatever is in the queue (entities in Outline mode, held items). Safe to call more than once per frame. */
    public void flush() {
        if (submits().isEmpty()) return;

        int w = scaled(mc.getWindow().getWidth()), h = scaled(mc.getWindow().getHeight());

        if (shader == null) {
            shader = new ChamsShader();
            shader.onResized(w, h);
            width = w;
            height = h;
            shader.clearTexture();
        } else if (w != width || h != height) {
            shader.onResized(w, h);
            width = w;
            height = h;
        }

        if (dispatcher == null) {
            dispatcher = new FeatureRenderDispatcher(
                ((LevelRendererAccessor) mc.levelRenderer).getRenderBuffers(),
                mc.getModelManager(), mc.getAtlasManager(), mc.font, mc.gameRenderer.gameRenderState()
            );
        }

        ILevelRenderer levelRenderer = (ILevelRenderer) mc.levelRenderer;
        levelRenderer.meteor$pushEntityOutlineFramebuffer(shader.framebuffer);
        try (var frame = dispatcher.prepareFrame(queue)) {
            frame.executeOutline();
        } finally {
            submits().clear();
            levelRenderer.meteor$popEntityOutlineFramebuffer();
        }

        drew = true;
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (!drew || shader == null) return;
        drew = false;
        shader.render();
        shader.clearTexture();
    }

    private class ChamsShader extends PostProcessShader {
        ChamsShader() {
            super(MeteorRenderPipelines.POST_OUTLINE);
        }

        @Override
        protected boolean shouldDraw() {
            return isActive();
        }

        @Override
        protected void setupPass(MeshRenderer renderer) {
            renderer.uniform("OutlineData", OutlineUniforms.write(
                Math.max(1, Math.round(outlineWidth.get() * resolution.get().floatValue())),
                fillOpacity.get().floatValue(),
                shapeMode.get().ordinal(),
                glowMultiplier.get().floatValue()
            ));
        }
    }
}
