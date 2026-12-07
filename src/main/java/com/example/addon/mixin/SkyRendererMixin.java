package com.example.addon.mixin;

import com.example.addon.modules.Skybox;
import com.mojang.blaze3d.pipeline.RenderTarget;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.renderer.SkyRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SkyRenderer.class)
public abstract class SkyRendererMixin {
    @Shadow @Final private RenderTarget renderTarget;

    @Inject(method = "renderSkyDisc", at = @At("HEAD"), cancellable = true)
    private void addon$skyDisc(int skyColor, CallbackInfo ci) {
        if (addon$drawShader()) ci.cancel();
    }

    @Inject(method = "renderEndSky", at = @At("HEAD"), cancellable = true)
    private void addon$endSky(CallbackInfo ci) {
        if (addon$drawShader()) ci.cancel();
    }

    private boolean addon$drawShader() {
        Skybox skybox = Modules.get().get(Skybox.class);
        return skybox != null && skybox.drawShader(this.renderTarget);
    }
}
