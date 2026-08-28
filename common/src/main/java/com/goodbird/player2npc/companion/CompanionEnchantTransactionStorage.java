package com.goodbird.player2npc.companion;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.player2.playerengine.state.CompanionCharacterId;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

/**
 * Canonical regular-file storage for {@code enchant-transaction.dat}.
 *
 * <p>All methods fail closed and never delete an existing malformed, unknown, symlink, or
 * identity-mismatched leaf.  Temporary files are unique regular siblings and are only cleaned when
 * they cannot be authority.  The primitive intentionally mirrors the existing synchronous
 * temp-plus-atomic-move writer while adding no-follow validation and decode-before-promotion.
 */
public final class CompanionEnchantTransactionStorage {
    public static final String FILE_NAME = "enchant-transaction.dat";
    public static final int MAX_WAL_BYTES = CompanionEnchantTransaction.MAX_IMAGE_BYTES * 4 + 16_384;

    public static final String KEY_SCHEMA = "EnchantTransactionSchemaVersion";
    public static final String KEY_OWNER_UUID = "OwnerUUID";
    public static final String KEY_CHARACTER_ID = "CharacterId";
    public static final String KEY_STATE_GENERATION = "StateGeneration";
    public static final String KEY_TRANSACTION_ID = "TransactionId";
    public static final String KEY_PHASE = "Phase";
    public static final String KEY_CREATED_TICK = "CreatedServerTick";
    public static final String KEY_TOKEN_DIGEST = "OfferTokenDigest";
    public static final String KEY_DIMENSION = "Dimension";
    public static final String KEY_TABLE_X = "TableX";
    public static final String KEY_TABLE_Y = "TableY";
    public static final String KEY_TABLE_Z = "TableZ";
    public static final String KEY_TARGET_SLOT = "TargetSlot";
    public static final String KEY_EXPECTED_SEED = "ExpectedSeed";
    public static final String KEY_ROW = "Row";
    public static final String KEY_ROW_CHARGE = "RowCharge";
    public static final String KEY_DISPLAYED_COST = "DisplayedCost";
    public static final String KEY_RELOAD_GENERATION = "ReloadGeneration";
    public static final String KEY_TARGET_STACK_DIGEST = "TargetStackDigest";
    public static final String KEY_POWER_DIGEST = "TablePowerFingerprintDigest";
    public static final String KEY_CANDIDATE_DIGEST = "CandidateDigest";
    public static final String KEY_HIDDEN_DIGEST = "HiddenResultDigest";
    public static final String KEY_EXPERIENCE_BEFORE = "ExperienceBefore";
    public static final String KEY_EXPERIENCE_BEFORE_DIGEST = "ExperienceBeforeDigest";
    public static final String KEY_EXPERIENCE_AFTER = "ExperienceAfter";
    public static final String KEY_EXPERIENCE_AFTER_DIGEST = "ExperienceAfterDigest";
    public static final String KEY_INVENTORY_BEFORE = "InventoryBefore";
    public static final String KEY_INVENTORY_BEFORE_DIGEST = "InventoryBeforeDigest";
    public static final String KEY_INVENTORY_AFTER = "InventoryAfter";
    public static final String KEY_INVENTORY_AFTER_DIGEST = "InventoryAfterDigest";

    private static final Set<String> WAL_KEYS = Set.of(
            KEY_SCHEMA, KEY_OWNER_UUID, KEY_CHARACTER_ID, KEY_STATE_GENERATION,
            KEY_TRANSACTION_ID, KEY_PHASE, KEY_CREATED_TICK, KEY_TOKEN_DIGEST, KEY_DIMENSION,
            KEY_TABLE_X, KEY_TABLE_Y, KEY_TABLE_Z, KEY_TARGET_SLOT, KEY_EXPECTED_SEED, KEY_ROW,
            KEY_ROW_CHARGE, KEY_DISPLAYED_COST, KEY_RELOAD_GENERATION, KEY_TARGET_STACK_DIGEST,
            KEY_POWER_DIGEST, KEY_CANDIDATE_DIGEST, KEY_HIDDEN_DIGEST, KEY_EXPERIENCE_BEFORE,
            KEY_EXPERIENCE_BEFORE_DIGEST, KEY_EXPERIENCE_AFTER, KEY_EXPERIENCE_AFTER_DIGEST,
            KEY_INVENTORY_BEFORE, KEY_INVENTORY_BEFORE_DIGEST, KEY_INVENTORY_AFTER,
            KEY_INVENTORY_AFTER_DIGEST);

