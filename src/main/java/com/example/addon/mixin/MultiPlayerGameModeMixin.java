package com.example.addon.mixin;

import com.example.addon.events.ClientEvents.InventoryClickEvent;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static meteordevelopment.meteorclient.MeteorClient.mc;

@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {
    @Inject(method = "handleContainerInput", at = @At("HEAD"), cancellable = true)
    private void addon$onContainerInput(
        int containerId, int slotId, int mouseButton, ContainerInput input, Player player, CallbackInfo ci
    ) {
        if (player != mc.player) return;

        InventoryClickEvent event = MeteorClient.EVENT_BUS.post(
            new InventoryClickEvent(containerId, slotId, mouseButton, input)
        );

        if (event.isCancelled()) ci.cancel();
    }
}
