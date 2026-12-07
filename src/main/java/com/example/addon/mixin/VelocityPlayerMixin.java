package com.example.addon.mixin;

import com.example.addon.modules.VelocityModule;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
public abstract class VelocityPlayerMixin {
    @Inject(method = "moveTowardsClosestSpace", at = @At("HEAD"), cancellable = true)
    private void onBlockPush(double x, double z, CallbackInfo ci) {
        if (Modules.get().get(VelocityModule.class).shouldCancelBlockPush()) ci.cancel();
    }
}
