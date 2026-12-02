// com/example/addon/mixin/ChamsLevelRendererMixin.java
package com.example.addon.mixin;

import com.example.addon.modules.BetterChams;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class ChamsLevelRendererMixin {
    @Inject(method = "submitEntities", at = @At("TAIL"))
    private void betterChams$flush(CallbackInfo ci) {
        BetterChams chams = Modules.get().get(BetterChams.class);
        if (chams != null && chams.isActive()) chams.flush();
    }
}
