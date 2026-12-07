package com.example.addon.mixin;

import com.example.addon.modules.Animations;
import com.example.addon.modules.HorseFly;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public class HorseLivingEntityMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void horsefly$travel(Vec3 input, CallbackInfo ci) {
        HorseFly hf = Modules.get() == null ? null : Modules.get().get(HorseFly.class);
        if (hf != null && hf.travel((LivingEntity) (Object) this)) ci.cancel();
    }

    @Inject(method = "getCurrentSwingDuration", at = @At("HEAD"), cancellable = true)
    private void animations$swingDuration(CallbackInfoReturnable<Integer> cir) {
        if ((Object) this != Minecraft.getInstance().player || Modules.get() == null) return;
        int d = Animations.slowDuration();
        if (d > 0) cir.setReturnValue(d);
    }
}

