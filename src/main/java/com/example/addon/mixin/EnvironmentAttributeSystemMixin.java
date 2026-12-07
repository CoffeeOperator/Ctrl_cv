package com.example.addon.mixin;

import com.example.addon.modules.Skybox;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EnvironmentAttributeSystem.class)
public abstract class EnvironmentAttributeSystemMixin {
    @SuppressWarnings("unchecked")
    @Inject(method = "getValue", at = @At("RETURN"), cancellable = true, require = 0)
    private <T> void skybox$override(EnvironmentAttribute<T> attr, Vec3 pos, SpatialAttributeInterpolator interpolator, CallbackInfoReturnable<T> cir) {
        Skybox m = Modules.get().get(Skybox.class);
        if (m == null || !m.isActive()) return;
        Object v = m.override(attr);
        if (v != null) cir.setReturnValue((T) v);
    }
}
