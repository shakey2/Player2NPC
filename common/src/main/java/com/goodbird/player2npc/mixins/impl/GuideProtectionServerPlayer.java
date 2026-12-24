package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every damage to a player starts here, before vanilla's own checks and the loaders' damage events. */
@Mixin(ServerPlayer.class)
public class GuideProtectionServerPlayer {
    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.blocksDamageTo((ServerPlayer) (Object) this, source)) {
            cir.setReturnValue(false);
        }
    }
}
