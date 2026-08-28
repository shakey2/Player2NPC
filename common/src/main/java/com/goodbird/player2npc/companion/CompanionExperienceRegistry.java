package com.goodbird.player2npc.companion;

import java.util.IdentityHashMap;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.nio.file.DirectoryStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingSnapshot;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Static per-server lookup used by entity, lifecycle, deletion, and GUI integration seams. */
public final class CompanionExperienceRegistry {
    private static final Map<MinecraftServer, CompanionExperienceService> SERVICES = new IdentityHashMap<>();

    record TransactionScan(List<CompanionExperienceKey> keys, boolean complete) {
    }

    private enum ScanPathKind {
        ABSENT,
        DIRECTORY,
        OTHER,
        UNAVAILABLE
    }

    private CompanionExperienceRegistry() {
    }

    public static synchronized CompanionExperienceService service(MinecraftServer server) {
        // SERVER_STOPPING can arrive after Minecraft marks the server stopped. Reuse the
        // existing service for that final drain, but never create a new service after stop.
        CompanionExperienceService existing = server == null ? null : SERVICES.get(server);
        if (existing != null) {
            return existing;
        }
        if (server == null || server.isStopped()) {
            return null;
        }
        return SERVICES.computeIfAbsent(server, CompanionExperienceService::new);
    }

    public static boolean enqueue(
            AutomatoneEntity killer,
            net.minecraft.world.entity.Mob victim,
            net.minecraft.world.damagesource.DamageSource source,
            CompanionExperienceKey key) {
        MinecraftServer server = killer == null || killer.level() == null
                ? null : killer.level().getServer();
        CompanionExperienceService service = service(server);
        return service != null && service.enqueue(killer, victim, source, key);
    }

    public static CompanionExperienceService.ExperienceView view(
            MinecraftServer server, UUID ownerUuid, String characterId) {
        CompanionExperienceKey key = CompanionExperienceKey.tryCreate(ownerUuid, characterId).orElse(null);
        CompanionExperienceService service = service(server);
        return service == null
                ? new CompanionExperienceService.ExperienceView("unavailable", 0, 0)
                : service.view(key);
    }

    public static void ownerJoin(ServerPlayer player) {
        if (player != null) {
            CompanionExperienceService service = service(player.getServer());
            if (service != null) {
                service.onOwnerJoin(player.getUUID());
            }
        }
    }

    public static void ownerQuit(ServerPlayer player) {
        if (player != null) {
            CompanionExperienceService service = service(player.getServer());
            if (service != null) {
                service.onOwnerQuit(player);
            }
        }
    }

    /** First lifecycle step: close only this owner's intake before WAL recovery/body capture. */
    public static void beginOwnerQuit(ServerPlayer player) {
        if (player != null) {
            CompanionExperienceService service = service(player.getServer());
            if (service != null) {
                service.closeOwnerIntake(player.getUUID());
            }
        }
    }

    public static void serverPost(MinecraftServer server) {
        CompanionExperienceService service = service(server);
        if (service != null) {
            if (service.initialRecoveryScanDue()) {
                service.noteInitialRecoveryScan(recoverPendingTransactions(server, null));
            }
            for (CompanionExperienceKey key : service.dueEnchantingRecoveries()) {
                recoverBeforeBodyAdmission(server, key.ownerUuid(), key.characterId());
            }
            service.tick();
        }
    }

    public static void serverStopping(MinecraftServer server) {
        CompanionExperienceService service = service(server);
        if (service != null) {
            service.stop();
        }
    }

    /** First server-stop step: close global intake before recovery and body capture. */
    public static void beginServerStopping(MinecraftServer server) {
        CompanionExperienceService service = service(server);
        if (service != null) {
            service.beginServerStop();
        }
    }

    public static void serverStopped(MinecraftServer server) {
        if (server == null) {
            return;
        }
        synchronized (CompanionExperienceRegistry.class) {
            CompanionExperienceService service = SERVICES.get(server);
            if (service != null && service.clear()) {
                SERVICES.remove(server);
            }
        }
    }

