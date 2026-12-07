package com.example.addon.mixin;

import com.example.addon.modules.VelocityModule;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class VelocityEntityMixin {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void onPush(Entity other, CallbackInfo ci) {
        if ((Object) this == MeteorClient.mc.player && Modules.get().get(VelocityModule.class).shouldCancelEntityPush()) ci.cancel();
    }
}
