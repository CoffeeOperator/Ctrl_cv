package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.renderer.*;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Iterator;

public class Skybox extends Module {
    private static final String NS = "addon";
    private static final int STACKS = 24, SLICES = 48;
    private static final double RADIUS = 100;

    private static final RenderPipeline PIPELINE = new ExtendedRenderPipelineBuilder()
        .withLocation(Identifier.fromNamespaceAndPath(NS, "pipeline/skybox"))
        .withBindGroupLayout(BindGroupLayout.builder().withUniform("MeshData", UniformType.UNIFORM_BUFFER).build())
        .withBindGroupLayout(BindGroupLayout.builder().withSampler("u_Texture").build())
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR).withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .withVertexShader(Identifier.fromNamespaceAndPath(NS, "shaders/skybox.vsh"))
        .withFragmentShader(Identifier.fromNamespaceAndPath(NS, "shaders/skybox.fsh"))
        .withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .withCull(false)
        .build();

    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<String> image = sg.add(new StringSetting.Builder()
        .name("image").description("Full path to an equirectangular png/gif/jpg.").defaultValue("")
        .onChanged(this::load).build());
    private final Setting<Integer> fps = sg.add(new IntSetting.Builder()
        .name("gif-fps").description("Gif playback speed.").defaultValue(12).range(1, 60).sliderRange(1, 60).build());
    private final Setting<Double> spin = sg.add(new DoubleSetting.Builder()
        .name("spin").description("Rotation in degrees per second.").defaultValue(0).range(-90, 90).sliderRange(-30, 30).build());
    private final Setting<SettingColor> tint = sg.add(new ColorSetting.Builder()
        .name("tint").description("Color and opacity multiplier.").defaultValue(new SettingColor(255, 255, 255, 255)).build());
    private final Setting<Boolean> relative = sg.add(new BoolSetting.Builder()
        .name("camera-relative").description("Build the sphere around the origin instead of the camera position. Try toggling this if the sky is missing or jittery.")
        .defaultValue(false).build());

    private final MeshBuilder mesh = new MeshBuilder(
        DefaultVertexFormat.POSITION_TEX_COLOR,
        PrimitiveTopology.TRIANGLES,
        (STACKS + 1) * (SLICES + 1),
        STACKS * SLICES * 6
    );
    private final int[][] grid = new int[STACKS + 1][SLICES + 1];
    private Texture tex;
    private byte[][] frames;
    private int current = -1;

    public Skybox() {
        super(AddonTemplate.CATEGORY, "skybox", "Draws a custom png/gif skybox.");
    }

    @Override
    public void onActivate() {
        if (image.get() == null || image.get().isBlank()) {
            warning("Set the 'image' setting to the full path of a png/gif/jpg first.");
            return;
        }
        load(image.get());
    }

    @Override
    public void onDeactivate() {
        free();
    }

    private void free() {
        if (tex != null) tex.close();
        tex = null;
        frames = null;
        current = -1;
    }

    private void load(String path) {
        free();
        if (!isActive() || path == null || path.isBlank()) return;

        File file = new File(path.trim());
        if (!file.isFile()) {
            error("File not found: %s", file.getAbsolutePath());
            return;
        }

        ImageReader r = null;
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            Iterator<ImageReader> it = ImageIO.getImageReaders(in);
            if (!it.hasNext()) {
                error("Unsupported image format. Use png, gif or jpg.");
                return;
            }

            r = it.next();
            r.setInput(in);
            int n = r.getNumImages(true);
            if (n < 1) {
                error("The image has no frames.");
                return;
            }

            byte[][] out = new byte[n][];
            BufferedImage canvas = null;
            Graphics2D g = null;
            for (int i = 0; i < n; i++) {
                BufferedImage img = r.read(i);
                if (canvas == null) {
                    canvas = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
                    g = canvas.createGraphics();
                }
                g.drawImage(img, 0, 0, null);
                out[i] = rgba(canvas);
            }
            g.dispose();

            tex = new Texture(canvas.getWidth(), canvas.getHeight(), GpuFormat.RGBA8_UNORM, FilterMode.LINEAR, FilterMode.LINEAR);
            tex.upload(out[0]);
            frames = out;
            current = 0;
            info("Loaded %dx%d, %d frame(s).", canvas.getWidth(), canvas.getHeight(), n);
        } catch (Exception e) {
            error("Failed to load image: %s", e.getMessage());
            free();
        } finally {
            if (r != null) r.dispose();
        }
    }

    private static byte[] rgba(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        byte[] b = new byte[w * h * 4];
        for (int i = 0; i < px.length; i++) {
            b[i * 4] = (byte) (px[i] >> 16);
            b[i * 4 + 1] = (byte) (px[i] >> 8);
            b[i * 4 + 2] = (byte) px[i];
            b[i * 4 + 3] = (byte) (px[i] >>> 24);
        }
        return b;
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (tex == null || frames == null) return;

        double t = System.nanoTime() / 1e9;
        int idx = frames.length > 1 ? (int) (t * fps.get()) % frames.length : 0;
        if (idx != current) {
            tex.upload(frames[idx]);
            current = idx;
        }

        Vec3 cam = mc.gameRenderer.mainCamera().position();
        double ox = relative.get() ? 0 : cam.x;
        double oy = relative.get() ? 0 : cam.y;
        double oz = relative.get() ? 0 : cam.z;
        double offset = Math.toRadians(spin.get() * t);
        var c = tint.get();

        mesh.begin();
        for (int i = 0; i <= STACKS; i++) {
            double theta = Math.PI * i / STACKS;
            double sy = Math.cos(theta), sr = Math.sin(theta);
            for (int j = 0; j <= SLICES; j++) {
                double phi = 2 * Math.PI * j / SLICES + offset;
                grid[i][j] = mesh.vec3(ox + sr * Math.cos(phi) * RADIUS, oy + sy * RADIUS, oz + sr * Math.sin(phi) * RADIUS)
                    .vec2((double) j / SLICES, (double) i / STACKS)
                    .color(c)
                    .next();
            }
        }
        for (int i = 0; i < STACKS; i++) {
            for (int j = 0; j < SLICES; j++) {
                mesh.quad(grid[i][j], grid[i + 1][j], grid[i + 1][j + 1], grid[i][j + 1]);
            }
        }
        mesh.end();
        MeshRenderer.begin()
            .attachments(mc.gameRenderer.mainRenderTarget())
            .pipeline(PIPELINE)
            .mesh(mesh, event.matrices)
            .sampler("u_Texture", tex.getTextureView(), tex.getSampler())
            .end();
    }
}