    public static void beginCharacterDelete(MinecraftServer server, UUID ownerUuid, String characterId) {
        CompanionExperienceService service = service(server);
        CompanionExperienceKey.tryCreate(ownerUuid, characterId).ifPresent(key -> {
            if (service != null) {
                service.beginCharacterDelete(key);
            }
        });
    }

    public static void finishCharacterDelete(MinecraftServer server, UUID ownerUuid, String characterId) {
        CompanionExperienceService service = service(server);
        CompanionExperienceKey.tryCreate(ownerUuid, characterId).ifPresent(key -> {
            if (service != null) {
                service.finishCharacterDelete(key);
            }
        });
    }

    public static void abortCharacterDelete(MinecraftServer server, UUID ownerUuid, String characterId) {
        CompanionExperienceService service = service(server);
        CompanionExperienceKey.tryCreate(ownerUuid, characterId).ifPresent(key -> {
            if (service != null) {
                service.abortCharacterDelete(key);
            }
        });
    }

    public static Set<CompanionExperienceKey> beginOwnerDelete(
            MinecraftServer server, UUID ownerUuid, Collection<String> durableCharacterIds) {
        CompanionExperienceService service = service(server);
        return service == null
                ? null
                : service.beginOwnerDelete(ownerUuid, durableCharacterIds);
    }

    /** Recovery-before-admission probe for an exact loaded body, including the cold-load map gap. */
    public static CompanionEnchantingSnapshot recoverPending(AutomatoneEntity entity) {
        if (entity == null) {
            return CompanionEnchantingSnapshot.unavailable();
        }
        try {
            CompanionExperienceKey key = CompanionManager.canonicalExperienceKeyFor(entity);
            MinecraftServer server = entity.level().getServer();
            if (key == null || server == null
                    || !recoverBeforeBodyAdmission(server, key.ownerUuid(), key.characterId())) {
                return new CompanionEnchantingSnapshot(
                        CompanionEnchantingSnapshot.Availability.RECOVERY_PENDING, null, 0L, 0, 0);
            }
            return entity.enchantingStatePort().snapshot();
        } catch (RuntimeException failure) {
            return new CompanionEnchantingSnapshot(
                    CompanionEnchantingSnapshot.Availability.RECOVERY_PENDING, null, 0L, 0, 0);
        }
    }

    public static boolean isRecoveryBlocked(AutomatoneEntity entity,
            CompanionEnchantRecoveryGate.Domain domain) {
        if (entity == null || entity.level().getServer() == null) {
            return true;
        }
        CompanionExperienceKey key = CompanionManager.canonicalExperienceKeyFor(entity);
        CompanionExperienceService service = service(entity.level().getServer());
        if (key == null || service == null) {
            return true;
        }
        boolean blocked = service.transactionCoordinator().blocked(key, domain);
        if (blocked) {
            service.requestEnchantingRecovery(key);
        }
        return blocked;
    }

