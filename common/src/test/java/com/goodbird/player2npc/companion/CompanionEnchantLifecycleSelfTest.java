package com.goodbird.player2npc.companion;

import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingCommitRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;

/** Fault, quarantine, XP-first ordering, retry, and repeated-recovery lifecycle fixtures. */
public final class CompanionEnchantLifecycleSelfTest {
    private static final UUID OWNER = UUID.fromString("88888888-8888-8888-8888-888888888888");
    private static final UUID GENERATION = UUID.fromString("99999999-9999-9999-9999-999999999999");

    private CompanionEnchantLifecycleSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        CompanionExperienceKey key = new CompanionExperienceKey(OWNER, "lifecycle-test");
        canonicalCommitIdentityMatchesPlayerEngine(key);
        transactionProofBindsSingleChargeResultSeed(key);
        successfulCommitAndRepeatedRecovery(key);
        coldLoadDurablePromotionStillUsesBothAfterImages(key);
        retryOwnsXpFirstAfterFault(key);
        retryOwnsInventoryAfterFault(key);
        neitherImageStaysQuarantined(key);
        opaqueMalformedDiscoveryStaysFenced(key);
        liveBoundaryRequiresBothAfterImages(key);
        coldLoadAfterImagesRequireExactDurableCopies(key);
        walOwnedDeathUsesVanillaNoTransferPolicy();
        deletionSequenceKeepsDirectoryFencedUntilBodyIsGone();
        gateBlocksEveryMutationDomain(key);
        deathUnloadDeleteDomainsRemainFenced(key);
        commitArmsBeforeFirstLeafWrite(key);
        recoveryHotPathIsCachedAndRetriesAreBounded(key);
        startupScanClassifiesAbsentOrphanAndUnavailableRoots();
        System.out.println("CompanionEnchantLifecycleSelfTest passed");
    }

    private static void canonicalCommitIdentityMatchesPlayerEngine(CompanionExperienceKey key) {
        String expected = "enchanting:minecraft:overworld:" + OWNER + ":lifecycle-test";
        check(expected.equals(CompanionEnchantingCommitRequest.formatCanonicalKey(
                        "minecraft:overworld", OWNER, "lifecycle-test")),
                "neutral API canonical enchanting identity changed");
        check(expected.equals(CompanionEnchantingStatePortImpl.canonicalString(Level.OVERWORLD, key)),
                "Player2NPC commit authority differs from PlayerEngine offer authority");
    }

    private static void successfulCommitAndRepeatedRecovery(CompanionExperienceKey key) throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-success-");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"));
            FakeAdapter adapter = new FakeAdapter(tx);
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            CompanionEnchantTransactionCoordinator.Result result = coordinator.commit(root, tx, adapter);
            check(result.status() == CompanionEnchantTransactionCoordinator.Status.COMMITTED,
                    "successful WAL flow commits");
            check(adapter.experiencePromotions == 1 && adapter.inventoryPromotions == 1,
                    "XP is promoted once before inventory");
            check(adapter.events.equals(java.util.List.of("xp", "inventory", "live")),
                    "promotion order is XP then inventory then live");
            check(!coordinator.recoveryGate().isQuarantined(key), "commit releases quarantine");
            int callbacks = adapter.experiencePromotions + adapter.inventoryPromotions;
            check(coordinator.recover(root, key, adapter).status()
                    == CompanionEnchantTransactionCoordinator.Status.COMMITTED,
                    "recovery after cleanup is idempotent");
            check(callbacks == adapter.experiencePromotions + adapter.inventoryPromotions,
                    "repeated recovery does not replay promotions");
        } finally {
            deleteTree(root);
        }
    }

    private static void transactionProofBindsSingleChargeResultSeed(CompanionExperienceKey key) {
        UUID txId = UUID.fromString("abababab-abab-abab-abab-abababababab");
        CompanionEnchantTransaction tx = transaction(key, txId);
        CompanionEnchantTransaction.ExperienceStateV2 before =
                CompanionEnchantTransaction.ExperienceStateV2.fromTag(
                        tx.experienceBefore().tag(), key);
        CompanionEnchantTransaction.ExperienceStateV2 after =
                CompanionEnchantTransaction.ExperienceStateV2.fromTag(
                        tx.experienceAfter().tag(), key);
        check(tx.offerProof().rowCharge() == 2,
                "transaction proof carries exactly one selected row charge");
        check(after.experienceLevel()
                        == before.experienceLevel() - tx.offerProof().rowCharge(),
                "XP after-image debits exactly the selected row charge");
        check(after.enchantmentSeed() == 99,
                "XP after-image carries the private prepared seed");
        CompoundTag expectedInventory = tx.inventoryAfter().tag();
        check(expectedInventory.getInt("Result") == 1,
                "inventory after-image carries one prepared result");
        check(CompanionEnchantTransaction.Image.fromBytes(tx.experienceAfter().bytes())
                        .matches(CompanionEnchantTransaction.Image.fromTag(tx.experienceAfter().tag()))
                        && CompanionEnchantTransaction.Image.fromBytes(tx.inventoryAfter().bytes())
                                .matches(CompanionEnchantTransaction.Image.fromTag(expectedInventory)),
                "XP and inventory after-images round-trip exactly");
    }

    /** A no-live-body recovery seam must still promote XP and inventory before LIVE_APPLIED. */
    private static void coldLoadDurablePromotionStillUsesBothAfterImages(
            CompanionExperienceKey key) throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-cold-");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "abababab-abab-abab-abab-abababababab"));
            FakeAdapter adapter = new FakeAdapter(tx);
            adapter.noLiveBody = true;
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            check(coordinator.commit(root, tx, adapter).status()
                            == CompanionEnchantTransactionCoordinator.Status.COMMITTED,
                    "cold-load durable recovery commits without a live body");
            check(adapter.events.equals(java.util.List.of("xp", "inventory", "live")),
                    "cold-load durable recovery orders XP, inventory, then live boundary");
            check(CompanionEnchantTransaction.Image.fromBytes(adapter.experience)
                            .matches(tx.experienceAfter()),
                    "cold-load durable recovery stores exact XP after-image");
            check(CompanionEnchantTransaction.Image.fromBytes(adapter.inventory)
                            .matches(tx.inventoryAfter()),
                    "cold-load durable recovery stores exact inventory after-image");
        } finally {
            deleteTree(root);
        }
    }

    private static void retryOwnsXpFirstAfterFault(CompanionExperienceKey key) throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-retry-");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"));
            FakeAdapter adapter = new FakeAdapter(tx);
            adapter.failExperience = true;
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            CompanionEnchantTransactionCoordinator.Result pending = coordinator.commit(root, tx, adapter);
            check(pending.status() == CompanionEnchantTransactionCoordinator.Status.RECOVERY_PENDING,
                    "post-PREPARED XP fault is pending");
            check(coordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.CONTROLLER_TICK),
                    "controller is quarantined after XP fault");
            check(adapter.inventoryPromotions == 0, "inventory waits for XP");
            adapter.failExperience = false;
            CompanionEnchantTransactionCoordinator.Result recovered = coordinator.recover(root, key, adapter);
            check(recovered.status() == CompanionEnchantTransactionCoordinator.Status.COMMITTED,
                    "same WAL retry rolls forward");
            check(adapter.experiencePromotions == 1 && adapter.inventoryPromotions == 1,
                    "retry performs one XP and one inventory promotion");
            check(!coordinator.recoveryGate().isQuarantined(key), "retry releases quarantine");
        } finally {
            deleteTree(root);
        }
    }

    private static void retryOwnsInventoryAfterFault(CompanionExperienceKey key) throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-inventory-retry-");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "bcbcbcbc-bcbc-bcbc-bcbc-bcbcbcbcbcbc"));
            FakeAdapter adapter = new FakeAdapter(tx);
            adapter.failInventory = true;
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            CompanionEnchantTransactionCoordinator.Result pending = coordinator.commit(root, tx, adapter);
            check(pending.status() == CompanionEnchantTransactionCoordinator.Status.RECOVERY_PENDING,
                    "post-XP inventory fault is pending");
            check(adapter.experiencePromotions == 1 && adapter.inventoryPromotions == 0,
                    "inventory fault occurs only after XP promotion");
            check(coordinator.blocked(key, CompanionEnchantRecoveryGate.Domain.ORDINARY_SAVE),
                    "inventory fault keeps ordinary save fenced");
            adapter.failInventory = false;
            CompanionEnchantTransactionCoordinator.Result recovered = coordinator.recover(root, key, adapter);
            check(recovered.status() == CompanionEnchantTransactionCoordinator.Status.COMMITTED,
                    "same WAL retry converges after inventory fault");
            check(adapter.experiencePromotions == 1 && adapter.inventoryPromotions == 1,
                    "inventory retry does not replay XP promotion");
        } finally {
            deleteTree(root);
        }
    }

    private static void neitherImageStaysQuarantined(CompanionExperienceKey key) throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-neither-");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "cccccccc-cccc-cccc-cccc-cccccccccccc"));
            FakeAdapter adapter = new FakeAdapter(tx);
            CompoundTag foreign = new CompoundTag();
            foreign.putString("foreign", "authority");
            adapter.experience = CompanionEnchantTransaction.Image.fromTag(foreign).bytes();
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            CompanionEnchantTransactionCoordinator.Result result = coordinator.commit(root, tx, adapter);
            check(result.status() == CompanionEnchantTransactionCoordinator.Status.UNAVAILABLE,
                    "neither-image state is unavailable");
            check(coordinator.recoveryGate().isQuarantined(key),
                    "neither-image state remains quarantined");
            check(Files.exists(CompanionEnchantTransactionStorage.transactionFile(root, key)),
                    "unavailable WAL is preserved");
        } finally {
            deleteTree(root);
        }
    }

    private static void gateBlocksEveryMutationDomain(CompanionExperienceKey key) {
        CompanionEnchantRecoveryGate gate = new CompanionEnchantRecoveryGate();
        UUID generation = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        UUID tx = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        check(!gate.admission(key, CompanionEnchantRecoveryGate.Domain.CONTROLLER_TICK).allowed(),
                "uninitialized recovery authority fails closed");
        check(gate.establishTrustedReady(key, generation), "trusted clean generation is established");
        check(gate.trustedReady(key, generation)
                        && gate.admission(key, CompanionEnchantRecoveryGate.Domain.CONTROLLER_TICK).allowed(),
                "exact trusted generation admits ordinary work");
        check(gate.arm(key, generation, tx), "gate arms");
        for (CompanionEnchantRecoveryGate.Domain domain : gate.blockedDomains()) {
            check(!gate.admission(key, domain).allowed(), "blocked domain " + domain);
        }
        check(gate.admission(key, CompanionEnchantRecoveryGate.Domain.RECOVERY).allowed(),
                "recovery owner remains admitted");
        check(!gate.admission(null, CompanionEnchantRecoveryGate.Domain.RECOVERY).allowed(),
                "unknown identity fails closed");
        check(!gate.release(key, generation, tx, false), "gate does not release before reconciliation");
        check(gate.release(key, generation, tx, true), "gate releases after reconciliation");
        check(gate.admission(key, CompanionEnchantRecoveryGate.Domain.CONTROLLER_TICK).allowed(),
                "controller reopens after release");
    }

    private static void commitArmsBeforeFirstLeafWrite(CompanionExperienceKey key) throws Exception {
        Path invalidWorldRoot = Files.createTempFile("player2npc-enchant-invalid-root-", ".tmp");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "edededed-eded-eded-eded-edededededed"));
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            CompanionEnchantTransactionCoordinator.Result result = coordinator.commit(
                    invalidWorldRoot, tx, new FakeAdapter(tx));
            check(result.status() == CompanionEnchantTransactionCoordinator.Status.PREPARE_REJECTED,
                    "invalid leaf destination rejects preparation");
            check(coordinator.recoveryGate().isQuarantined(key),
                    "quarantine is armed before the first fallible leaf-producing write");
        } finally {
            Files.deleteIfExists(invalidWorldRoot);
        }
    }

    private static void recoveryHotPathIsCachedAndRetriesAreBounded(
            CompanionExperienceKey key) {
        AtomicLong tick = new AtomicLong();
        int[] writes = {0};
        CompanionExperienceService service = new CompanionExperienceService(
                null,
                (ignoredKey, ignoredTotal) -> writes[0]++,
                tick::get,
                (victim, level, killer) -> 0,
                (victim, original) -> original);
        service.seedReadyStateForTest(key, 30);
        for (int i = 0; i < 3_000; i++) {
            check(!CompanionEnchantingStatePortImpl.recoveryQuarantined(service, key),
                    "trusted real-port hot reads remain admitted");
            check(CompanionEnchantingStatePortImpl.snapshotFromCache(service, key).availability()
                            == com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingSnapshot
                                    .Availability.AVAILABLE,
                    "real snapshot projection stays on the trusted cache");
        }
        check(writes[0] == 0 && service.pendingEnchantingRecoveryCountForTest() == 0,
                "trusted hot reads perform no persistence or recovery scheduling");

        CompanionExperienceKey pending = new CompanionExperienceKey(OWNER, "retry-test");
        for (int i = 0; i < 1_000; i++) {
            service.requestEnchantingRecovery(pending);
        }
        check(service.pendingEnchantingRecoveryCountForTest() == 1
                        && service.dueEnchantingRecoveries().equals(java.util.List.of(pending)),
                "unknown hot reads deduplicate to one due key");
        service.noteEnchantingRecovery(pending, false);
        check(service.nextEnchantingRecoveryTickForTest(pending) == 20L,
                "first recovery failure backs off for twenty ticks");
        for (int i = 0; i < 1_000; i++) {
            service.requestEnchantingRecovery(pending);
        }
        tick.set(19L);
        check(service.dueEnchantingRecoveries().isEmpty(),
                "repeated hot reads cannot pull a failed retry forward");
        tick.set(20L);
        check(service.dueEnchantingRecoveries().equals(java.util.List.of(pending)),
                "failed recovery becomes due only at its bounded deadline");
        service.noteEnchantingRecovery(pending, true);
        check(service.pendingEnchantingRecoveryCountForTest() == 0,
                "successful recovery clears the retry key");

        java.util.List<CompanionExperienceKey> capped = new java.util.ArrayList<>();
        for (int i = 0; i < 17; i++) {
            CompanionExperienceKey cappedKey = new CompanionExperienceKey(OWNER, "retry-cap-" + i);
            capped.add(cappedKey);
            service.requestEnchantingRecovery(cappedKey);
        }
        java.util.List<CompanionExperienceKey> firstBatch = service.dueEnchantingRecoveries();
        check(firstBatch.size() == CompanionExperienceService.RECOVERY_RETRY_LIMIT_PER_TICK,
                "one server tick processes only the bounded recovery-key cap");
        firstBatch.forEach(cappedKey -> service.noteEnchantingRecovery(cappedKey, true));
        check(service.dueEnchantingRecoveries().size() == 1,
                "keys beyond the cap remain queued for the next tick");
        service.noteEnchantingRecovery(capped.get(16), true);

        check(service.initialRecoveryScanDue(), "new server service requests one startup scan");
        service.noteInitialRecoveryScan(false);
        tick.set(39L);
        check(!service.initialRecoveryScanDue(),
                "failed startup scan waits for its bounded retry deadline");
        tick.set(40L);
        check(service.initialRecoveryScanDue(),
                "failed startup scan becomes due after backoff");
        service.noteInitialRecoveryScan(true);
        check(!service.initialRecoveryScanDue(), "successful startup scan never repeats per tick");
    }

    private static void startupScanClassifiesAbsentOrphanAndUnavailableRoots() throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-scan-");
        try {
            CompanionExperienceRegistry.TransactionScan absent =
                    CompanionExperienceRegistry.enumerateTransactionKeys(root.resolve("absent"), null);
            check(absent.complete() && absent.keys().isEmpty(),
                    "positively absent owners root completes the startup scan");

            Path invalidRoot = root.resolve("owners-file");
            Files.write(invalidRoot, new byte[] {1});
            CompanionExperienceRegistry.TransactionScan unavailable =
                    CompanionExperienceRegistry.enumerateTransactionKeys(invalidRoot, null);
            check(!unavailable.complete(),
                    "non-directory/indeterminate owners root remains retryable");

            Path owners = root.resolve("owners");
            Path character = owners.resolve(OWNER.toString()).resolve("scan-orphan");
            Files.createDirectories(character);
            Files.write(character.resolve(OwnerCharacterStoragePaths.ENCHANT_TRANSACTION_FILE_NAME),
                    new byte[] {7});
            CompanionExperienceRegistry.TransactionScan orphan =
                    CompanionExperienceRegistry.enumerateTransactionKeys(owners, null);
            check(orphan.complete() && orphan.keys().equals(java.util.List.of(
                            new CompanionExperienceKey(OWNER, "scan-orphan"))),
                    "startup scan discovers an orphan WAL key without parsing its bytes");
        } finally {
            deleteTree(root);
        }
    }

    /** Production lifecycle boundaries must remain fenced until the exact WAL terminal release. */
    private static void deathUnloadDeleteDomainsRemainFenced(CompanionExperienceKey key) {
        CompanionEnchantRecoveryGate gate = new CompanionEnchantRecoveryGate();
        UUID generation = UUID.fromString("abababab-abab-abab-abab-abababababab");
        UUID tx = UUID.fromString("cdcdcdcd-cdcd-cdcd-cdcd-cdcdcdcdcdcd");
        check(gate.armOpaque(key), "lifecycle fixture arms opaque discovery fence");
        for (CompanionEnchantRecoveryGate.Domain domain : new CompanionEnchantRecoveryGate.Domain[] {
                CompanionEnchantRecoveryGate.Domain.DEATH,
                CompanionEnchantRecoveryGate.Domain.UNLOAD,
                CompanionEnchantRecoveryGate.Domain.DELETE_FINALIZATION,
                CompanionEnchantRecoveryGate.Domain.ORDINARY_SAVE,
                CompanionEnchantRecoveryGate.Domain.XP_REWARD }) {
            check(!gate.admission(key, domain).allowed(), "opaque fence blocks lifecycle domain " + domain);
        }
        check(gate.arm(key, generation, tx), "opaque lifecycle fence upgrades only after parse");
        check(!gate.admission(key, CompanionEnchantRecoveryGate.Domain.DEATH).allowed(),
                "parsed fence still blocks death before terminal release");
        check(!gate.release(key, generation, tx, false),
                "death/unload fence rejects premature release");
        check(gate.release(key, generation, tx, true),
                "death/unload fence releases only after after-images reconcile");
    }

    private static void opaqueMalformedDiscoveryStaysFenced(CompanionExperienceKey key)
            throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-opaque-");
        try {
            Path file = CompanionEnchantTransactionStorage.transactionFile(root, key);
            Files.createDirectories(file.getParent());
            Files.write(file, new byte[] {7, 7, 7});
            CompanionEnchantTransactionCoordinator coordinator =
                    new CompanionEnchantTransactionCoordinator();
            CompanionEnchantTransactionCoordinator.Result result = coordinator.recover(
                    root, key, new FakeAdapter(transaction(key,
                            UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff"))));
            check(result.status() == CompanionEnchantTransactionCoordinator.Status.UNAVAILABLE,
                    "malformed discovery is unavailable");
            check(coordinator.recoveryGate().isQuarantined(key),
                    "opaque malformed discovery arms quarantine before parse");
            check(!coordinator.recoveryGate().admission(
                    key, CompanionEnchantRecoveryGate.Domain.ORDINARY_SAVE).allowed(),
                    "malformed discovery blocks ordinary saves");
            check(Files.exists(file), "malformed journal remains preserved");
        } finally {
            deleteTree(root);
        }
    }

    private static void liveBoundaryRequiresBothAfterImages(CompanionExperienceKey key)
            throws Exception {
        Path root = Files.createTempDirectory("player2npc-enchant-life-live-");
        try {
            CompanionEnchantTransaction tx = transaction(key, UUID.fromString(
                    "12121212-1212-1212-1212-121212121212"));
            FakeAdapter adapter = new FakeAdapter(tx);
            adapter.failLive = true;
            CompanionEnchantTransactionCoordinator coordinator = readyCoordinator(tx);
            CompanionEnchantTransactionCoordinator.Result pending = coordinator.commit(root, tx, adapter);
            check(pending.status() == CompanionEnchantTransactionCoordinator.Status.RECOVERY_PENDING,
                    "live application fault leaves recovery pending");
            check(coordinator.recoveryGate().isQuarantined(key),
                    "live application fault keeps quarantine armed");
            adapter.failLive = false;
            check(coordinator.recover(root, key, adapter).status()
                    == CompanionEnchantTransactionCoordinator.Status.COMMITTED,
                    "live retry applies both after-images before cleanup");
        } finally {
            deleteTree(root);
        }
    }

    /** The no-body recovery seam accepts only exact durable XP/inventory after-images. */
    private static void coldLoadAfterImagesRequireExactDurableCopies(CompanionExperienceKey key) {
        CompoundTag expected = new CompoundTag();
        expected.putInt("StateSchemaVersion", 2);
        expected.putString("OwnerUuid", key.ownerUuid().toString());
        expected.putString("CharacterId", key.characterId());
        expected.putInt("Result", 1);
        CompoundTag foreign = expected.copy();
        foreign.putInt("Result", 2);
        check(CompanionExperienceRegistry.afterImageMatches(
                        CompanionEnchantTransactionCoordinator.ImageRead.ready(
                                CompanionEnchantTransaction.Image.fromTag(expected).bytes()),
                        expected),
                "cold-load reconciliation accepts exact durable after-image");
        check(!CompanionExperienceRegistry.afterImageMatches(
                        CompanionEnchantTransactionCoordinator.ImageRead.ready(
                                CompanionEnchantTransaction.Image.fromTag(foreign).bytes()),
                        expected),
                "cold-load reconciliation rejects foreign durable after-image");
        check(!CompanionExperienceRegistry.afterImageMatches(
                        CompanionEnchantTransactionCoordinator.ImageRead.ready(new byte[] {4, 5}),
                        expected),
                "cold-load reconciliation rejects malformed durable after-image");
    }

    private static void walOwnedDeathUsesVanillaNoTransferPolicy() {
        check(AutomatoneEntity.enchantingDeathPolicy(true, false, false)
                        == AutomatoneEntity.EnchantingDeathPolicy.NORMAL_RECONCILIATION,
                "recovered death uses normal reconciliation");
        check(AutomatoneEntity.enchantingDeathPolicy(false, false, false)
                        == AutomatoneEntity.EnchantingDeathPolicy.WAL_OWNED_VANILLA_DEATH,
                "pending death uses one vanilla no-transfer path");
        check(AutomatoneEntity.enchantingDeathPolicy(false, true, false)
                        == AutomatoneEntity.EnchantingDeathPolicy.ALREADY_FINALIZED,
                "WAL-owned death policy is once-only");
        check(AutomatoneEntity.enchantingDeathPolicy(false, false, true)
                        == AutomatoneEntity.EnchantingDeathPolicy.IN_PROGRESS,
                "reentrant death is ignored while vanilla death is in progress");
        check(AutomatoneEntity.vanillaDeathAccepted(false, true),
                "accepted LivingDeathEvent marks vanilla death");
        check(!AutomatoneEntity.vanillaDeathAccepted(false, false)
                        && !AutomatoneEntity.vanillaDeathAccepted(true, true),
                "canceled or already-dead vanilla death remains retryable");
        check(!AutomatoneEntity.canceledDeathNeedsVanillaRemoval(false, 1.0F)
                        && AutomatoneEntity.canceledDeathNeedsVanillaRemoval(false, 0.0F)
                        && !AutomatoneEntity.canceledDeathNeedsVanillaRemoval(true, 0.0F),
                "canceled healed death stays recoverable while canceled zero-health death reaches KILLED removal");
        check(AutomatoneEntity.enchantingRemovalPolicy(true, false, false)
                        == AutomatoneEntity.EnchantingRemovalPolicy.WAL_OWNED_PENDING
                        && AutomatoneEntity.enchantingRemovalPolicy(true, false, true)
                        == AutomatoneEntity.EnchantingRemovalPolicy.IN_PROGRESS
                        && AutomatoneEntity.enchantingRemovalPolicy(false, true, false)
                        == AutomatoneEntity.EnchantingRemovalPolicy.ALREADY_FINALIZED,
                "WAL-owned KILLED removal is terminal exactly once and reentrant-safe");
        check(AutomatoneEntity.terminalRemovalMayPersist(true, false),
                "ordinary terminal removal may persist only when recovery is open");
        check(!AutomatoneEntity.terminalRemovalMayPersist(true, true),
                "WAL-owned terminal removal never overwrites canonical inventory");
        check(CharacterStorageOperations.deleteMayDiscard(true, true, false),
                "delete side effects require exact identity and converged recovery");
        check(!CharacterStorageOperations.deleteMayDiscard(false, true, false)
                        && !CharacterStorageOperations.deleteMayDiscard(true, false, false)
                        && !CharacterStorageOperations.deleteMayDiscard(true, true, true),
                "delete side effects stay fenced for identity, recovery, or finalization faults");
        check(!CompanionManager.replacementAdmissionAllowedAfterRecovery(false)
                        && CompanionManager.replacementAdmissionAllowedAfterRecovery(true),
                "replacement admission remains fenced until no-body WAL recovery converges");
        CompoundTag durableAfterImage = new CompoundTag();
        durableAfterImage.putInt("StateSchemaVersion", 2);
        durableAfterImage.putString("InventoryMarker", "wal-after-image");
        check(PersistentDataManager.exactDurableAfterImage(
                        durableAfterImage, durableAfterImage.copy()),
                "replacement restore accepts the exact durable inventory after-image");
        CompoundTag staleImage = durableAfterImage.copy();
        staleImage.putString("InventoryMarker", "stale-before-image");
        check(!PersistentDataManager.exactDurableAfterImage(
                        staleImage, durableAfterImage),
                "replacement restore rejects a stale inventory image");
    }

    private static void deletionSequenceKeepsDirectoryFencedUntilBodyIsGone() {
        // The first recovery attempt is transiently unavailable: no discard and no directory delete
        // may be admitted. A later retry is allowed only after discard and exact re-enumeration prove
        // that the canonical body is gone. The same policy is used by single and owner-wide paths.
        check(!CharacterStorageOperations.deleteMayDiscard(
                        true, false, false, false, false),
                "transient recovery failure keeps canonical directory fenced");
        check(!CharacterStorageOperations.deleteMayDiscard(
                        true, true, false, true, false),
                "surviving canonical body keeps directory fenced after discard attempt");
        check(!CharacterStorageOperations.deleteMayDiscard(
                        false, true, false, true, true),
                "owner-wide preflight refuses storage deletion when an exact body is not proven");
        check(CharacterStorageOperations.deleteMayDiscard(
                        true, true, false, true, true),
                "retry success admits directory delete only after body disappearance");
        check(!CharacterStorageOperations.deleteMayDiscard(
                        true, true, true, true, true),
                "delete-finalization gate keeps owner-wide cleanup fenced");
    }

    private static CompanionEnchantTransactionCoordinator readyCoordinator(
            CompanionEnchantTransaction transaction) {
        CompanionEnchantTransactionCoordinator coordinator =
                new CompanionEnchantTransactionCoordinator();
        check(coordinator.recoveryGate().establishTrustedReady(
                        transaction.identity().key(), transaction.identity().stateGeneration()),
                "fixture establishes trusted clean state before commit");
        return coordinator;
    }

    private static CompanionEnchantTransaction transaction(CompanionExperienceKey key, UUID txId) {
        CompanionEnchantTransaction.ExperienceStateV2 before =
                new CompanionEnchantTransaction.ExperienceStateV2(key.ownerUuid(), key.characterId(),
                        6, Float.floatToRawIntBits(0.25F), 321, 4, GENERATION, 8L, null);
        CompanionEnchantTransaction.ExperienceStateV2 after = before.spend(2, 99, txId);
        CompoundTag inventoryBefore = new CompoundTag();
        inventoryBefore.putInt("StateSchemaVersion", 2);
        CompoundTag inventoryAfter = inventoryBefore.copy();
        inventoryAfter.putInt("Result", 1);
        CompanionEnchantTransaction.OfferProof offer = new CompanionEnchantTransaction.OfferProof(
                CompanionEnchantTransaction.digest(new byte[] {1}), "minecraft:overworld", 1, 2, 3,
                0, 4, 1, 2, 2, 1L);
        CompanionEnchantTransaction.DeterministicProof proof =
                new CompanionEnchantTransaction.DeterministicProof(
                        CompanionEnchantTransaction.digest(new byte[] {2}),
                        CompanionEnchantTransaction.digest(new byte[] {3}),
                        CompanionEnchantTransaction.digest(new byte[] {4}),
                        CompanionEnchantTransaction.digest(new byte[] {5}));
        return CompanionEnchantTransaction.prepared(
                new CompanionEnchantTransaction.Identity(OWNER, key.characterId(), GENERATION, txId),
                1L, offer, proof, CompanionEnchantTransaction.Image.fromTag(before.toTag()),
                CompanionEnchantTransaction.Image.fromTag(after.toTag()),
                CompanionEnchantTransaction.Image.fromTag(inventoryBefore),
                CompanionEnchantTransaction.Image.fromTag(inventoryAfter));
    }

    private static final class FakeAdapter implements CompanionEnchantTransactionCoordinator.RecoveryAdapter {
        private byte[] experience;
        private byte[] inventory;
        private final CompanionEnchantTransaction tx;
        private boolean failExperience;
        private boolean failInventory;
        private boolean failLive;
        private boolean noLiveBody;
        private int experiencePromotions;
        private int inventoryPromotions;
        private final java.util.List<String> events = new java.util.ArrayList<>();

        private FakeAdapter(CompanionEnchantTransaction tx) {
            this.tx = tx;
            experience = tx.experienceBefore().bytes();
            inventory = tx.inventoryBefore().bytes();
        }

        @Override
        public CompanionEnchantTransactionCoordinator.ImageRead readExperience() {
            return CompanionEnchantTransactionCoordinator.ImageRead.ready(experience);
        }

        @Override
        public CompanionEnchantTransactionCoordinator.ImageRead readInventory() {
            return CompanionEnchantTransactionCoordinator.ImageRead.ready(inventory);
        }

        @Override
        public boolean promoteExperience(CompoundTag absoluteAfterImage) {
            events.add("xp");
            if (failExperience) {
                return false;
            }
            experiencePromotions++;
            experience = CompanionEnchantTransaction.Image.fromTag(absoluteAfterImage).bytes();
            return true;
        }

        @Override
        public boolean promoteInventory(CompoundTag absoluteAfterImage) {
            events.add("inventory");
            if (failInventory) {
                return false;
            }
            inventoryPromotions++;
            inventory = CompanionEnchantTransaction.Image.fromTag(absoluteAfterImage).bytes();
            return true;
        }

        @Override
        public boolean reconcileLive(CompoundTag absoluteExperienceAfter,
                CompoundTag absoluteInventoryAfter) {
            events.add("live");
            if (failLive) {
                return false;
            }
            if (!noLiveBody) {
                return true;
            }
            return CompanionEnchantTransaction.Image.fromBytes(experience)
                            .matches(CompanionEnchantTransaction.Image.fromTag(absoluteExperienceAfter))
                    && CompanionEnchantTransaction.Image.fromBytes(inventory)
                            .matches(CompanionEnchantTransaction.Image.fromTag(absoluteInventoryAfter));
        }
    }

    private static void deleteTree(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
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
