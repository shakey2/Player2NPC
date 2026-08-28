package com.goodbird.player2npc.companion;

import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import com.player2.playerengine.state.CompanionCharacterId;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Schema-v2 absolute XP persistence beside the canonical inventory file. */
public final class CompanionExperienceStorage {
    public static final int SCHEMA_VERSION = 2;
    public static final int LEGACY_SCHEMA_VERSION = 1;
    public static final String KEY_SCHEMA = "ExperienceSchemaVersion";
    public static final String KEY_OWNER_UUID = "OwnerUUID";
    public static final String KEY_CHARACTER_ID = "CharacterId";
    public static final String KEY_TOTAL_EXPERIENCE = "TotalExperience";
    /** Atomic terminal-flush fallback kept until the canonical image covers it. */
    public static final String RECOVERY_FILE_NAME = "experience-recovery.dat";

    private static final Logger LOGGER = LogManager.getLogger();
    @FunctionalInterface
    interface ExperienceImageWriter {
        void write(Path file, CompoundTag state) throws Exception;
    }

    private static final ExperienceImageWriter DEFAULT_IMAGE_WRITER =
            PersistentDataManager::writeNbtAtomically;
    /**
     * A migration candidate remains private and stable across a same-process save retry.  It is
     * removed only after the schema-v2 image is durably written; a process restart intentionally
     * creates a fresh private generation/seed because no candidate was exposed to a caller.
     */
    private record MigrationKey(String worldIdentity, CompanionExperienceKey key) {
        private MigrationKey {
            worldIdentity = java.util.Objects.requireNonNull(worldIdentity, "worldIdentity");
            key = java.util.Objects.requireNonNull(key, "key");
        }
    }

    private static final ConcurrentHashMap<MigrationKey,
            CompanionEnchantTransaction.ExperienceStateV2> PENDING_MIGRATIONS =
                    new ConcurrentHashMap<>();
    private static volatile ExperienceImageWriter imageWriter = DEFAULT_IMAGE_WRITER;

    public enum LoadStatus {
        READY_ZERO("ready"),
        READY_VALUE("ready"),
        UNAVAILABLE("unavailable");

        private final String token;

        LoadStatus(String token) {
            this.token = token;
        }

        public String token() {
            return token;
        }
    }

    public record LoadResult(LoadStatus status, int totalExperience,
            CompanionEnchantTransaction.ExperienceStateV2 state) {
        public LoadResult(LoadStatus status, int totalExperience) {
            this(status, totalExperience, null);
        }

        public LoadResult {
            if (status == null) {
                throw new IllegalArgumentException("status");
            }
            totalExperience = Math.max(0, totalExperience);
        }

        static LoadResult readyZero() {
            return new LoadResult(LoadStatus.READY_ZERO, 0);
        }

        static LoadResult readyValue(int totalExperience) {
            return new LoadResult(LoadStatus.READY_VALUE, totalExperience);
        }

        static LoadResult unavailable() {
            return new LoadResult(LoadStatus.UNAVAILABLE, 0, null);
        }
    }

    private CompanionExperienceStorage() {
    }

    public static LoadResult load(Path worldRoot, CompanionExperienceKey key) {
        return loadInternal(worldRoot, key, null);
    }

    /**
     * Production loader.  A legacy image is migrated exactly once with one private entropy draw and
     * immediately promoted to schema-v2.  The no-entropy overload remains a strict v2 reader for
     * deterministic legacy fixtures and callers that cannot materialize authority.
     */
    public static LoadResult load(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantingSeedEntropy entropy) {
        return loadInternal(worldRoot, key, entropy);
    }

