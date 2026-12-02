package com.example.addon.mixin;

import com.example.addon.modules.WorldTweaks;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@SuppressWarnings("unused")
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    // Matches by signature, not name (the plain name "updateBuffer" does not match in 26.2)
    private static final String BUFFER_METHOD = "*(Ljava/nio/ByteBuffer;ILorg/joml/Vector4f;FFFFFF)V";

    // Params: (ByteBuffer, int, Vector4f color, float envStart, float envEnd,
    //          float renderStart, float renderEnd, float skyEnd, float cloudEnd)

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static Vector4f addon$color(Vector4f original) {
        WorldTweaks m = addon$active();
        if (m == null) return original;
        SettingColor c = m.fogColor.get();
        return new Vector4f(c.r / 255f, c.g / 255f, c.b / 255f, c.a / 255f);
    }

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static float addon$envStart(float original) {
        WorldTweaks m = addon$active();
        return m == null ? original : (float) m.fogStart.get();
    }

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private static float addon$envEnd(float original) {
        WorldTweaks m = addon$active();
        return m == null ? original : (float) m.fogEnd.get();
    }

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 2)
    private static float addon$renderStart(float original) {
        WorldTweaks m = addon$active();
        return m == null ? original : (float) m.fogStart.get();
    }

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 3)
    private static float addon$renderEnd(float original) {
        WorldTweaks m = addon$active();
        return m == null ? original : (float) m.fogEnd.get();
    }

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 4)
    private static float addon$skyEnd(float original) {
        WorldTweaks m = addon$active();
        return m == null ? original : (float) m.fogEnd.get();
    }

    @ModifyVariable(method = BUFFER_METHOD, at = @At("HEAD"), argsOnly = true, ordinal = 5)
    private static float addon$cloudEnd(float original) {
        WorldTweaks m = addon$active();
        return m == null ? original : (float) m.fogEnd.get();
    }

    private static WorldTweaks addon$active() {
        Modules modules = Modules.get();
        if (modules == null) return null; // FogRenderer builds before Meteor finishes loading

        WorldTweaks m = modules.get(WorldTweaks.class);
        return (m != null && m.isActive() && m.fogModify.get()) ? m : null;
    }
}
