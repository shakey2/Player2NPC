package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No exhaustion, and no enemy to mobs. {@code ServerPlayer} overrides neither method. */
@Mixin(Player.class)
public class GuideProtectionPlayer {
    @Inject(method = "causeFoodExhaustion", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtectionFood(float exhaustion, CallbackInfo ci) {
        if (FirstGuideProtection.isProtected((Player) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "canBeSeenAsEnemy", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtectionEnemy(CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.isProtected((Player) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
