package com.goodbird.player2npc.companion;

import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;

/** Exact schema-v2 migration, float-order, saturation, revision, and entropy fixtures. */
public final class CompanionExperienceV2SelfTest {
    private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID GENERATION = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private CompanionExperienceV2SelfTest() {
    }

    public static void main(String[] args) {
        CompanionExperienceKey key = new CompanionExperienceKey(OWNER, "xp-v2-test");
        migrationIsExactAndRoundTrips(key);
        invalidFieldsFailClosed(key);
        rewardsPreserveVanillaFloatOrder(key);
        spendPreservesProgressAndLifetime(key);
        saturationStillAdvancesSpendableProgress(key);
        entropyIsPrivatePerKey();
        storageRejectsTrailingBytesAndRetainsMigrationCandidate(key);
        System.out.println("CompanionExperienceV2SelfTest passed");
    }

    private static void migrationIsExactAndRoundTrips(CompanionExperienceKey key) {
        CompoundTag v1 = new CompoundTag();
        v1.putInt("ExperienceSchemaVersion", 1);
        v1.putUUID("OwnerUUID", key.ownerUuid());
        v1.putString("CharacterId", key.characterId());
        v1.putInt("TotalExperience", 321);
        CompanionEnchantTransaction.ExperienceStateV2 migrated =
                CompanionEnchantTransaction.ExperienceStateV2.migrateV1(v1, key, GENERATION, 0);
        check(migrated.totalExperience() == 321, "migration retains lifetime XP");
        check(migrated.experienceLevel() == CompanionExperienceMath.levelForTotalExperience(321),
                "migration derives exact level");
        check(migrated.experienceProgressBits() == Float.floatToRawIntBits(
                (float) (321 - CompanionExperienceMath.cumulativeThresholdForLevel(
                        migrated.experienceLevel()))
                        / CompanionExperienceMath.nextLevelCost(migrated.experienceLevel())),
                "migration stores raw Java float remainder bits");
        CompoundTag encoded = migrated.toTag();
        check(CompanionEnchantTransaction.ExperienceStateV2.fromTag(encoded, key)
                .experienceProgressBits() == migrated.experienceProgressBits(),
                "schema-v2 round trip preserves bits");
        check(encoded.getAllKeys().size() == 9, "v2 writer emits only canonical fields");
    }

    private static void invalidFieldsFailClosed(CompanionExperienceKey key) {
        CompanionEnchantTransaction.ExperienceStateV2 state =
                CompanionEnchantTransaction.ExperienceStateV2.zero(key, GENERATION, 7);
        CompoundTag unknown = state.toTag();
        unknown.putString("Unknown", "not authority");
        expectFailure(() -> CompanionEnchantTransaction.ExperienceStateV2.fromTag(unknown, key),
                "unknown same-schema field");

        CompoundTag negativeZero = state.toTag();
        negativeZero.putInt("ExperienceProgressBits", 0x80000000);
        expectFailure(() -> CompanionEnchantTransaction.ExperienceStateV2.fromTag(negativeZero, key),
                "negative zero progress");

        CompoundTag wrongOwner = state.toTag();
        wrongOwner.putUUID("OwnerUUID", UUID.fromString("33333333-3333-3333-3333-333333333333"));
        expectFailure(() -> CompanionEnchantTransaction.ExperienceStateV2.fromTag(wrongOwner, key),
                "identity mismatch");

        CompoundTag newer = state.toTag();
        newer.putInt("ExperienceSchemaVersion", 3);
        expectFailure(() -> CompanionEnchantTransaction.ExperienceStateV2.fromTag(newer, key),
                "newer schema");
    }

    private static void rewardsPreserveVanillaFloatOrder(CompanionExperienceKey key) {
        CompanionEnchantTransaction.ExperienceStateV2 oneThenFifteen =
                CompanionEnchantTransaction.ExperienceStateV2.zero(key, GENERATION, 0)
                        .reward(1).reward(15);
        CompanionEnchantTransaction.ExperienceStateV2 sixteenAtOnce =
                CompanionEnchantTransaction.ExperienceStateV2.zero(key, GENERATION, 0)
                        .reward(16);
        check(oneThenFifteen.revision() == 2L, "one revision per accepted reward");
        check(sixteenAtOnce.revision() == 1L, "no reward aggregation shortcut");
        check(oneThenFifteen.experienceProgressBits() != sixteenAtOnce.experienceProgressBits()
                        || oneThenFifteen.experienceLevel() != sixteenAtOnce.experienceLevel(),
                "stable reward order is observable");
    }

