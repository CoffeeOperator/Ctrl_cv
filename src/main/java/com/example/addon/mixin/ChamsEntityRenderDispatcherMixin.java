// com/example/addon/mixin/ChamsEntityRenderDispatcherMixin.java
package com.example.addon.mixin;

import com.example.addon.mixininterface.IChamsEntity;
import com.example.addon.modules.BetterChams;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(EntityRenderDispatcher.class)
public abstract class ChamsEntityRenderDispatcherMixin {
    @WrapMethod(method = "submit")
    private void betterChams$submit(EntityRenderState state, CameraRenderState camera, double x, double y, double z,
                                    PoseStack pose, SubmitNodeCollector collector, Operation<Void> original) {
        original.call(state, camera, x, y, z, pose, collector);

        BetterChams chams = Modules.get().get(BetterChams.class);
        if (chams == null || !chams.isActive()) return;

        Entity entity = ((IChamsEntity) state).betterChams$getEntity();
        if (entity == null) return;

        SubmitNodeCollector outline = chams.queueFor(entity);
        if (outline != null) original.call(state, camera, x, y, z, pose, outline);
    }
}
