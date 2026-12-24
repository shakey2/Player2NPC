package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hunger, natural healing and starving stand still. */
@Mixin(FoodData.class)
public class GuideProtectionFoodData {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(Player player, CallbackInfo ci) {
        if (FirstGuideProtection.isProtected(player)) {
            ci.cancel();
        }
    }
}
