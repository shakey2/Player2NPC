package com.goodbird.player2npc.companion.neoforge;

import net.minecraft.world.entity.Mob;
import net.neoforged.neoforge.event.EventHooks;

/** NeoForge applies the ordinary LivingExperienceDropEvent modifier with no fake player. */
public final class CompanionExperienceRewardPlatformImpl {
    private CompanionExperienceRewardPlatformImpl() {
    }

    public static int modifyExperienceDrop(Mob victim, int originalExperience) {
        return EventHooks.getExperienceDrop(victim, null, originalExperience);
    }
}
