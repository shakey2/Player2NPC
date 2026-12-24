package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Damage that a protected player deals to things that aren't living, such as an end crystal, a boat or an item frame.
 * Each has its own {@code hurt}, and all but two ask this first. It only answers; no entity's own flag changes.
 */
@Mixin(Entity.class)
public class GuideProtectionEntity {
    @Inject(method = "isInvulnerableTo", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.blocksDamageFrom((Entity) (Object) this, source)) {
            cir.setReturnValue(true);
        }
    }
}