    /** Rolls a durable journal forward before a new body/controller is admitted. */
    public static boolean recoverBeforeBodyAdmission(MinecraftServer server,
            UUID ownerUuid, String characterId) {
        CompanionExperienceKey key = CompanionExperienceKey.tryCreate(ownerUuid, characterId).orElse(null);
        CompanionExperienceService service = service(server);
        if (key == null || service == null || server == null || !server.isSameThread()) {
            return false;
        }
        Path root = server.getWorldPath(LevelResource.ROOT);
        AutomatoneEntity loadedBody = CompanionManager.findLoadedCanonicalBody(server, key);
        if (loadedBody != null) {
            loadedBody.quiesceForEnchantingRecovery();
        }
        CompanionEnchantTransactionCoordinator.Result result = service.transactionCoordinator().recover(
                root, key, new CompanionEnchantTransactionCoordinator.RecoveryAdapter() {
                    @Override
                    public CompanionEnchantTransactionCoordinator.ImageRead readExperience() {
                        return CompanionExperienceStorage.readCanonicalExperienceImage(root, key);
                    }

                    @Override
                    public CompanionEnchantTransactionCoordinator.ImageRead readInventory() {
                        return PersistentDataManager.readCanonicalInventoryImage(root, key);
                    }

                    @Override
                    public boolean promoteExperience(CompoundTag afterImage) {
                        return CompanionExperienceStorage.promoteCanonicalExperienceImage(root, key, afterImage);
                    }

                    @Override
                    public boolean promoteInventory(CompoundTag afterImage) {
                        return PersistentDataManager.promoteCanonicalInventoryImage(root, key, afterImage);
                    }

                    @Override
                    public boolean reconcileLive(CompoundTag experienceAfter, CompoundTag inventoryAfter) {
                        // Both after-images must converge on the exact loaded canonical body before
                        // LIVE_APPLIED. A duplicate exact body remains fenced. With no exact body loaded,
                        // the already-promoted absolute images are re-read and accepted as the durable
                        // cold-load authority; the later body admission restores that exact inventory.
                        if (loadedBody == null) {
                            if (CompanionManager.loadedCanonicalBodyCount(server, key) != 0) {
                                return false;
                            }
                            try {
                                CompanionEnchantTransactionCoordinator.ImageRead experienceRead =
                                        CompanionExperienceStorage.readCanonicalExperienceImage(root, key);
                                CompanionEnchantTransactionCoordinator.ImageRead inventoryRead =
                                        PersistentDataManager.readCanonicalInventoryImage(root, key);
                                if (!afterImageMatches(experienceRead, experienceAfter)
                                        || !afterImageMatches(inventoryRead, inventoryAfter)) {
                                    return false;
                                }
                                service.installCommittedExperience(key,
                                        CompanionEnchantTransaction.ExperienceStateV2.fromTag(
                                                experienceAfter, key));
                                return true;
                            } catch (RuntimeException noBodyReadFailure) {
                                return false;
                            }
                        }
                        if (!CompanionManager.matchesCanonicalIdentity(loadedBody, key)
                                || !PersistentDataManager.reconcileCanonicalInventoryLive(
                                         loadedBody, inventoryAfter)) {
                            return false;
                        }
                        try {
                            service.installCommittedExperience(key,
                                    CompanionEnchantTransaction.ExperienceStateV2.fromTag(
                                            experienceAfter, key));
                            loadedBody.releaseEnchantingRecoveryQuiescence();
                            return true;
                        } catch (RuntimeException invalidAfter) {
                            return false;
                        }
                    }
                });
        if (result.status() != CompanionEnchantTransactionCoordinator.Status.COMMITTED
                && result.status() != CompanionEnchantTransactionCoordinator.Status.NO_TRANSACTION) {
            service.noteEnchantingRecovery(key, false);
            return false;
        }
        CompanionExperienceState state = service.stateForRecovery(key, true);
        CompanionEnchantTransaction.ExperienceStateV2 image = state.experienceState();
        if (state.availability() != CompanionExperienceState.Availability.READY || image == null
                || !service.transactionCoordinator().recoveryGate()
                        .establishTrustedReady(key, image.stateGeneration())) {
            service.noteEnchantingRecovery(key, false);
            return false;
        }
        // A parsed fence must never be bypassed merely because a journal leaf disappeared between
        // discovery and the bounded read.  Only an exact terminal release (or a genuinely absent,
        // never-fenced key) may admit a new body/delete path.
        boolean admitted = !service.transactionCoordinator().blocked(
                key, CompanionEnchantRecoveryGate.Domain.BODY_ADMISSION);
        if (admitted && loadedBody != null) {
            loadedBody.releaseEnchantingRecoveryQuiescence();
        }
        service.noteEnchantingRecovery(key, admitted);
        return admitted;
    }

