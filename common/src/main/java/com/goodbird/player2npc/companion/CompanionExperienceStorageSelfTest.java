package com.goodbird.player2npc.companion;

import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

/** Deterministic schema-v1 byte-preserving and atomic round-trip fixtures. */
public final class CompanionExperienceStorageSelfTest {
    private CompanionExperienceStorageSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("player2npc-experience-selftest-");
        try {
            CompanionExperienceKey key = new CompanionExperienceKey(
                    UUID.fromString("11111111-1111-1111-1111-111111111111"), "storage-test");
            Path file = CompanionExperienceStorageFile(root, key);
            check(CompanionExperienceStorage.load(root, key).status()
                    == CompanionExperienceStorage.LoadStatus.READY_ZERO,
                    "missing is ready zero");
            check(!Files.exists(file, LinkOption.NOFOLLOW_LINKS), "missing read does not create file");

            CompanionExperienceStorage.save(root, key, Integer.MAX_VALUE);
            CompanionExperienceStorage.LoadResult roundTrip =
                    CompanionExperienceStorage.load(root, key);
            check(roundTrip.status() == CompanionExperienceStorage.LoadStatus.READY_VALUE
                    && roundTrip.totalExperience() == Integer.MAX_VALUE, "max value round-trips");
            try (var children = Files.list(file.getParent())) {
                check(children.noneMatch(path -> path.getFileName().toString().contains(".tmp-")),
                        "atomic save leaves no temp file");
            }

            UUID generation = UUID.fromString("44444444-4444-4444-4444-444444444444");
            CompanionEnchantTransaction.ExperienceStateV2 canonical =
                    new CompanionEnchantTransaction.ExperienceStateV2(
                            key.ownerUuid(), key.characterId(), 1, Float.floatToRawIntBits(0.5F),
                            321, 7, generation, 1L, null);
            CompanionExperienceStorage.saveV2(root, key, canonical);
            Path recoveryFile = file.resolveSibling(CompanionExperienceStorage.RECOVERY_FILE_NAME);
            CompanionEnchantTransaction.ExperienceStateV2 newerRecovery =
                    new CompanionEnchantTransaction.ExperienceStateV2(
                            key.ownerUuid(), key.characterId(), 2, Float.floatToRawIntBits(0.25F),
                            400, 8, generation, 2L, null);
            writeRaw(recoveryFile, newerRecovery.toTag());
            CompanionExperienceStorage.LoadResult selectedRecovery =
                    CompanionExperienceStorage.load(root, key);
            check(selectedRecovery.state() == newerRecovery
                            || (selectedRecovery.state() != null
                                    && selectedRecovery.state().revision() == newerRecovery.revision()
                                    && selectedRecovery.totalExperience() == newerRecovery.totalExperience()),
                    "valid newer recovery image wins startup load");

            CompanionEnchantTransaction.ExperienceStateV2 coveredCanonical =
                    new CompanionEnchantTransaction.ExperienceStateV2(
                            key.ownerUuid(), key.characterId(), 2, Float.floatToRawIntBits(0.5F),
                            450, 9, generation, 3L, null);
            CompanionExperienceStorage.saveV2(root, key, coveredCanonical);
            check(!Files.exists(recoveryFile, LinkOption.NOFOLLOW_LINKS),
                    "later canonical save removes a covered recovery image");

            CompanionEnchantTransaction.ExperienceStateV2 equalRevisionCanonical =
                    new CompanionEnchantTransaction.ExperienceStateV2(
                            key.ownerUuid(), key.characterId(), 3, Float.floatToRawIntBits(0.1F),
                            500, 10, generation, 4L, null);
            CompanionEnchantTransaction.ExperienceStateV2 higherValueSameRevision =
                    new CompanionEnchantTransaction.ExperienceStateV2(
                            key.ownerUuid(), key.characterId(), 3, Float.floatToRawIntBits(0.2F),
                            600, 11, generation, 4L, null);
            writeRaw(recoveryFile, higherValueSameRevision.toTag());
            CompanionExperienceStorage.saveV2(root, key, equalRevisionCanonical);
            check(Files.exists(recoveryFile, LinkOption.NOFOLLOW_LINKS),
                    "same-revision higher-value recovery remains uncovered");
            CompanionExperienceStorage.LoadResult conflictLoad =
                    CompanionExperienceStorage.load(root, key);
            check(conflictLoad.state() != null
                            && conflictLoad.state().revision() == equalRevisionCanonical.revision()
                            && conflictLoad.totalExperience() == equalRevisionCanonical.totalExperience(),
                    "equal-revision differing recovery does not override canonical");
            CompanionExperienceStorage.saveV2(root, key, higherValueSameRevision);
            check(!Files.exists(recoveryFile, LinkOption.NOFOLLOW_LINKS),
                    "identical V2 recovery image is cleaned up");

            writeRaw(recoveryFile, higherValueSameRevision.toTag());
            CompanionExperienceStorage.saveV2(root, key, equalRevisionCanonical);
            check(Files.exists(recoveryFile, LinkOption.NOFOLLOW_LINKS),
                    "equal-revision conflict stays preserved until a newer canonical save");
            CompanionEnchantTransaction.ExperienceStateV2 finalCanonical =
                    new CompanionEnchantTransaction.ExperienceStateV2(
                            key.ownerUuid(), key.characterId(), 3, Float.floatToRawIntBits(0.3F),
                            700, 12, generation, 5L, null);
            CompanionExperienceStorage.saveV2(root, key, finalCanonical);
            check(!Files.exists(recoveryFile, LinkOption.NOFOLLOW_LINKS),
                    "newer canonical revision removes the remaining recovery image");

            writeRaw(file, validTag(key, 2, 321));
            assertUnavailablePreserves(root, file, key, "newer schema");
            writeRaw(file, validTag(key, 0, 321));
            assertUnavailablePreserves(root, file, key, "older schema");

            CompoundTag wrongOwner = validTag(key, 1, 321);
            wrongOwner.putUUID(CompanionExperienceStorage.KEY_OWNER_UUID,
                    UUID.fromString("33333333-3333-3333-3333-333333333333"));
            writeRaw(file, wrongOwner);
            assertUnavailablePreserves(root, file, key, "owner mismatch");

            CompoundTag wrongId = validTag(key, 1, 321);
            wrongId.putString(CompanionExperienceStorage.KEY_CHARACTER_ID, "other");
            writeRaw(file, wrongId);
            assertUnavailablePreserves(root, file, key, "character mismatch");

            CompoundTag invalidId = validTag(key, 1, 321);
            invalidId.putString(CompanionExperienceStorage.KEY_CHARACTER_ID, "../escape");
            writeRaw(file, invalidId);
            assertUnavailablePreserves(root, file, key, "invalid character id");

            CompoundTag negative = validTag(key, 1, -1);
            writeRaw(file, negative);
            assertUnavailablePreserves(root, file, key, "negative total");

            CompoundTag wrongType = validTag(key, 1, 321);
            wrongType.putLong(CompanionExperienceStorage.KEY_TOTAL_EXPERIENCE, 321L);
            writeRaw(file, wrongType);
            assertUnavailablePreserves(root, file, key, "wrong total type");

            Files.write(file, new byte[] {1, 2, 3, 4});
            assertUnavailablePreserves(root, file, key, "malformed bytes");

            Files.delete(file);
            Files.createDirectory(file);
            check(CompanionExperienceStorage.load(root, key).status()
                    == CompanionExperienceStorage.LoadStatus.UNAVAILABLE,
                    "directory leaf is unavailable");
            Files.delete(file);

            // A symlink is an existing leaf and must not be followed or treated as a new zero state.
            Path symlinkTarget = file.resolveSibling("experience-target.dat");
            writeRaw(symlinkTarget, validTag(key, 1, 7));
            try {
                Files.createSymbolicLink(file, symlinkTarget.getFileName());
                check(CompanionExperienceStorage.load(root, key).status()
                        == CompanionExperienceStorage.LoadStatus.UNAVAILABLE,
                        "symlink leaf is unavailable");
                check(Files.isSymbolicLink(file), "symlink remains untouched");
            } catch (UnsupportedOperationException | java.io.IOException symlinkUnavailable) {
                // Windows developer environments may deny symlink creation; the non-regular directory
                // fixture above still proves the NOFOLLOW fail-closed branch.
            } finally {
                Files.deleteIfExists(file);
                Files.deleteIfExists(symlinkTarget);
            }

            Files.createDirectory(file);
            try {
                CompanionExperienceStorage.save(root, key, 99);
                throw new AssertionError("atomic write to existing directory did not fail");
            } catch (Exception expected) {
                check(Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS),
                        "failed atomic write leaves the existing non-regular leaf untouched");
                try (var children = Files.list(file.getParent())) {
                    check(children.noneMatch(path -> path.getFileName().toString().contains(".tmp-")),
                            "failed atomic write leaves no temp file");
                }
            }
            Files.delete(file);
            System.out.println("CompanionExperienceStorageSelfTest passed");
        } finally {
            try (var walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    private static Path CompanionExperienceStorageFile(Path root, CompanionExperienceKey key) {
        return OwnerCharacterStoragePaths.experienceFile(root, key.ownerUuid(), key.characterId());
    }

    private static void assertUnavailablePreserves(
            Path root, Path file, CompanionExperienceKey key, String message) throws Exception {
        byte[] before = Files.readAllBytes(file);
        check(CompanionExperienceStorage.load(root, key).status()
                        == CompanionExperienceStorage.LoadStatus.UNAVAILABLE,
                message + " is unavailable");
        check(java.util.Arrays.equals(before, Files.readAllBytes(file)),
                message + " preserves bytes");
    }

    private static void writeRaw(Path file, CompoundTag state) throws Exception {
        Files.createDirectories(file.getParent());
        try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(file))) {
            NbtIo.write(state, output);
        }
    }

    private static CompoundTag validTag(CompanionExperienceKey key, int schema, int total) {
        CompoundTag tag = new CompoundTag();
        tag.putInt(CompanionExperienceStorage.KEY_SCHEMA, schema);
        tag.putUUID(CompanionExperienceStorage.KEY_OWNER_UUID, key.ownerUuid());
        tag.putString(CompanionExperienceStorage.KEY_CHARACTER_ID, key.characterId());
        tag.putInt(CompanionExperienceStorage.KEY_TOTAL_EXPERIENCE, total);
        return tag;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
