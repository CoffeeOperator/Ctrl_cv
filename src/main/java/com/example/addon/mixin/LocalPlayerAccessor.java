package com.example.addon.mixin;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LocalPlayer.class)
public interface LocalPlayerAccessor {
    @Accessor("yRotLast")
    float addon$getYRotLast();

    @Accessor("yRotLast")
    void addon$setYRotLast(float yRot);

    @Accessor("xRotLast")
    void addon$setXRotLast(float xRot);

    @Invoker("modifyInput")
    Vec2 addon$modifyInput(Vec2 input);
}
