package com.example.addon.mixin;

import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemInHandRenderer.class)
public interface ItemInHandRendererAccessor {
    @Accessor("mainHandHeight") float getMainHandHeight();
    @Accessor("mainHandHeight") void setMainHandHeight(float v);
    @Accessor("offHandHeight") float getOffHandHeight();
    @Accessor("offHandHeight") void setOffHandHeight(float v);
    @Accessor("mainHandItem") ItemStack getMainHandItem();
    @Accessor("mainHandItem") void setMainHandItem(ItemStack s);
    @Accessor("offHandItem") ItemStack getOffHandItem();
    @Accessor("offHandItem") void setOffHandItem(ItemStack s);
}
