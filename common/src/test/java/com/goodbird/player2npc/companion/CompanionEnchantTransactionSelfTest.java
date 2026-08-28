package com.goodbird.player2npc.companion;

import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

/** WAL schema, digest, path-safety, phase, and before/after classification fixtures. */
public final class CompanionEnchantTransactionSelfTest {
    private static final UUID OWNER = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID GENERATION = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final UUID TX = UUID.fromString("77777777-7777-7777-7777-777777777777");

    private CompanionEnchantTransactionSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        CompanionExperienceKey key = new CompanionExperienceKey(OWNER, "wal-test");
        CompanionEnchantTransaction transaction = transaction(key);
        Path root = Files.createTempDirectory("player2npc-enchant-wal-selftest-");
        try {
            roundTripAndPhasePromotion(root, key, transaction);
            committedCleanupFailurePreservesLeaf(root, key, transaction);
            malformedUnknownAndDigestLeavesPreserve(root, key, transaction);
            serializedTempValidationRejectsCorruption(transaction);
            classificationIsDeterministic(transaction);
            symlinkIsRejectedAndUntouched(root, key, transaction);
        } finally {
            deleteTree(root);
        }
        System.out.println("CompanionEnchantTransactionSelfTest passed");
    }

    private static CompanionEnchantTransaction transaction(CompanionExperienceKey key) {
        CompanionEnchantTransaction.ExperienceStateV2 before =
                new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                        6, Float.floatToRawIntBits(0.25F), 321, -4, GENERATION, 8L, null);
        CompanionEnchantTransaction.ExperienceStateV2 after = before.spend(2, 99, TX);
        CompanionEnchantTransaction.Image xpBefore =
                CompanionEnchantTransaction.Image.fromTag(before.toTag());
        CompanionEnchantTransaction.Image xpAfter =
                CompanionEnchantTransaction.Image.fromTag(after.toTag());
        CompoundTag inventoryBeforeTag = new CompoundTag();
        inventoryBeforeTag.putInt("StateSchemaVersion", 2);
        inventoryBeforeTag.putInt("SelectedItemSlot", 0);
        CompoundTag inventoryAfterTag = inventoryBeforeTag.copy();
        inventoryAfterTag.putInt("EnchantResultCount", 1);
        CompanionEnchantTransaction.OfferProof offer = new CompanionEnchantTransaction.OfferProof(
                CompanionEnchantTransaction.digest(new byte[] {1, 2, 3}), "minecraft:overworld",
                4, 64, -3, 0, before.enchantmentSeed(), 1, 2, 2, 17L);
        byte[] proofSeed = new byte[] {9, 8, 7};
        CompanionEnchantTransaction.DeterministicProof proof =
                new CompanionEnchantTransaction.DeterministicProof(
                        CompanionEnchantTransaction.digest(proofSeed),
                        CompanionEnchantTransaction.digest(new byte[] {4}),
                        CompanionEnchantTransaction.digest(new byte[] {5}),
                        CompanionEnchantTransaction.digest(new byte[] {6}));
        return CompanionEnchantTransaction.prepared(
                new CompanionEnchantTransaction.Identity(OWNER, key.characterId(), GENERATION, TX),
                42L, offer, proof, xpBefore, xpAfter,
                CompanionEnchantTransaction.Image.fromTag(inventoryBeforeTag),
                CompanionEnchantTransaction.Image.fromTag(inventoryAfterTag));
    }

    private static void roundTripAndPhasePromotion(Path root, CompanionExperienceKey key,
            CompanionEnchantTransaction transaction) throws Exception {
        check(CompanionEnchantTransactionStorage.promotePrepared(root, transaction).promoted(),
                "prepared WAL promotes");
        CompanionEnchantTransactionStorage.LoadResult loaded =
                CompanionEnchantTransactionStorage.read(root, key);
        check(loaded.status() == CompanionEnchantTransactionStorage.LoadStatus.READY,
                "prepared WAL decodes");
        check(loaded.transaction().phase() == CompanionEnchantTransaction.Phase.PREPARED,
                "initial phase is PREPARED");
        check(CompanionEnchantTransactionStorage.promotePrepared(root, transaction).promoted(),
                "repeated PREPARED promotion is idempotent");
        for (CompanionEnchantTransaction.Phase phase : new CompanionEnchantTransaction.Phase[] {
                CompanionEnchantTransaction.Phase.XP_PROMOTED,
                CompanionEnchantTransaction.Phase.INVENTORY_PROMOTED,
                CompanionEnchantTransaction.Phase.LIVE_APPLIED,
                CompanionEnchantTransaction.Phase.COMMITTED}) {
            check(CompanionEnchantTransactionStorage.advancePhase(root, transaction, phase).promoted(),
                    "phase promotion " + phase);
            check(CompanionEnchantTransactionStorage.read(root, key).transaction().phase() == phase,
                    "phase marker reread " + phase);
            check(CompanionEnchantTransactionStorage.advancePhase(root, transaction, phase).promoted(),
                    "repeated phase marker " + phase);
        }
        check(CompanionEnchantTransactionStorage.read(root, key).transaction().phase()
                == CompanionEnchantTransaction.Phase.COMMITTED, "committed receipt persists");
        check(CompanionEnchantTransactionStorage.promotePrepared(root, transaction).promoted(),
                "original PREPARED payload remains idempotent after receipt advancement");
        check(CompanionEnchantTransactionStorage.removeCommitted(root, transaction),
                "committed cleanup accepts original payload");
        check(CompanionEnchantTransactionStorage.read(root, key).status()
                == CompanionEnchantTransactionStorage.LoadStatus.ABSENT, "cleanup removes only WAL");
    }

    private static void committedCleanupFailurePreservesLeaf(Path root,
            CompanionExperienceKey key, CompanionEnchantTransaction transaction) throws Exception {
        Path isolatedRoot = Files.createTempDirectory(root, "cleanup-failure-");
        try {
            check(CompanionEnchantTransactionStorage.promotePrepared(isolatedRoot, transaction).promoted(),
                    "cleanup-failure WAL promotes");
            for (CompanionEnchantTransaction.Phase phase : new CompanionEnchantTransaction.Phase[] {
                    CompanionEnchantTransaction.Phase.XP_PROMOTED,
                    CompanionEnchantTransaction.Phase.INVENTORY_PROMOTED,
                    CompanionEnchantTransaction.Phase.LIVE_APPLIED,
                    CompanionEnchantTransaction.Phase.COMMITTED}) {
                check(CompanionEnchantTransactionStorage.advancePhase(
                                isolatedRoot, transaction, phase).promoted(),
                        "cleanup-failure marker " + phase);
            }
            Path committed = CompanionEnchantTransactionStorage.transactionFile(isolatedRoot, key);
            Path target = committed.resolveSibling("committed-target.dat");
            Files.move(committed, target);
            try {
                Files.createSymbolicLink(committed, target.getFileName());
                check(!CompanionEnchantTransactionStorage.removeCommitted(isolatedRoot, transaction),
                        "cleanup rejects symlink committed marker");
                check(Files.isSymbolicLink(committed) && Files.exists(target),
                        "cleanup fault preserves committed marker and target");
            } catch (UnsupportedOperationException | java.io.IOException unsupported) {
                // Windows may deny symlink creation; phase-marker and malformed preservation still run.
            } finally {
                Files.deleteIfExists(committed);
                Files.deleteIfExists(target);
            }
        } finally {
            deleteTree(isolatedRoot);
        }
    }

    private static void malformedUnknownAndDigestLeavesPreserve(Path root, CompanionExperienceKey key,
            CompanionEnchantTransaction transaction) throws Exception {
        Path file = CompanionEnchantTransactionStorage.transactionFile(root, key);
        Files.createDirectories(file.getParent());
        CompoundTag unknown = CompanionEnchantTransactionStorage.encode(transaction);
        unknown.putString("UnknownField", "not authority");
        writeRaw(file, unknown);
        byte[] unknownBytes = Files.readAllBytes(file);
        check(CompanionEnchantTransactionStorage.read(root, key).status()
                == CompanionEnchantTransactionStorage.LoadStatus.UNAVAILABLE,
                "unknown WAL field fails closed");
        check(Arrays.equals(unknownBytes, Files.readAllBytes(file)), "unknown WAL remains preserved");

        CompoundTag tampered = CompanionEnchantTransactionStorage.encode(transaction);
        byte[] digest = tampered.getByteArray(CompanionEnchantTransactionStorage.KEY_INVENTORY_BEFORE_DIGEST);
        digest[digest.length - 1] ^= 1;
        tampered.putByteArray(CompanionEnchantTransactionStorage.KEY_INVENTORY_BEFORE_DIGEST, digest);
        writeRaw(file, tampered);
        byte[] digestBytes = Files.readAllBytes(file);
        check(CompanionEnchantTransactionStorage.read(root, key).status()
                == CompanionEnchantTransactionStorage.LoadStatus.UNAVAILABLE,
                "image digest mismatch fails closed");
        check(Arrays.equals(digestBytes, Files.readAllBytes(file)), "digest fault remains preserved");

        Files.write(file, new byte[] {1, 2, 3, 4});
        byte[] malformedBytes = Files.readAllBytes(file);
        check(CompanionEnchantTransactionStorage.read(root, key).status()
                == CompanionEnchantTransactionStorage.LoadStatus.UNAVAILABLE,
                "malformed WAL fails closed");
        check(Arrays.equals(malformedBytes, Files.readAllBytes(file)), "malformed WAL remains preserved");
    }

    private static void classificationIsDeterministic(CompanionEnchantTransaction transaction) {
        byte[] before = transaction.inventoryBefore().bytes();
        byte[] after = transaction.inventoryAfter().bytes();
        check(CompanionEnchantTransactionStorage.classifyImage(before, transaction.inventoryBefore(),
                transaction.inventoryAfter()) == CompanionEnchantTransactionStorage.ImageClassification.BEFORE,
                "before image classification");
        check(CompanionEnchantTransactionStorage.classifyImage(after, transaction.inventoryBefore(),
                transaction.inventoryAfter()) == CompanionEnchantTransactionStorage.ImageClassification.AFTER,
                "after image classification");
        check(CompanionEnchantTransactionStorage.classifyImage(new byte[] {1, 2},
                transaction.inventoryBefore(), transaction.inventoryAfter())
                == CompanionEnchantTransactionStorage.ImageClassification.MALFORMED,
                "malformed image classification");
        CompoundTag neitherTag = new CompoundTag();
        neitherTag.putString("foreign", "image");
        check(CompanionEnchantTransactionStorage.classifyImage(
                CompanionEnchantTransaction.Image.fromTag(neitherTag).bytes(),
                transaction.inventoryBefore(), transaction.inventoryAfter())
                == CompanionEnchantTransactionStorage.ImageClassification.NEITHER,
                "neither image classification");
        check(CompanionEnchantTransactionStorage.classifyImage(null, transaction.inventoryBefore(),
                transaction.inventoryAfter()) == CompanionEnchantTransactionStorage.ImageClassification.ABSENT,
                "absent image classification");
    }

    private static void serializedTempValidationRejectsCorruption(
            CompanionEnchantTransaction transaction) {
        byte[] encoded = CompanionEnchantTransaction.encodeTag(
                CompanionEnchantTransactionStorage.encode(transaction));
        check(CompanionEnchantTransactionStorage.validateSerializedBytes(encoded, transaction),
                "reread temporary bytes validate schema, identity, and digests");
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        trailing[trailing.length - 1] = 1;
        check(!CompanionEnchantTransactionStorage.validateSerializedBytes(trailing, transaction),
                "temporary trailing bytes are rejected before rename");
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 1] ^= 1;
        check(!CompanionEnchantTransactionStorage.validateSerializedBytes(corrupted, transaction),
                "temporary byte corruption is rejected before rename");
    }

    private static void symlinkIsRejectedAndUntouched(Path root, CompanionExperienceKey key,
            CompanionEnchantTransaction transaction) throws Exception {
        Path file = CompanionEnchantTransactionStorage.transactionFile(root, key);
        Files.deleteIfExists(file);
        Path target = file.resolveSibling("wal-target.dat");
        writeRaw(target, CompanionEnchantTransactionStorage.encode(transaction));
        try {
            Files.createSymbolicLink(file, target.getFileName());
            byte[] before = Files.readAllBytes(target);
            check(!CompanionEnchantTransactionStorage.promotePrepared(root, transaction).promoted(),
                    "symlink WAL rejected");
            check(Files.isSymbolicLink(file) && Arrays.equals(before, Files.readAllBytes(target)),
                    "symlink and target remain untouched");
        } catch (UnsupportedOperationException | java.io.IOException unsupported) {
            // Windows environments may deny symlink creation; regular malformed preservation above
            // still covers the no-follow branch.
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(target);
        }
    }

    private static void writeRaw(Path file, CompoundTag tag) throws Exception {
        try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(file))) {
            NbtIo.write(tag, output);
        }
    }

    private static void deleteTree(Path root) throws Exception {
        if (root == null || !Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (java.io.IOException failure) {
                    throw new RuntimeException(failure);
                }
            });
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
