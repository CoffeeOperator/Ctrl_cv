package com.example.addon.mixin;

import com.example.addon.events.ClientEvents;
import com.example.addon.events.SendPositionEvent;
import com.example.addon.modules.VelocityModule;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @Unique private boolean addon$rotationApplied;
    @Unique private float addon$savedYaw;
    @Unique private float addon$savedPitch;

    @Inject(method = "tick", at = @At("HEAD"))
    private void addon$preTick(CallbackInfo ci) {
        MeteorClient.EVENT_BUS.post(new ClientEvents.LocalPlayerPreTickEvent());
    }

    @Inject(method = "sendPosition", at = @At("HEAD"))
    private void addon$sendPositionPre(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        SendPositionEvent event = MeteorClient.EVENT_BUS.post(new SendPositionEvent(SendPositionEvent.Stage.PRE));

        if (event.hasRotation()) {
            float[] rotation = event.getRotation();
            addon$savedYaw = player.getYRot();
            addon$savedPitch = player.getXRot();
            player.setYRot(rotation[0]);
            player.setXRot(rotation[1]);
            addon$rotationApplied = true;
        }
    }

    @Inject(method = "sendPosition", at = @At("RETURN"))
    private void addon$sendPositionPost(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;

        if (addon$rotationApplied) {
            player.setYRot(addon$savedYaw);
            player.setXRot(addon$savedPitch);
            addon$rotationApplied = false;
        }

        MeteorClient.EVENT_BUS.post(new SendPositionEvent(SendPositionEvent.Stage.POST));
    }

    @Inject(method = "moveTowardsClosestSpace", at = @At("HEAD"), cancellable = true)
    private void addon$blockPush(double x, double z, CallbackInfo ci) {
        VelocityModule velocity = Modules.get().get(VelocityModule.class);
        if (velocity != null && velocity.shouldCancelBlockPush()) ci.cancel();
    }
}
