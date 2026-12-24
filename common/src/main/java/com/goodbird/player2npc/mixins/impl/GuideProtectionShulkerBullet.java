package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Any hit destroys the bullet, without asking {@code isInvulnerableTo}. */
@Mixin(ShulkerBullet.class)
public class GuideProtectionShulkerBullet {
    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.blocksDamageFrom((ShulkerBullet) (Object) this, source)) {
            cir.setReturnValue(false);
        }
    }
}
