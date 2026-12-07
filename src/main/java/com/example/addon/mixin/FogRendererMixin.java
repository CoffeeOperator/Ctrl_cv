package com.example.addon.mixin;

import com.example.addon.modules.WorldTweaks;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(targets = "net.minecraft.client.renderer.fog.FogRenderer")
public class FogRendererMixin {
    private static final String SIG = "*(Ljava/nio/ByteBuffer;ILorg/joml/Vector4f;FFFFFF)V";

    @ModifyVariable(method = SIG, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Vector4f worldTweaks$color(Vector4f v) { return WorldTweaks.fogColor(v); }

    @ModifyVariable(method = SIG, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float worldTweaks$envStart(float v) { return WorldTweaks.fog(v, true); }

    @ModifyVariable(method = SIG, at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private float worldTweaks$envEnd(float v) { return WorldTweaks.fog(v, false); }

    @ModifyVariable(method = SIG, at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private float worldTweaks$distStart(float v) { return WorldTweaks.fog(v, true); }

    @ModifyVariable(method = SIG, at = @At("HEAD"), argsOnly = true, ordinal = 3)
    private float worldTweaks$distEnd(float v) { return WorldTweaks.fog(v, false); }
}
