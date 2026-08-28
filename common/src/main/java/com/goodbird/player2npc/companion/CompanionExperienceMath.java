package com.goodbird.player2npc.companion;

/** Exact integer implementation of the vanilla player XP level curve. */
public final class CompanionExperienceMath {
    public static final int MAX_LEVEL_FOR_INT_EXPERIENCE = 21_863;

    private CompanionExperienceMath() {
    }

    public static int nextLevelCost(int level) {
        if (level < 0) {
            throw new IllegalArgumentException("level must be nonnegative");
        }
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        }
        if (level >= 15) {
            return 37 + (level - 15) * 5;
        }
        return 7 + level * 2;
    }

    /** Total XP required to reach {@code level}; level zero has threshold zero. */
    public static long cumulativeThresholdForLevel(int level) {
        if (level < 0) {
            throw new IllegalArgumentException("level must be nonnegative");
        }
        long threshold = 0L;
        if (level <= 15) {
            return level * 7L + level * (long) (level - 1);
        }
        threshold = cumulativeThresholdForLevel(15);
        if (level <= 30) {
            int count = level - 15;
            return threshold + count * 37L + 5L * count * (count - 1L) / 2L;
        }
        threshold = cumulativeThresholdForLevel(30);
        int count = level - 30;
        return threshold + count * 112L + 9L * count * (count - 1L) / 2L;
    }

    public static int levelForTotalExperience(int totalExperience) {
        if (totalExperience < 0) {
            throw new IllegalArgumentException("total experience must be nonnegative");
        }
        long target = totalExperience;
        int low = 0;
        int high = MAX_LEVEL_FOR_INT_EXPERIENCE + 1;
        while (low + 1 < high) {
            int mid = low + (high - low) / 2;
            if (cumulativeThresholdForLevel(mid) <= target) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return low;
    }

    public static int saturatingAdd(int current, long delta) {
        if (current < 0) {
            throw new IllegalArgumentException("current experience must be nonnegative");
        }
        if (delta <= 0L) {
            return current;
        }
        long sum = (long) current + delta;
        return sum >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }
}
