package com.example.addon.mixin;

import com.example.addon.mixininterface.IChamsEntity;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
public abstract class EntityRenderStateMixin implements IChamsEntity {
    @Unique
    private Entity betterChams$entity;

    @Override
    public Entity betterChams$getEntity() {
        return betterChams$entity;
    }

    @Override
    public void betterChams$setEntity(Entity entity) {
        this.betterChams$entity = entity;
    }
}
