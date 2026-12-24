package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.warden.Warden;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The warden picks its targets by its own rule, not by {@code canAttack}, and sets them without {@code setTarget}. */
@Mixin(Warden.class)
public class GuideProtectionWarden {
    @Inject(method = "canTargetEntity", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtectionChoice(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.isProtected(target)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "setAttackTarget", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtectionAttack(LivingEntity target, CallbackInfo ci) {
        if (FirstGuideProtection.isProtected(target)) {
            ci.cancel();
        }
    }
}
