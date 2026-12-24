package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.hoglin.HoglinAi;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A hoglin that hits someone makes the hoglins around it attack them too, without asking {@code canAttack}. */
@Mixin(HoglinAi.class)
public class GuideProtectionHoglinAi {
    @Inject(method = "setAttackTarget", at = @At("HEAD"), cancellable = true)
    private static void player2npc$guideProtection(Hoglin hoglin, LivingEntity target, CallbackInfo ci) {
        if (FirstGuideProtection.isProtected(target)) {
            ci.cancel();
        }
    }
}
