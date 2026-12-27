package com.goodbird.player2npc.companion.gui;

import com.goodbird.player2npc.companion.CompanionEnchantTransaction;
import com.goodbird.player2npc.companion.CompanionExperienceKey;
import java.util.UUID;

/** Server-formatted Character Detail projection fixtures; no client XP math is permitted. */
public final class CompanionExperienceV2ProjectionSelfTest {
    private CompanionExperienceV2ProjectionSelfTest() {
    }

    public static void main(String[] args) {
        CompanionExperienceKey key = new CompanionExperienceKey(
                UUID.fromString("12121212-1212-1212-1212-121212121212"), "projection-test");
        CompanionEnchantTransaction.ExperienceStateV2 state =
                new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                        17, Float.floatToRawIntBits(0.99999F), 2048, 0, UUID.fromString(
                                "34343434-3434-3434-3434-343434343434"), 2L, null);
        CompanionEnchantTransaction.ExperienceStateV2.Projection projection = state.projection();
        check("17".equals(projection.level()), "server formats level");
        check("99.9%".equals(projection.progress()), "progress truncates to one tenth percent");
        check("2048".equals(projection.lifetimeExperience()), "server formats lifetime XP");
        check("ready".equals(projection.availability()), "ready availability token");
        check(projection.level().indexOf('.') < 0 && projection.lifetimeExperience().indexOf('.') < 0,
                "client receives decimal strings, not float math inputs");
        System.out.println("CompanionExperienceV2ProjectionSelfTest passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
