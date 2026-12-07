package com.example.addon.mixin;

import com.example.addon.modules.VelocityModule;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.Minecraft;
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
public abstract class ClientPacketListenerVelocityMixin {
    @Unique
    private Vec3 addon$motionBeforeExplosion;

    @Inject(method = "handleSetEntityMotion", at = @At("HEAD"), cancellable = true)
    private void addon$onSetEntityMotion(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        // The packet handler runs once on the network thread and again on the main thread; only act on the main one.
        if (!Minecraft.getInstance().isSameThread()) return;
        VelocityModule velocity = Modules.get().get(VelocityModule.class);
        if (velocity != null && velocity.onEntityMotion(packet)) ci.cancel();
    }

    @Inject(method = "handleExplosion", at = @At("HEAD"))
    private void addon$beforeExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        addon$motionBeforeExplosion = (mc.isSameThread() && mc.player != null) ? mc.player.getDeltaMovement() : null;
    }

    @Inject(method = "handleExplosion", at = @At("RETURN"))
    private void addon$afterExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 before = addon$motionBeforeExplosion;
        addon$motionBeforeExplosion = null;
        if (before == null || mc.player == null) return;

        VelocityModule velocity = Modules.get().get(VelocityModule.class);
        if (velocity == null) return;
        mc.player.setDeltaMovement(velocity.modifyExplosionMotion(before, mc.player.getDeltaMovement()));
    }
}
