package com.example.addon.mixin;

import com.example.addon.modules.WorldTweaks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.client.multiplayer.ClientClockManager")
public class ClientClockManagerMixin {
    @Inject(method = "getTotalTicks", at = @At("RETURN"), cancellable = true)
    private void onGetTotalTicks(CallbackInfoReturnable<Long> cir) {
        cir.setReturnValue(WorldTweaks.timeOverride(cir.getReturnValue()));
    }
}
