package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The armor stand is the one living entity that takes damage without {@code LivingEntity#hurt}, and the one entity that
 * is used through {@code interactAt}, for which neither loader fires Architectury's INTERACT_ENTITY.
 */
@Mixin(ArmorStand.class)
public class GuideProtectionArmorStand {
    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.blocksDamageFrom((ArmorStand) (Object) this, source)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "interactAt", at = @At("HEAD"))
    private void player2npc$guideProtectionUse(Player player, Vec3 location, InteractionHand hand,
                                               CallbackInfoReturnable<InteractionResult> cir) {
        FirstGuideProtection.acted(player);
    }
}
