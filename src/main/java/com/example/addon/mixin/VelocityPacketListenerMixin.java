package com.example.addon.mixin;

import com.example.addon.modules.VelocityModule;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class VelocityPacketListenerMixin {
    @Unique private Vec3 velocityBefore;

    @Inject(method = "handleSetEntityMotion", at = @At("HEAD"), cancellable = true)
    private void onMotion(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        if (!MeteorClient.mc.isSameThread()) return;
        if (Modules.get().get(VelocityModule.class).onEntityMotion(packet)) ci.cancel();
    }

    @Inject(method = "handleExplosion", at = @At("HEAD"))
    private void beforeExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        var p = MeteorClient.mc.player;
        velocityBefore = MeteorClient.mc.isSameThread() && p != null ? p.getDeltaMovement() : null;
    }

    @Inject(method = "handleExplosion", at = @At("RETURN"))
    private void afterExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        var p = MeteorClient.mc.player;
        if (velocityBefore == null || p == null) return;
        p.setDeltaMovement(Modules.get().get(VelocityModule.class).modifyExplosionMotion(velocityBefore, p.getDeltaMovement()));
        velocityBefore = null;
    }
}
