package com.goodbird.player2npc.companion;

import dev.architectury.injectables.annotations.ExpectPlatform;
import net.minecraft.world.entity.Mob;

/** Loader seam for the ordinary XP-drop modifier event. */
public final class CompanionExperienceRewardPlatform {
    private CompanionExperienceRewardPlatform() {
    }

    @ExpectPlatform
    public static int modifyExperienceDrop(Mob victim, int originalExperience) {
        throw new AssertionError("Architectury did not inject CompanionExperienceRewardPlatform");
    }
}