    public enum LoadStatus {
        ABSENT,
        READY,
        UNAVAILABLE
    }

    public record LoadResult(LoadStatus status, CompanionEnchantTransaction transaction) {
        public LoadResult {
            status = Objects.requireNonNull(status, "status");
            if ((status == LoadStatus.READY) != (transaction != null)) {
                throw new IllegalArgumentException("load status/transaction mismatch");
            }
        }

        public static LoadResult absent() {
            return new LoadResult(LoadStatus.ABSENT, null);
        }

        public static LoadResult ready(CompanionEnchantTransaction transaction) {
            return new LoadResult(LoadStatus.READY, Objects.requireNonNull(transaction, "transaction"));
        }

        public static LoadResult unavailable() {
            return new LoadResult(LoadStatus.UNAVAILABLE, null);
        }
    }

    public enum PromotionStatus {
        PROMOTED,
        NOT_PROMOTED,
        AMBIGUOUS,
        REJECTED
    }

    public record PromotionResult(PromotionStatus status) {
        public PromotionResult {
            status = Objects.requireNonNull(status, "status");
        }

        public boolean promoted() {
            return status == PromotionStatus.PROMOTED;
        }
    }

    /** Classification is intentionally byte-and-digest exact, not phase based. */
    public enum ImageClassification {
        BEFORE,
        AFTER,
        NEITHER,
        ABSENT,
        MALFORMED
    }

    private CompanionEnchantTransactionStorage() {
    }

    public static Path transactionFile(Path worldRoot, CompanionExperienceKey key) throws IOException {
        Objects.requireNonNull(worldRoot, "worldRoot");
        Objects.requireNonNull(key, "key");
        CompanionCharacterId characterId = CompanionCharacterId.of(key.characterId());
        return OwnerCharacterStoragePaths.ownerCharacterDir(worldRoot, key.ownerUuid(), characterId)
                .resolve(FILE_NAME);
    }

    /** Returns true for any existing leaf, including a symlink or malformed record. */
    public static boolean hasLeaf(Path worldRoot, CompanionExperienceKey key) {
        try {
            return Files.exists(transactionFile(worldRoot, key), LinkOption.NOFOLLOW_LINKS);
        } catch (RuntimeException | IOException invalidPath) {
            return false;
        }
    }

    /**
     * Promotes a new PREPARED record.  A pre-existing matching record is idempotently accepted; a
     * different or malformed record is preserved and rejected/ambiguous rather than overwritten.
     */
    public static PromotionResult promotePrepared(Path worldRoot,
            CompanionEnchantTransaction transaction) {
        if (transaction == null || transaction.phase() != CompanionEnchantTransaction.Phase.PREPARED) {
            return new PromotionResult(PromotionStatus.REJECTED);
        }
        final Path target;
        try {
            target = transactionFile(worldRoot, transaction.identity().key());
        } catch (RuntimeException | IOException invalidPath) {
            return new PromotionResult(PromotionStatus.REJECTED);
        }
        return promotePreparedAt(target, transaction);
    }

