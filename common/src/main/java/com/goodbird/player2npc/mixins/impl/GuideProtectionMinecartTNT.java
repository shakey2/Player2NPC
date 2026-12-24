package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A burning arrow makes the minecart explode before it asks {@code isInvulnerableTo}. */
@Mixin(MinecartTNT.class)
public class GuideProtectionMinecartTNT {
    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.blocksDamageFrom((MinecartTNT) (Object) this, source)) {
            cir.setReturnValue(false);
        }
    }
}
