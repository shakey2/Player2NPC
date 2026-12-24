package com.goodbird.player2npc.mixins.impl;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.warden.Roar;
import net.minecraft.world.entity.monster.warden.Warden;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Stops a roar that began before protection. Vanilla then forgets the roar target, which it would otherwise keep until
 * the roar is over. The descriptor tells the method apart from its compiler-made bridge.
 */
@Mixin(Roar.class)
public class GuideProtectionRoar {
    @Inject(method = "canStillUse(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/entity/monster/warden/Warden;J)Z", at = @At("HEAD"), cancellable = true)
    private void player2npc$guideProtection(ServerLevel level, Warden warden, long gameTime,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (FirstGuideProtection.isRoaredAt(warden)) {
            cir.setReturnValue(false);
        }
    }
}
