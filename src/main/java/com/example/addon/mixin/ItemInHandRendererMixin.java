package com.example.addon.mixin;

import com.example.addon.modules.Animations;
import com.example.addon.modules.BetterChams;
import com.example.addon.modules.ViewModel;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {
    @Unique private float animations$equip;

    @WrapMethod(method = "submitArmWithItem")
    private void viewModel$render(AbstractClientPlayer player, float partialTicks, float pitch, InteractionHand hand,
                                  float swingProgress, ItemStack stack, float equipProgress, PoseStack poseStack,
                                  SubmitNodeCollector collector, int light, Operation<Void> original) {
        ViewModel viewModel = Modules.get().get(ViewModel.class);

        if (viewModel == null || !viewModel.isActive()) {
            original.call(player, partialTicks, pitch, hand, swingProgress, stack, equipProgress, poseStack, collector, light);
            return;
        }

        float swing = viewModel.swing(hand, swingProgress);
        float equip = viewModel.instantSwap.get() ? 0f : equipProgress;

        poseStack.pushPose();
        try {
            viewModel.apply(poseStack, player, hand);
            original.call(player, partialTicks, pitch, hand, swing, stack, equip, poseStack, collector, light);
        } finally {
            poseStack.popPose();
        }
    }

    @WrapMethod(method = "applyEatTransform")
    private void viewModel$eat(PoseStack pose, float partialTicks, HumanoidArm arm, ItemStack stack, Player player,
                               Operation<Void> original) {
        ViewModel viewModel = Modules.get().get(ViewModel.class);

        if (viewModel == null || !viewModel.isActive()) {
            original.call(pose, partialTicks, arm, stack, player);
            return;
        }

        if (!viewModel.eating.get()) return;

        float m = viewModel.eatMultiplier.get().floatValue();
        if (m >= 1f) {
            original.call(pose, partialTicks, arm, stack, player);
            return;
        }
        if (m <= 0f) return;

        PoseStack scratch = new PoseStack();
        original.call(scratch, partialTicks, arm, stack, player);

        Matrix4f matrix = scratch.last().pose();
        Vector3f t = matrix.getTranslation(new Vector3f());
        Quaternionf r = matrix.getNormalizedRotation(new Quaternionf());

        pose.translate(t.x * m, t.y * m, t.z * m);
        pose.mulPose(new Quaternionf().slerp(r, m));
    }

    @Inject(method = "submitHandsWithItems", at = @At("HEAD"))
    private void viewModel$noSway(CallbackInfo ci) {
        ViewModel viewModel = Modules.get().get(ViewModel.class);
        LocalPlayer player = Minecraft.getInstance().player;

        if (viewModel == null || !viewModel.isActive() || !viewModel.noSway.get() || player == null) return;

        player.xBobO = player.xBob = player.getXRot();
        player.yBobO = player.yBob = player.getYRot();
    }

    @ModifyExpressionValue(method = "applyEatTransform",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;abs(F)F"))
    private float viewModel$eatBob(float original) {
        ViewModel viewModel = Modules.get().get(ViewModel.class);

        if (viewModel != null && viewModel.isActive() && viewModel.eating.get() && !viewModel.eatBob.get()) {
            return 0f;
        }

        return original;
    }

    @Inject(method = "applyEatTransform", at = @At("HEAD"), cancellable = true)
    private void viewModel$eat(CallbackInfo ci) {
        ViewModel viewModel = Modules.get().get(ViewModel.class);

        if (viewModel != null && viewModel.isActive() && !viewModel.eating.get()) ci.cancel();
    }

    @WrapOperation(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"
        )
    )
    private void betterChams$heldSubmit(ItemInHandRenderer self, LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                        PoseStack pose, SubmitNodeCollector collector, int light, Operation<Void> original,
                                        @Local(argsOnly = true) InteractionHand hand) {
        original.call(self, entity, stack, context, pose, collector, light);

        BetterChams chams = Modules.get().get(BetterChams.class);
        if (chams == null || !chams.wantsHand(hand)) return;

        pose.pushPose();
        original.call(self, entity, stack, context, pose, chams.handQueue(), chams.handLight(light));
        pose.popPose();
    }

    @Inject(method = "submitHandsWithItems", at = @At("TAIL"))
    private void betterChams$heldFlush(CallbackInfo ci) {
        BetterChams chams = Modules.get().get(BetterChams.class);
        if (chams != null && chams.isActive()) chams.flush();
    }

    @Inject(method = "applyItemArmTransform", at = @At("HEAD"))
    private void animations$captureEquip(PoseStack poseStack, HumanoidArm arm, float equipProgress, CallbackInfo ci) {
        animations$equip = equipProgress;
    }

    @Inject(method = "applyItemArmAttackTransform", at = @At("HEAD"), cancellable = true)
    private void animations$swing(PoseStack poseStack, HumanoidArm arm, float swing, CallbackInfo ci) {
        if (!Animations.shouldAnimate()) return;
        Animations.apply(poseStack, arm, swing, animations$equip);
        ci.cancel();
    }
}
