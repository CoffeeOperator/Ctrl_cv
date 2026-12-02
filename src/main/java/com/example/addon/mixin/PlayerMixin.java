// mixin/PlayerMixin.java
package com.example.addon.mixin;

import com.example.addon.modules.TpsSync;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class PlayerMixin {
    @Inject(method = "getAttackStrengthScale", at = @At("RETURN"), cancellable = true)
    private void tpsSync$attack(float partialTick, CallbackInfoReturnable<Float> cir) {
        TpsSync m = TpsSync.get();
        if (m != null && m.isActive() && m.attack.get())
            cir.setReturnValue(Mth.clamp(cir.getReturnValue() * TpsSync.factor(), 0f, 1f));
    }
}
