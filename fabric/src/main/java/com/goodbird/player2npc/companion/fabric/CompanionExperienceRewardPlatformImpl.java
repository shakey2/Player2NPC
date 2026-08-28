package com.goodbird.player2npc.companion.fabric;

import net.minecraft.world.entity.Mob;

/** Fabric leaves the vanilla reward unchanged. */
public final class CompanionExperienceRewardPlatformImpl {
    private CompanionExperienceRewardPlatformImpl() {
    }

    public static int modifyExperienceDrop(Mob victim, int originalExperience) {
        return originalExperience;
    }
}
