package com.goodbird.player2npc.companion;

/** Deterministic exact-player-curve fixtures. */
public final class CompanionExperienceMathSelfTest {
    private CompanionExperienceMathSelfTest() {
    }

    public static void main(String[] args) {
        check(CompanionExperienceMath.nextLevelCost(0) == 7, "level 0 cost");
        check(CompanionExperienceMath.nextLevelCost(14) == 35, "level 14 cost");
        check(CompanionExperienceMath.nextLevelCost(15) == 37, "level 15 cost");
        check(CompanionExperienceMath.nextLevelCost(29) == 107, "level 29 cost");
        check(CompanionExperienceMath.nextLevelCost(30) == 112, "level 30 cost");
        check(CompanionExperienceMath.nextLevelCost(31) == 121, "level 31 cost");

        int[] levels = {0, 14, 15, 16, 17, 29, 30, 31, 32};
        for (int level : levels) {
            long threshold = CompanionExperienceMath.cumulativeThresholdForLevel(level);
            check(CompanionExperienceMath.levelForTotalExperience((int) threshold) == level,
                    "threshold reaches level " + level);
            if (threshold > 0L) {
                check(CompanionExperienceMath.levelForTotalExperience((int) threshold - 1) == level - 1,
                        "threshold minus one stays below level " + level);
            }
            check(CompanionExperienceMath.levelForTotalExperience((int) threshold + 1) >= level,
                    "threshold plus one remains at level " + level);
        }
        check(CompanionExperienceMath.levelForTotalExperience(Integer.MAX_VALUE)
                        == CompanionExperienceMath.MAX_LEVEL_FOR_INT_EXPERIENCE,
                "integer max level");
        check(CompanionExperienceMath.cumulativeThresholdForLevel(
                CompanionExperienceMath.MAX_LEVEL_FOR_INT_EXPERIENCE) <= Integer.MAX_VALUE,
                "max level threshold fits");
        check(CompanionExperienceMath.cumulativeThresholdForLevel(
                CompanionExperienceMath.MAX_LEVEL_FOR_INT_EXPERIENCE + 1) > Integer.MAX_VALUE,
                "next level threshold overflows int domain");
        check(CompanionExperienceMath.saturatingAdd(Integer.MAX_VALUE - 1, 99)
                        == Integer.MAX_VALUE, "saturation");
        System.out.println("CompanionExperienceMathSelfTest passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
