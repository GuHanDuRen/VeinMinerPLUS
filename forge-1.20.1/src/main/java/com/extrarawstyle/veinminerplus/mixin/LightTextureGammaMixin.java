package com.extrarawstyle.veinminerplus.mixin;

import com.extrarawstyle.veinminerplus.VeinMinerPlusClient;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = LightTexture.class, remap = false)
public abstract class LightTextureGammaMixin {
    // The third float max clamps the gamma blend; the first two find the brightest night-vision channel.
    @ModifyArg(method = {"updateLightTexture(F)V", "m_109881_(F)V"},
            at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F", ordinal = 2),
            index = 1, remap = false, require = 1)
    private float veinminerplus$overrideGamma(float vanillaGamma) {
        return VeinMinerPlusClient.isGammaOverrideEnabled() ? 16.0F : vanillaGamma;
    }
}
