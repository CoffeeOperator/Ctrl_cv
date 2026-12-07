package com.example.addon.mixin;

import com.example.addon.events.ClientEvents.FireworkRocketTickEvent;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import static meteordevelopment.meteorclient.MeteorClient.mc;

@Mixin(FireworkRocketEntity.class)
public abstract class FireworkRocketEntityMixin {
    @Shadow
    private LivingEntity attachedToEntity;

    @ModifyExpressionValue(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getLookAngle()Lnet/minecraft/world/phys/Vec3;")
    )
    private Vec3 addon$modifyRocketLook(Vec3 originalLook) {
        LivingEntity entity = this.attachedToEntity;
        if (entity == null || entity != mc.player) return originalLook;

        FireworkRocketTickEvent event = MeteorClient.EVENT_BUS.post(
            new FireworkRocketTickEvent(entity.getYRot(), entity.getXRot())
        );

        return event.isCancelled()
            ? entity.calculateViewVector(event.getPitch(), event.getYaw())
            : originalLook;
    }
}
