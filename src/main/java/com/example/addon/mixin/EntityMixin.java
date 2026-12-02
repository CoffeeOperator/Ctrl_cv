package com.example.addon.mixin;

import com.example.addon.modules.BetterChams;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class EntityMixin {
    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void betterChams$glow(CallbackInfoReturnable<Boolean> cir) {
        BetterChams m = Modules.get().get(BetterChams.class);
        if (m != null && m.isActive() && m.outlineColor((Entity) (Object) this) != -1) cir.setReturnValue(true);
    }

    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
    private void betterChams$color(CallbackInfoReturnable<Integer> cir) {
        BetterChams m = Modules.get().get(BetterChams.class);
        if (m == null || !m.isActive()) return;
        int c = m.outlineColor((Entity) (Object) this);
        if (c != -1) cir.setReturnValue(c);
    }
}
