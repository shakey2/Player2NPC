package com.goodbird.player2npc.companion;

import java.util.UUID;

/** Mutable server-thread cache entry for one canonical schema-v2 companion XP image. */
public final class CompanionExperienceState {
    public enum Availability {
        READY("ready"),
        UNAVAILABLE("unavailable");

        private final String token;

        Availability(String token) {
            this.token = token;
        }

        public String token() {
            return token;
        }
    }

    private final CompanionExperienceKey key;
    private final Availability availability;
    private CompanionEnchantTransaction.ExperienceStateV2 image;
    private int totalExperience;
    private boolean dirty;
    private long nextEligibleFlushTick;

    private CompanionExperienceState(
            CompanionExperienceKey key,
            Availability availability,
            int totalExperience,
            CompanionEnchantTransaction.ExperienceStateV2 image,
            boolean dirty,
            long nextEligibleFlushTick) {
        this.key = java.util.Objects.requireNonNull(key, "key");
        this.availability = java.util.Objects.requireNonNull(availability, "availability");
        this.image = image;
        this.totalExperience = image == null ? Math.max(0, totalExperience) : image.totalExperience();
        this.dirty = dirty;
        this.nextEligibleFlushTick = Math.max(0L, nextEligibleFlushTick);
    }

    public static CompanionExperienceState ready(CompanionExperienceKey key, int totalExperience) {
        return new CompanionExperienceState(key, Availability.READY, totalExperience,
                imageForTotal(key, totalExperience), false, 0L);
    }

    public static CompanionExperienceState ready(CompanionExperienceKey key,
            CompanionEnchantTransaction.ExperienceStateV2 image) {
        if (image == null || !key.equals(new CompanionExperienceKey(image.ownerUuid(), image.characterId()))) {
            throw new IllegalArgumentException("XP image identity mismatch");
        }
        return new CompanionExperienceState(key, Availability.READY, image.totalExperience(), image, false, 0L);
    }

    /** A missing file is a virtual zero until the first authoritative operation materializes it. */
    public static CompanionExperienceState virtualReadyZero(CompanionExperienceKey key) {
        return new CompanionExperienceState(key, Availability.READY, 0, null, false, 0L);
    }

    public static CompanionExperienceState unavailable(CompanionExperienceKey key) {
        return new CompanionExperienceState(key, Availability.UNAVAILABLE, 0, null, false, Long.MAX_VALUE);
    }

    public CompanionExperienceKey key() {
        return key;
    }

    public Availability availability() {
        return availability;
    }

    public String availabilityToken() {
        return availability.token();
    }

    public int totalExperience() {
        return image == null ? totalExperience : image.totalExperience();
    }

    public CompanionEnchantTransaction.ExperienceStateV2 experienceState() {
        return image;
    }

    public int experienceLevel() {
        return image == null ? CompanionExperienceMath.levelForTotalExperience(totalExperience) : image.experienceLevel();
    }

    public float experienceProgress() {
        return image == null ? 0.0F : image.experienceProgress();
    }

    public int enchantmentSeed() {
        return image == null ? 0 : image.enchantmentSeed();
    }

    public UUID stateGeneration() {
        return image == null ? null : image.stateGeneration();
    }

    public long revision() {
        return image == null ? 0L : image.revision();
    }

    public void materialize(CompanionEnchantingSeedEntropy entropy) {
        if (availability != Availability.READY || image != null) {
            return;
        }
        java.util.Objects.requireNonNull(entropy, "entropy");
        int seed = entropy.nextSeedForPreparedTransaction(key);
        image = CompanionEnchantTransaction.ExperienceStateV2.zero(key, UUID.randomUUID(), seed);
        totalExperience = 0;
        dirty = true;
        nextEligibleFlushTick = CompanionExperienceService.FLUSH_INTERVAL_TICKS;
    }

    void replaceImage(CompanionEnchantTransaction.ExperienceStateV2 replacement) {
        if (availability != Availability.READY || replacement == null
                || !key.equals(new CompanionExperienceKey(replacement.ownerUuid(), replacement.characterId()))) {
            throw new IllegalArgumentException("XP image replacement identity mismatch");
        }
        image = replacement;
        totalExperience = replacement.totalExperience();
        dirty = false;
        nextEligibleFlushTick = 0L;
    }

    public boolean isDirty() {
        return dirty;
    }

    public long nextEligibleFlushTick() {
        return nextEligibleFlushTick;
    }

    boolean addExperience(long delta, long currentTick) {
        if (availability != Availability.READY || delta <= 0L) {
            return false;
        }
        if (image == null) {
            return false;
        }
        CompanionEnchantTransaction.ExperienceStateV2 beforeImage = image;
        long remaining = delta;
        while (remaining > 0L) {
            long step = Math.min(Integer.MAX_VALUE, remaining);
            image = image.reward(step);
            remaining -= step;
        }
        totalExperience = image.totalExperience();
        boolean wasDirty = dirty;
        dirty = true;
        // The first clean->dirty transition owns one absolute deadline. Mutations on or after that
        // deadline never postpone it; a failed write replaces it with exactly one retry deadline.
        if (!wasDirty) {
            nextEligibleFlushTick = currentTick + CompanionExperienceService.FLUSH_INTERVAL_TICKS;
        }
        return image != beforeImage;
    }

    void markFlushFailed(long currentTick) {
        if (availability == Availability.READY && dirty) {
            nextEligibleFlushTick = currentTick + CompanionExperienceService.FLUSH_INTERVAL_TICKS;
        }
    }

    void markFlushed() {
        dirty = false;
        nextEligibleFlushTick = 0L;
    }

    private static CompanionEnchantTransaction.ExperienceStateV2 imageForTotal(
            CompanionExperienceKey key, int totalExperience) {
        if (totalExperience < 0) {
            throw new IllegalArgumentException("totalExperience must be non-negative");
        }
        int level = CompanionExperienceMath.levelForTotalExperience(totalExperience);
        long threshold = CompanionExperienceMath.cumulativeThresholdForLevel(level);
        int nextCost = CompanionExperienceMath.nextLevelCost(level);
        float progress = (float) Math.max(0L, (long) totalExperience - threshold) / (float) nextCost;
        return new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                level, Float.floatToRawIntBits(progress), totalExperience, 0, UUID.randomUUID(), 0L, null);
    }
}
