package com.goodbird.player2npc.companion.forge;

import net.minecraft.world.entity.Mob;
import net.minecraftforge.event.ForgeEventFactory;

/** Forge applies the ordinary LivingExperienceDropEvent modifier with no fake player. */
public final class CompanionExperienceRewardPlatformImpl {
    private CompanionExperienceRewardPlatformImpl() {
    }

    public static int modifyExperienceDrop(Mob victim, int originalExperience) {
        return ForgeEventFactory.getExperienceDrop(victim, null, originalExperience);
    }
}
