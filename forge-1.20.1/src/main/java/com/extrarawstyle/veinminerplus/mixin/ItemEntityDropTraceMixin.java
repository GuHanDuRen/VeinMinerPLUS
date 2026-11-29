package com.extrarawstyle.veinminerplus.mixin;

import com.extrarawstyle.veinminerplus.ChainEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

@Mixin(value = ItemEntity.class, remap = false)
public abstract class ItemEntityDropTraceMixin {
    @Inject(method = {
            "setItem(Lnet/minecraft/world/item/ItemStack;)V",
            "m_32045_(Lnet/minecraft/world/item/ItemStack;)V"
    }, at = @At("HEAD"), remap = false, require = 0)
    private void veinminerplus$traceStackChange(ItemStack replacement, CallbackInfo callback) {
        ChainEvents.traceItemStackChange((ItemEntity) (Object) this, replacement);
    }
}
