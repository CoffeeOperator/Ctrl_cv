package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.mixin.LevelRendererAccessor;
import com.example.addon.mixin.SubmitNodeStorageAccessor;
import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.mixininterface.ILevelRenderer;
import meteordevelopment.meteorclient.renderer.MeshRenderer;
import meteordevelopment.meteorclient.renderer.MeteorRenderPipelines;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.OutlineRenderCommandQueue;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.render.postprocess.OutlineUniforms;
import meteordevelopment.meteorclient.utils.render.postprocess.PostProcessShader;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.world.InteractionHand;

public class HeldItemESP extends Module {
    private static final int FULL_BRIGHT = 0xF000F0;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgPerformance = settings.createGroup("Performance");

    private final Setting<Boolean> mainHand = sgGeneral.add(new BoolSetting.Builder()
        .name("main-hand").description("Highlight the main hand item.").defaultValue(true).build());

    private final Setting<Boolean> offHand = sgGeneral.add(new BoolSetting.Builder()
        .name("off-hand").description("Highlight the off hand item.").defaultValue(true).build());

    private final Setting<ShapeMode> shapeMode = sgGeneral.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode").description("How the shapes are rendered.").defaultValue(ShapeMode.Both).build());

    private final Setting<Integer> outlineWidth = sgGeneral.add(new IntSetting.Builder()
        .name("outline-width").description("The width of the outline.")
        .defaultValue(2).range(1, 10).sliderRange(1, 6).build());

    private final Setting<Double> fillOpacity = sgGeneral.add(new DoubleSetting.Builder()
        .name("fill-opacity").description("The opacity of the fill.")
        .defaultValue(0.3).range(0, 1).sliderMax(1).build());

    private final Setting<Double> glowMultiplier = sgGeneral.add(new DoubleSetting.Builder()
        .name("glow-multiplier").description("Glow intensity.")
        .defaultValue(3.5).min(0).sliderMax(10).decimalPlaces(2).build());

    private final Setting<Boolean> fullbright = sgGeneral.add(new BoolSetting.Builder()
        .name("fullbright").description("Ignore world lighting so the highlight stays bright in dark areas.")
        .defaultValue(true).build());

    private final Setting<SettingColor> color = sgGeneral.add(new ColorSetting.Builder()
        .name("color").description("The highlight color.")
        .defaultValue(new SettingColor(255, 60, 60, 255)).build());

    private final Setting<Double> resolution = sgPerformance.add(new DoubleSetting.Builder()
        .name("resolution-scale").description("Outline buffer scale. Lower is faster.")
        .defaultValue(0.5).range(0.25, 1).sliderRange(0.25, 1).decimalPlaces(2).build());

    private final OutlineRenderCommandQueue queue = new OutlineRenderCommandQueue();
    private HandShader shader;
    private FeatureRenderDispatcher dispatcher;
    private boolean drew;
    private int width, height;

    public HeldItemESP() {
        super(AddonTemplate.CATEGORY, "held-item-esp", "Highlights the items in your hands.");
    }

    @Override
    public void onDeactivate() {
        drew = false;
    }

    public boolean wants(InteractionHand hand) {
        return isActive() && (hand == InteractionHand.MAIN_HAND ? mainHand.get() : offHand.get());
    }

    public int light(int original) {
        return fullbright.get() ? FULL_BRIGHT : original;
    }

    public OutlineRenderCommandQueue queue() {
        queue.setColor(color.get());
        return queue;
    }

    private Int2ObjectAVLTreeMap<?> submits() {
        return ((SubmitNodeStorageAccessor) queue).getSubmitsPerOrder();
    }

    private int scaled(int size) {
        return Math.max(1, (int) (size * resolution.get()));
    }

    public void flush() {
        if (submits().isEmpty()) return;

        int w = scaled(mc.getWindow().getWidth()), h = scaled(mc.getWindow().getHeight());

        if (shader == null) {
            shader = new HandShader();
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

    private class HandShader extends PostProcessShader {
        HandShader() {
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