    static PromotionResult promotePreparedAt(Path target,
            CompanionEnchantTransaction transaction) {
        try {
            if (!safeParentForWrite(target) || !safeTargetForWrite(target)) {
                return new PromotionResult(PromotionStatus.REJECTED);
            }
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                LoadResult existing = readAt(target, transaction.identity().key());
                if (existing.status() == LoadStatus.READY
                        && samePayload(existing.transaction(), transaction)) {
                    return new PromotionResult(PromotionStatus.PROMOTED);
                }
                return new PromotionResult(existing.status() == LoadStatus.UNAVAILABLE
                        ? PromotionStatus.AMBIGUOUS : PromotionStatus.REJECTED);
            }
            CompoundTag encoded = encode(transaction);
            // Decode the exact bytes before any move: a malformed image never becomes durable.
            CompanionEnchantTransaction decoded = decode(encoded, transaction.identity().key());
            if (!sameTransaction(decoded, transaction)) {
                return new PromotionResult(PromotionStatus.REJECTED);
            }
            atomicCreate(target, transaction);
            LoadResult after = readAt(target, transaction.identity().key());
            if (after.status() == LoadStatus.READY && samePayload(after.transaction(), transaction)) {
                return new PromotionResult(PromotionStatus.PROMOTED);
            }
            return new PromotionResult(PromotionStatus.AMBIGUOUS);
        } catch (Exception failure) {
            // An atomic rename can report an error after the target was replaced.  Never guess;
            // inspect only the bounded identity/digest and let the coordinator quarantine ambiguity.
            try {
                LoadResult after = readAt(target, transaction.identity().key());
                if (after.status() == LoadStatus.READY && samePayload(after.transaction(), transaction)) {
                    return new PromotionResult(PromotionStatus.PROMOTED);
                }
                if (after.status() == LoadStatus.UNAVAILABLE) {
                    return new PromotionResult(PromotionStatus.AMBIGUOUS);
                }
            } catch (Exception ignored) {
                // Keep the original failure classified as not promoted below.
            }
            return new PromotionResult(PromotionStatus.NOT_PROMOTED);
        }
    }

    /** Reads a canonical WAL without altering any leaf. */
    public static LoadResult read(Path worldRoot, CompanionExperienceKey key) {
        final Path target;
        try {
            target = transactionFile(worldRoot, key);
        } catch (RuntimeException | IOException invalidPath) {
            return LoadResult.unavailable();
        }
        return readAt(target, key);
    }

    static LoadResult readAt(Path target, CompanionExperienceKey key) {
        if (target == null || key == null) {
            return LoadResult.unavailable();
        }
        try {
            if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                return LoadResult.absent();
            }
            if (Files.isSymbolicLink(target)
                    || !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(target) <= 0L || Files.size(target) > MAX_WAL_BYTES) {
                return LoadResult.unavailable();
            }
            try (DataInputStream input = new DataInputStream(Files.newInputStream(target))) {
                CompoundTag tag = NbtIo.read(input);
                if (input.available() != 0) {
                    return LoadResult.unavailable();
                }
                return LoadResult.ready(decode(tag, key));
            }
        } catch (Exception malformed) {
            return LoadResult.unavailable();
        }
    }

    /** Atomically advances a receipt phase; a failed phase write leaves the current WAL untouched. */
    public static PromotionResult advancePhase(Path worldRoot, CompanionEnchantTransaction transaction,
            CompanionEnchantTransaction.Phase phase) {
        if (worldRoot == null || transaction == null || phase == null) {
            return new PromotionResult(PromotionStatus.REJECTED);
        }
        try {
            return advancePhaseAt(transactionFile(worldRoot, transaction.identity().key()), transaction,
                    phase);
        } catch (RuntimeException | IOException invalidPath) {
            return new PromotionResult(PromotionStatus.REJECTED);
        }
    }

    static PromotionResult advancePhaseAt(Path target, CompanionEnchantTransaction expected,
            CompanionEnchantTransaction.Phase phase) {
        try {
            if (!safeParentForWrite(target) || !safeTargetForWrite(target)) {
                return new PromotionResult(PromotionStatus.REJECTED);
            }
            LoadResult current = readAt(target, expected.identity().key());
            if (current.status() != LoadStatus.READY
                    || !samePayload(current.transaction(), expected)) {
                return new PromotionResult(current.status() == LoadStatus.UNAVAILABLE
                        ? PromotionStatus.AMBIGUOUS : PromotionStatus.REJECTED);
            }
            if (current.transaction().phase().ordinal() >= phase.ordinal()) {
                return new PromotionResult(PromotionStatus.PROMOTED);
            }
            CompanionEnchantTransaction next = current.transaction().withPhase(phase);
            atomicReplace(target, next);
            LoadResult after = readAt(target, expected.identity().key());
            return after.status() == LoadStatus.READY && after.transaction().phase() == phase
                    ? new PromotionResult(PromotionStatus.PROMOTED)
                    : new PromotionResult(PromotionStatus.AMBIGUOUS);
        } catch (Exception failure) {
            return new PromotionResult(PromotionStatus.AMBIGUOUS);
        }
    }

    /** Removes only an exact committed regular leaf.  Unknown or non-committed data is preserved. */
    public static boolean removeCommitted(Path worldRoot, CompanionEnchantTransaction transaction) {
        if (worldRoot == null || transaction == null) {
            return false;
        }
        try {
            Path target = transactionFile(worldRoot, transaction.identity().key());
            if (!safeTargetForWrite(target)) {
                return false;
            }
            LoadResult current = readAt(target, transaction.identity().key());
            if (current.status() != LoadStatus.READY || current.transaction().phase()
                    != CompanionEnchantTransaction.Phase.COMMITTED
                    || !samePayload(current.transaction(), transaction)) {
                return false;
            }
            Files.deleteIfExists(target);
            return Files.notExists(target, LinkOption.NOFOLLOW_LINKS);
        } catch (Exception failure) {
            return false;
        }
    }

    public static ImageClassification classifyImage(byte[] actual,
            CompanionEnchantTransaction.Image before, CompanionEnchantTransaction.Image after) {
        if (actual == null) {
            return ImageClassification.ABSENT;
        }
        try {
            CompanionEnchantTransaction.Image candidate = CompanionEnchantTransaction.Image.fromBytes(actual);
            if (candidate.matches(before)) {
                return ImageClassification.BEFORE;
            }
            if (candidate.matches(after)) {
                return ImageClassification.AFTER;
            }
            return ImageClassification.NEITHER;
        } catch (RuntimeException malformed) {
            return ImageClassification.MALFORMED;
        }
    }

    static CompoundTag encode(CompanionEnchantTransaction transaction) {
        CompoundTag tag = new CompoundTag();
        CompanionEnchantTransaction.Identity identity = transaction.identity();
        CompanionEnchantTransaction.OfferProof offer = transaction.offerProof();
        CompanionEnchantTransaction.DeterministicProof proof = transaction.deterministicProof();
        tag.putInt(KEY_SCHEMA, CompanionEnchantTransaction.SCHEMA_VERSION);
        tag.putUUID(KEY_OWNER_UUID, identity.ownerUuid());
        tag.putString(KEY_CHARACTER_ID, identity.characterId());
        tag.putUUID(KEY_STATE_GENERATION, identity.stateGeneration());
        tag.putUUID(KEY_TRANSACTION_ID, identity.transactionId());
        tag.putString(KEY_PHASE, transaction.phase().token());
        tag.putLong(KEY_CREATED_TICK, transaction.createdServerTick());
        tag.putByteArray(KEY_TOKEN_DIGEST, CompanionEnchantTransaction.lengthPrefixedDigest(
                offer.tokenDigest()));
        tag.putString(KEY_DIMENSION, offer.dimension());
        tag.putInt(KEY_TABLE_X, offer.tableX());
        tag.putInt(KEY_TABLE_Y, offer.tableY());
        tag.putInt(KEY_TABLE_Z, offer.tableZ());
        tag.putInt(KEY_TARGET_SLOT, offer.targetSlot());
        tag.putInt(KEY_EXPECTED_SEED, offer.expectedSeed());
        tag.putInt(KEY_ROW, offer.row());
        tag.putInt(KEY_ROW_CHARGE, offer.rowCharge());
        tag.putInt(KEY_DISPLAYED_COST, offer.displayedCost());
        tag.putLong(KEY_RELOAD_GENERATION, offer.reloadGeneration());
        tag.putByteArray(KEY_TARGET_STACK_DIGEST, CompanionEnchantTransaction.lengthPrefixedDigest(
                proof.targetStackDigest()));
        tag.putByteArray(KEY_POWER_DIGEST, CompanionEnchantTransaction.lengthPrefixedDigest(
                proof.tablePowerFingerprintDigest()));
        tag.putByteArray(KEY_CANDIDATE_DIGEST, CompanionEnchantTransaction.lengthPrefixedDigest(
                proof.candidateDigest()));
        tag.putByteArray(KEY_HIDDEN_DIGEST, CompanionEnchantTransaction.lengthPrefixedDigest(
                proof.hiddenResultDigest()));
        putImage(tag, KEY_EXPERIENCE_BEFORE, KEY_EXPERIENCE_BEFORE_DIGEST,
                transaction.experienceBefore());
        putImage(tag, KEY_EXPERIENCE_AFTER, KEY_EXPERIENCE_AFTER_DIGEST, transaction.experienceAfter());
        putImage(tag, KEY_INVENTORY_BEFORE, KEY_INVENTORY_BEFORE_DIGEST,
                transaction.inventoryBefore());
        putImage(tag, KEY_INVENTORY_AFTER, KEY_INVENTORY_AFTER_DIGEST, transaction.inventoryAfter());
        return tag;
    }

    static CompanionEnchantTransaction decode(CompoundTag tag, CompanionExperienceKey expectedKey) {
        if (tag == null || expectedKey == null || !exactKeys(tag, WAL_KEYS)
                || !tag.contains(KEY_SCHEMA, 3) || tag.getInt(KEY_SCHEMA) != CompanionEnchantTransaction.SCHEMA_VERSION
                || !tag.hasUUID(KEY_OWNER_UUID) || !expectedKey.ownerUuid().equals(tag.getUUID(KEY_OWNER_UUID))
                || !tag.contains(KEY_CHARACTER_ID, 8)
                || !expectedKey.characterId().equals(tag.getString(KEY_CHARACTER_ID))
                || !tag.hasUUID(KEY_STATE_GENERATION) || !tag.hasUUID(KEY_TRANSACTION_ID)
                || !tag.contains(KEY_PHASE, 8) || !tag.contains(KEY_CREATED_TICK, 4)) {
            throw new IllegalArgumentException("invalid transaction header");
        }
        CompanionEnchantTransaction.Identity identity = new CompanionEnchantTransaction.Identity(
                tag.getUUID(KEY_OWNER_UUID), tag.getString(KEY_CHARACTER_ID),
                tag.getUUID(KEY_STATE_GENERATION), tag.getUUID(KEY_TRANSACTION_ID));
        CompanionEnchantTransaction.Phase phase = CompanionEnchantTransaction.Phase.parse(
                tag.getString(KEY_PHASE));
        long createdTick = tag.getLong(KEY_CREATED_TICK);
        if (createdTick < 0L) {
            throw new IllegalArgumentException("invalid transaction tick");
        }
        CompanionEnchantTransaction.OfferProof offer = new CompanionEnchantTransaction.OfferProof(
                decodeDigest(tag, KEY_TOKEN_DIGEST), requiredString(tag, KEY_DIMENSION),
                requiredInt(tag, KEY_TABLE_X), requiredInt(tag, KEY_TABLE_Y), requiredInt(tag, KEY_TABLE_Z),
                requiredInt(tag, KEY_TARGET_SLOT), requiredInt(tag, KEY_EXPECTED_SEED),
                requiredInt(tag, KEY_ROW), requiredInt(tag, KEY_ROW_CHARGE),
                requiredInt(tag, KEY_DISPLAYED_COST), requiredLong(tag, KEY_RELOAD_GENERATION));
        CompanionEnchantTransaction.DeterministicProof proof = new CompanionEnchantTransaction.DeterministicProof(
                decodeDigest(tag, KEY_TARGET_STACK_DIGEST), decodeDigest(tag, KEY_POWER_DIGEST),
                decodeDigest(tag, KEY_CANDIDATE_DIGEST), decodeDigest(tag, KEY_HIDDEN_DIGEST));
        CompanionEnchantTransaction.Image experienceBefore = decodeImage(tag, KEY_EXPERIENCE_BEFORE,
                KEY_EXPERIENCE_BEFORE_DIGEST);
        CompanionEnchantTransaction.Image experienceAfter = decodeImage(tag, KEY_EXPERIENCE_AFTER,
                KEY_EXPERIENCE_AFTER_DIGEST);
        CompanionEnchantTransaction.Image inventoryBefore = decodeImage(tag, KEY_INVENTORY_BEFORE,
                KEY_INVENTORY_BEFORE_DIGEST);
        CompanionEnchantTransaction.Image inventoryAfter = decodeImage(tag, KEY_INVENTORY_AFTER,
                KEY_INVENTORY_AFTER_DIGEST);
        CompanionEnchantTransaction prepared = CompanionEnchantTransaction.prepared(identity,
                createdTick, offer, proof, experienceBefore, experienceAfter, inventoryBefore,
                inventoryAfter);
        return phase == CompanionEnchantTransaction.Phase.PREPARED ? prepared : prepared.withPhase(phase);
    }

    private static void putImage(CompoundTag tag, String imageKey, String digestKey,
            CompanionEnchantTransaction.Image image) {
        tag.putByteArray(imageKey, CompanionEnchantTransaction.lengthPrefixedBytes(image.bytes()));
        tag.putByteArray(digestKey, CompanionEnchantTransaction.lengthPrefixedDigest(image.digest()));
    }

    private static CompanionEnchantTransaction.Image decodeImage(CompoundTag tag, String imageKey,
            String digestKey) {
        if (!tag.contains(imageKey, 7) || !tag.contains(digestKey, 7)) {
            throw new IllegalArgumentException("missing transaction image");
        }
        byte[] image = CompanionEnchantTransaction.unpackLengthPrefixedBytes(tag.getByteArray(imageKey));
        byte[] digest = decodeDigest(tag, digestKey);
        return CompanionEnchantTransaction.Image.fromBytesAndDigest(image, digest);
    }

    /** Package-visible fault-fixture seam shared by the bounded WAL self-tests. */
    static boolean validateSerializedBytes(byte[] bytes, CompanionEnchantTransaction expected) {
        if (bytes == null || expected == null || bytes.length == 0 || bytes.length > MAX_WAL_BYTES) {
            return false;
        }
        try (DataInputStream input = new DataInputStream(
                new java.io.ByteArrayInputStream(bytes))) {
            CompoundTag tag = NbtIo.read(input);
            if (input.available() != 0) {
                return false;
            }
            return sameTransaction(decode(tag, expected.identity().key()), expected);
        } catch (Exception malformed) {
            return false;
        }
    }

    private static byte[] decodeDigest(CompoundTag tag, String key) {
        if (!tag.contains(key, 7)) {
            throw new IllegalArgumentException("missing transaction digest");
        }
        byte[] packed = CompanionEnchantTransaction.unpackLengthPrefixedBytes(tag.getByteArray(key));
        return CompanionEnchantTransaction.checkedDigest(packed, key);
    }

    private static String requiredString(CompoundTag tag, String key) {
        if (!tag.contains(key, 8)) {
            throw new IllegalArgumentException("missing transaction string");
        }
        return tag.getString(key);
    }

    private static int requiredInt(CompoundTag tag, String key) {
        if (!tag.contains(key, 3)) {
            throw new IllegalArgumentException("missing transaction integer");
        }
        return tag.getInt(key);
    }

    private static long requiredLong(CompoundTag tag, String key) {
        if (!tag.contains(key, 4)) {
            throw new IllegalArgumentException("missing transaction long");
        }
        return tag.getLong(key);
    }

    private static boolean exactKeys(CompoundTag tag, Set<String> allowed) {
        return allowed.containsAll(tag.getAllKeys()) && tag.getAllKeys().size() == allowed.size();
    }

    private static boolean sameIdentity(CompanionEnchantTransaction left,
            CompanionEnchantTransaction right) {
        return left != null && right != null && left.identity().equals(right.identity());
    }

    private static boolean sameTransaction(CompanionEnchantTransaction left,
            CompanionEnchantTransaction right) {
        return sameIdentity(left, right)
                && Arrays.equals(CompanionEnchantTransaction.encodeTag(encode(left)),
                        CompanionEnchantTransaction.encodeTag(encode(right)));
    }

    private static boolean samePayload(CompanionEnchantTransaction left,
            CompanionEnchantTransaction right) {
        if (!sameIdentity(left, right)) {
            return false;
        }
        CompoundTag leftTag = encode(left);
        CompoundTag rightTag = encode(right);
        leftTag.remove(KEY_PHASE);
        rightTag.remove(KEY_PHASE);
        return Arrays.equals(CompanionEnchantTransaction.encodeTag(leftTag),
                CompanionEnchantTransaction.encodeTag(rightTag));
    }

    private static boolean safeTargetForWrite(Path target) {
        return target != null && (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                || (!Files.isSymbolicLink(target)
                        && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)));
    }

    private static boolean safeParentForWrite(Path target) throws IOException {
        if (target == null || target.getParent() == null) {
            return false;
        }
        Path parent = target.getParent().toAbsolutePath().normalize();
        java.util.ArrayList<Path> missing = new java.util.ArrayList<>();
        Path cursor = parent;
        while (!Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
            missing.add(cursor);
            cursor = cursor.getParent();
            if (cursor == null) {
                return false;
            }
        }
        if (Files.isSymbolicLink(cursor) || !Files.isDirectory(cursor, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        for (int i = missing.size() - 1; i >= 0; i--) {
            Path next = missing.get(i);
            Files.createDirectory(next);
            if (Files.isSymbolicLink(next) || !Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
        }
        return !Files.isSymbolicLink(parent) && Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS);
    }

    private static void atomicCreate(Path target, CompanionEnchantTransaction transaction)
            throws IOException {
        atomicWrite(target, transaction, false);
    }

    private static void atomicReplace(Path target, CompanionEnchantTransaction transaction)
            throws IOException {
        atomicWrite(target, transaction, true);
    }

    private static void atomicWrite(Path target, CompanionEnchantTransaction transaction,
            boolean replace) throws IOException {
        if (!safeParentForWrite(target) || !safeTargetForWrite(target)) {
            throw new IOException("unsafe transaction path");
        }
        Objects.requireNonNull(transaction, "transaction");
        CompoundTag value = encode(transaction);
        Path temp = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID());
        try {
            try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(temp,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
                NbtIo.write(value.copy(), output);
            }
            if (!Files.isRegularFile(temp, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(temp)
                    || Files.size(temp) <= 0L || Files.size(temp) > MAX_WAL_BYTES) {
                throw new IOException("unsafe transaction temporary");
            }
            // Re-read the exact temporary bytes and enforce EOF, schema, identity, and every image
            // digest before the rename.  A successful NBT write alone is not durable authority.
            byte[] reread = Files.readAllBytes(temp);
            if (reread.length == 0 || reread.length > MAX_WAL_BYTES) {
                throw new IOException("transaction temporary size invalid");
            }
            if (!validateSerializedBytes(reread, transaction)) {
                throw new IOException("transaction temporary identity or digest mismatch");
            }
            if (replace) {
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temp, target);
                }
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
