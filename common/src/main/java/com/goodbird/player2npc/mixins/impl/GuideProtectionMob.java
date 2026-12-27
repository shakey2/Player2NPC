package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Refuses targets that are set without asking {@code canAttack}, such as anger spreading through a group. */
@Mixin(Mob.class)
public class GuideProtectionMob {
    @Inject(method = "setTarget", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(LivingEntity target, CallbackInfo ci) {
        if (FirstGuideProtection.isProtected(target)) {
            ci.cancel();
        }
    }
}
