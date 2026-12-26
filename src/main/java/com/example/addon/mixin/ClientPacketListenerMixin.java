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
public class ClientPacketListenerMixin {
    @Unique
    private Vec3 addon$before;

    @Inject(method = "handleSetEntityMotion", at = @At("HEAD"), cancellable = true)
    private void addon$knockback(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        if (!Minecraft.getInstance().isSameThread()) return;
        VelocityModule velocity = Modules.get().get(VelocityModule.class);
        if (velocity != null && velocity.onEntityMotion(packet)) ci.cancel();
    }

    @Inject(method = "handleExplosion", at = @At("HEAD"))
    private void addon$explosionHead(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread() && mc.player != null) addon$before = mc.player.getDeltaMovement();
    }

    @Inject(method = "handleExplosion", at = @At("TAIL"))
    private void addon$explosionTail(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        VelocityModule velocity = Modules.get().get(VelocityModule.class);
        if (addon$before != null && mc.player != null && velocity != null)
            mc.player.setDeltaMovement(velocity.modifyExplosionMotion(addon$before, mc.player.getDeltaMovement()));
        addon$before = null;
    }
}