    /** Production reconciliation seam for the no-live-body cold-load path. */
    static boolean afterImageMatches(
            CompanionEnchantTransactionCoordinator.ImageRead read, CompoundTag expectedTag) {
        if (read == null || read.status()
                != CompanionEnchantTransactionCoordinator.ImageRead.StatusKind.READY
                || expectedTag == null) {
            return false;
        }
        try {
            return CompanionEnchantTransaction.Image.fromBytes(read.bytes()).matches(
                    CompanionEnchantTransaction.Image.fromTag(expectedTag));
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    /** Enumerates canonical WAL leaves and retries them on the server thread before ordinary work. */
    public static boolean recoverPendingTransactions(MinecraftServer server, UUID ownerFilter) {
        if (server == null || !server.isSameThread()) {
            return false;
        }
        CompanionExperienceService service = service(server);
        if (service == null) {
            return false;
        }
        Path owners = OwnerCharacterStoragePaths.ownersRoot(server.getWorldPath(LevelResource.ROOT));
        TransactionScan scan = enumerateTransactionKeys(owners, ownerFilter);
        for (CompanionExperienceKey key : scan.keys()) {
            recoverBeforeBodyAdmission(server, key.ownerUuid(), key.characterId());
        }
        return scan.complete();
    }

    static TransactionScan enumerateTransactionKeys(Path ownersRoot,
            UUID ownerFilter) {
        List<CompanionExperienceKey> keys = new ArrayList<>();
        ScanPathKind rootKind = probePath(ownersRoot);
        if (rootKind == ScanPathKind.ABSENT) {
            return new TransactionScan(List.of(), true);
        }
        if (rootKind != ScanPathKind.DIRECTORY) {
            return new TransactionScan(List.of(), false);
        }
        try (DirectoryStream<Path> owners = Files.newDirectoryStream(ownersRoot)) {
            for (Path ownerDir : owners) {
                UUID owner;
                try {
                    owner = UUID.fromString(ownerDir.getFileName().toString());
                } catch (IllegalArgumentException invalidOwner) {
                    continue;
                }
                if (ownerFilter != null && !ownerFilter.equals(owner)) {
                    continue;
                }
                ScanPathKind ownerKind = probePath(ownerDir);
                if (ownerKind != ScanPathKind.DIRECTORY
                        && ownerKind != ScanPathKind.ABSENT) {
                    return new TransactionScan(List.copyOf(keys), false);
                }
                if (ownerKind != ScanPathKind.DIRECTORY) {
                    continue;
                }
                try (DirectoryStream<Path> characters = Files.newDirectoryStream(ownerDir)) {
                    for (Path characterDir : characters) {
                        String characterId = characterDir.getFileName().toString();
                        if (com.player2.playerengine.state.CompanionCharacterId.tryParse(characterId).isEmpty()) {
                            continue;
                        }
                        ScanPathKind characterKind = probePath(characterDir);
                        if (characterKind != ScanPathKind.DIRECTORY
                                && characterKind != ScanPathKind.ABSENT) {
                            return new TransactionScan(List.copyOf(keys), false);
                        }
                        if (characterKind != ScanPathKind.DIRECTORY) {
                            continue;
                        }
                        Path journal = characterDir.resolve(
                                OwnerCharacterStoragePaths.ENCHANT_TRANSACTION_FILE_NAME);
                        ScanPathKind journalKind = probePath(journal);
                        if (journalKind == ScanPathKind.UNAVAILABLE) {
                            return new TransactionScan(List.copyOf(keys), false);
                        }
                        if (journalKind != ScanPathKind.ABSENT) {
                            CompanionExperienceKey.tryCreate(owner, characterId)
                                    .ifPresent(keys::add);
                        }
                    }
                }
            }
        } catch (java.io.IOException | DirectoryIteratorException | SecurityException ignored) {
            return new TransactionScan(List.copyOf(keys), false);
        }
        return new TransactionScan(List.copyOf(keys), true);
    }

    private static ScanPathKind probePath(Path path) {
        if (path == null) {
            return ScanPathKind.UNAVAILABLE;
        }
        try {
            BasicFileAttributes attributes = Files.readAttributes(
                    path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attributes.isDirectory() && !attributes.isSymbolicLink()
                    ? ScanPathKind.DIRECTORY : ScanPathKind.OTHER;
        } catch (NoSuchFileException absent) {
            return ScanPathKind.ABSENT;
        } catch (java.io.IOException | SecurityException unavailable) {
            return ScanPathKind.UNAVAILABLE;
        }
    }
}
