package com.extrarawstyle.veinminerplus.mixin;

import com.extrarawstyle.veinminerplus.VeinMinerPlusClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
public abstract class ShaderNightVisionMixin {
    @Inject(method = "getNightVision()F", at = @At("HEAD"), cancellable = true, remap = false)
    private static void veinminerplus$shaderNightVision(CallbackInfoReturnable<Float> callback) {
        if (VeinMinerPlusClient.isGammaOverrideEnabled()) {
            callback.setReturnValue(1.0F);
        }
    }
}
