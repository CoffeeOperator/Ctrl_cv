package com.example.addon.mixin;

import com.example.addon.events.ClientEvents.LivingEntityAiStepEvent;
import com.example.addon.events.ClientEvents.LivingEntityRotationEvent;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static meteordevelopment.meteorclient.MeteorClient.mc;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
    @Unique private boolean addon$travelRotationApplied;
    @Unique private float addon$travelYaw;
    @Unique private float addon$travelPitch;

    @Inject(method = "aiStep", at = @At(value = "CONSTANT", args = "stringValue=jump"))
    private void addon$aiStepRotation(CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self != mc.player) return;

        MeteorClient.EVENT_BUS.post(new LivingEntityAiStepEvent(self.getViewYRot(1.0F), self.getXRot()));
    }

    @Inject(method = "travel", at = @At("HEAD"))
    private void addon$travelHead(Vec3 movement, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self != mc.player) return;

        addon$travelYaw = self.getViewYRot(1.0F);
        addon$travelPitch = self.getXRot();

        LivingEntityRotationEvent event = MeteorClient.EVENT_BUS.post(
            new LivingEntityRotationEvent(addon$travelYaw, addon$travelPitch, false)
        );

        addon$travelRotationApplied = event.isCancelled();

        if (event.isCancelled()) {
            self.setYRot(event.getYaw());
            self.setXRot(event.getPitch());
        }
    }

    @Inject(method = "travel", at = @At("RETURN"))
    private void addon$travelReturn(Vec3 movement, CallbackInfo ci) {
        if (!addon$travelRotationApplied) return;

        LivingEntity self = (LivingEntity) (Object) this;
        self.setYRot(addon$travelYaw);
        self.setXRot(addon$travelPitch);
        addon$travelRotationApplied = false;
    }

    @ModifyExpressionValue(
        method = "jumpFromGround",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getYRot()F")
    )
    private float addon$jumpYaw(float originalYaw) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self != mc.player) return originalYaw;

        LivingEntityRotationEvent event = MeteorClient.EVENT_BUS.post(
            new LivingEntityRotationEvent(self.getYRot(), self.getXRot(), true)
        );

        return event.isCancelled() ? event.getYaw() : originalYaw;
    }
}
