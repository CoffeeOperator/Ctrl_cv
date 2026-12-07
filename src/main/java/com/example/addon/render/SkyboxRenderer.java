package com.example.addon.render;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;

public class SkyboxRenderer {
    private static final long START = System.currentTimeMillis();

    private static final BindGroupLayout SKY_CONFIG = BindGroupLayout.builder()
        .withUniform("SkyConfig", UniformType.UNIFORM_BUFFER)
        .build();

    public static final RenderPipeline PIPELINE = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath("addon", "pipeline/skybox"))
        .withVertexShader(Identifier.fromNamespaceAndPath("addon", "core/skybox"))
        .withFragmentShader(Identifier.fromNamespaceAndPath("addon", "core/skybox"))
        .withBindGroupLayout(SKY_CONFIG)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLE_FAN)
        .withCull(false)
        .build();

    public static void draw(RenderTarget target, float r, float g, float b, float speed, int style, int quality) {
        Minecraft mc = Minecraft.getInstance();

        Matrix4f inv = RenderSystem.getModelViewMatrixCopy().invert();
        Vector3f fwd = inv.transformDirection(new Vector3f(0, 0, -1));
        Vector3f right = inv.transformDirection(new Vector3f(1, 0, 0));
        Vector3f up = inv.transformDirection(new Vector3f(0, 1, 0));

        float aspect = (float) target.width / target.height;
        float tanHalfFov = (float) Math.tan(Math.toRadians(mc.options.fov().get()) / 2.0);
        float time = (System.currentTimeMillis() - START) / 1000.0F * speed;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer data = Std140Builder.onStack(stack, 96)
                .putVec4(r, g, b, 1.0F)
                .putVec4(fwd.x, fwd.y, fwd.z, 0)
                .putVec4(right.x, right.y, right.z, 0)
                .putVec4(up.x, up.y, up.z, 0)
                .putVec4(time, aspect, tanHalfFov, style)
                .putVec4(quality, 0, 0, 0)
                .get();

            try (GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "addon skybox config", GpuBuffer.USAGE_UNIFORM, data);
                 RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                     () -> "addon skybox",
                     target.getColorTextureView(),
                     Optional.empty(),
                     null,
                     OptionalDouble.empty())) {
                pass.setPipeline(PIPELINE);
                pass.setUniform("SkyConfig", buffer.slice());
                pass.draw(3, 1, 0, 0);
            }
        }
    }
}