    private static void spendPreservesProgressAndLifetime(CompanionExperienceKey key) {
        CompanionEnchantTransaction.ExperienceStateV2 before =
                new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                        8, Float.floatToRawIntBits(0.375F), 999, -17, GENERATION, 4L, null);
        UUID tx = UUID.fromString("44444444-4444-4444-4444-444444444444");
        CompanionEnchantTransaction.ExperienceStateV2 after = before.spend(3, 91, tx);
        check(after.experienceLevel() == 5, "spend subtracts row charge only");
        check(after.experienceProgressBits() == before.experienceProgressBits(),
                "spend preserves raw progress");
        check(after.totalExperience() == before.totalExperience(),
                "spend preserves lifetime XP");
        check(after.enchantmentSeed() == 91 && after.lastCommittedEnchantTransaction().equals(tx),
                "spend rotates to prepared seed and records tx");
        check(after.revision() == 5L, "spend increments revision once");
    }

    private static void saturationStillAdvancesSpendableProgress(CompanionExperienceKey key) {
        CompanionEnchantTransaction.ExperienceStateV2 state =
                new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                        CompanionExperienceMath.MAX_LEVEL_FOR_INT_EXPERIENCE,
                        Float.floatToRawIntBits(0.25F), Integer.MAX_VALUE, 1, GENERATION, 0L, null);
        CompanionEnchantTransaction.ExperienceStateV2 advanced = state.reward(1);
        check(advanced.totalExperience() == Integer.MAX_VALUE, "lifetime XP saturates");
        check(advanced.experienceProgressBits() != state.experienceProgressBits(),
                "original positive reward still advances spendable progress after saturation");
    }

    private static void entropyIsPrivatePerKey() {
        CompanionEnchantingSeedEntropy entropy = new CompanionEnchantingSeedEntropy(
                () -> RandomSource.create(1234L));
        CompanionExperienceKey first = new CompanionExperienceKey(OWNER, "entropy-one");
        CompanionExperienceKey second = new CompanionExperienceKey(OWNER, "entropy-two");
        int firstSeed = entropy.nextSeedForPreparedTransaction(first);
        int firstNext = entropy.nextSeedForPreparedTransaction(first);
        int secondSeed = entropy.nextSeedForPreparedTransaction(second);
        check(firstSeed != firstNext, "one key consumes one private stream in order");
        check(entropy.streamCount() == 2, "streams are keyed by canonical identity");
        check(firstSeed == secondSeed, "stream does not derive from identity/token bytes");
        check(entropy.evict(first), "quiescent key can be evicted");
        check(entropy.streamCount() == 1, "eviction removes only that stream");
    }

    private static void storageRejectsTrailingBytesAndRetainsMigrationCandidate(
            CompanionExperienceKey key) {
        Path root = null;
        Path otherRoot = null;
        try {
            root = Files.createTempDirectory("player2npc-xp-v2-boundary-");
            Path file = OwnerCharacterStoragePaths.experienceFile(
                    root, key.ownerUuid(), key.characterId());
            Files.createDirectories(file.getParent());
            CompoundTag v1 = new CompoundTag();
            v1.putInt("ExperienceSchemaVersion", 1);
            v1.putUUID("OwnerUUID", key.ownerUuid());
            v1.putString("CharacterId", key.characterId());
            v1.putInt("TotalExperience", 23);
            PersistentDataManager.writeNbtAtomically(file, v1);

            CompanionExperienceStorage.setImageWriterForTest((ignored, state) -> {
                throw new java.io.IOException("injected first-save failure");
            });
            CompanionExperienceStorage.LoadResult failed = CompanionExperienceStorage.load(
                    root, key, new CompanionEnchantingSeedEntropy(() -> RandomSource.create(9L)));
            check(failed.status() == CompanionExperienceStorage.LoadStatus.UNAVAILABLE,
                    "first migration save failure remains unavailable");
            CompanionEnchantTransaction.ExperienceStateV2 pending =
                    CompanionExperienceStorage.pendingMigrationForTest(root, key);
            check(pending != null, "failed migration retains private candidate");

            otherRoot = Files.createTempDirectory("player2npc-xp-v2-other-world-");
            Path otherFile = OwnerCharacterStoragePaths.experienceFile(
                    otherRoot, key.ownerUuid(), key.characterId());
            Files.createDirectories(otherFile.getParent());
            PersistentDataManager.writeNbtAtomically(otherFile, v1);
            CompanionExperienceStorage.load(
                    otherRoot, key, new CompanionEnchantingSeedEntropy(() -> RandomSource.create(9L)));
            CompanionEnchantTransaction.ExperienceStateV2 otherPending =
                    CompanionExperienceStorage.pendingMigrationForTest(otherRoot, key);
            check(otherPending != null && !otherPending.stateGeneration().equals(pending.stateGeneration()),
                    "migration candidate is scoped by world identity");

            CompanionExperienceStorage.setImageWriterForTest(null);
            CompanionExperienceStorage.LoadResult retried = CompanionExperienceStorage.load(
                    root, key, new CompanionEnchantingSeedEntropy(() -> RandomSource.create(99L)));
            check(retried.state() != null && retried.state().stateGeneration().equals(
                    pending.stateGeneration()) && retried.state().enchantmentSeed() == pending.enchantmentSeed(),
                    "same-process retry reuses generation and seed");

            byte[] valid = Files.readAllBytes(file);
            byte[] trailing = java.util.Arrays.copyOf(valid, valid.length + 1);
            trailing[trailing.length - 1] = 4;
            Files.write(file, trailing);
            check(CompanionExperienceStorage.load(root, key).status()
                    == CompanionExperienceStorage.LoadStatus.UNAVAILABLE,
                    "XP trailing bytes fail closed");
        } catch (Exception failure) {
            throw new AssertionError("XP storage boundary fixture failed", failure);
        } finally {
            CompanionExperienceStorage.setImageWriterForTest(null);
            if (root != null) {
                try (var paths = Files.walk(root)) {
                    paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (java.io.IOException ignored) {
                        }
                    });
                } catch (java.io.IOException ignored) {
                }
            }
            if (otherRoot != null) {
                try (var paths = Files.walk(otherRoot)) {
                    paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (java.io.IOException ignored) {
                        }
                    });
                } catch (java.io.IOException ignored) {
                }
            }
        }
    }

    private static void expectFailure(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message + " was accepted");
        } catch (IllegalArgumentException expected) {
            // Fail closed without exposing parser bytes/exception text to any model surface.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