    private static LoadResult loadInternal(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantingSeedEntropy entropy) {
        if (worldRoot == null || key == null) {
            return LoadResult.unavailable();
        }
        final Path file;
        final Path recoveryFile;
        try {
            CompanionCharacterId characterId = CompanionCharacterId.of(key.characterId());
            file = OwnerCharacterStoragePaths.experienceFile(
                    worldRoot, key.ownerUuid(), characterId);
            recoveryFile = OwnerCharacterStoragePaths.ownerCharacterDir(
                    worldRoot, key.ownerUuid(), characterId).resolve(RECOVERY_FILE_NAME);
        } catch (RuntimeException | java.io.IOException invalidPath) {
            logReadFailure(key);
            return LoadResult.unavailable();
        }
        LoadResult canonical = loadCanonical(worldRoot, key, entropy, file);
        LoadResult recovery = loadRecovery(recoveryFile, key);
        if (recovery == null) {
            return canonical;
        }
        if (canonical.status() == LoadStatus.UNAVAILABLE || canonical.state() == null) {
            return recovery;
        }
        return recoveryIsNewer(canonical.state(), recovery.state()) ? recovery : canonical;
    }

    private static LoadResult loadCanonical(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantingSeedEntropy entropy, Path file) {
        // Only a genuinely absent leaf is a new zero state. Symlinks, directories, devices, and
        // other non-regular leaves are existing-but-untrusted data and must fail closed untouched.
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            PENDING_MIGRATIONS.remove(migrationKey(worldRoot, key));
            return LoadResult.readyZero();
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            logReadFailure(key);
            return LoadResult.unavailable();
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > CompanionEnchantTransaction.MAX_IMAGE_BYTES) {
                logReadFailure(key);
                return LoadResult.unavailable();
            }
        } catch (java.io.IOException sizeFailure) {
            logReadFailure(key);
            return LoadResult.unavailable();
        }
        final CompoundTag state;
        try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
            state = NbtIo.read(input);
            if (input.available() != 0) {
                logReadFailure(key);
                return LoadResult.unavailable();
            }
        } catch (Exception malformed) {
            logReadFailure(key);
            return LoadResult.unavailable();
        }
        // The source image must be closed before migration promotes a schema-v2 replacement. This
        // matters on Windows, where replacing an open legacy image fails with a sharing violation.
        LoadResult decoded = entropy == null ? decode(state, key)
                : decodeOrMigrate(worldRoot, state, key, entropy);
        if (decoded.state() != null && decoded.status() != LoadStatus.UNAVAILABLE) {
            // A successful v2 read supersedes any stale in-memory migration candidate.
            PENDING_MIGRATIONS.remove(migrationKey(worldRoot, key));
        }
        return decoded;
    }

    /** Reads only a valid schema-v2 recovery image; malformed fallbacks never become authority. */
    private static LoadResult loadRecovery(Path file, CompanionExperienceKey key) {
        if (file == null || Files.notExists(file, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        try {
            long size = Files.size(file);
            if (size <= 0L || size > CompanionEnchantTransaction.MAX_IMAGE_BYTES) {
                return null;
            }
            try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
                CompoundTag state = NbtIo.read(input);
                if (input.available() != 0) {
                    return null;
                }
                LoadResult decoded = decode(state, key);
                return decoded.status() == LoadStatus.UNAVAILABLE ? null : decoded;
            }
        } catch (Exception malformed) {
            return null;
        }
    }

    private static boolean recoveryIsNewer(
            CompanionEnchantTransaction.ExperienceStateV2 canonical,
            CompanionEnchantTransaction.ExperienceStateV2 recovery) {
        if (canonical == null || recovery == null
                || !canonical.stateGeneration().equals(recovery.stateGeneration())) {
            return false;
        }
        return recovery.revision() > canonical.revision();
    }

    /** Pure decode hook used by deterministic fixtures and the live loader. */
    static LoadResult decode(CompoundTag state, CompanionExperienceKey key) {
        if (state == null || key == null
                || !state.contains(KEY_SCHEMA, 3)
                || !state.contains(KEY_OWNER_UUID, 11)
                || !state.contains(KEY_CHARACTER_ID, 8)
                || !state.contains(KEY_TOTAL_EXPERIENCE, 3)) {
            return LoadResult.unavailable();
        }
        try {
            if (state.getInt(KEY_SCHEMA) != SCHEMA_VERSION
                    || !state.hasUUID(KEY_OWNER_UUID)
                    || !key.ownerUuid().equals(state.getUUID(KEY_OWNER_UUID))) {
                return LoadResult.unavailable();
            }
            String characterId = state.getString(KEY_CHARACTER_ID);
            Optional<CompanionExperienceKey> storedKey = CompanionExperienceKey.tryCreate(
                    state.getUUID(KEY_OWNER_UUID), characterId);
            if (storedKey.isEmpty() || !storedKey.get().equals(key)) {
                return LoadResult.unavailable();
            }
            CompanionEnchantTransaction.ExperienceStateV2 v2 =
                    CompanionEnchantTransaction.ExperienceStateV2.fromTag(state, key);
            return v2.totalExperience() == 0
                    ? new LoadResult(LoadStatus.READY_ZERO, 0, v2)
                    : new LoadResult(LoadStatus.READY_VALUE, v2.totalExperience(), v2);
        } catch (RuntimeException invalid) {
            return LoadResult.unavailable();
        }
    }

    private static LoadResult decodeOrMigrate(Path worldRoot, CompoundTag state,
            CompanionExperienceKey key, CompanionEnchantingSeedEntropy entropy) {
        LoadResult v2 = decode(state, key);
        if (v2.status() != LoadStatus.UNAVAILABLE || state == null
                || state.getInt(KEY_SCHEMA) != LEGACY_SCHEMA_VERSION) {
            return v2;
        }
        try {
            MigrationKey migrationKey = migrationKey(worldRoot, key);
            CompanionEnchantTransaction.ExperienceStateV2 migrated = PENDING_MIGRATIONS.computeIfAbsent(
                    migrationKey, ignored -> CompanionEnchantTransaction.ExperienceStateV2.migrateV1(
                            state, key, UUID.randomUUID(), entropy));
            try {
                saveV2(worldRoot, key, migrated);
            } catch (Exception saveFailure) {
                // Retain the exact unexposed candidate for the next same-process retry.
                throw saveFailure;
            }
            PENDING_MIGRATIONS.remove(migrationKey, migrated);
            return migrated.totalExperience() == 0
                    ? new LoadResult(LoadStatus.READY_ZERO, 0, migrated)
                    : new LoadResult(LoadStatus.READY_VALUE, migrated.totalExperience(), migrated);
        } catch (Exception migrationFailure) {
            return LoadResult.unavailable();
        }
    }

    public static void save(Path worldRoot, CompanionExperienceKey key, int totalExperience) throws Exception {
        if (worldRoot == null || key == null || totalExperience < 0) {
            throw new IllegalArgumentException("invalid experience save");
        }
        Path file = OwnerCharacterStoragePaths.experienceFile(
                worldRoot, key.ownerUuid(), CompanionCharacterId.of(key.characterId()));
        int level = CompanionExperienceMath.levelForTotalExperience(totalExperience);
        long threshold = CompanionExperienceMath.cumulativeThresholdForLevel(level);
        int nextCost = CompanionExperienceMath.nextLevelCost(level);
        float progress = (float) Math.max(0L, (long) totalExperience - threshold) / (float) nextCost;
        CompanionEnchantTransaction.ExperienceStateV2 state =
                new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                        level, Float.floatToRawIntBits(progress), totalExperience, 0,
                        UUID.randomUUID(), 0L, null);
        saveV2(worldRoot, key, state);
    }

    public static void saveV2(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantTransaction.ExperienceStateV2 state) throws Exception {
        if (worldRoot == null || key == null || state == null
                || !key.ownerUuid().equals(state.ownerUuid())
                || !key.characterId().equals(state.characterId())) {
            throw new IllegalArgumentException("invalid schema-v2 experience save");
        }
        Path file = OwnerCharacterStoragePaths.experienceFile(
                worldRoot, key.ownerUuid(), CompanionCharacterId.of(key.characterId()));
        imageWriter.write(file, state.toTag());
        clearCoveredRecovery(worldRoot, key, state);
    }

    /** Writes an absolute V2 image for a terminal save retry using the same atomic image writer. */
    public static void saveRecovery(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantTransaction.ExperienceStateV2 state) throws Exception {
        if (worldRoot == null || key == null || state == null
                || !key.ownerUuid().equals(state.ownerUuid())
                || !key.characterId().equals(state.characterId())) {
            throw new IllegalArgumentException("invalid experience recovery save");
        }
        Path recoveryFile = OwnerCharacterStoragePaths.ownerCharacterDir(
                worldRoot, key.ownerUuid(), CompanionCharacterId.of(key.characterId()))
                .resolve(RECOVERY_FILE_NAME);
        imageWriter.write(recoveryFile, state.toTag());
    }

    private static void clearCoveredRecovery(Path worldRoot, CompanionExperienceKey key,
            CompanionEnchantTransaction.ExperienceStateV2 canonical) {
        try {
            Path recoveryFile = OwnerCharacterStoragePaths.ownerCharacterDir(
                    worldRoot, key.ownerUuid(), CompanionCharacterId.of(key.characterId()))
                    .resolve(RECOVERY_FILE_NAME);
            LoadResult recovery = loadRecovery(recoveryFile, key);
            if (recovery != null && recovery.state() != null
                    && recovery.state().stateGeneration().equals(canonical.stateGeneration())
                    && (canonical.revision() > recovery.state().revision()
                            || canonical.toTag().equals(recovery.state().toTag()))) {
                Files.deleteIfExists(recoveryFile);
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            // A stale fallback is harmless: load selects it only when it is newer than canonical.
        }
    }

    static void setImageWriterForTest(ExperienceImageWriter writer) {
        imageWriter = writer == null ? DEFAULT_IMAGE_WRITER : writer;
    }

    static CompanionEnchantTransaction.ExperienceStateV2 pendingMigrationForTest(
            Path worldRoot, CompanionExperienceKey key) {
        return worldRoot == null || key == null ? null
                : PENDING_MIGRATIONS.get(migrationKey(worldRoot, key));
    }

    private static MigrationKey migrationKey(Path worldRoot, CompanionExperienceKey key) {
        Path normalized = worldRoot == null
                ? Path.of("<missing-world>")
                : worldRoot.toAbsolutePath().normalize();
        return new MigrationKey(normalized.toString(), key);
    }

    static CompanionEnchantTransactionCoordinator.ImageRead readCanonicalExperienceImage(
            Path worldRoot, CompanionExperienceKey key) {
        if (worldRoot == null || key == null) {
            return CompanionEnchantTransactionCoordinator.ImageRead.ioFailure();
        }
        try {
            Path file = OwnerCharacterStoragePaths.experienceFile(
                    worldRoot, key.ownerUuid(), CompanionCharacterId.of(key.characterId()));
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                return CompanionEnchantTransactionCoordinator.ImageRead.absent();
            }
            if (Files.isSymbolicLink(file)) {
                return CompanionEnchantTransactionCoordinator.ImageRead.symlink();
            }
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return CompanionEnchantTransactionCoordinator.ImageRead.nonregular();
            }
            long size = Files.size(file);
            if (size <= 0L || size > CompanionEnchantTransaction.MAX_IMAGE_BYTES) {
                return CompanionEnchantTransactionCoordinator.ImageRead.malformed();
            }
            return CompanionEnchantTransactionCoordinator.ImageRead.ready(Files.readAllBytes(file));
        } catch (java.io.IOException | RuntimeException failure) {
            return CompanionEnchantTransactionCoordinator.ImageRead.ioFailure();
        }
    }

    static boolean promoteCanonicalExperienceImage(Path worldRoot, CompanionExperienceKey key,
            CompoundTag afterImage) {
        if (worldRoot == null || key == null || afterImage == null) {
            return false;
        }
        try {
            CompanionEnchantTransaction.ExperienceStateV2 state =
                    CompanionEnchantTransaction.ExperienceStateV2.fromTag(afterImage, key);
            saveV2(worldRoot, key, state);
            return true;
        } catch (Exception invalid) {
            return false;
        }
    }

    private static void logReadFailure(CompanionExperienceKey key) {
        // Keep malformed-file diagnostics bounded and identity-only; file bytes never enter a model surface.
        LOGGER.warn("Companion experience state unavailable owner={} characterId={}",
                key == null ? "unknown" : key.ownerUuid(),
                key == null ? "unknown" : key.characterId());
    }
}
