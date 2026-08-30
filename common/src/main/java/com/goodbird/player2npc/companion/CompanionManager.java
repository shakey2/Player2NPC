//
// Source code recreated from a .class file by IntelliJ IDEA
// (powered by FernFlower decompiler)
//

package com.goodbird.player2npc.companion;

import com.goodbird.player2npc.mixins.IEntityPersistentData;
import com.player2.playerengine.agentic.AgenticRunRegistry;
import com.player2.playerengine.player2api.Character;
import com.player2.playerengine.player2api.AiConversationFeedback;
import com.player2.playerengine.player2api.manager.ConversationManager;
import com.player2.playerengine.player2api.utils.CharacterUtils;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.DefaultStateRuntimeEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class CompanionManager {

    public enum SummonIntent {
        TELEPORT_ALIVE,
        RESTORE_DESPAWNED,
        CREATE_NEW
    }
    private static final Logger LOGGER = LogManager.getLogger();
    private volatile ServerPlayer _player;
    private final Map<String, UUID> _companionMap = new ConcurrentHashMap();
    private final Map<String, CompoundTag> _despawnedCompanionData = new ConcurrentHashMap();
    /** Stable, bounded character metadata retained when the async assignment list is unavailable. */
    private final Map<String, Character> _knownCharacters = new ConcurrentHashMap<>();
    private DisconnectReturnStore _disconnectReturnStore;
    private final Map<String, CompanionCanonicalProvenance.Entry> _canonicalProvenance =
            new ConcurrentHashMap<>();
    /**
     * Companions whose async chunk+entity reload we have kicked off (a hinted, merely-unloaded companion
     * cannot be surfaced synchronously — entity deserialization completes on a later entityManager tick).
     * Retried each {@link #serverTick()} until the entity loads or the hint proves stale after
     * {@link #MAX_RELOAD_RETRY_TICKS}; either outcome re-enters the common reconciliation state machine.
     * Keyed by character name to mirror {@link #_companionMap}.
     */
    private final Map<String, PendingReload> _pendingReloads = new ConcurrentHashMap();
    /** Two delayed, bounded passes catch exact historical clones whose chunks load after summon. */
    private final Map<String, PendingIdentityRescan> _pendingIdentityRescans = new ConcurrentHashMap();
    private final Map<String, PendingManualDismiss> _pendingManualDismissals = new ConcurrentHashMap();
    private final Map<String, PendingUnresolved> _pendingUnresolved = new ConcurrentHashMap<>();
    private final Map<String, PendingSnapshotRestore> _pendingSnapshotRestores =
            new ConcurrentHashMap<>();
    private final Map<String, PendingModelNote> _pendingModelNotes = new ConcurrentHashMap<>();
    private final Map<String, DisconnectReturnStore.Claim> _disconnectReturnClaims = new ConcurrentHashMap<>();
    /** Eligible return attempts whose saved-target retry reached an explicit terminal fallback. */
    private final Map<String, UUID> _terminalReturnFallbacks = new ConcurrentHashMap<>();
    /** Old cross-level body retained quiescently until checkpoint A admits the replacement. */
    private final Map<String, PendingReturnRetirement> _pendingReturnRetirements = new ConcurrentHashMap<>();
    private final Set<UUID> _reportedQuarantineTombstones = ConcurrentHashMap.newKeySet();
    private final Set<String> _explicitBarrierRestorePending = ConcurrentHashMap.newKeySet();
    private final Set<String> _reportedIdentityConflicts = ConcurrentHashMap.newKeySet();
    private List<Character> _assignedCharacters = new ArrayList();
    private boolean _needsToSummon = false;
    private static final Map<String, CompanionManager> cache = new ConcurrentHashMap<>();
    private static final Map<UUID, UUID> SERVER_SHUTDOWN_EPOCHS = new ConcurrentHashMap<>();
    private static volatile MinecraftServer SERVER_SHUTDOWN_SERVER;
    private static final AtomicLong CONNECTION_EPOCH_COUNTER = new AtomicLong();
    private volatile boolean _ownerHandoffPending;
    private volatile boolean _ownerHandoffFailureReported;
    private final long _ownerConnectionEpoch;
    private volatile UUID _serverShutdownEpoch;
    /** ~5s at 20 tps — an async chunk+entity load completes well within this; longer means the hint is stale. */
    private static final int MAX_RELOAD_RETRY_TICKS = 100;
    private static final int MAX_UNRESOLVED_RETRY_TICKS = 100;
    private static final int MAX_UNRESOLVED_FALLBACK_ATTEMPTS = 3;
    private static final int SNAPSHOT_RESTORE_RETRY_TICKS = 20;
    private static final int MAX_SNAPSHOT_RESTORE_ATTEMPTS = 3;
    private static final int IDENTITY_RESCAN_INTERVAL_TICKS = 40;
    private static final int MAX_IDENTITY_RESCAN_ATTEMPTS = 2;
    private static final int MAX_RETURN_RETIREMENT_RETRY_ATTEMPTS = 3;
    private static final int RETURN_RETIREMENT_RETRY_TICKS = 20;
    private static final int PASSIVE_MANUAL_DISMISS_POLL_TICKS = 20;
    private static final String DEATH_TASK_CANCELLED_MODEL_NOTE =
            "A companion instance died while a task was running. That task was cancelled during"
                    + " death recovery and did not complete.";
    private static final String NO_AUTO_DEATH_MODEL_NOTE =
            "You died while auto-respawn was disabled. You were not respawned until your owner"
                    + " explicitly summoned you.";
    private static final String NO_AUTO_DEATH_TASK_MODEL_NOTE =
            "You died while auto-respawn was disabled. You were not respawned until your owner"
                    + " explicitly summoned you. Your interrupted task was cancelled and did not complete.";
    private static final String OPERATOR_DISMISS_MODEL_NOTE =
            "Your owner dismissed you. You remained despawned until the owner explicitly summoned you again.";
    private static final String OPERATOR_DISMISS_TASK_MODEL_NOTE =
            "Your owner dismissed you while a task was running. That task was cancelled and did not complete."
                    + " You remained despawned until explicitly summoned again.";
    private static final String SESSION_UNLOAD_MODEL_NOTE =
            "You were temporarily unloaded while your owner session changed. Your state was preserved"
                    + " for automatic restoration.";
    private static final String SESSION_UNLOAD_TASK_MODEL_NOTE =
            "You were temporarily unloaded while a task was running. That task was cancelled and did not"
                    + " complete. Your state was preserved for automatic restoration.";
    private static final String UNRESOLVED_RESTORE_MODEL_NOTE =
            "Your restoration was delayed because the previous companion body could not yet be resolved."
                    + " No loaded inventory state was discarded.";
    private static final String UNRESOLVED_FALLBACK_MODEL_NOTE =
            "Your previous body could not be loaded during a bounded recovery attempt. You were restored"
                    + " from the last saved state as an unverified fallback; any later body conflict will"
                    + " be preserved instead of discarded.";
    private static final String IDENTITY_CONFLICT_MODEL_NOTE =
            "Multiple companion bodies with the same stable identity were found while saved-state authority"
                    + " was uncertain. They were preserved instead of risking inventory rollback.";
    private static final String RESTORE_FAILURE_MODEL_NOTE =
            "Companion restoration could not establish a canonical body. The restoration did not"
                    + " complete; a later recovery attempt may retry it.";
    private static final String OWNER_HANDOFF_MODEL_NOTE =
            "Recovery after the owner's player respawn was delayed. Companion state was preserved and the"
                    + " handoff was retried without discarding inventory.";
    private static final String NONCANONICAL_DEATH_QUARANTINED_MODEL_NOTE =
            "An alternate companion body died while inventory authority was uncertain. Its isolated state"
                    + " was quarantined instead of overwriting or being discarded from the canonical body.";
    private static final String NONCANONICAL_DEATH_QUARANTINE_FAILED_MODEL_NOTE =
            "An alternate companion body died while inventory authority was uncertain, but its isolated"
                    + " quarantine receipt could not be saved. Canonical state was not overwritten.";
    private static final String KEY_DEATH_RESTORE = "lifecycle_death_restore";
    private static final String KEY_DEATH_CAUSE = "lifecycle_death_cause";
    private static final String KEY_TOMBSTONE_UUID = "lifecycle_tombstone_uuid";
    private static final String KEY_MANUAL_SUMMON_REQUIRED = "lifecycle_manual_summon_required";
    private static final String KEY_MANUAL_DISMISS_BARRIERS = "companionManualDismissBarriers";
    private static final String KEY_BARRIER_GENERATION = "returnGenerationId";
    private static final String KEY_COMPANIONS = "companions";
    private static final String KEY_DESPAWNED_COMPANIONS = "despawnedCompanions";
    private static final String KEY_COMPANION_LOCATIONS = "companionLocations";
    private static final String KEY_KNOWN_CHARACTERS = "companionKnownCharacters";
    private static final String KEY_CANONICAL_PROVENANCE = "companionCanonicalProvenance";
    private static final String KEY_PENDING_MODEL_NOTES = "companionPendingModelNotes";
    private static final String KEY_PENDING_NOTE_OWNER = "ownerUuid";
    private static final String KEY_PENDING_NOTE_CHARACTER_ID = "characterId";
    private static final String KEY_PENDING_NOTE_TEXT = "note";
    private static final String KEY_PENDING_NOTE_AUTHORITATIVE = "authoritativeOnly";
    private static final String KEY_PENDING_NOTE_ORDINARY_TEXT = "ordinaryNote";
    private static final String KEY_PENDING_NOTE_AUTHORITATIVE_TEXT = "authoritativeNote";
    private static final String KEY_REPORTED_QUARANTINE_TOMBSTONES =
            "companionReportedQuarantineTombstones";
    private static final List<String> OWNER_DATA_KEYS = List.of(
            KEY_COMPANIONS,
            KEY_DESPAWNED_COMPANIONS,
            KEY_COMPANION_LOCATIONS,
            KEY_KNOWN_CHARACTERS,
            KEY_MANUAL_DISMISS_BARRIERS,
            KEY_CANONICAL_PROVENANCE,
            KEY_PENDING_MODEL_NOTES,
            KEY_REPORTED_QUARANTINE_TOMBSTONES,
            DisconnectReturnStore.KEY_DISCONNECT_RETURN_RECEIPTS,
            DisconnectReturnStore.KEY_DISCONNECT_RETURN_NOTICES);
    private static final String KEY_BARRIER_OWNER = "ownerUuid";
    private static final String KEY_BARRIER_CHARACTER_ID = "characterId";
    private static final String KEY_BARRIER_CHARACTER_NAME = "characterName";
    private static final String KEY_BARRIER_MAPPED_UUID = "mappedUuid";

    /** Mutable per-character retry state for a deferred (awaiting async reload) companion. */
    private static final class PendingReload {
        final Character character;
        final String deferredLifecycleNote;
        final CompanionRestoreContext restoreContext;
        int ticksLeft;

        PendingReload(
                Character character,
                int ticksLeft,
                String deferredLifecycleNote,
                CompanionRestoreContext restoreContext) {
            this.character = character;
            this.ticksLeft = ticksLeft;
            this.deferredLifecycleNote = deferredLifecycleNote;
            this.restoreContext = Objects.requireNonNull(restoreContext, "restoreContext");
        }
    }

    private static final class PendingIdentityRescan {
        final Character character;
        int ticksLeft;
        int attemptsLeft;

        PendingIdentityRescan(Character character, int ticksLeft, int attemptsLeft) {
            this.character = character;
            this.ticksLeft = ticksLeft;
            this.attemptsLeft = attemptsLeft;
        }
    }

    private static final class PendingManualDismiss {
        final Character character;
        final UUID mappedUuid;
        int ticksLeft;
        boolean forceLoadPhase = true;

        PendingManualDismiss(Character character, UUID mappedUuid, int ticksLeft) {
            this.character = character;
            this.mappedUuid = mappedUuid;
            this.ticksLeft = ticksLeft;
        }
    }

    private static final class PendingUnresolved {
        final Character character;
        final UUID originalMappedUuid;
        final CompanionRestoreContext restoreContext;
        int ticksLeft;
        int fallbackAttemptsLeft;
        CompanionReturnPositionResolver.ResultKind lastReturnTargetKind;
        boolean terminalFallbackNoticeSent;

        PendingUnresolved(
                Character character, UUID originalMappedUuid, int ticksLeft,
                CompanionRestoreContext restoreContext) {
            this.character = character;
            this.originalMappedUuid = originalMappedUuid;
            this.ticksLeft = ticksLeft;
            // A queued target can demote before identity absence is proven. Re-resolve it in the
            // eventual admission tick instead of trusting a cached readiness observation.
            this.restoreContext = Objects.requireNonNull(
                    restoreContext, "restoreContext").withTarget(null);
            this.fallbackAttemptsLeft = MAX_UNRESOLVED_FALLBACK_ATTEMPTS;
        }
    }

    private static final class RetryableSpawnAdmissionException extends IllegalStateException {
        RetryableSpawnAdmissionException(String message) {
            super(message);
        }
    }

    private static final class PendingSnapshotRestore {
        final Character character;
        final CompanionRestoreContext restoreContext;
        int ticksLeft = SNAPSHOT_RESTORE_RETRY_TICKS;
        int attemptsLeft = MAX_SNAPSHOT_RESTORE_ATTEMPTS;

        PendingSnapshotRestore(Character character, CompanionRestoreContext restoreContext) {
            this.character = character;
            this.restoreContext = Objects.requireNonNull(restoreContext, "restoreContext");
        }
    }

    enum DisconnectReturnCompletionStatus {
        NOT_ATTEMPTED,
        RETRYABLE,
        COMMITTED,
        ABANDONED
    }

    record DisconnectReturnCompletion(
            DisconnectReturnCompletionStatus status,
            AutomatoneEntity canonical) {
        static DisconnectReturnCompletion notAttempted() {
            return new DisconnectReturnCompletion(
                    DisconnectReturnCompletionStatus.NOT_ATTEMPTED, null);
        }

        static DisconnectReturnCompletion retryable(AutomatoneEntity canonical) {
            return new DisconnectReturnCompletion(
                    DisconnectReturnCompletionStatus.RETRYABLE, canonical);
        }

        static DisconnectReturnCompletion committed(AutomatoneEntity canonical) {
            return new DisconnectReturnCompletion(
                    DisconnectReturnCompletionStatus.COMMITTED, canonical);
        }

        static DisconnectReturnCompletion abandoned() {
            return new DisconnectReturnCompletion(
                    DisconnectReturnCompletionStatus.ABANDONED, null);
        }
    }

    private enum ReturnRetirementStage {
        RETIRE_OLD_BODY,
        INITIALIZE_REPLACEMENT_CONTROLLER,
        AUTHORIZE_REPLACEMENT_BINDING,
        READY_FOR_CHECKPOINT_B,
        TYPED_RECOVERY
    }

    private static final class PendingReturnRetirement {
        final Character character;
        final AutomatoneEntity oldBody;
        final UUID replacementUuid;
        final CompanionRestoreContext restoreContext;
        UUID canonicalUuid;
        boolean recoveryConflictReported;
        ReturnRetirementStage stage = ReturnRetirementStage.RETIRE_OLD_BODY;
        int ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
        int attemptsLeft = MAX_RETURN_RETIREMENT_RETRY_ATTEMPTS;

        PendingReturnRetirement(
                Character character,
                AutomatoneEntity oldBody,
                UUID replacementUuid,
                CompanionRestoreContext restoreContext) {
            this.character = Objects.requireNonNull(character, "character");
            this.oldBody = Objects.requireNonNull(oldBody, "oldBody");
            this.replacementUuid = Objects.requireNonNull(replacementUuid, "replacementUuid");
            this.restoreContext = Objects.requireNonNull(restoreContext, "restoreContext");
            this.canonicalUuid = replacementUuid;
        }
    }

    private record PendingModelNote(
            String characterId, String ordinaryNote, String authoritativeNote) {
        PendingModelNote {
            ordinaryNote = ordinaryNote == null ? "" : ordinaryNote;
            authoritativeNote = authoritativeNote == null ? "" : authoritativeNote;
        }

        boolean empty() {
            return ordinaryNote.isEmpty() && authoritativeNote.isEmpty();
        }
    }

    private record RestorationPreflight(boolean allowed, UUID manualDismissBarrier) {
        static RestorationPreflight denied() {
            return new RestorationPreflight(false, null);
        }
    }

    public record DeathRespawnResult(boolean canonicalReady, boolean spawnedReplacement) {
    }

    record TerminalDeathResult(boolean mappedCanonical, boolean snapshotReady) {
    }

    record DeathStateReceipt(
            UUID dyingUuid,
            boolean exactIdentity,
            boolean mappedAuthority,
            boolean stateReady,
            CompoundTag inventoryState,
            boolean persistedSynchronously) {
        DeathStateReceipt {
            inventoryState = inventoryState == null ? null : inventoryState.copy();
        }
    }

    private record ReconciliationOutcome(
            AutomatoneEntity canonical,
            boolean spawnedFresh,
            CompanionIdentityReconciliationPolicy.Action action,
            SpawnAdmissionRetry spawnAdmissionRetry) {
    }

    enum SpawnAdmissionRetry {
        NONE,
        QUEUED,
        EXHAUSTED
    }

    private enum ReturnTargetStatus {
        NOT_APPLICABLE,
        READY,
        RETRYABLE,
        FALLBACK
    }

    private record ReturnTargetPreparation(
            CompanionRestoreContext context,
            ReturnTargetStatus status,
            UUID retryMappedUuid) {
    }

    private record SpawnedCompanion(
            AutomatoneEntity entity,
            CompanionIdentityReconciliationPolicy.CanonicalReceipt receipt) {
    }

    public CompanionManager(ServerPlayer player) {
        this._player = player;
        this._ownerConnectionEpoch = CONNECTION_EPOCH_COUNTER.incrementAndGet();
        this._disconnectReturnStore = new DisconnectReturnStore(player.getUUID());
    }

    public static CompanionManager get(ServerPlayer player) {
        prepareServerSession(player == null ? null : player.getServer());
        String cacheKey = player.getUUID().toString();
        return cache.compute(cacheKey, (key, existing) -> {
            if (existing == null) {
                return createManager(player);
            }
            CompanionOwnerIncarnationPolicy.Action action = CompanionOwnerIncarnationPolicy.decide(
                    existing._player.getUUID(),
                    player.getUUID(),
                    existing._player == player,
                    existing._player.getServer() == player.getServer(),
                    isCurrentOnlinePlayer(player));
            return switch (action) {
                case KEEP, IGNORE_STALE -> existing;
                case REBIND -> {
                    existing.rebindOwner(player);
                    yield existing;
                }
                case REPLACE_MANAGER -> createManager(player);
            };
        });
    }

    /** Clears shutdown fences when a new server instance reuses an owner's UUID. */
    private static void prepareServerSession(MinecraftServer server) {
        if (server == null) {
            return;
        }
        synchronized (SERVER_SHUTDOWN_EPOCHS) {
            if (SERVER_SHUTDOWN_SERVER != server) {
                SERVER_SHUTDOWN_EPOCHS.clear();
                SERVER_SHUTDOWN_SERVER = server;
            }
        }
    }

    private static CompanionManager createManager(ServerPlayer player) {
        CompanionManager manager = new CompanionManager(player);
        manager.readFromNbt();
        return manager;
    }

    private static boolean isCurrentOnlinePlayer(ServerPlayer player) {
        return player.getServer() != null
                && player.getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }

    /** Clone-stage copy: preserve only Player2NPC-owned keys; loader-native roots may contain other mods. */
    public static void copyOwnerDataForClone(
            ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean wonGame) {
        if (oldPlayer == null || newPlayer == null
                || !oldPlayer.getUUID().equals(newPlayer.getUUID())) {
            return;
        }
        CompanionManager manager = cache.get(oldPlayer.getUUID().toString());
        RuntimeException cloneFailure = null;
        if (manager != null && manager._player == oldPlayer) {
            manager._ownerHandoffPending = true;
            synchronized (manager) {
                try {
                    manager.writeToNbt();
                } catch (RuntimeException writeFailure) {
                    cloneFailure = writeFailure;
                }
            }
        }
        try {
            copyOwnedPlayerData(
                    ((IEntityPersistentData) oldPlayer).getPersistentData(),
                    ((IEntityPersistentData) newPlayer).getPersistentData());
        } catch (RuntimeException copyFailure) {
            if (cloneFailure != null) {
                cloneFailure.addSuppressed(copyFailure);
            } else {
                cloneFailure = copyFailure;
            }
        }
        if (cloneFailure != null) {
            try {
                if (manager != null) {
                    manager.reportOwnerHandoffDegradation(cloneFailure);
                } else {
                    LOGGER.warn("Companion owner clone-stage copy failed owner={}",
                            oldPlayer.getUUID(), cloneFailure);
                    newPlayer.sendSystemMessage(Component.translatable(
                            "message.player2npc.companion.owner_handoff_degraded"));
                }
            } catch (RuntimeException feedbackFailure) {
                LOGGER.warn("Could not contain/report companion owner clone-stage failure owner={}",
                        oldPlayer.getUUID(), feedbackFailure);
            }
        }
    }

    static void copyOwnedPlayerData(CompoundTag source, CompoundTag destination) {
        DisconnectReturnStore.copyRawFeatureTags(source, destination);
        for (String key : OWNER_DATA_KEYS) {
            if (DisconnectReturnStore.KEY_DISCONNECT_RETURN_RECEIPTS.equals(key)
                    || DisconnectReturnStore.KEY_DISCONNECT_RETURN_NOTICES.equals(key)) {
                continue;
            }
            Tag value = source.get(key);
            if (value == null) {
                destination.remove(key);
            } else {
                destination.put(key, value.copy());
            }
        }
    }

    /** Post-install respawn stage: the new player is now authoritative in the server player list. */
    public static void onPlayerRespawn(ServerPlayer player) {
        try {
            get(player).recoverAfterOwnerRespawn(true);
        } catch (RuntimeException respawnFailure) {
            try {
                CompanionManager manager = cache.get(player.getUUID().toString());
                if (manager != null) {
                    manager._ownerHandoffPending = true;
                    manager.reportOwnerHandoffDegradation(respawnFailure);
                } else {
                    LOGGER.warn("Companion owner respawn callback failed owner={}",
                            player.getUUID(), respawnFailure);
                    player.sendSystemMessage(Component.translatable(
                            "message.player2npc.companion.owner_handoff_degraded"));
                }
            } catch (RuntimeException feedbackFailure) {
                LOGGER.warn("Could not contain/report companion owner respawn failure owner={}",
                        player.getUUID(), feedbackFailure);
            }
        }
    }

    public static void dismissAndRemove(ServerPlayer player) {
        String cacheKey = player.getUUID().toString();
        CompanionManager manager = cache.get(cacheKey);
        if (manager == null || manager._player != player) {
            return;
        }
        UUID shutdownEpoch = SERVER_SHUTDOWN_EPOCHS.get(player.getUUID());
        if (shutdownEpoch != null) {
            manager._serverShutdownEpoch = shutdownEpoch;
        } else {
            manager.disconnectCompanionsForOwnerLogout();
        }
        // A prepared enchanting WAL still owns a loaded body.  Do not remove the manager cache and
        // strand that exact body from the next same-key recovery retry.
        if (!manager.hasBlockedEnchantingUnload()) {
            cache.remove(cacheKey, manager);
        }
    }

    public static void remove(ServerPlayer player) {
        cache.computeIfPresent(player.getUUID().toString(), (key, manager) ->
                manager._player == player ? null : manager);
    }

    private synchronized void rebindOwner(ServerPlayer player) {
        if (this._player == player) {
            return;
        }
        this._ownerHandoffPending = true;
        ServerPlayer previous = this._player;
        RuntimeException handoffFailure = null;
        try {
            this.writeToNbt();
            copyOwnedPlayerData(
                    ((IEntityPersistentData) previous).getPersistentData(),
                    ((IEntityPersistentData) player).getPersistentData());
        } catch (RuntimeException copyFailure) {
            handoffFailure = copyFailure;
        }
        // The incoming object is already the server player-list authority. Bind it even when a
        // best-effort copy failed; PLAYER_CLONE normally copied the same owned roots beforehand.
        this._player = player;
        try {
            this.reattachLoadedMappedCompanions();
            this.writeToNbt();
        } catch (RuntimeException recoveryFailure) {
            if (handoffFailure != null) {
                handoffFailure.addSuppressed(recoveryFailure);
            } else {
                handoffFailure = recoveryFailure;
            }
        }
        if (handoffFailure != null) {
            this.reportOwnerHandoffDegradation(handoffFailure);
        }
    }

    private void recoverAfterOwnerRespawn(boolean force) {
        List<Character> localDeathRestores;
        synchronized (this) {
            if (!force && !this._ownerHandoffPending) {
                return;
            }
            this._ownerHandoffPending = false;
            try {
                this.reattachLoadedMappedCompanions();
                this.reconcileOfflineDeathTombstones();
                this.writeToNbt();
                localDeathRestores = this.exactAutomaticDeathSnapshots();
                this._ownerHandoffFailureReported = false;
            } catch (RuntimeException recoveryFailure) {
                this._ownerHandoffPending = true;
                this.reportOwnerHandoffDegradation(recoveryFailure);
                return;
            }
        }
        // Only locally checkpointed death receipts are restored here. A blanket assigned-character
        // refresh would teleport healthy working companions to the player's respawn point.
        for (Character character : localDeathRestores) {
            try {
                this.ensureCompanionExists(character, true);
            } catch (RuntimeException targetedRestoreFailure) {
                try {
                    this.reportCompanionSpawnFailure(character, targetedRestoreFailure);
                } catch (RuntimeException feedbackFailure) {
                    LOGGER.warn("Could not contain targeted owner-respawn restore failure owner={}"
                                    + " characterId={}",
                            this._player.getUUID(), stableCharacterId(character), feedbackFailure);
                }
            }
        }
    }

    private void reattachLoadedMappedCompanions() {
        for (Map.Entry<String, UUID> mapping : List.copyOf(this._companionMap.entrySet())) {
            Located located = this.resolveLoadedCompanion(mapping.getValue());
            AutomatoneEntity entity = located == null ? null : located.entity();
            String expectedCharacterId = this.expectedCharacterId(
                    mapping.getKey(), mapping.getValue());
            String entityCharacterId = entity == null ? null : stableCharacterId(entity.character);
            if (entity != null && entity.isAlive() && !entity.isRemoved()
                    && entity.character != null
                    && mapping.getKey().equals(entity.character.name())
                    && CompanionOwnerIncarnationPolicy.exactStableIdentityMatches(
                            this._player.getUUID(),
                            OwnerCharacterStoragePaths.ownerUuidOrNull(entity),
                            expectedCharacterId,
                            entityCharacterId)) {
                entity.reattachOwner(this._player);
            } else if (entity != null) {
                LOGGER.warn("Refused companion owner reattach for non-exact mapping owner={} mappedUuid={}",
                        this._player.getUUID(), mapping.getValue());
                if (expectedCharacterId != null) {
                    // Never use the refused body's own Character as the recovery request: that would
                    // make a same-name/different-ID or cross-owner body self-authorizing. Preserve a
                    // durable note for the next independently authenticated canonical instead.
                    this.queuePendingModelNote(
                            mapping.getKey(),
                            expectedCharacterId,
                            IDENTITY_CONFLICT_MODEL_NOTE,
                            true);
                    if (this._reportedIdentityConflicts.add(expectedCharacterId)) {
                        this._player.sendSystemMessage(Component.translatable(
                                "message.player2npc.companion.restore_identity_conflict",
                                mapping.getKey()));
                    }
                }
            }
        }
    }

    /**
     * Backfills only stable identity (never inventory authority) from the owner's independently
     * assigned Player2 character list. This lets pre-provenance mappings pass future owner-incarnation
     * reattachment without trusting a body's self-reported same-name character.
     */
    private void seedLegacyStableIdentity(Character assignedCharacter) {
        if (assignedCharacter == null || assignedCharacter.name() == null
                || stableCharacterId(assignedCharacter) == null) {
            return;
        }
        UUID mappedUuid = this._companionMap.get(assignedCharacter.name());
        if (mappedUuid == null
                || this.exactCanonicalProvenance(assignedCharacter, mappedUuid) != null) {
            return;
        }
        this._canonicalProvenance.put(
                assignedCharacter.name(),
                CompanionCanonicalProvenance.legacyUnknown(
                        this._player.getUUID(),
                        stableCharacterId(assignedCharacter),
                        mappedUuid));
    }

    public void summonAllCompanionsAsync() {
        this._needsToSummon = true;
        CompletableFuture.supplyAsync(() -> CharacterUtils.requestCharacters(this._player, "player2-ai-npc-minecraft")).thenAcceptAsync((characters) -> this._assignedCharacters = new ArrayList(Arrays.asList(characters)), this._player.getServer());
    }

    public SummonIntent classifySummon(Character character) {
        if (character == null) {
            return SummonIntent.CREATE_NEW;
        }
        String name = character.name();
        UUID companionUuid = this._companionMap.get(name);
        Located located = this.resolveLoadedCompanion(companionUuid);
        List<Located> exactMatches = this.resolveLoadedCompanionsByIdentity(character);
        boolean mappedLoadedExact = located != null
                && located.entity().isAlive()
                && exactMatches.stream().anyMatch(match -> match.entity().getUUID().equals(companionUuid));
        if (mappedLoadedExact || !exactMatches.isEmpty()) {
            return SummonIntent.TELEPORT_ALIVE;
        }
        // Not loaded in any dimension, but a live location hint means the companion is alive-but-unloaded:
        // the hint is recorded while the entity ticks and cleared ONLY on terminal removal (death/discard,
        // via AutomatoneEntity.remove()'s shouldDestroy chokepoint) — it survives a chunk unload. A summon
        // will RELOCATE/reload such a companion, not create a new one, so it must NOT read as CREATE_NEW:
        // that would let denial()/filterForJoin wrongly count a live reunion against the spawn cap (deny it,
        // or drop it from the join batch). No force-load here — the hint's presence is sufficient and, unlike
        // resolveViaLocationHint's post-load getEntity, it is not subject to the async entity-load race.
        if (companionUuid != null && CompanionLocationTracker.get(companionUuid) != null) {
            return SummonIntent.TELEPORT_ALIVE;
        }
        if (this.hasExactDespawnedSnapshot(character)) {
            return SummonIntent.RESTORE_DESPAWNED;
        }
        return SummonIntent.CREATE_NEW;
    }

    /** A companion entity resolved to the {@link ServerLevel} it is currently loaded in. */
    private record Located(AutomatoneEntity entity, ServerLevel level) {
    }

    /**
     * Resolve the mapped companion across ALL registered dimensions (dimension-generic — no hardcoded
     * dimension keys), returning both the entity and the level it is loaded in, or {@code null} if it
     * is not loaded in any level. The shared existence check behind {@link #classifySummon},
     * {@link #ensureCompanionExists} and {@link #dismissCompanion}: keeping them symmetric on this (plus
     * the {@link CompanionLocationTracker} hint for the merely-unloaded case) is what stops the drift that
     * was the original cross-dimension cloning bug. Sees LOADED entities only — {@link ServerLevel#getEntity}
     * does not consult unloaded chunks; the unloaded case is handled by {@link #resolveViaLocationHint}.
     */
    private Located resolveLoadedCompanion(UUID uuid) {
        if (uuid == null || this._player.getServer() == null) {
            return null;
        }
        for (ServerLevel w : this._player.getServer().getAllLevels()) {
            Entity e = w.getEntity(uuid);
            if (e instanceof AutomatoneEntity auto) {
                return new Located(auto, w);
            }
        }
        return null;
    }

    /**
     * Loaded-only fallback for a lost/stale canonical UUID. Matching is deliberately strict: both
     * owner UUID and nonblank Player2 character id must match. Display names are never identity.
     */
    private List<Located> resolveLoadedCompanionsByIdentity(Character requestedCharacter) {
        MinecraftServer server = this._player.getServer();
        String requestedCharacterId = stableCharacterId(requestedCharacter);
        if (server == null || requestedCharacterId == null) {
            return List.of();
        }
        Map<UUID, Located> locatedByUuid = new HashMap<>();
        List<CompanionIdentityReconciliationPolicy.Candidate> candidates = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof AutomatoneEntity auto)) {
                    continue;
                }
                boolean sameDimension = level == this._player.serverLevel();
                double distanceSquared = sameDimension
                        ? auto.distanceToSqr(this._player)
                        : Double.POSITIVE_INFINITY;
                locatedByUuid.put(auto.getUUID(), new Located(auto, level));
                candidates.add(new CompanionIdentityReconciliationPolicy.Candidate(
                        auto.getUUID(),
                        OwnerCharacterStoragePaths.ownerUuidOrNull(auto),
                        stableCharacterId(auto.character),
                        auto.isAlive(),
                        auto.isRemoved(),
                        sameDimension,
                        distanceSquared));
            }
        }
        List<Located> matches = new ArrayList<>();
        for (UUID selected : CompanionIdentityReconciliationPolicy.select(
                this._player.getUUID(), requestedCharacterId, candidates)) {
            Located candidate = locatedByUuid.get(selected);
            if (candidate != null) {
                matches.add(candidate);
            }
        }
        return List.copyOf(matches);
    }

    private static String stableCharacterId(Character character) {
        if (character == null || character.id() == null || character.id().isBlank()) {
            return null;
        }
        return character.id();
    }

    /** Durable identity key available during the cold-load window before manager mapping is rebuilt. */
    public static CompanionExperienceKey experienceKeyForIdentity(AutomatoneEntity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide
                || entity.level().getServer() == null) {
            return null;
        }
        UUID ownerUuid = OwnerCharacterStoragePaths.ownerUuidOrNull(entity);
        String characterId = stableCharacterId(entity.character);
        if (ownerUuid == null || characterId == null) {
            return null;
        }
        return CompanionExperienceKey.tryCreate(ownerUuid, characterId).orElse(null);
    }

    /**
     * Returns the durable experience key only for the exact mapped canonical body. Experience
     * attribution must reuse this manager authority rather than copying reconciliation comparisons
     * into the entity or persistence service.
     */
    public static CompanionExperienceKey canonicalExperienceKeyFor(AutomatoneEntity entity) {
        CompanionExperienceKey identity = experienceKeyForIdentity(entity);
        if (identity == null) {
            return null;
        }
        UUID ownerUuid = identity.ownerUuid();
        CompanionManager manager = cache.get(ownerUuid.toString());
        if (manager == null || manager._player == null
                || manager._player.getServer() != entity.level().getServer()
                || !ownerUuid.equals(manager._player.getUUID())
                || !manager.isMappedPersistenceAuthority(entity)) {
            return null;
        }
        return identity;
    }

    /**
     * Returns true only when a body carries the exact durable owner/character identity.  This check
     * deliberately does not require a manager mapping: a chunk can load a canonical body before the
     * owner object has rebuilt its in-memory map.  Recovery uses the stronger uniqueness/mapping check
     * below before it admits that body or advances LIVE_APPLIED.
     */
    public static boolean matchesCanonicalIdentity(
            AutomatoneEntity entity, CompanionExperienceKey key) {
        if (entity == null || key == null || entity.level() == null
                || entity.level().isClientSide || entity.isRemoved()
                || !key.ownerUuid().equals(OwnerCharacterStoragePaths.ownerUuidOrNull(entity))) {
            return false;
        }
        return key.characterId().equals(stableCharacterId(entity.character));
    }

    /**
     * Finds exactly one loaded body for the durable owner/character identity, including the cold-load
     * window before the owner manager has rebuilt its UUID map. Recovery must apply both absolute
     * after-images to this body before it may advance LIVE_APPLIED; a missing or duplicate body keeps
     * the journal fenced. If a manager mapping already exists, a different loaded body is never adopted.
     */
    public static AutomatoneEntity findLoadedCanonicalBody(
            MinecraftServer server, CompanionExperienceKey key) {
        if (server == null || key == null) {
            return null;
        }
        CompanionManager manager = cache.get(key.ownerUuid().toString());
        List<AutomatoneEntity> matches = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof AutomatoneEntity candidate
                        && matchesCanonicalIdentity(candidate, key)) {
                    matches.add(candidate);
                }
            }
        }
        if (matches.size() != 1) {
            return null;
        }
        AutomatoneEntity candidate = matches.get(0);
        if (manager == null || manager._player == null
                || manager._player.getServer() != server
                || !key.ownerUuid().equals(manager._player.getUUID())) {
            // Cold-load: exact owner+character identity and uniqueness are the only available authority.
            return candidate;
        }
        UUID mapped = null;
        for (Map.Entry<String, UUID> entry : manager._companionMap.entrySet()) {
            Character character = manager.characterForName(entry.getKey());
            if (character != null && key.characterId().equals(stableCharacterId(character))) {
                mapped = entry.getValue();
                break;
            }
        }
        return mapped == null || mapped.equals(candidate.getUUID()) ? candidate : null;
    }

    /** Counts exact owner/character bodies without requiring manager mapping; duplicates stay fenced. */
    public static int loadedCanonicalBodyCount(MinecraftServer server, CompanionExperienceKey key) {
        if (server == null || key == null) {
            return 0;
        }
        int count = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof AutomatoneEntity candidate
                        && matchesCanonicalIdentity(candidate, key)) {
                    count++;
                }
            }
        }
        return count;
    }

    private boolean hasBlockedEnchantingUnload() {
        MinecraftServer server = this._player == null ? null : this._player.getServer();
        CompanionExperienceService experience = server == null
                ? null : CompanionExperienceRegistry.service(server);
        for (Map.Entry<String, UUID> entry : this._companionMap.entrySet()) {
            Character character = this.characterForName(entry.getKey());
            CompanionExperienceKey key = character == null ? null
                    : CompanionExperienceKey.tryCreate(
                            this._player.getUUID(), stableCharacterId(character)).orElse(null);
            if (experience != null && key != null
                    && experience.transactionCoordinator().blocked(
                            key, CompanionEnchantRecoveryGate.Domain.UNLOAD)) {
                Located located = this.resolveLoadedCompanion(entry.getValue());
                if (located != null) {
                    located.entity().quiesceForEnchantingRecovery();
                }
                return true;
            }
            UUID mappedUuid = entry.getValue();
            Located located = this.resolveLoadedCompanion(mappedUuid);
            if (located != null && CompanionExperienceRegistry.isRecoveryBlocked(
                    located.entity(), CompanionEnchantRecoveryGate.Domain.UNLOAD)) {
                located.entity().quiesceForEnchantingRecovery();
                return true;
            }
        }
        return false;
    }

    private CompanionCanonicalProvenance.Entry exactCanonicalProvenance(
            Character character, UUID mappedUuid) {
        if (character == null || character.name() == null || mappedUuid == null) {
            return null;
        }
        CompanionCanonicalProvenance.Entry entry = this._canonicalProvenance.get(character.name());
        return entry != null
                && entry.matches(this._player.getUUID(), stableCharacterId(character), mappedUuid)
                ? entry : null;
    }

    private CompanionIdentityReconciliationPolicy.MappedAuthority mappedAuthority(
            Character character, UUID mappedUuid) {
        CompanionCanonicalProvenance.Entry entry = this.exactCanonicalProvenance(character, mappedUuid);
        if (entry == null) {
            return CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN;
        }
        return policyAuthority(entry.source());
    }

    private static CompanionIdentityReconciliationPolicy.MappedAuthority policyAuthority(
            CompanionCanonicalProvenance.Source source) {
        return switch (source) {
            case AUTHORITATIVE_RECEIPT ->
                    CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT;
            case DISK_FALLBACK_UNVERIFIED ->
                    CompanionIdentityReconciliationPolicy.MappedAuthority.DISK_FALLBACK_UNVERIFIED;
            case LEGACY_UNKNOWN -> CompanionIdentityReconciliationPolicy.MappedAuthority.LEGACY_UNKNOWN;
        };
    }

    private CompanionIdentityReconciliationPolicy.MappedAuthority snapshotAuthority(
            Character character, CompoundTag snapshot) {
        return policyAuthority(CompanionCanonicalProvenance.sourceFromStateOrLegacy(
                snapshot, this._player.getUUID(), stableCharacterId(character)));
    }

    private CompoundTag carryCurrentLineage(
            Character character, UUID mappedUuid, CompoundTag state) {
        CompanionCanonicalProvenance.Entry lineage =
                this.exactCanonicalProvenance(character, mappedUuid);
        if (lineage == null) {
            lineage = CompanionCanonicalProvenance.legacyUnknown(
                    this._player.getUUID(), stableCharacterId(character), mappedUuid);
        }
        return CompanionCanonicalProvenance.carryIntoState(state, lineage);
    }

    private String expectedCharacterId(String characterName, UUID mappedUuid) {
        CompanionCanonicalProvenance.Entry provenance = this._canonicalProvenance.get(characterName);
        if (provenance != null && this._player.getUUID().equals(provenance.ownerUuid())
                && mappedUuid != null && mappedUuid.equals(provenance.mappedUuid())
                && provenance.characterId() != null && !provenance.characterId().isBlank()) {
            return provenance.characterId();
        }
        CompoundTag snapshot = this._despawnedCompanionData.get(characterName);
        if (snapshot == null || !snapshot.contains("character", 10) || !snapshot.hasUUID("owner_uuid")
                || !this._player.getUUID().equals(snapshot.getUUID("owner_uuid"))) {
            return null;
        }
        try {
            Character snapshotCharacter = CharacterUtils.readFromNBT(snapshot.getCompound("character"));
            return snapshotCharacter != null && characterName.equals(snapshotCharacter.name())
                    ? stableCharacterId(snapshotCharacter) : null;
        } catch (RuntimeException malformedSnapshot) {
            return null;
        }
    }

    private boolean unverifiedMappedStateUnchanged(
            Character character, UUID mappedUuid, Located mappedLocated) {
        CompanionCanonicalProvenance.Entry entry = this.exactCanonicalProvenance(character, mappedUuid);
        if (entry == null
                || entry.source() != CompanionCanonicalProvenance.Source.DISK_FALLBACK_UNVERIFIED
                || entry.baselineMutationState() == null || mappedLocated == null
                || !this.isExactStableIdentity(mappedLocated.entity(), character)
                || this.hasActiveWork(mappedLocated.entity())) {
            return false;
        }
        PersistentDataManager.InventoryStateReceipt current =
                PersistentDataManager.captureInventoryStateNow(mappedLocated.entity());
        return current.ready() && current.state() != null
                && entry.baselineMutationState().equals(
                        PersistentDataManager.mutationAuthorityFingerprint(current.state()));
    }

    private void commitCanonical(
            Character character,
            UUID mappedUuid,
            CompanionCanonicalProvenance.Source source,
            CompoundTag baselineMutationState) {
        if (character == null || character.name() == null || mappedUuid == null
                || stableCharacterId(character) == null) {
            return;
        }
        this._companionMap.put(character.name(), mappedUuid);
        CompanionCanonicalProvenance.Entry entry = switch (source) {
            case AUTHORITATIVE_RECEIPT -> CompanionCanonicalProvenance.authoritative(
                    this._player.getUUID(), stableCharacterId(character), mappedUuid);
            case DISK_FALLBACK_UNVERIFIED -> CompanionCanonicalProvenance.unverifiedDiskFallback(
                    this._player.getUUID(),
                    stableCharacterId(character),
                    mappedUuid,
                    baselineMutationState);
            case LEGACY_UNKNOWN -> CompanionCanonicalProvenance.legacyUnknown(
                    this._player.getUUID(), stableCharacterId(character), mappedUuid);
        };
        this._canonicalProvenance.put(character.name(), entry);
        this._reportedIdentityConflicts.remove(stableCharacterId(character));
    }

    private void removeCanonical(String characterName, UUID mappedUuid) {
        if (characterName == null) {
            return;
        }
        if (mappedUuid == null) {
            this._companionMap.remove(characterName);
            this._canonicalProvenance.remove(characterName);
        } else if (this._companionMap.remove(characterName, mappedUuid)) {
            this._canonicalProvenance.remove(characterName);
        }
    }

    /**
     * A legacy name-keyed snapshot may only authorize destructive recovery when its embedded stable
     * identity is exact. Same-name, malformed, or ownerless snapshots remain untouched and inert.
     */
    private boolean hasExactDespawnedSnapshot(Character requestedCharacter) {
        String requestedId = stableCharacterId(requestedCharacter);
        if (requestedCharacter == null || requestedCharacter.name() == null || requestedId == null) {
            return false;
        }
        CompoundTag snapshot = this._despawnedCompanionData.get(requestedCharacter.name());
        if (snapshot == null || !snapshot.contains("character", 10) || !snapshot.hasUUID("owner_uuid")) {
            return false;
        }
        try {
            Character snapshotCharacter = CharacterUtils.readFromNBT(snapshot.getCompound("character"));
            return CompanionIdentityReconciliationPolicy.snapshotIdentityMatches(
                    this._player.getUUID(),
                    requestedId,
                    snapshot.getUUID("owner_uuid"),
                    stableCharacterId(snapshotCharacter));
        } catch (RuntimeException malformed) {
            LOGGER.warn("Ignoring malformed despawned companion identity snapshot for owner={}",
                    this._player.getUUID());
            return false;
        }
    }

    /**
     * Last-resort resolve for a mapped companion that is not loaded in any level: a merely-unloaded
     * companion returns null from {@link #resolveLoadedCompanion} exactly like a discarded one, so before
     * concluding "gone -&gt; spawn" (which would clone next to a healthy, sleeping companion) we consult the
     * {@link CompanionLocationTracker} hint and force-load that ONE chunk. Dimension-generic: uses whatever
     * {@code ResourceKey<Level>} was recorded, resolved through the server's own live registry, so modded
     * dimensions work too.
     *
     * <p><b>Async caveat (verified against decompiled-sources/1.21.1):</b> forcing a chunk to
     * {@code ChunkStatus.FULL} adds a FULL ticket -&gt; {@code Visibility.TRACKED} -&gt;
     * {@code PersistentEntitySectionManager.requestChunkLoad}, whose entity deserialization is drained on a
     * LATER {@code entityManager.tick()}, not synchronously. So the immediate {@code getEntity} below only
     * succeeds when the entity was ALREADY loaded (e.g. a prior tick's force-load completed). A miss here
     * therefore does NOT prove "gone" — {@link #ensureCompanionExists} keeps the hint, DEFERS, and retries in
     * {@link #serverTick()} once the load lands, rather than cloning. We deliberately do NOT clear the hint on
     * a miss (that would discard a valid hint mid async-load); terminal removal clears it via
     * {@link AutomatoneEntity#remove}'s {@code shouldDestroy()} chokepoint.
     */
    private Located resolveViaLocationHint(UUID uuid) {
        MinecraftServer server = this._player.getServer();
        if (uuid == null || server == null) {
            return null;
        }
        CompanionLocationTracker.LocationHint hint = CompanionLocationTracker.get(uuid);
        if (hint == null) {
            return null;
        }
        ServerLevel level = server.getLevel(hint.dimension());
        if (level == null) {
            return null;
        }
        // Kick off the (async, per the caveat above) chunk+entity load at the last-known position, then
        // opportunistically re-check in case it was already resolved by an earlier force-load.
        level.getChunk(hint.pos().getX() >> 4, hint.pos().getZ() >> 4, ChunkStatus.FULL, true);
        Entity e = level.getEntity(uuid);
        if (e instanceof AutomatoneEntity auto) {
            return new Located(auto, level);
        }
        return null;
    }

    /** Read-only snapshot of the canonical character-name -&gt; companion-UUID map (for the cleanup command). */
    public Map<String, UUID> getCompanionMap() {
        return Collections.unmodifiableMap(this._companionMap);
    }

    private void summonCompanions() {
        if (!this._assignedCharacters.isEmpty()) {
            this._assignedCharacters = CompanionSpawnPolicy.filterForJoin(this._player, this._assignedCharacters, this);
            List<String> assignedNames = this._assignedCharacters.stream().map((c) -> c.name()).toList();
            List<String> toDismiss = new ArrayList();
            this._companionMap.forEach((name, uuid) -> {
                if (!assignedNames.contains(name)) {
                    toDismiss.add(name);
                }

            });
            toDismiss.forEach(name -> this.dismissCompanion(name, false, null));
            this._assignedCharacters.stream().filter((character) -> character != null).forEach((character) -> {
                LOGGER.info("summonCompanions for character={}", character);
                this.rememberCharacter(character);
                this.seedLegacyStableIdentity(character);
                this.ensureCompanionExists(character, true);
            });
            this._assignedCharacters.clear();
            writeToNbt();
        }
        // Deliver logout/server-stop player notices only after the owner is online again, even when
        // the asynchronous assignment request returned an empty list this tick.
        this.deliverPendingDisconnectReturnNotices(true);
    }

    public void ensureCompanionExists(Character character) {
        this.seedLegacyStableIdentity(character);
        this.ensureCompanionExists(character, false);
    }

    /** Explicit manual Connect entrypoint; only this trigger may claim MANUAL_ONLY receipts. */
    public void connectCompanionManually(Character character) {
        if (character == null) {
            return;
        }
        this.seedLegacyStableIdentity(character);
        this.ensureCompanionExists(character, false);
    }

    /** Captures eligible owner-logout state before the manager is removed from the session cache. */
    public synchronized void disconnectCompanionsForOwnerLogout() {
        if (this._serverShutdownEpoch != null) {
            return;
        }
        for (String characterName : new ArrayList<>(this._companionMap.keySet())) {
            Character character = this.characterForName(characterName);
            this.captureLifecycle(characterName, character,
                    DisconnectReturnReceipt.DisconnectCause.OWNER_LOGOUT);
        }
        this.writeToNbt();
    }

    /** Synchronous server-stopping capture. The callback supplies one epoch for all owners. */
    public synchronized void captureCompanionsForServerStop(UUID shutdownEpoch) {
        if (shutdownEpoch == null || this._serverShutdownEpoch != null) {
            return;
        }
        this._serverShutdownEpoch = shutdownEpoch;
        for (String characterName : new ArrayList<>(this._companionMap.keySet())) {
            try {
                Character character = this.characterForName(characterName);
                this.captureLifecycle(characterName, character,
                        DisconnectReturnReceipt.DisconnectCause.SERVER_STOPPING);
            } catch (RuntimeException ownerFailure) {
                LOGGER.warn("Companion server-stop capture failed owner={} characterId={}",
                        this._player.getUUID(), stableCharacterId(characterForName(characterName)), ownerFailure);
            }
        }
        this.writeToNbt();
    }

    /** One server-thread callback for all online owners; safe to call repeatedly for the same server. */
    public static void captureAllCompanionsForServerStop(MinecraftServer server) {
        if (server == null) {
            return;
        }
        UUID epoch = UUID.randomUUID();
        for (ServerPlayer player : new ArrayList<>(server.getPlayerList().getPlayers())) {
            SERVER_SHUTDOWN_EPOCHS.putIfAbsent(player.getUUID(), epoch);
            try {
                CompanionManager.get(player).captureCompanionsForServerStop(epoch);
            } catch (RuntimeException ownerFailure) {
                LOGGER.warn("Companion server-stop capture failed owner={}", player.getUUID(), ownerFailure);
            }
        }
    }

    private Character characterForName(String characterName) {
        if (characterName == null) {
            return null;
        }
        for (Character assigned : this._assignedCharacters) {
            if (assigned != null && characterName.equals(assigned.name())) {
                this.rememberCharacter(assigned);
                return assigned;
            }
        }
        return this._knownCharacters.get(characterName);
    }

    private Character characterForStableId(String characterId) {
        if (characterId == null || characterId.isBlank()) {
            return null;
        }
        for (Character character : this._knownCharacters.values()) {
            if (character != null && characterId.equals(stableCharacterId(character))) {
                return character;
            }
        }
        for (Character character : this._assignedCharacters) {
            if (character != null && characterId.equals(stableCharacterId(character))) {
                this.rememberCharacter(character);
                return character;
            }
        }
        for (UUID uuid : this._companionMap.values()) {
            Located located = this.resolveLoadedCompanion(uuid);
            if (located != null && located.entity().character != null
                    && characterId.equals(stableCharacterId(located.entity().character))) {
                this.rememberCharacter(located.entity().character);
                return located.entity().character;
            }
        }
        return null;
    }

    /** Retain only bounded, stable assignment metadata; never persist model conversation text here. */
    private void rememberCharacter(Character character) {
        if (character == null || character.name() == null || character.name().isBlank()
                || stableCharacterId(character) == null) {
            return;
        }
        String name = boundedSingleLine(character.name(), 128);
        String id = boundedSingleLine(character.id(), DisconnectReturnReceipt.MAX_CHARACTER_ID_LENGTH);
        if (name.isEmpty() || id.isEmpty()) {
            return;
        }
        String shortName = boundedSingleLine(character.shortName(), 128);
        this._knownCharacters.put(name, new Character(
                id, name, shortName.isEmpty() ? name : shortName, "", "", "", new String[0]));
    }

    private boolean returnLocationEnabled() {
        try {
            return Player2ServerConfigHolder.get().isCompanionSpawnAtLastDisconnectLocation();
        } catch (RuntimeException unavailableConfig) {
            return true;
        }
    }

    private void captureLifecycle(
            String characterName,
            Character requestedCharacter,
            DisconnectReturnReceipt.DisconnectCause cause) {
        if (characterName == null || this._player.getServer() == null) {
            return;
        }
        UUID mappedUuid = this._companionMap.get(characterName);
        Located located = this.resolveLoadedCompanion(mappedUuid);
        if (located == null && mappedUuid != null) {
            located = this.resolveViaLocationHint(mappedUuid);
        }
        if (requestedCharacter == null && located != null) {
            requestedCharacter = located.entity().character;
        }
        if (requestedCharacter == null) {
            CompoundTag snapshot = this._despawnedCompanionData.get(characterName);
            if (snapshot != null && snapshot.contains("character", 10)) {
                try {
                    requestedCharacter = CharacterUtils.readFromNBT(snapshot.getCompound("character"));
                } catch (RuntimeException ignored) {
                    // Optional lifecycle evidence remains untouched when the legacy snapshot is malformed.
                }
            }
        }
        boolean manual = cause == DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT
                || this.manualDismissBarrier(requestedCharacter) != null
                || this._disconnectReturnStore.receipt(characterName)
                        .map(receipt -> receipt.eligibility()
                                == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY)
                        .orElse(false);
        DisconnectReturnReceipt.Eligibility eligibility = manual
                ? DisconnectReturnReceipt.Eligibility.MANUAL_ONLY
                : DisconnectReturnReceipt.Eligibility.AUTO_JOIN;
        DisconnectReturnReceipt.DisconnectCause effectiveCause = manual
                ? DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT : cause;
        UUID generation = manual ? this.manualDismissGeneration(requestedCharacter) : UUID.randomUUID();
        if (manual && generation == null) {
            generation = this._disconnectReturnStore.receipt(characterName)
                    .filter(existing -> existing.eligibility()
                            == DisconnectReturnReceipt.Eligibility.MANUAL_ONLY)
                    .map(DisconnectReturnReceipt::receiptId)
                    .orElse(null);
        }
        if (manual && generation == null) {
            generation = UUID.randomUUID();
            this.storeManualDismissBarrier(requestedCharacter, mappedUuid, generation);
        }
        boolean locationCaptureRequired = this.returnLocationEnabled()
                && requestedCharacter != null && generation != null;
        boolean locationCaptureAccepted = !locationCaptureRequired;
        if (locationCaptureRequired) {
            DisconnectReturnReceipt receipt = located == null
                    ? this.coarseReturnReceipt(
                            requestedCharacter, mappedUuid, generation, effectiveCause, eligibility)
                    : this.exactReturnReceipt(
                            requestedCharacter, located.entity(), generation, effectiveCause, eligibility);
            if (receipt != null) {
                this._disconnectReturnStore.capture(receipt);
                locationCaptureAccepted = true;
                this.writeToNbt();
            } else {
                this.queueReturnNotice(requestedCharacter, generation,
                        effectiveCause == DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT
                                ? DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL
                                : effectiveCause == DisconnectReturnReceipt.DisconnectCause.SERVER_STOPPING
                                ? DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_SERVER_STOP
                                : DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_LOGOUT);
            }
        }
        if (located == null) {
            if (requestedCharacter != null && mappedUuid != null) {
                this.engageQuiescenceForMapped(mappedUuid);
            }
            return;
        }
        if (!locationCaptureAccepted) {
            located.entity().setLifecycleQuiescent(true);
            this.writeToNbt();
            return;
        }
        // Existing exact snapshot/controller/discard transaction remains the authority for full state.
        boolean teardownCompleted = this.dismissCompanion(characterName, false, requestedCharacter, false);
        if (!teardownCompleted && requestedCharacter != null && generation != null) {
            this.queueReturnNotice(requestedCharacter, generation,
                    effectiveCause == DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT
                            ? DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL
                            : DisconnectReturnNotice.NoticeCode.DEFERRED_CAPTURE_FAILED);
        }
    }

    private DisconnectReturnReceipt exactReturnReceipt(
            Character character,
            AutomatoneEntity entity,
            UUID generation,
            DisconnectReturnReceipt.DisconnectCause cause,
            DisconnectReturnReceipt.Eligibility eligibility) {
        if (character == null || entity == null || entity.level() == null
                || !this._player.getUUID().equals(entity.getOwnerUuid())
                || !this.isExactStableIdentity(entity, character)
                || generation == null) {
            return null;
        }
        Vec3 position = entity.position();
        if (!Double.isFinite(position.x()) || !Double.isFinite(position.y())
                || !Double.isFinite(position.z())) {
            return null;
        }
        return new DisconnectReturnReceipt(
                this._player.getUUID(), stableCharacterId(character), generation, entity.getUUID(),
                entity.level().dimension().location().toString(), position.x(), position.y(), position.z(),
                entity.getYRot(), entity.getXRot(), DisconnectReturnReceipt.CaptureKind.EXACT_LOADED,
                cause, eligibility);
    }

    private DisconnectReturnReceipt coarseReturnReceipt(
            Character character,
            UUID mappedUuid,
            UUID generation,
            DisconnectReturnReceipt.DisconnectCause cause,
            DisconnectReturnReceipt.Eligibility eligibility) {
        if (character == null || mappedUuid == null || generation == null) {
            return null;
        }
        CompanionLocationTracker.LocationHint hint = CompanionLocationTracker.get(mappedUuid);
        if (hint == null) {
            return null;
        }
        BlockPos pos = hint.pos();
        return new DisconnectReturnReceipt(
                this._player.getUUID(), stableCharacterId(character), generation, mappedUuid,
                hint.dimension().location().toString(), pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D,
                null, null, DisconnectReturnReceipt.CaptureKind.COARSE_HINT, cause, eligibility);
    }

    private void queueReturnNotice(
            Character character,
            UUID generation,
            DisconnectReturnNotice.NoticeCode code) {
        if (character == null || generation == null || stableCharacterId(character) == null) {
            return;
        }
        DisconnectReturnNotice notice = new DisconnectReturnNotice(
                this._player.getUUID(), stableCharacterId(character), generation, code, true, true);
        this._disconnectReturnStore.putNotice(notice);
        this.writeToNbt();
        if (code == DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL) {
            this.deliverPendingDisconnectReturnNotices(false);
        }
    }

    /** Single durable notice delivery protocol; player/model acknowledgements are independent. */
    private void deliverPendingDisconnectReturnNotices(boolean ownerOnlineHandoff) {
        if (this._disconnectReturnStore == null) {
            return;
        }
        for (DisconnectReturnNotice notice : this._disconnectReturnStore.notices().values()) {
            Character character = this.characterForStableId(notice.stableCharacterId());
            if (character == null) {
                continue;
            }
            if (notice.playerPending()
                    && (ownerOnlineHandoff
                            || notice.noticeCode() == DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL)) {
                try {
                    this._player.sendSystemMessage(Component.translatable(
                            notice.playerMessageKey(), character.shortName()));
                    this._disconnectReturnStore.acknowledgePlayer(notice.stableCharacterId());
                } catch (RuntimeException playerFailure) {
                    LOGGER.warn("Could not deliver disconnect-return notice owner={} characterId={}",
                            this._player.getUUID(), notice.stableCharacterId());
                }
            }
            if (notice.modelPending()) {
                UUID mappedUuid = this._companionMap.get(character.name());
                Located canonical = this.resolveLoadedCompanion(mappedUuid);
                if (canonical != null && canonical.entity().controller != null) {
                    try {
                        AiConversationFeedback.deferInfo(canonical.entity().controller, notice.modelPhrase());
                        this._disconnectReturnStore.acknowledgeModel(notice.stableCharacterId());
                    } catch (RuntimeException modelFailure) {
                        LOGGER.warn("Could not deliver disconnect-return model notice owner={} characterId={}",
                                this._player.getUUID(), notice.stableCharacterId());
                    }
                }
            }
        }
        this.writeToNbt();
    }

    private void engageQuiescenceForMapped(UUID mappedUuid) {
        Located located = this.resolveLoadedCompanion(mappedUuid);
        if (located != null) {
            located.entity().setLifecycleQuiescent(true);
        }
    }

    private void ensureCompanionExists(Character character, boolean automatic) {
        LOGGER.info("ensureCompanionExists for character={}", character);
        if (character == null) {
            return;
        }
        this.rememberCharacter(character);
        // Resolve any prepared enchanting journal before a replacement body/controller can be
        // admitted. Disk recovery is XP-first and leaves the key quarantined on ambiguity.
        if (this._player.getServer() != null
                && !replacementAdmissionAllowedAfterRecovery(
                        CompanionExperienceRegistry.recoverBeforeBodyAdmission(
                                this._player.getServer(), this._player.getUUID(),
                                stableCharacterId(character)))) {
            LOGGER.warn("Companion body admission deferred by enchanting recovery for characterId={}",
                    stableCharacterId(character));
            return;
        }
        // A death receipt can be written after the owner object was cloned but before the post-respawn
        // callback runs. Import it before any path can treat older inventory.dat state as canonical.
        this.recoverAfterOwnerRespawn(false);
        this.reconcileOfflineDeathTombstones();
        RestorationPreflight preflight = this.restorationPreflight(character, automatic);
        if (!preflight.allowed()) {
            return;
        }
        UUID manualDismissBarrier = preflight.manualDismissBarrier();
        CompanionRestoreContext restoreContext = this.restoreContextFor(character, automatic);
        if (this._player.level() != null && this._player.getServer() != null) {
            LOGGER.info("ensureCompanionExists NOTNULL");
            UUID companionUuid = this._companionMap.get(character.name());
            Located located = this.resolveLoadedCompanion(companionUuid);
            if (located == null && companionUuid != null) {
                located = this.resolveViaLocationHint(companionUuid);
                if (located == null && CompanionLocationTracker.get(companionUuid) != null) {
                    // Retain every receipt, including any exact despawn snapshot, while the mapped
                    // entity's async chunk load is pending. Success and timeout both re-enter the same
                    // reconciliation state machine below; neither may direct-spawn around it.
                    if (!automatic && manualDismissBarrier != null) {
                        this._explicitBarrierRestorePending.add(character.name());
                    }
                    this.queuePendingReload(character, null, restoreContext);
                    LOGGER.info("ensureCompanionExists DEFER (awaiting async reload) for {}", character.name());
                    return;
                }
            }
            this._pendingReloads.remove(character.name());
            ReconciliationOutcome outcome = this.reconcileCompanion(
                    character, companionUuid, located, true, true, automatic, restoreContext);
            if (outcome.canonical() != null) {
                this.completeDisconnectReturnRestore(
                        character, automatic, outcome.canonical(), restoreContext);
            }
        }
    }

    /** Replacement admission is legal only after the exact owner/character WAL has converged. */
    static boolean replacementAdmissionAllowedAfterRecovery(boolean recovered) {
        return recovered;
    }

    private DisconnectReturnCompletion completeDisconnectReturnRestore(
            Character character,
            boolean automatic,
            AutomatoneEntity canonical,
            CompanionRestoreContext restoreContext) {
        if (character == null || canonical == null || canonical.level() == null) {
            return DisconnectReturnCompletion.notAttempted();
        }
        String characterId = stableCharacterId(character);
        if (characterId == null) {
            return DisconnectReturnCompletion.notAttempted();
        }
        CompanionRestoreContext effectiveContext = restoreContext;
        if (effectiveContext == null || !effectiveContext.canInspectReceipt()
                || !characterId.equals(effectiveContext.stableCharacterId())
                || effectiveContext.automaticJoin() != automatic
                || effectiveContext.ownerConnectionEpoch() != this._ownerConnectionEpoch) {
            return DisconnectReturnCompletion.notAttempted();
        }
        if (!expiredReturnCompletionAllowed(
                effectiveContext.expired(canonical.level().getGameTime()),
                this.terminalReturnAttemptAuthorized(character, effectiveContext))) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        DisconnectReturnStore.Claim inFlight = this._disconnectReturnClaims.get(characterId);
        if (inFlight != null
                && !inFlight.attemptGeneration().equals(effectiveContext.attemptGeneration())) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        UUID receiptId = this._disconnectReturnStore.receipt(characterId)
                .map(DisconnectReturnReceipt::receiptId).orElse(null);
        if (receiptId == null) {
            this._disconnectReturnClaims.remove(characterId);
            this._terminalReturnFallbacks.remove(characterId, effectiveContext.attemptGeneration());
            this.finalizeReturnRetirementRecordAfterCheckpointB(
                    characterId, canonical, DisconnectReturnCompletion.committed(canonical));
            if (!automatic && this.manualDismissBarrier(character) != null) {
                this.clearManualDismissBarrier(character, this.manualDismissBarrier(character));
            }
            return DisconnectReturnCompletion.committed(canonical);
        }
        DisconnectReturnReceipt receipt = this._disconnectReturnStore.receipt(characterId).orElse(null);
        if (receipt != null && effectiveContext.target() != null) {
            if (!this.returnAttemptCurrent(character, effectiveContext)) {
                return DisconnectReturnCompletion.retryable(canonical);
            }
            AutomatoneEntity positioned = this.moveCanonicalToReturnTarget(
                    character, canonical, effectiveContext.target(), effectiveContext);
            if (positioned == null) {
                return DisconnectReturnCompletion.retryable(canonical);
            }
            canonical = positioned;
        }
        if (effectiveContext.receiptId() != null
                && !effectiveContext.receiptId().equals(receiptId)) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        CompanionRestoreContext context = effectiveContext.receiptId() == null
                ? new CompanionRestoreContext(
                        effectiveContext.trigger(), effectiveContext.spawnReason(), characterId,
                        receiptId, effectiveContext.attemptGeneration(),
                        effectiveContext.ownerConnectionEpoch(), effectiveContext.deadlineTick(),
                        effectiveContext.configEnabled(), effectiveContext.target())
                : effectiveContext;
        if (!this.returnAttemptCurrent(character, context)) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        DisconnectReturnStore.Claim acceptedClaim = this._disconnectReturnClaims.get(characterId);
        if (acceptedClaim == null) {
            // A claim must have been installed before reconciliation/spawn. Never claim lazily
            // after a canonical body has already been admitted.
            return DisconnectReturnCompletion.retryable(canonical);
        }
        CompanionLocationTracker.record(
                canonical.getUUID(), canonical.level().dimension(), canonical.blockPosition());
        // Checkpoint A: canonical mapping/provenance/hint are durable while the receipt remains retryable.
        try {
            this.writeToNbt();
        } catch (RuntimeException checkpointAFailure) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        if (!this.returnAttemptCurrent(character, effectiveContext)) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        if (!this.retireAdmittedReturnBody(characterId, effectiveContext)) {
            // A cross-level replacement remains controller-less and the old body remains quiescent
            // until retirement succeeds; never consume the receipt or open a dual-controller window.
            return DisconnectReturnCompletion.retryable(canonical);
        }
        CompoundTag ownerRootBeforeB = ((IEntityPersistentData) this._player).getPersistentData().copy();
        DisconnectReturnStore.StateSnapshot storeBeforeB = this._disconnectReturnStore.snapshot();
        if (!this._disconnectReturnStore.consume(acceptedClaim)) {
            return DisconnectReturnCompletion.retryable(canonical);
        }
        if (canonical.controller != null) {
            try {
                this.deliverPendingModelNote(character, canonical);
            } catch (RuntimeException modelFailure) {
                LOGGER.warn("Could not deliver disconnect-return model notice owner={} characterId={}",
                        this._player.getUUID(), characterId);
            }
        }
        if (!automatic) {
            UUID barrier = this.manualDismissBarrier(character);
            if (barrier != null) {
                this.clearManualDismissBarrier(character, barrier);
            }
        }
        // Checkpoint B: only now retire the matching receipt and manual generation.
        try {
            this._disconnectReturnClaims.remove(characterId, acceptedClaim);
            this.writeToNbt();
            this.deliverPendingDisconnectReturnNotices(false);
            this._terminalReturnFallbacks.remove(characterId, effectiveContext.attemptGeneration());
            DisconnectReturnCompletion completion = DisconnectReturnCompletion.committed(canonical);
            this.finalizeReturnRetirementRecordAfterCheckpointB(characterId, canonical, completion);
            return completion;
        } catch (RuntimeException checkpointBFailure) {
            // Restore the complete raw root + Java receipt/barrier/claim state for replay. The
            // admitted canonical body is deliberately left alive and mapped.
            replaceRoot(((IEntityPersistentData) this._player).getPersistentData(), ownerRootBeforeB);
            this._disconnectReturnStore.restore(storeBeforeB);
            this._disconnectReturnClaims.put(characterId, acceptedClaim);
            // The raw-root restore above also restores the exact barrier generation; no new UUID
            // is allocated on a failed retirement.
            try {
                this.deliverPendingDisconnectReturnNotices(false);
            } catch (RuntimeException noticeFailure) {
                LOGGER.warn("Could not deliver disconnect-return notice after checkpoint retry owner={} characterId={}",
                        this._player.getUUID(), characterId);
            }
            return DisconnectReturnCompletion.retryable(canonical);
        }
    }

    /** Retires only a READY retirement record after checkpoint B has committed durable receipt state. */
    private void finalizeReturnRetirementRecordAfterCheckpointB(
            String characterId,
            AutomatoneEntity canonical,
            DisconnectReturnCompletion completion) {
        PendingReturnRetirement retirement = this._pendingReturnRetirements.get(characterId);
        boolean canonicalLive = canonical != null && canonical.isAlive() && !canonical.isRemoved();
        boolean controllerInitialized = canonical != null && canonical.controller != null;
        boolean canonicalUnquiesced = canonical != null && !canonical.isLifecycleQuiescent();
        boolean bindingConfirmed = controllerInitialized
                && canonical.controller.hasCanonicalDefaultStateBinding();
        if (retirement != null
                && retirement.stage == ReturnRetirementStage.READY_FOR_CHECKPOINT_B
                && retirementRecordRemovalAllowed(
                        canonicalLive,
                        controllerInitialized,
                        canonicalUnquiesced,
                        bindingConfirmed,
                        completion)) {
            this._pendingReturnRetirements.remove(characterId, retirement);
        }
    }

    /** Retires a superseded cross-level body only after checkpoint A has admitted its replacement. */
    private boolean retireAdmittedReturnBody(
            String characterId, CompanionRestoreContext restoreContext) {
        PendingReturnRetirement retirement = this._pendingReturnRetirements.get(characterId);
        if (retirement == null) {
            return true;
        }
        if (retirement.stage == ReturnRetirementStage.TYPED_RECOVERY) {
            return this.recoverPendingReturnRetirement(retirement, "staged_recovery");
        }
        Character character = retirement.character;
        UUID expectedCanonicalUuid = retirement.canonicalUuid;
        boolean checkpointBAlreadyCommitted = retirement.stage == ReturnRetirementStage.READY_FOR_CHECKPOINT_B
                && this._disconnectReturnStore.receipt(characterId).isEmpty();
        if ((!checkpointBAlreadyCommitted && !this.returnAttemptCurrent(character, restoreContext))
                || !expectedCanonicalUuid.equals(this._companionMap.get(character.name()))) {
            return false;
        }
        Located replacement = this.resolveLoadedCompanion(expectedCanonicalUuid);
        if (replacement == null || !replacement.entity().isAlive()
                || replacement.entity().isRemoved()) {
            return false;
        }
        AutomatoneEntity oldBody = retirement.oldBody;
        try {
            switch (retirement.stage) {
                case RETIRE_OLD_BODY -> {
                    if (!this.returnAttemptCurrent(character, restoreContext)) {
                        return false;
                    }
                    if (oldBody.controller != null) {
                        oldBody.controller.stop();
                        oldBody.controller.unregisterFromGlobalRegistry();
                    }
                    ConversationManager.despwnCompanion(oldBody.getUUID());
                    CompanionLocationTracker.clear(oldBody.getUUID());
                    if (!oldBody.isRemoved()) {
                        oldBody.discard();
                    }
                    if (!oldBody.isRemoved()) {
                        return false;
                    }
                    // The old body is now terminal and no longer a registry authority. Clearing the
                    // Java reference also makes later retries idempotent if vanilla invokes remove hooks.
                    oldBody.controller = null;
                    retirement.stage = ReturnRetirementStage.INITIALIZE_REPLACEMENT_CONTROLLER;
                    return this.retireAdmittedReturnBody(characterId, restoreContext);
                }
                case INITIALIZE_REPLACEMENT_CONTROLLER -> {
                    if (!this.returnAttemptCurrent(character, restoreContext)) {
                        return false;
                    }
                    if (replacement.entity().controller == null) {
                        replacement.entity().initializeManagedController(this._player);
                    }
                    if (replacement.entity().controller == null) {
                        return false;
                    }
                    try {
                        // Controller construction is the durable phase boundary. A lifecycle greeting
                        // failure after construction must not recreate/register a second controller.
                        replacement.entity().finishManagedSpawnInitialization(
                                restoreContext.spawnReason(), null, this._player);
                    } catch (RuntimeException lifecycleFailure) {
                        LOGGER.warn("Replacement lifecycle message failed after controller init owner={} characterId={}",
                                this._player.getUUID(), characterId);
                        this.reportPostCommitLifecycleDegradation(
                                replacement.entity(), retirement.character);
                    }
                    retirement.stage = ReturnRetirementStage.AUTHORIZE_REPLACEMENT_BINDING;
                    return this.retireAdmittedReturnBody(characterId, restoreContext);
                }
                case AUTHORIZE_REPLACEMENT_BINDING -> {
                    if (!this.returnAttemptCurrent(character, restoreContext)
                            || replacement.entity().controller == null) {
                        return false;
                    }
                    if (!replacement.entity().controller.authorizeCompanionDefaultStateBinding(
                            this._player.getUUID(), this._player.getGameProfile().getName())) {
                        return false;
                    }
                    // All three phases have succeeded. Keep the record until checkpoint B commits.
                    retirement.canonicalUuid = expectedCanonicalUuid;
                    retirement.stage = ReturnRetirementStage.READY_FOR_CHECKPOINT_B;
                    return true;
                }
                case READY_FOR_CHECKPOINT_B -> {
                    if (replacement.entity().controller == null
                            || !replacement.entity().isAlive()
                            || replacement.entity().isRemoved()) {
                        return false;
                    }
                    if (!replacement.entity().controller.hasCanonicalDefaultStateBinding()
                            && !replacement.entity().controller.authorizeCompanionDefaultStateBinding(
                                    this._player.getUUID(), this._player.getGameProfile().getName())) {
                        return false;
                    }
                    // Binding is confirmed by the controller authorization API; no record removal
                    // occurs here because checkpoint B still owns receipt/claim retirement.
                    return replacement.entity().controller.hasCanonicalDefaultStateBinding();
                }
                case TYPED_RECOVERY -> {
                    return this.recoverPendingReturnRetirement(retirement, "staged_recovery");
                }
            }
            return false;
        } catch (RuntimeException retirementFailure) {
            LOGGER.warn("Deferred retirement of superseded disconnect-return body owner={} characterId={}",
                    this._player.getUUID(), characterId);
            return false;
        }
    }

    /**
     * Typed recovery for a retirement whose canonical UUID changed or whose bounded phase retries
     * were exhausted. The record is not dropped as a side effect: reconciliation first chooses a
     * current canonical (or queues a typed unresolved/conflict outcome), then every recorded body is
     * either retained as an explicitly controller-less quarantine or discarded as a noncanonical.
     */
    private boolean recoverPendingReturnRetirement(
            PendingReturnRetirement retirement, String reason) {
        String characterId = stableCharacterId(retirement.character);
        if (characterId == null) {
            return false;
        }
        Character character = retirement.character;
        CompanionRestoreContext ordinaryContext = this.ineligibleRestoreContext(
                character,
                CompanionRestoreContext.RestoreTrigger.ORDINARY_RECONCILIATION,
                SpawnReason.RETURNING);
        if (ordinaryContext == null) {
            return false;
        }
        UUID mappedUuid = this._companionMap.get(character.name());
        Located mapped = this.resolveLoadedCompanion(mappedUuid);
        ReconciliationOutcome outcome;
        try {
            // Keep the retirement record installed while this typed pass runs: executeReconciliation
            // will not authorize a second controller until the recorded bodies are reconciled below.
            outcome = this.reconcileCompanion(
                    character, mappedUuid, mapped, false, true, true, ordinaryContext);
        } catch (RuntimeException reconciliationFailure) {
            LOGGER.warn("Typed retirement recovery failed owner={} characterId={} reason={}",
                    this._player.getUUID(), characterId, boundedSingleLine(reason, 64));
            return false;
        }
        AutomatoneEntity canonical = outcome.canonical();
        List<Located> identityMatches = this.resolveLoadedCompanionsByIdentity(character);
        if (canonical == null) {
            // No body was admitted. Stop both recorded controllers and leave their stable identities
            // loaded but quarantined for the next typed reconciliation; retain this record as the
            // recovery owner so quarantining cannot create a zero-authority/drop-record terminal path.
            if (!retirement.recoveryConflictReported) {
                this.reportIdentityConflict(character, mapped, identityMatches);
                retirement.recoveryConflictReported = true;
            }
            boolean oldQuarantined = this.quarantineReturnBody(retirement.oldBody);
            Located replacement = this.resolveLoadedCompanion(retirement.replacementUuid);
            boolean replacementQuarantined = replacement == null
                    || this.quarantineReturnBody(replacement.entity());
            if (!oldQuarantined || !replacementQuarantined) {
                return false;
            }
            retirement.stage = ReturnRetirementStage.TYPED_RECOVERY;
            retirement.ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
            return false;
        }
        try {
            if (!this.quarantineReturnBodyIfNoncanonical(retirement.oldBody, canonical)
                    || !this.quarantineReturnBodyIfNoncanonical(
                            this.resolveLoadedCompanion(retirement.replacementUuid) == null
                                    ? null
                                    : this.resolveLoadedCompanion(retirement.replacementUuid).entity(),
                            canonical)) {
                return false;
            }
            boolean controllerCreated = canonical.controller == null;
            if (controllerCreated) {
                canonical.initializeManagedController(this._player);
            }
            if (canonical.controller == null
                    || !canonical.isAlive() || canonical.isRemoved()) {
                return false;
            }
            if (controllerCreated) {
                try {
                    canonical.finishManagedSpawnInitialization(
                            retirement.restoreContext.spawnReason(), null, this._player);
                } catch (RuntimeException lifecycleFailure) {
                    this.reportPostCommitLifecycleDegradation(canonical, character);
                }
            }
            canonical.reattachOwner(this._player);
            canonical.setLifecycleQuiescent(false);
            if (!canonical.controller.authorizeCompanionDefaultStateBinding(
                    this._player.getUUID(), this._player.getGameProfile().getName())) {
                return false;
            }
            retirement.canonicalUuid = canonical.getUUID();
            retirement.stage = ReturnRetirementStage.READY_FOR_CHECKPOINT_B;
            return true;
        } catch (RuntimeException recoveryFailure) {
            LOGGER.warn("Typed retirement canonical recovery failed owner={} characterId={} reason={}",
                    this._player.getUUID(), characterId, boundedSingleLine(reason, 64));
            return false;
        }
    }

    /** Quarantines a body without deleting its inventory receipt or stable identity. */
    private boolean quarantineReturnBody(AutomatoneEntity body) {
        if (body == null || body.isRemoved()) {
            return true;
        }
        try {
            body.setLifecycleQuiescent(true);
            if (body.controller != null) {
                body.controller.stop();
                body.controller.unregisterFromGlobalRegistry();
                body.controller = null;
            }
            ConversationManager.despwnCompanion(body.getUUID());
            CompanionLocationTracker.record(
                    body.getUUID(), body.level().dimension(), body.blockPosition());
            return true;
        } catch (RuntimeException quarantineFailure) {
            LOGGER.warn("Could not quarantine retirement body owner={} uuid={}",
                    this._player.getUUID(), body.getUUID());
            return false;
        }
    }

    private boolean quarantineReturnBodyIfNoncanonical(
            AutomatoneEntity body, AutomatoneEntity canonical) {
        return body == null || body == canonical || this.quarantineReturnBody(body);
    }

    private CompanionReturnPositionResolver.Result resolveReturnTarget(
            DisconnectReturnReceipt receipt) {
        if (receipt == null || this._player.getServer() == null) {
            return new CompanionReturnPositionResolver.Result(
                    CompanionReturnPositionResolver.ResultKind.INVALID_RECEIPT, null, "missing_server");
        }
        ResourceLocation id = ResourceLocation.tryParse(receipt.dimension());
        if (id == null) {
            return new CompanionReturnPositionResolver.Result(
                    CompanionReturnPositionResolver.ResultKind.FALLBACK_NEAR_OWNER, null, "invalid_dimension");
        }
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
        ServerLevel level = this._player.getServer().getLevel(key);
        if (level == null) {
            return new CompanionReturnPositionResolver.Result(
                    CompanionReturnPositionResolver.ResultKind.FALLBACK_NEAR_OWNER, null, "unknown_dimension");
        }
        return CompanionReturnPositionResolver.resolve(level, receipt);
    }

    private AutomatoneEntity moveCanonicalToReturnTarget(
            Character character,
            AutomatoneEntity canonical,
            CompanionRestoreContext.SpawnTarget target,
            CompanionRestoreContext restoreContext) {
        if (canonical == null || target == null) {
            return canonical;
        }
        String stableId = stableCharacterId(character);
        if (stableId == null) {
            return null;
        }
        if (restoreContext == null || !this.returnAttemptCurrent(character, restoreContext)) {
            return null;
        }
        if (canonical.level() == target.level()) {
            if (!this.returnAttemptCurrent(character, restoreContext)) {
                return null;
            }
            canonical.moveTo(target.position().x(), target.position().y(), target.position().z(),
                    target.yaw(), target.pitch());
            return canonical;
        }
        PersistentDataManager.InventoryStateReceipt state =
                PersistentDataManager.captureInventoryStateNow(canonical);
        if (!state.ready() || state.state() == null) {
            return null;
        }
        if (!this.returnAttemptCurrent(character, restoreContext)) {
            return null;
        }
        try {
            if (!this.returnAttemptCurrent(character, restoreContext)) {
                return null;
            }
            AutomatoneEntity replacement = this.spawnCompanionVerified(
                    character, SpawnReason.DIMENSION_RELOCATE, null,
                    this.carryCurrentLineage(character, canonical.getUUID(), state.state()), target,
                    restoreContext, true).entity();
            canonical.setLifecycleQuiescent(true);
            this._pendingReturnRetirements.put(
                    stableId,
                    new PendingReturnRetirement(character, canonical, replacement.getUUID(), restoreContext));
            return replacement;
        } catch (RuntimeException replacementFailure) {
            LOGGER.warn("Disconnect-return remote replacement was rejected owner={} characterId={}",
                    this._player.getUUID(), stableCharacterId(character));
            return null;
        }
    }

    private RestorationPreflight restorationPreflight(Character character, boolean automatic) {
        Optional<Component> deny = CompanionSpawnPolicy.denial(this._player, character, this);
        if (deny.isPresent()) {
            this._player.sendSystemMessage(deny.get());
            return RestorationPreflight.denied();
        }
        UUID manualDismissBarrier = this.manualDismissBarrier(character);
        if (automatic && manualDismissBarrier != null) {
            UUID currentMapped = this._companionMap.get(character.name());
            this.queuePendingManualDismiss(
                    character, currentMapped != null ? currentMapped : manualDismissBarrier);
            LOGGER.info("Automatic companion restore blocked by explicit-dismiss barrier for character={}",
                    character.name());
            return RestorationPreflight.denied();
        }
        if (!automatic && manualDismissBarrier != null) {
            // An explicit summon deliberately supersedes the pending cleanup attempt. The persisted
            // barrier itself remains until reconciliation has an accepted canonical receipt.
            this._pendingManualDismissals.remove(character.name());
        }
        CompoundTag exactSnapshot = this.exactSnapshotState(character);
        if (automatic && exactSnapshot != null
                && exactSnapshot.getBoolean(KEY_MANUAL_SUMMON_REQUIRED)) {
            LOGGER.info("Automatic companion restore deferred until explicit summon for character={}",
                    character.name());
            return RestorationPreflight.denied();
        }
        return new RestorationPreflight(true, manualDismissBarrier);
    }

    private CompanionRestoreContext restoreContextFor(Character character, boolean automatic) {
        String characterId = stableCharacterId(character);
        if (characterId == null) {
            return null;
        }
        UUID receiptId = this._disconnectReturnStore.receipt(characterId)
                .map(DisconnectReturnReceipt::receiptId).orElse(null);
        DisconnectReturnStore.Claim activeClaim = this._disconnectReturnClaims.get(characterId);
        UUID attemptGeneration = activeClaim == null
                ? UUID.randomUUID() : activeClaim.attemptGeneration();
        long connectionEpoch = activeClaim == null
                ? this._ownerConnectionEpoch : activeClaim.ownerConnectionEpoch();
        return new CompanionRestoreContext(
                automatic
                        ? CompanionRestoreContext.RestoreTrigger.OWNER_JOIN_AUTO
                        : CompanionRestoreContext.RestoreTrigger.MANUAL_CONNECT,
                SpawnReason.RETURNING,
                characterId,
                receiptId,
                attemptGeneration,
                connectionEpoch,
                (this._player.level() == null ? 0L : this._player.level().getGameTime())
                        + MAX_RELOAD_RETRY_TICKS,
                this.returnLocationEnabled(),
                null);
    }

    private CompanionRestoreContext ineligibleRestoreContext(
            Character character,
            CompanionRestoreContext.RestoreTrigger trigger,
            SpawnReason reason) {
        String characterId = stableCharacterId(character);
        if (characterId == null) {
            return null;
        }
        long nowTick = this._player.level() == null ? 0L : this._player.level().getGameTime();
        return CompanionRestoreContext.ineligible(
                characterId, trigger, reason, this._ownerConnectionEpoch, nowTick,
                this.returnLocationEnabled());
    }

    /** Resolves and authorizes a saved target before reconciliation may move, replace, or spawn. */
    private ReturnTargetPreparation prepareReturnTarget(
            Character character,
            UUID mappedUuid,
            CompanionRestoreContext restoreContext) {
        if (restoreContext == null || !restoreContext.canInspectReceipt()) {
            return new ReturnTargetPreparation(
                    restoreContext, ReturnTargetStatus.NOT_APPLICABLE, null);
        }
        if (this.isTerminalReturnFallback(character, restoreContext)) {
            DisconnectReturnReceipt terminalReceipt = this._disconnectReturnStore
                    .receipt(restoreContext.stableCharacterId()).orElse(null);
            if (terminalReceipt == null
                    || (restoreContext.receiptId() != null
                            && !restoreContext.receiptId().equals(terminalReceipt.receiptId()))) {
                return new ReturnTargetPreparation(
                        restoreContext, ReturnTargetStatus.FALLBACK, null);
            }
            CompanionRestoreContext terminalContext = restoreContext.receiptId() == null
                    ? restoreContext.withReceipt(terminalReceipt.receiptId()) : restoreContext;
            return new ReturnTargetPreparation(
                    terminalContext.withTarget(null), ReturnTargetStatus.FALLBACK, null);
        }
        if (!this.returnAttemptCurrent(character, restoreContext)) {
            return new ReturnTargetPreparation(
                    restoreContext, ReturnTargetStatus.FALLBACK, null);
        }
        String characterId = stableCharacterId(character);
        if (characterId == null || !characterId.equals(restoreContext.stableCharacterId())) {
            return new ReturnTargetPreparation(
                    restoreContext, ReturnTargetStatus.FALLBACK, null);
        }
        DisconnectReturnReceipt receipt = this._disconnectReturnStore.receipt(characterId).orElse(null);
        if (receipt == null) {
            return new ReturnTargetPreparation(
                    restoreContext, ReturnTargetStatus.NOT_APPLICABLE, null);
        }
        if (restoreContext.receiptId() != null && !restoreContext.receiptId().equals(receipt.receiptId())) {
            return new ReturnTargetPreparation(
                    restoreContext, ReturnTargetStatus.FALLBACK, null);
        }
        CompanionRestoreContext receiptContext = restoreContext.receiptId() == null
                ? restoreContext.withReceipt(receipt.receiptId()) : restoreContext;
        if (receiptContext.target() != null) {
            return new ReturnTargetPreparation(
                    receiptContext, ReturnTargetStatus.READY, null);
        }
        if (!this.returnLocationEnabled()) {
            return new ReturnTargetPreparation(
                    receiptContext.withTarget(null), ReturnTargetStatus.FALLBACK, null);
        }
        boolean sourceMatches = mappedUuid == null
                ? this.resolveLoadedCompanionsByIdentity(character).stream()
                        .noneMatch(candidate -> !receipt.sourceEntityUuid().equals(candidate.entity().getUUID()))
                : receipt.sourceEntityUuid().equals(mappedUuid);
        if (!sourceMatches) {
            this.queueReturnNotice(
                    character, receipt.receiptId(), DisconnectReturnNotice.NoticeCode.SAVED_TARGET_UNAVAILABLE);
            return new ReturnTargetPreparation(
                    receiptContext.withTarget(null), ReturnTargetStatus.FALLBACK, null);
        }
        CompanionReturnPositionResolver.Result targetResult = this.resolveReturnTarget(receipt);
        if (targetResult.kind() == CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED) {
            UUID retryUuid = mappedUuid == null ? receipt.sourceEntityUuid() : mappedUuid;
            return new ReturnTargetPreparation(
                    receiptContext.withTarget(null), ReturnTargetStatus.RETRYABLE, retryUuid);
        }
        if (targetResult.valid()) {
            return new ReturnTargetPreparation(
                    receiptContext.withTarget(targetResult.target()), ReturnTargetStatus.READY, null);
        }
        this.queueReturnNotice(
                character, receipt.receiptId(), DisconnectReturnNotice.NoticeCode.SAVED_TARGET_UNAVAILABLE);
        return new ReturnTargetPreparation(
                receiptContext.withTarget(null), ReturnTargetStatus.FALLBACK, null);
    }

    private boolean beginReturnAttempt(
            Character character, CompanionRestoreContext context) {
        if (context == null || context.ownerConnectionEpoch() != this._ownerConnectionEpoch) {
            return false;
        }
        if (!context.canInspectReceipt()) {
            return true;
        }
        if (context.expired(this._player.level() == null ? 0L : this._player.level().getGameTime())
                && !this.terminalReturnAttemptAuthorized(character, context)) {
            return false;
        }
        String characterId = stableCharacterId(character);
        if (characterId == null || !characterId.equals(context.stableCharacterId())) {
            return false;
        }
        if (context.receiptId() == null
                && this._disconnectReturnStore.receipt(characterId).isEmpty()) {
            return true;
        }
        java.util.Optional<DisconnectReturnStore.Claim> claim = this._disconnectReturnStore.claim(context);
        if (claim.isEmpty()) {
            return false;
        }
        DisconnectReturnStore.Claim current = this._disconnectReturnClaims.putIfAbsent(
                characterId, claim.get());
        return current == null || returnClaimMatchesContext(current, context);
    }

    static boolean returnClaimMatchesContext(
            DisconnectReturnStore.Claim claim, CompanionRestoreContext context) {
        return claim != null && context != null
                && claim.stableCharacterId().equals(context.stableCharacterId())
                && claim.receiptId().equals(context.receiptId())
                && claim.attemptGeneration().equals(context.attemptGeneration())
                && claim.trigger() == context.trigger()
                && claim.ownerConnectionEpoch() == context.ownerConnectionEpoch();
    }

    static boolean pendingRestoreContextMatches(
            CompanionRestoreContext first, CompanionRestoreContext second) {
        return first != null && second != null
                && first.trigger() == second.trigger()
                && first.spawnReason() == second.spawnReason()
                && Objects.equals(first.stableCharacterId(), second.stableCharacterId())
                && Objects.equals(first.receiptId(), second.receiptId())
                && Objects.equals(first.attemptGeneration(), second.attemptGeneration())
                && first.ownerConnectionEpoch() == second.ownerConnectionEpoch()
                && first.deadlineTick() == second.deadlineTick()
                && first.configEnabled() == second.configEnabled();
    }

    static boolean pendingReturnTargetShouldReconcile(
            CompanionReturnPositionResolver.ResultKind previousKind,
            CompanionReturnPositionResolver.ResultKind resultKind,
            boolean deadlineExpired) {
        return resultKind != null
                && (deadlineExpired
                        || resultKind != CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED
                                && resultKind != previousKind);
    }

    static boolean pendingExactBodyShouldReconcile(
            boolean mappedLoadedExact,
            boolean exactMatchPresent,
            boolean exactSnapshot,
            boolean mappedUuidPresent,
            CompanionReturnPositionResolver.ResultKind lastReturnTargetKind) {
        return (mappedLoadedExact || exactMatchPresent || (exactSnapshot && !mappedUuidPresent))
                && lastReturnTargetKind
                        != CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED;
    }

    static SpawnAdmissionRetry retryableSpawnAdmissionOutcome(
            boolean deadlineExpired, int fallbackAttemptsLeft) {
        if (!deadlineExpired) {
            return SpawnAdmissionRetry.QUEUED;
        }
        return fallbackAttemptsLeft > 1
                ? SpawnAdmissionRetry.QUEUED
                : SpawnAdmissionRetry.EXHAUSTED;
    }

    private boolean returnAttemptCurrent(
            Character character, CompanionRestoreContext context) {
        if (context == null || context.ownerConnectionEpoch() != this._ownerConnectionEpoch) {
            return false;
        }
        if (!context.canInspectReceipt()) {
            return true;
        }
        if (context.expired(this._player.level() == null ? 0L : this._player.level().getGameTime())
                && !this.terminalReturnAttemptAuthorized(character, context)) {
            return false;
        }
        String characterId = stableCharacterId(character);
        if (characterId == null || !characterId.equals(context.stableCharacterId())) {
            return false;
        }
        DisconnectReturnReceipt receipt = this._disconnectReturnStore.receipt(characterId).orElse(null);
        if (receipt == null && context.receiptId() == null) {
            return true;
        }
        if (receipt == null || (context.receiptId() != null
                && !context.receiptId().equals(receipt.receiptId()))) {
            return false;
        }
        DisconnectReturnStore.Claim claim = this._disconnectReturnClaims.get(characterId);
        if (claim != null && (!claim.receiptId().equals(receipt.receiptId())
                || !claim.attemptGeneration().equals(context.attemptGeneration())
                || claim.trigger() != context.trigger()
                || claim.ownerConnectionEpoch() != context.ownerConnectionEpoch())) {
            return false;
        }
        if (context.manual()) {
            UUID manualGeneration = this.manualDismissGeneration(character);
            if (manualGeneration != null && !manualGeneration.equals(receipt.receiptId())) {
                return false;
            }
        }
        return true;
    }

    /** Exact expired-generation fence shared by returnAttemptCurrent and completion checkpointing. */
    private boolean terminalReturnAttemptAuthorized(
            Character character, CompanionRestoreContext context) {
        if (context == null || !context.canInspectReceipt()
                || !context.expired(this._player.level() == null
                        ? 0L : this._player.level().getGameTime())
                || !this.isTerminalReturnFallback(character, context)
                || context.ownerConnectionEpoch() != this._ownerConnectionEpoch) {
            return false;
        }
        String characterId = stableCharacterId(character);
        if (characterId == null || !characterId.equals(context.stableCharacterId())) {
            return false;
        }
        DisconnectReturnReceipt receipt = this._disconnectReturnStore.receipt(characterId).orElse(null);
        if (receipt == null || (context.receiptId() != null
                && !context.receiptId().equals(receipt.receiptId()))) {
            return false;
        }
        DisconnectReturnStore.Claim claim = this._disconnectReturnClaims.get(characterId);
        return claim != null
                && claim.receiptId().equals(receipt.receiptId())
                && claim.attemptGeneration().equals(context.attemptGeneration())
                && claim.trigger() == context.trigger()
                && claim.ownerConnectionEpoch() == context.ownerConnectionEpoch();
    }

    /** Authorizes the one explicit near-owner fallback after a saved-target retry deadline expires. */
    private boolean authorizeTerminalReturnFallback(
            Character character,
            UUID mappedUuid,
            Located mappedLocated,
            CompanionRestoreContext context) {
        if (mappedUuid == null || context == null || !context.canInspectReceipt()
                || mappedLocated != null
                && mappedLocated.entity().isAlive()
                && !mappedLocated.entity().isRemoved()
                || context.ownerConnectionEpoch() != this._ownerConnectionEpoch
                || !context.expired(this._player.level() == null ? 0L : this._player.level().getGameTime())) {
            return false;
        }
        String characterId = stableCharacterId(character);
        if (characterId == null || !characterId.equals(context.stableCharacterId())) {
            return false;
        }
        DisconnectReturnReceipt receipt = this._disconnectReturnStore.receipt(characterId).orElse(null);
        if (receipt == null || (context.receiptId() != null
                && !context.receiptId().equals(receipt.receiptId()))) {
            return false;
        }
        DisconnectReturnStore.Claim claim = this._disconnectReturnClaims.get(characterId);
        if (claim == null || !claim.receiptId().equals(receipt.receiptId())
                || !claim.attemptGeneration().equals(context.attemptGeneration())
                || claim.trigger() != context.trigger()
                || claim.ownerConnectionEpoch() != context.ownerConnectionEpoch()) {
            return false;
        }
        this._terminalReturnFallbacks.put(characterId, context.attemptGeneration());
        this.queueReturnNotice(
                character, receipt.receiptId(), DisconnectReturnNotice.NoticeCode.SAVED_TARGET_UNAVAILABLE);
        return true;
    }

    /**
     * Verifies the complete terminal fallback fence at the exact point where policy may override an
     * unresolved mapped UUID. The marker alone is not authority: current receipt, expired immutable
     * context, and the installed claim must all still match this owner incarnation and trigger.
     */
    private boolean terminalReturnFallbackAuthorized(
            Character character,
            UUID mappedUuid,
            Located mappedLocated,
            CompanionRestoreContext context) {
        if (mappedUuid == null || context == null || !context.canInspectReceipt()
                || mappedLocated != null
                && mappedLocated.entity().isAlive()
                && !mappedLocated.entity().isRemoved()
                || !context.expired(this._player.level() == null
                        ? 0L : this._player.level().getGameTime())
                || !this.isTerminalReturnFallback(character, context)
                || context.ownerConnectionEpoch() != this._ownerConnectionEpoch) {
            return false;
        }
        return this.terminalReturnAttemptAuthorized(character, context);
    }

    private boolean isTerminalReturnFallback(
            Character character, CompanionRestoreContext context) {
        String characterId = stableCharacterId(character);
        return context != null && characterId != null
                && characterId.equals(context.stableCharacterId())
                && context.attemptGeneration().equals(this._terminalReturnFallbacks.get(characterId));
    }

    /** Releases a terminal fallback only together with its pending owner attempt. */
    private void releaseTerminalFallbackAttempt(
            Character character, CompanionRestoreContext context) {
        String characterId = stableCharacterId(character);
        if (characterId == null || context == null) {
            return;
        }
        DisconnectReturnStore.Claim claim = this._disconnectReturnClaims.get(characterId);
        if (claim != null
                && claim.attemptGeneration().equals(context.attemptGeneration())) {
            this._disconnectReturnClaims.remove(characterId, claim);
        }
        this._terminalReturnFallbacks.remove(characterId, context.attemptGeneration());
    }

    /** Reconciles map, exact stable identity, snapshot and world/state receipts as one commit. */
    private ReconciliationOutcome reconcileCompanion(
            Character character,
            UUID mappedUuid,
            Located mappedLocated,
            boolean repositionExisting,
            boolean scheduleFollowupObservation,
            boolean automaticRequest,
            CompanionRestoreContext restoreContext) {
        ReturnTargetPreparation targetPreparation = this.prepareReturnTarget(
                character, mappedUuid, restoreContext);
        if (targetPreparation.status() == ReturnTargetStatus.RETRYABLE) {
            // Install the immutable receipt claim before parking the retry. Terminal fallback is
            // allowed only to an already-owned attempt; it must never claim lazily after spawning.
            if (!this.beginReturnAttempt(character, targetPreparation.context())) {
                return new ReconciliationOutcome(
                        null, false, CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED,
                        SpawnAdmissionRetry.NONE);
            }
            PendingUnresolved pending = this.queuePendingUnresolved(
                    character, targetPreparation.retryMappedUuid(), targetPreparation.context());
            if (pending != null) {
                pending.lastReturnTargetKind =
                        CompanionReturnPositionResolver.ResultKind.RETRYABLE_UNRESOLVED;
            }
            return new ReconciliationOutcome(
                    null, false, CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED,
                    SpawnAdmissionRetry.NONE);
        }
        restoreContext = targetPreparation.context();
        if (!this.beginReturnAttempt(character, restoreContext)) {
            return new ReconciliationOutcome(
                    null, false, CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED,
                    SpawnAdmissionRetry.NONE);
        }
        List<Located> identityMatches = this.resolveLoadedCompanionsByIdentity(character);
        List<UUID> exactUuids = identityMatches.stream().map(match -> match.entity().getUUID()).toList();
        boolean mappedLoadedExact = mappedLocated != null
                && mappedLocated.entity().isAlive()
                && !mappedLocated.entity().isRemoved()
                && exactUuids.contains(mappedUuid);
        boolean exactSnapshot = this.hasExactDespawnedSnapshot(character);
        CompoundTag authoritativeState = exactSnapshot
                ? this.exactSnapshotState(character) : null;
        boolean terminalFallbackAuthorized = this.terminalReturnFallbackAuthorized(
                character, mappedUuid, mappedLocated, restoreContext);
        CompanionIdentityReconciliationPolicy.Decision decision = terminalFallbackAuthorized
                ? CompanionIdentityReconciliationPolicy.decideTerminalReturnFallback(
                        mappedUuid, mappedLoadedExact, exactSnapshot, exactUuids, true)
                : CompanionIdentityReconciliationPolicy.decide(
                        mappedUuid,
                        mappedLoadedExact,
                        exactSnapshot,
                        exactUuids,
                        this.mappedAuthority(character, mappedUuid),
                        this.unverifiedMappedStateUnchanged(character, mappedUuid, mappedLocated),
                        this.snapshotAuthority(character, authoritativeState));
        // Keep the exact receipt available even on KEEP_MAPPED so a lifecycle note whose first
        // delivery failed is retried before that snapshot/tombstone is consumed.
        SpawnReason restoreReason = authoritativeState != null
                        && authoritativeState.getBoolean(KEY_DEATH_RESTORE)
                ? SpawnReason.DEATH_RESPAWN : SpawnReason.RETURNING;
        String restoreDeathCause = restoreReason == SpawnReason.DEATH_RESPAWN
                ? boundedSingleLine(authoritativeState.getString(KEY_DEATH_CAUSE), 256) : null;
        return this.executeReconciliation(
                character,
                mappedLocated,
                identityMatches,
                decision,
                restoreReason,
                restoreDeathCause,
                authoritativeState,
                repositionExisting,
                scheduleFollowupObservation,
                automaticRequest,
                restoreContext);
    }

    private void queuePendingReload(
            Character character,
            String deferredLifecycleNote,
            CompanionRestoreContext restoreContext) {
        if (character == null || character.name() == null || restoreContext == null) {
            return;
        }
        this._pendingReloads.compute(character.name(), (name, existing) -> {
            String note = deferredLifecycleNote != null
                    ? deferredLifecycleNote
                    : existing == null ? null : existing.deferredLifecycleNote;
            CompanionRestoreContext effectiveContext = restoreContext != null
                    ? restoreContext : existing == null ? null : existing.restoreContext;
            if (effectiveContext == null) {
                return existing;
            }
            return new PendingReload(
                    character, MAX_RELOAD_RETRY_TICKS, note, effectiveContext);
        });
    }

    private PendingUnresolved queuePendingUnresolved(
            Character character,
            UUID mappedUuid,
            CompanionRestoreContext restoreContext) {
        if (character == null || character.name() == null
                || stableCharacterId(character) == null || mappedUuid == null || restoreContext == null) {
            return null;
        }
        PendingUnresolved pending = new PendingUnresolved(
                character, mappedUuid, MAX_UNRESOLVED_RETRY_TICKS, restoreContext);
        PendingUnresolved prior = this._pendingUnresolved.putIfAbsent(character.name(), pending);
        if (prior != null && (!mappedUuid.equals(prior.originalMappedUuid)
                || !pendingRestoreContextMatches(prior.restoreContext, restoreContext))) {
            this._pendingUnresolved.put(character.name(), pending);
            prior = null;
        }
        this.queuePendingModelNote(character, UNRESOLVED_RESTORE_MODEL_NOTE);
        if (prior == null) {
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.restore_deferred_unresolved",
                    character.shortName()));
        }
        this.persistPendingFeedbackBestEffort();
        return prior == null ? pending : prior;
    }

    private CompanionReturnPositionResolver.ResultKind refreshPendingReturnTarget(
            PendingUnresolved pending) {
        CompanionRestoreContext context = pending == null ? null : pending.restoreContext;
        if (context == null || !context.canInspectReceipt()) {
            return null;
        }
        DisconnectReturnReceipt receipt = this._disconnectReturnStore
                .receipt(context.stableCharacterId()).orElse(null);
        if (receipt == null || context.receiptId() == null
                || !context.receiptId().equals(receipt.receiptId())
                || !receipt.sourceEntityUuid().equals(pending.originalMappedUuid)
                || !context.configEnabled() || !this.returnLocationEnabled()) {
            return CompanionReturnPositionResolver.ResultKind.FALLBACK_NEAR_OWNER;
        }
        return this.resolveReturnTarget(receipt).kind();
    }

    private void queuePendingModelNote(Character character, String note) {
        if (character != null) {
            this.queuePendingModelNote(
                    character.name(), stableCharacterId(character), note, false);
        }
    }

    private void queuePendingModelNote(String characterName, String characterId, String note) {
        this.queuePendingModelNote(characterName, characterId, note, false);
    }

    private void queuePendingModelNote(
            String characterName,
            String characterId,
            String note,
            boolean authoritativeCanonicalOnly) {
        String boundedNote = boundedSingleLine(note, 240);
        if (characterName == null || characterName.isBlank()
                || characterId == null || characterId.isBlank() || boundedNote.isEmpty()) {
            return;
        }
        this._pendingModelNotes.compute(characterName, (name, existing) -> {
            if (existing == null || !characterId.equals(existing.characterId())) {
                return new PendingModelNote(
                        characterId,
                        authoritativeCanonicalOnly ? "" : boundedNote,
                        authoritativeCanonicalOnly ? boundedNote : "");
            }
            return new PendingModelNote(
                    characterId,
                    authoritativeCanonicalOnly
                            ? existing.ordinaryNote()
                            : combinePendingNotes(existing.ordinaryNote(), boundedNote),
                    authoritativeCanonicalOnly
                            ? combinePendingNotes(existing.authoritativeNote(), boundedNote)
                            : existing.authoritativeNote());
        });
    }

    /**
     * Queues one fixed migration outcome for delivery after this exact companion next binds canonically.
     * The caller owns the shared service claim; this method only accepts the closed migration vocabulary.
     */
    public boolean queueDefaultStateMigrationNotice(
            String exactCharacterFullName,
            CompanionCharacterId characterId,
            String reasonToken) {
        Optional<String> fixedNote = defaultStateMigrationModelNote(reasonToken);
        if (exactCharacterFullName == null || exactCharacterFullName.isBlank()
                || "(unknown)".equals(exactCharacterFullName)
                || characterId == null || fixedNote.isEmpty()) {
            return false;
        }

        AtomicBoolean queued = new AtomicBoolean(false);
        this._pendingModelNotes.compute(exactCharacterFullName, (name, existing) -> {
            if (existing != null && !characterId.value().equals(existing.characterId())) {
                return existing;
            }
            queued.set(true);
            if (existing == null) {
                return new PendingModelNote(characterId.value(), "", fixedNote.get());
            }
            return new PendingModelNote(
                    existing.characterId(),
                    existing.ordinaryNote(),
                    combinePendingNotes(existing.authoritativeNote(), fixedNote.get()));
        });
        if (queued.get()) {
            this.persistPendingFeedbackBestEffort();
        }
        return queued.get();
    }

    static Optional<String> defaultStateMigrationModelNote(String reasonToken) {
        if (reasonToken == null) {
            return Optional.empty();
        }
        return switch (reasonToken) {
            case "MIGRATION_UNREPRESENTABLE" ->
                    Optional.of(DefaultStateRuntimeEvent.MIGRATION_UNREPRESENTABLE.modelNote());
            case "MIGRATION_SAVE_FAILED" ->
                    Optional.of(DefaultStateRuntimeEvent.MIGRATION_SAVE_FAILED.modelNote());
            default -> Optional.empty();
        };
    }

    static String combinePendingNotes(String existing, String incoming) {
        if (existing == null || existing.isEmpty()) {
            return incoming;
        }
        if (existing.equals(incoming)) {
            return existing;
        }
        // Keep the newest concrete outcome at the front so the bounded slot cannot truncate it
        // behind older recovery context.
        return boundedSingleLine(incoming + " " + existing, 240);
    }

    private void deliverPendingModelNote(Character character, AutomatoneEntity canonical) {
        if (character == null || character.name() == null || canonical == null
                || canonical.controller == null) {
            return;
        }
        PendingModelNote pending = this._pendingModelNotes.get(character.name());
        if (pending == null || !pending.characterId().equals(stableCharacterId(character))) {
            return;
        }
        if (!this.deliverPendingOrdinaryModelNote(character, canonical)) {
            return;
        }
        pending = this._pendingModelNotes.get(character.name());
        if (pending == null || !pending.characterId().equals(stableCharacterId(character))
                || pending.authoritativeNote().isEmpty()) {
            return;
        }
        // This full method is called only after a reconciliation decision has an accepted canonical
        // receipt. The slot must not depend on AUTHORITATIVE provenance (which may intentionally remain
        // legacy/unverified to protect late bodies); it depends on canonical selection this turn.
        this.deliverPendingModelNoteSlot(
                character, canonical, pending.authoritativeNote(), true);
    }

    private boolean deliverPendingOrdinaryModelNote(
            Character character, AutomatoneEntity canonical) {
        if (character == null || character.name() == null || canonical == null
                || canonical.controller == null) {
            return false;
        }
        PendingModelNote pending = this._pendingModelNotes.get(character.name());
        if (pending == null || !pending.characterId().equals(stableCharacterId(character))
                || pending.ordinaryNote().isEmpty()) {
            return true;
        }
        return this.deliverPendingModelNoteSlot(
                character, canonical, pending.ordinaryNote(), false);
    }

    private boolean deliverPendingModelNoteSlot(
            Character character,
            AutomatoneEntity canonical,
            String note,
            boolean authoritativeSlot) {
        try {
            AiConversationFeedback.deferInfo(canonical.controller, note);
            this._pendingModelNotes.computeIfPresent(character.name(), (name, current) -> {
                if (!current.characterId().equals(stableCharacterId(character))) {
                    return current;
                }
                PendingModelNote updated = authoritativeSlot
                        ? new PendingModelNote(
                                current.characterId(), current.ordinaryNote(), "")
                        : new PendingModelNote(
                                current.characterId(), "", current.authoritativeNote());
                return updated.empty() ? null : updated;
            });
            return true;
        } catch (RuntimeException modelFeedbackFailure) {
            LOGGER.warn("Could not deliver pending recovery note owner={} characterId={}",
                    this._player.getUUID(), stableCharacterId(character), modelFeedbackFailure);
            return false;
        }
    }

    private void reportIdentityConflict(
            Character character, Located mappedLocated, List<Located> identityMatches) {
        String characterId = stableCharacterId(character);
        this.queuePendingModelNote(
                character.name(), characterId, IDENTITY_CONFLICT_MODEL_NOTE, true);
        AutomatoneEntity feedbackTarget = mappedLocated == null ? null : mappedLocated.entity();
        this.notifyIdentityConflictModel(feedbackTarget, characterId);
        if (identityMatches != null) {
            for (Located identityMatch : identityMatches) {
                if (identityMatch != null && identityMatch.entity() != feedbackTarget) {
                    this.notifyIdentityConflictModel(identityMatch.entity(), characterId);
                }
            }
        }
        if (characterId != null && this._reportedIdentityConflicts.add(characterId)) {
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.restore_identity_conflict",
                    character.shortName()));
        }
        LOGGER.warn("Preserved unresolved companion identity conflict owner={} characterId={}",
                this._player.getUUID(), characterId);
        this.persistPendingFeedbackBestEffort();
    }

    private void notifyIdentityConflictModel(AutomatoneEntity target, String characterId) {
        if (target == null || target.controller == null) {
            return;
        }
        try {
            AiConversationFeedback.deferInfo(target.controller, IDENTITY_CONFLICT_MODEL_NOTE);
        } catch (RuntimeException modelFeedbackFailure) {
            LOGGER.warn("Could not report identity conflict to live model owner={} characterId={}",
                    this._player.getUUID(), characterId, modelFeedbackFailure);
        }
    }

    private void queuePendingManualDismiss(Character character, UUID mappedUuid) {
        if (character == null || character.name() == null || mappedUuid == null) {
            return;
        }
        this._pendingManualDismissals.compute(character.name(), (name, existing) ->
                existing != null && mappedUuid.equals(existing.mappedUuid)
                        ? existing
                        : new PendingManualDismiss(character, mappedUuid, MAX_RELOAD_RETRY_TICKS));
        this.resolveViaLocationHint(mappedUuid);
    }

    private UUID manualDismissBarrier(Character character) {
        if (character == null || character.name() == null || stableCharacterId(character) == null) {
            return null;
        }
        CompoundTag playerTag = ((IEntityPersistentData) this._player).getPersistentData();
        CompoundTag barriers = playerTag.getCompound(KEY_MANUAL_DISMISS_BARRIERS);
        if (!barriers.contains(character.name(), 10)) {
            return null;
        }
        CompoundTag barrier = barriers.getCompound(character.name());
        if (!barrier.hasUUID(KEY_BARRIER_OWNER)
                || !this._player.getUUID().equals(barrier.getUUID(KEY_BARRIER_OWNER))
                || !barrier.hasUUID(KEY_BARRIER_MAPPED_UUID)
                || !barrier.contains(KEY_BARRIER_CHARACTER_ID, 8)
                || !stableCharacterId(character).equals(barrier.getString(KEY_BARRIER_CHARACTER_ID))
                || !barrier.contains(KEY_BARRIER_CHARACTER_NAME, 8)
                || !character.name().equals(barrier.getString(KEY_BARRIER_CHARACTER_NAME))) {
            return null;
        }
        return barrier.getUUID(KEY_BARRIER_MAPPED_UUID);
    }

    private UUID manualDismissGeneration(Character character) {
        if (character == null || character.name() == null || stableCharacterId(character) == null) {
            return null;
        }
        CompoundTag barriers = ((IEntityPersistentData) this._player).getPersistentData()
                .getCompound(KEY_MANUAL_DISMISS_BARRIERS);
        if (!barriers.contains(character.name(), 10)) {
            return null;
        }
        CompoundTag barrier = barriers.getCompound(character.name());
        return barrier.hasUUID(KEY_BARRIER_GENERATION)
                && this._player.getUUID().equals(barrier.getUUID(KEY_BARRIER_OWNER))
                && stableCharacterId(character).equals(barrier.getString(KEY_BARRIER_CHARACTER_ID))
                ? barrier.getUUID(KEY_BARRIER_GENERATION) : null;
    }

    private void storeManualDismissBarrier(Character character, UUID mappedUuid) {
        this.storeManualDismissBarrier(character, mappedUuid, UUID.randomUUID());
    }

    private void storeManualDismissBarrier(Character character, UUID mappedUuid, UUID generation) {
        if (character == null || character.name() == null || stableCharacterId(character) == null) {
            return;
        }
        CompoundTag playerTag = ((IEntityPersistentData) this._player).getPersistentData();
        CompoundTag barriers = playerTag.getCompound(KEY_MANUAL_DISMISS_BARRIERS);
        CompoundTag barrier = new CompoundTag();
        barrier.putUUID(KEY_BARRIER_OWNER, this._player.getUUID());
        barrier.putString(KEY_BARRIER_CHARACTER_ID, stableCharacterId(character));
        barrier.putString(KEY_BARRIER_CHARACTER_NAME, character.name());
        barrier.putUUID(KEY_BARRIER_MAPPED_UUID, mappedUuid == null ? UUID.randomUUID() : mappedUuid);
        barrier.putUUID(KEY_BARRIER_GENERATION, generation == null ? UUID.randomUUID() : generation);
        barriers.put(character.name(), barrier);
        playerTag.put(KEY_MANUAL_DISMISS_BARRIERS, barriers);
    }

    private void clearManualDismissBarrier(Character character, UUID mappedUuid) {
        if (character == null || character.name() == null || mappedUuid == null) {
            return;
        }
        CompoundTag playerTag = ((IEntityPersistentData) this._player).getPersistentData();
        CompoundTag barriers = playerTag.getCompound(KEY_MANUAL_DISMISS_BARRIERS);
        CompoundTag barrier = barriers.getCompound(character.name());
        if (barrier.hasUUID(KEY_BARRIER_OWNER)
                && this._player.getUUID().equals(barrier.getUUID(KEY_BARRIER_OWNER))
                && barrier.contains(KEY_BARRIER_CHARACTER_ID, 8)
                && stableCharacterId(character) != null
                && stableCharacterId(character).equals(barrier.getString(KEY_BARRIER_CHARACTER_ID))
                && barrier.contains(KEY_BARRIER_CHARACTER_NAME, 8)
                && character.name().equals(barrier.getString(KEY_BARRIER_CHARACTER_NAME))) {
            barriers.remove(character.name());
            playerTag.put(KEY_MANUAL_DISMISS_BARRIERS, barriers);
            this._pendingManualDismissals.remove(character.name());
            this._explicitBarrierRestorePending.remove(character.name());
        }
    }

    boolean hasManualDismissIntent(Character character) {
        return this.manualDismissBarrier(character) != null;
    }

    private ReconciliationOutcome executeReconciliation(
            Character character,
            Located mappedLocated,
            List<Located> identityMatches,
            CompanionIdentityReconciliationPolicy.Decision decision,
            SpawnReason spawnReason,
            String deathCause,
            CompoundTag authoritativeState,
            boolean repositionExisting,
            boolean scheduleFollowupObservation,
            boolean automaticRequest) {
        return this.executeReconciliation(character, mappedLocated, identityMatches, decision, spawnReason,
                deathCause, authoritativeState, repositionExisting, scheduleFollowupObservation,
                automaticRequest,
                this.ineligibleRestoreContext(
                        character,
                        CompanionRestoreContext.RestoreTrigger.ORDINARY_RECONCILIATION,
                        spawnReason));
    }

    private ReconciliationOutcome executeReconciliation(
            Character character,
            Located mappedLocated,
            List<Located> identityMatches,
            CompanionIdentityReconciliationPolicy.Decision decision,
            SpawnReason spawnReason,
            String deathCause,
            CompoundTag authoritativeState,
            boolean repositionExisting,
            boolean scheduleFollowupObservation,
            boolean automaticRequest,
        CompanionRestoreContext restoreContext) {
        AutomatoneEntity canonical = null;
        boolean spawnedFresh = false;
        SpawnAdmissionRetry spawnAdmissionRetry = SpawnAdmissionRetry.NONE;
        CompanionIdentityReconciliationPolicy.CanonicalReceipt canonicalReceipt =
                CompanionIdentityReconciliationPolicy.CanonicalReceipt.missing();
        if (!this.returnAttemptCurrent(character, restoreContext)) {
            return new ReconciliationOutcome(
                    null, false, CompanionIdentityReconciliationPolicy.Action.DEFER_UNRESOLVED,
                    SpawnAdmissionRetry.NONE);
        }
        switch (decision.action()) {
            case KEEP_MAPPED -> {
                Located kept = findLocated(identityMatches, decision.canonicalUuid());
                if (kept == null) {
                    kept = mappedLocated;
                }
                canonical = repositionExisting
                        ? this.teleportOrRelocate(character, kept, restoreContext)
                        : this.retainWithoutMoving(kept);
                if (canonical != null) {
                    canonicalReceipt = CompanionIdentityReconciliationPolicy.CanonicalReceipt.existing();
                }
            }
            case ADOPT_LOADED -> {
                Located adopted = findLocated(identityMatches, decision.canonicalUuid());
                if (adopted != null) {
                    if (!this.returnAttemptCurrent(character, restoreContext)) {
                        break;
                    }
                    // Persist the selected live identity before any later cleanup. A failed
                    // cross-dimension relocation leaves this still-live entity recoverable.
                    this.commitCanonical(
                            character,
                            adopted.entity().getUUID(),
                            // A sole currently-loaded body is adoptable without deleting another
                            // receipt, but observation order is not freshness authority. Keep it
                            // legacy/unknown so a later exact body is preserved as a conflict.
                            CompanionCanonicalProvenance.Source.LEGACY_UNKNOWN,
                            null);
                    if (!this.returnAttemptCurrent(character, restoreContext)) {
                        break;
                    }
                    writeToNbt();
                    canonical = repositionExisting
                            ? this.teleportOrRelocate(character, adopted, restoreContext)
                            : this.retainWithoutMoving(adopted);
                    if (canonical != null) {
                        canonicalReceipt = CompanionIdentityReconciliationPolicy.CanonicalReceipt.existing();
                    }
                }
            }
            case SPAWN_FRESH -> {
                try {
                    SpawnedCompanion spawned = this.spawnCompanionVerified(
                            character, spawnReason, deathCause, authoritativeState,
                            restoreContext != null && restoreContext.canInspectReceipt()
                                    ? restoreContext.target() : null,
                            restoreContext);
                    canonical = spawned.entity();
                    canonicalReceipt = spawned.receipt();
                    spawnedFresh = true;
                } catch (RuntimeException spawnFailure) {
                    spawnAdmissionRetry = spawnFailure instanceof RetryableSpawnAdmissionException
                            ? this.queueRetryableReturnSpawn(character, restoreContext)
                            : SpawnAdmissionRetry.NONE;
                    boolean retryQueued = spawnAdmissionRetry == SpawnAdmissionRetry.QUEUED;
                    if (!retryQueued) {
                        this.releaseFailedReturnAttempt(character, restoreContext);
                        this.reportCompanionSpawnFailure(character, spawnFailure);
                        if (automaticRequest
                                && authoritativeState != null
                                && authoritativeState.getBoolean(KEY_DEATH_RESTORE)
                                && !authoritativeState.getBoolean(KEY_MANUAL_SUMMON_REQUIRED)) {
                            this.queueSnapshotRestore(character, restoreContext);
                        }
                        if (!decision.discardAfterSuccess().isEmpty()) {
                            this.deferPreservedRecoveryFailure(identityMatches);
                        }
                    }
                }
            }
            case DEFER_UNRESOLVED -> {
                LOGGER.warn("Deferred companion restoration while mapped identity remains unresolved"
                                + " owner={} characterId={} mappedUuid={}",
                        this._player.getUUID(), stableCharacterId(character), decision.canonicalUuid());
                this.queuePendingUnresolved(
                        character, decision.canonicalUuid(), restoreContext);
            }
            case DEFER_CONFLICT -> {
                this.reportIdentityConflict(character, mappedLocated, identityMatches);
            }
        }

        CompanionIdentityReconciliationPolicy.Completion completion =
                CompanionIdentityReconciliationPolicy.complete(decision, canonicalReceipt);
        if (!completion.canonicalReady()) {
            return new ReconciliationOutcome(
                    null, false, decision.action(), spawnAdmissionRetry);
        }
        this._pendingSnapshotRestores.remove(character.name());
        boolean consumeExactSnapshot = completion.consumeExactSnapshot();
        if (consumeExactSnapshot) {
            // Once the replacement has an accepted world+state receipt, inventory recovery is
            // complete even if model feedback is temporarily unavailable. Move the bounded note to
            // the owner's durable feedback slot before consuming the state receipt; otherwise a
            // feedback exception leaves an unverified replacement conflicting with its own snapshot.
            this.checkpointSnapshotLifecycleNote(character, authoritativeState);
            // exactSnapshot was validated by owner UUID + stable character id above. A malformed or
            // same-name/different-id snapshot is never removed by this recovery path.
            this._despawnedCompanionData.remove(character.name());
            this.markConsumedTombstoneReported(authoritativeState);
        }
        boolean cancelledDuplicateTask = false;
        boolean allPriorControllersUnbound = false;
        for (UUID discardUuid : completion.discardNow()) {
            Located orphan = findLocated(identityMatches, discardUuid);
            if (orphan != null && orphan.entity() != canonical && orphan.entity().isAlive()
                    && !orphan.entity().isRemoved()) {
                cancelledDuplicateTask |= this.discardLoadedIdentityOrphan(orphan.entity());
            }
        }
        // A relocation cannot authorize/bind its replacement while the old controller remains in the
        // global registry. Deferred cross-level return replacements have no controller until checkpoint
        // A admits them and retireAdmittedReturnBody stops/unregisters the old body.
        allPriorControllersUnbound = !this._pendingReturnRetirements.containsKey(stableCharacterId(character));
        if (defaultStateBindingAuthorizationAllowed(
                completion.canonicalReady(), allPriorControllersUnbound)
                && canonical != null && canonical.controller != null) {
            canonical.controller.authorizeCompanionDefaultStateBinding(
                    this._player.getUUID(), this._player.getGameProfile().getName());
        }
        // Atomically checkpoint snapshot consumption and any deferred lifecycle note in the owner's
        // persistent NBT before deleting the independent tombstone receipt.
        writeToNbt();
        if (consumeExactSnapshot) {
            this.deleteConsumedTombstone(character, authoritativeState);
        }
        this.deliverPendingModelNote(character, canonical);
        this.persistPendingFeedbackBestEffort();
        if (scheduleFollowupObservation
                && CompanionIdentityReconciliationPolicy.mayScheduleIdentityObservation(decision)) {
            this.scheduleIdentityRescan(character);
        }
        if (cancelledDuplicateTask) {
            this.reportDuplicateTaskCancellation(
                    character,
                    canonical.controller,
                    "A duplicate companion instance was removed during identity recovery. Any task running"
                            + " on that duplicate was cancelled and did not complete.");
        }
        return new ReconciliationOutcome(
                canonical, spawnedFresh, decision.action(), SpawnAdmissionRetry.NONE);
    }

    static boolean defaultStateBindingAuthorizationAllowed(
            boolean canonicalReceiptAccepted,
            boolean allPriorControllersUnbound) {
        return canonicalReceiptAccepted && allPriorControllersUnbound;
    }

    static boolean retirementRetryCanonicalMatches(UUID expectedReplacement, UUID mappedCanonical) {
        return expectedReplacement != null && expectedReplacement.equals(mappedCanonical);
    }

    static boolean expiredReturnCompletionAllowed(
            boolean expired, boolean exactTerminalFence) {
        return !expired || exactTerminalFence;
    }

    static boolean completionMayReleasePending(DisconnectReturnCompletion completion) {
        return completion != null && completionMayReleasePending(completion.status());
    }

    static boolean completionMayReleasePending(DisconnectReturnCompletionStatus status) {
        return status == DisconnectReturnCompletionStatus.COMMITTED
                || status == DisconnectReturnCompletionStatus.ABANDONED;
    }

    static boolean retirementRecordRemovalAllowed(
            boolean canonicalLive,
            boolean controllerInitialized,
            boolean canonicalUnquiesced,
            boolean bindingConfirmed,
            DisconnectReturnCompletion completion) {
        return canonicalLive
                && controllerInitialized
                && canonicalUnquiesced
                && bindingConfirmed
                && completion != null
                && (completion.status() == DisconnectReturnCompletionStatus.COMMITTED
                        || completion.status() == DisconnectReturnCompletionStatus.ABANDONED);
    }

    private void queueSnapshotRestore(
            Character character, CompanionRestoreContext restoreContext) {
        if (character == null || character.name() == null
                || !this.hasExactDespawnedSnapshot(character) || restoreContext == null) {
            return;
        }
        CompoundTag snapshot = this._despawnedCompanionData.get(character.name());
        if (snapshot == null || !snapshot.getBoolean(KEY_DEATH_RESTORE)
                || snapshot.getBoolean(KEY_MANUAL_SUMMON_REQUIRED)) {
            return;
        }
        this._pendingSnapshotRestores.putIfAbsent(
                character.name(), new PendingSnapshotRestore(character, restoreContext));
    }

    private void checkpointSnapshotLifecycleNote(
            Character character, CompoundTag authoritativeState) {
        String note = PersistentDataManager.lifecycleNote(authoritativeState);
        if (!note.isEmpty()) {
            this.queuePendingModelNote(character, note);
        }
    }

    private void releaseFailedReturnAttempt(
            Character character, CompanionRestoreContext context) {
        String characterId = stableCharacterId(character);
        if (characterId == null || context == null || !context.canInspectReceipt()) {
            return;
        }
        DisconnectReturnStore.Claim claim = this._disconnectReturnClaims.get(characterId);
        if (returnClaimMatchesContext(claim, context)
                && this._disconnectReturnClaims.remove(characterId, claim)) {
            this._terminalReturnFallbacks.remove(characterId, context.attemptGeneration());
        }
    }

    private SpawnAdmissionRetry queueRetryableReturnSpawn(
            Character character, CompanionRestoreContext context) {
        String characterId = stableCharacterId(character);
        if (characterId == null || context == null || !context.canInspectReceipt()) {
            return SpawnAdmissionRetry.NONE;
        }
        DisconnectReturnStore.Claim claim = this._disconnectReturnClaims.get(characterId);
        DisconnectReturnReceipt receipt = this._disconnectReturnStore
                .receipt(characterId).orElse(null);
        if (!returnClaimMatchesContext(claim, context)
                || receipt == null
                || context.receiptId() == null
                || !context.receiptId().equals(receipt.receiptId())) {
            return SpawnAdmissionRetry.NONE;
        }
        PendingUnresolved pending = this.queuePendingUnresolved(
                character, receipt.sourceEntityUuid(), context.withTarget(null));
        if (pending == null || !pendingRestoreContextMatches(pending.restoreContext, context)) {
            return SpawnAdmissionRetry.NONE;
        }
        long nowTick = this._player.level() == null ? 0L : this._player.level().getGameTime();
        boolean deadlineExpired = context.expired(nowTick);
        SpawnAdmissionRetry outcome = retryableSpawnAdmissionOutcome(
                deadlineExpired, pending.fallbackAttemptsLeft);
        if (deadlineExpired) {
            pending.fallbackAttemptsLeft = Math.max(0, pending.fallbackAttemptsLeft - 1);
        }
        if (outcome == SpawnAdmissionRetry.EXHAUSTED) {
            return outcome;
        }
        // A same-tick visibility race may retain the existing pending object. Re-arm its target
        // transition without replacing it, so its deadline and decremented fallback budget survive.
        pending.lastReturnTargetKind = null;
        return outcome;
    }

    private void markConsumedTombstoneReported(CompoundTag authoritativeState) {
        if (authoritativeState != null && authoritativeState.hasUUID(KEY_TOMBSTONE_UUID)) {
            this._reportedQuarantineTombstones.add(
                    authoritativeState.getUUID(KEY_TOMBSTONE_UUID));
        }
    }

    private void deleteConsumedTombstone(
            Character character, CompoundTag authoritativeState) {
        if (authoritativeState == null || !authoritativeState.hasUUID(KEY_TOMBSTONE_UUID)
                || this._player.getServer() == null || stableCharacterId(character) == null) {
            return;
        }
        UUID consumedUuid = authoritativeState.getUUID(KEY_TOMBSTONE_UUID);
        OfflineDeathTombstoneStorage.deleteExact(
                this._player.getServer(),
                this._player.getUUID(),
                stableCharacterId(character),
                consumedUuid);
        // markConsumedTombstoneReported is persisted before this disk delete, so a failed delete (or
        // a crash between the two receipts) cannot produce a false noncanonical-death report later.
    }

    private CompoundTag exactSnapshotState(Character character) {
        if (character == null || character.name() == null) {
            return null;
        }
        CompoundTag snapshot = this._despawnedCompanionData.get(character.name());
        return snapshot == null ? null : snapshot.copy();
    }

    private List<Character> exactAutomaticDeathSnapshots() {
        List<Character> restores = new ArrayList<>();
        for (Map.Entry<String, CompoundTag> entry
                : List.copyOf(this._despawnedCompanionData.entrySet())) {
            CompoundTag snapshot = entry.getValue();
            if (snapshot == null || !snapshot.getBoolean(KEY_DEATH_RESTORE)
                    || snapshot.getBoolean(KEY_MANUAL_SUMMON_REQUIRED)
                    || !snapshot.contains("character", 10)) {
                continue;
            }
            try {
                Character character = CharacterUtils.readFromNBT(snapshot.getCompound("character"));
                if (character != null && entry.getKey().equals(character.name())
                        && this.hasExactDespawnedSnapshot(character)
                        && PersistentDataManager.isFullStateForIdentity(
                                snapshot, this._player.getUUID(), stableCharacterId(character))) {
                    restores.add(character);
                }
            } catch (RuntimeException malformedSnapshot) {
                LOGGER.warn("Ignoring malformed local death snapshot during owner respawn owner={}",
                        this._player.getUUID());
            }
        }
        return List.copyOf(restores);
    }

    private List<Character> knownCharactersForRecoveryFeedback() {
        Map<String, Character> known = new HashMap<>();
        for (Map.Entry<String, CompoundTag> entry
                : List.copyOf(this._despawnedCompanionData.entrySet())) {
            CompoundTag snapshot = entry.getValue();
            if (snapshot == null || !snapshot.contains("character", 10)) {
                continue;
            }
            try {
                Character character = CharacterUtils.readFromNBT(snapshot.getCompound("character"));
                if (character != null && stableCharacterId(character) != null) {
                    known.put(stableCharacterId(character), character);
                }
            } catch (RuntimeException ignored) {
                // A malformed snapshot is already rejected by the reconciliation path.
            }
        }
        for (UUID mappedUuid : List.copyOf(this._companionMap.values())) {
            Located located = this.resolveLoadedCompanion(mappedUuid);
            if (located != null && located.entity().character != null
                    && this._player.getUUID().equals(
                            OwnerCharacterStoragePaths.ownerUuidOrNull(located.entity()))
                    && stableCharacterId(located.entity().character) != null) {
                known.put(
                        stableCharacterId(located.entity().character),
                        located.entity().character);
            }
        }
        return List.copyOf(known.values());
    }

    private void reportOwnerHandoffDegradation(RuntimeException failure) {
        LOGGER.warn("Companion owner-respawn recovery delayed owner={}",
                this._player.getUUID(), failure);
        try {
            this._canonicalProvenance.forEach((characterName, provenance) -> {
                if (provenance != null && this._player.getUUID().equals(provenance.ownerUuid())
                        && provenance.characterId() != null && !provenance.characterId().isBlank()) {
                    this.queuePendingModelNote(
                            characterName, provenance.characterId(), OWNER_HANDOFF_MODEL_NOTE);
                }
            });
            for (Character character : this.knownCharactersForRecoveryFeedback()) {
                this.queuePendingModelNote(character, OWNER_HANDOFF_MODEL_NOTE);
            }
        } catch (RuntimeException checkpointFailure) {
            LOGGER.warn("Could not collect owner-respawn model feedback targets owner={}",
                    this._player.getUUID(), checkpointFailure);
        }
        if (!this._ownerHandoffFailureReported) {
            this._ownerHandoffFailureReported = true;
            try {
                this._player.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.owner_handoff_degraded"));
            } catch (RuntimeException playerFeedbackFailure) {
                LOGGER.warn("Could not report owner-respawn recovery delay owner={}",
                        this._player.getUUID(), playerFeedbackFailure);
            }
        }
        this.persistPendingFeedbackBestEffort();
    }

    private void persistPendingFeedbackBestEffort() {
        try {
            this.writeToNbt();
        } catch (RuntimeException persistenceFailure) {
            LOGGER.warn("Could not persist bounded companion recovery feedback owner={}",
                    this._player.getUUID(), persistenceFailure);
        }
    }

    private AutomatoneEntity retainWithoutMoving(Located located) {
        if (located == null || !located.entity().isAlive() || located.entity().isRemoved()) {
            return null;
        }
        located.entity().reattachOwner(this._player);
        return located.entity();
    }

    private void deferPreservedRecoveryFailure(List<Located> identityMatches) {
        if (identityMatches == null) {
            return;
        }
        for (Located preserved : identityMatches) {
            if (preserved != null && preserved.entity().isAlive() && !preserved.entity().isRemoved()
                    && preserved.entity().controller != null) {
                try {
                    AiConversationFeedback.deferInfo(
                            preserved.entity().controller,
                            "Companion identity recovery could not establish the replacement, so this loaded"
                                    + " instance was preserved. The recovery did not complete.");
                    return;
                } catch (RuntimeException modelFeedbackFailure) {
                    LOGGER.warn("Could not report preserved recovery failure owner={} uuid={}",
                            this._player.getUUID(), preserved.entity().getUUID(), modelFeedbackFailure);
                }
            }
        }
    }

    private static Located findLocated(List<Located> matches, UUID uuid) {
        if (uuid == null || matches == null) {
            return null;
        }
        for (Located match : matches) {
            if (match != null && uuid.equals(match.entity().getUUID())) {
                return match;
            }
        }
        return null;
    }

    private static String boundedSingleLine(String value, int maximumLength) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String singleLine = value.replace('\r', ' ').replace('\n', ' ').trim();
        return singleLine.length() <= maximumLength
                ? singleLine : singleLine.substring(0, maximumLength);
    }

    private void reportDuplicateTaskCancellation(
            Character character,
            com.player2.playerengine.PlayerEngineController canonicalController,
            String modelMessage) {
        try {
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.duplicate_task_cancelled",
                    character.shortName()));
        } catch (RuntimeException playerFeedbackFailure) {
            LOGGER.warn("Could not report duplicate-task cancellation to owner={} characterId={}",
                    this._player.getUUID(), stableCharacterId(character), playerFeedbackFailure);
        }
        if (canonicalController != null) {
            try {
                AiConversationFeedback.deferInfo(
                        canonicalController, boundedSingleLine(modelMessage, 240));
            } catch (RuntimeException modelFeedbackFailure) {
                LOGGER.warn("Could not defer duplicate-task cancellation owner={} characterId={}",
                        this._player.getUUID(), stableCharacterId(character), modelFeedbackFailure);
            }
        }
    }

    private boolean hasActiveWork(AutomatoneEntity entity) {
        return entity != null
                && entity.controller != null
                && (entity.controller.hasActiveNonIdleUserTask()
                        || AgenticRunRegistry.get(entity.getUUID()).isPresent());
    }

    boolean hasActiveWorkForLifecycle(AutomatoneEntity entity) {
        return this.hasActiveWork(entity);
    }

    /** Pre-vanilla-death authority gate used to prevent duplicate inventory/loot drops. */
    boolean isMappedDeathAuthority(AutomatoneEntity dying) {
        return this.isMappedPersistenceAuthority(dying);
    }

    private boolean isMappedPersistenceAuthority(AutomatoneEntity entity) {
        if (entity == null || entity.character == null || entity.character.name() == null
                || !entity.getUUID().equals(this._companionMap.get(entity.character.name()))
                || !this._player.getUUID().equals(
                        OwnerCharacterStoragePaths.ownerUuidOrNull(entity))) {
            return false;
        }
        String bodyCharacterId = stableCharacterId(entity.character);
        String expectedCharacterId = this.expectedCharacterId(
                entity.character.name(), entity.getUUID());
        return CompanionOwnerIncarnationPolicy.mappedPersistenceCharacterMatches(
                expectedCharacterId, bodyCharacterId);
    }

    /** Generic entity-unload writes may touch shared inventory.dat only for the current exact mapping. */
    static boolean mayPersistCanonicalUnload(AutomatoneEntity entity) {
        if (entity == null || entity.level().isClientSide || entity.level().getServer() == null) {
            return false;
        }
        UUID ownerUuid = OwnerCharacterStoragePaths.ownerUuidOrNull(entity);
        if (ownerUuid == null) {
            return false;
        }
        ServerPlayer currentOwner = entity.level().getServer()
                .getPlayerList().getPlayer(ownerUuid);
        CompanionManager manager = cache.get(ownerUuid.toString());
        return currentOwner != null
                && manager != null
                && manager._player == currentOwner
                && manager.isMappedPersistenceAuthority(entity);
    }

    /**
     * Captures post-vanilla-death inventory only when the dying entity is the mapped exact canonical.
     * Calling this after {@code super.die} preserves keepInventory semantics: kept items remain in the
     * snapshot, while dropped items have already been removed and therefore cannot be duplicated.
     */
    DeathStateReceipt capturePostDeathState(AutomatoneEntity dying) {
        if (dying == null || dying.character == null || dying.character.name() == null) {
            return new DeathStateReceipt(null, false, false, false, null, false);
        }
        UUID mappedUuid = this._companionMap.get(dying.character.name());
        boolean exactIdentity = this.isExactStableIdentity(dying, dying.character);
        boolean mappedAuthority = exactIdentity
                && mappedUuid != null
                && mappedUuid.equals(dying.getUUID())
                && this.isMappedPersistenceAuthority(dying);
        if (!mappedAuthority) {
            PersistentDataManager.InventoryStateReceipt state = exactIdentity
                    ? PersistentDataManager.captureInventoryStateNow(dying)
                    : PersistentDataManager.InventoryStateReceipt.failed();
            CompoundTag quarantinedState = state.ready() && state.state() != null
                    ? CompanionCanonicalProvenance.carryIntoState(
                            state.state(),
                            CompanionCanonicalProvenance.legacyUnknown(
                                    this._player.getUUID(),
                                    stableCharacterId(dying.character),
                                    dying.getUUID()))
                    : null;
            return new DeathStateReceipt(
                    dying.getUUID(),
                    exactIdentity,
                    false,
                    quarantinedState != null,
                    quarantinedState,
                    false);
        }
        PersistentDataManager.InventoryStateReceipt state =
                PersistentDataManager.captureInventoryStateNow(dying);
        CompoundTag lineageState = state.ready() && state.state() != null
                ? this.carryCurrentLineage(
                        dying.character, dying.getUUID(), state.state())
                : null;
        boolean persisted = state.ready()
                && PersistentDataManager.saveInventoryNowWithReceipt(dying);
        if (state.ready() && !persisted) {
            LOGGER.warn("Canonical post-death inventory could not be persisted synchronously for owner={}"
                            + " characterId={}; direct state transfer remains available",
                    this._player.getUUID(), stableCharacterId(dying.character));
        }
        return new DeathStateReceipt(
                dying.getUUID(),
                exactIdentity,
                true,
                lineageState != null,
                lineageState,
                persisted);
    }

    /**
     * Commits a canonical death that must not auto-spawn. The mapped UUID is the authority gate:
     * a historical duplicate can be cleaned up, but can never clear/overwrite the canonical map or
     * store owner+character state.
     */
    TerminalDeathResult reconcileTerminalDeath(
            AutomatoneEntity dying,
            Character character,
            DeathStateReceipt deathState,
            boolean preserveForManualSummon,
            String lifecycleNote,
            String deathCause) {
        if (dying == null || character == null || character.name() == null
                || deathState == null) {
            return new TerminalDeathResult(false, false);
        }
        if (!deathState.mappedAuthority()
                || !dying.getUUID().equals(this._companionMap.get(character.name()))) {
            // Suppressed duplicate drops prevent duping, but must not turn a deliberately preserved
            // ambiguous body into silent inventory deletion. Store its isolated post-death state under
            // the dying UUID; it can never overwrite the owner+character canonical inventory file.
            this.quarantineNoncanonicalDeath(
                    character, deathState, lifecycleNote, deathCause);
            this.cleanupDelayedIdentityExtras(character);
            return new TerminalDeathResult(false, false);
        }
        CompanionIdentityReconciliationPolicy.MappedAuthority dyingAuthority =
                this.mappedAuthority(character, dying.getUUID());

        boolean snapshotReady = !preserveForManualSummon;
        if (preserveForManualSummon) {
            if (!deathState.stateReady() || deathState.inventoryState() == null) {
                this.reportCompanionSpawnFailure(
                        character,
                        new IllegalStateException("Canonical terminal death state was unavailable"));
            } else {
                CompoundTag snapshot = PersistentDataManager.withLifecycleNote(
                        deathState.inventoryState(), lifecycleNote);
                snapshot.putBoolean(KEY_DEATH_RESTORE, true);
                snapshot.putBoolean(KEY_MANUAL_SUMMON_REQUIRED, true);
                if (deathCause != null && !deathCause.isBlank()) {
                    snapshot.putString(KEY_DEATH_CAUSE, deathCause);
                }
                this._despawnedCompanionData.put(character.name(), snapshot);
                snapshotReady = true;
            }
        } else {
            this._despawnedCompanionData.remove(character.name());
        }

        if (!CompanionIdentityReconciliationPolicy.terminalCleanupAuthorized(
                preserveForManualSummon, snapshotReady)) {
            // The dead mapping is imperfect, but it is still stronger than deleting every
            // alternate while no durable manual-restore snapshot exists. Preserve map, bodies,
            // and pending receipts for a later explicit/conflict-aware recovery.
            return new TerminalDeathResult(true, false);
        }

        this.removeCanonical(character.name(), dying.getUUID());
        this._pendingReloads.remove(character.name());
        this._pendingUnresolved.remove(character.name());
        this._pendingSnapshotRestores.remove(character.name());
        String stableId = stableCharacterId(character);
        if (stableId != null) {
            this._pendingIdentityRescans.remove(stableId);
        }
        List<Located> exactSurvivors = this.resolveLoadedCompanionsByIdentity(character);
        if (dyingAuthority == CompanionIdentityReconciliationPolicy.MappedAuthority.AUTHORITATIVE_RECEIPT
                || !preserveForManualSummon) {
            for (Located exact : exactSurvivors) {
                AutomatoneEntity duplicate = exact.entity();
                if (!dying.getUUID().equals(duplicate.getUUID())
                        && duplicate.isAlive() && !duplicate.isRemoved()) {
                    this.discardLoadedIdentityOrphan(duplicate);
                }
            }
        } else if (!exactSurvivors.isEmpty()) {
            this.reportIdentityConflict(character, null, exactSurvivors);
        }
        writeToNbt();
        if (!preserveForManualSummon && this.hasManualDismissIntent(character)) {
            this.clearManualDismissBarrier(character, dying.getUUID());
        }
        return new TerminalDeathResult(true, snapshotReady);
    }

    private void quarantineNoncanonicalDeath(
            Character character,
            DeathStateReceipt deathState,
            String lifecycleNote,
            String deathCause) {
        String taskOutcome = boundedSingleLine(lifecycleNote, 96);
        String quarantinedModelNote = boundedSingleLine(
                NONCANONICAL_DEATH_QUARANTINED_MODEL_NOTE
                        + (taskOutcome.isEmpty() ? "" : " " + taskOutcome),
                240);
        String quarantineFailedModelNote = boundedSingleLine(
                NONCANONICAL_DEATH_QUARANTINE_FAILED_MODEL_NOTE
                        + (taskOutcome.isEmpty() ? "" : " " + taskOutcome),
                240);
        boolean stateReady = deathState != null
                && deathState.stateReady()
                && deathState.inventoryState() != null;
        boolean shouldQuarantine = CompanionIdentityReconciliationPolicy
                .shouldQuarantineNoncanonicalDeath(
                        deathState != null && deathState.exactIdentity(),
                        deathState != null && deathState.mappedAuthority(),
                        stateReady);
        boolean saved = false;
        if (shouldQuarantine && this._player.getServer() != null) {
            try {
                saved = OfflineDeathTombstoneStorage.save(
                        this._player.getServer(),
                        new OfflineDeathTombstoneStorage.Tombstone(
                                this._player.getUUID(),
                                character,
                                stableCharacterId(character),
                                character.name(),
                                deathState.dyingUuid(),
                                deathState.inventoryState(),
                                false,
                                false,
                                false,
                                quarantinedModelNote,
                                deathCause));
            } catch (RuntimeException malformedReceipt) {
                LOGGER.warn("Could not construct noncanonical death quarantine owner={} characterId={}",
                        this._player.getUUID(), stableCharacterId(character), malformedReceipt);
            }
        }
        String modelNote = saved
                ? quarantinedModelNote
                : quarantineFailedModelNote;
        if (saved) {
            // The online path reports this receipt immediately. Persist that fact so reconnect-time
            // tombstone reconciliation cannot repeat the same player/model outcome.
            this._reportedQuarantineTombstones.add(deathState.dyingUuid());
        }
        this.queuePendingModelNote(character, modelNote);
        Located mapped = this.resolveLoadedCompanion(this._companionMap.get(character.name()));
        if (mapped != null && this.isExactStableIdentity(mapped.entity(), character)) {
            this.deliverPendingOrdinaryModelNote(character, mapped.entity());
        }
        try {
            this._player.sendSystemMessage(Component.translatable(
                    saved
                            ? "message.player2npc.companion.noncanonical_death_quarantined"
                            : "message.player2npc.companion.noncanonical_death_quarantine_failed",
                    character.shortName()));
        } catch (RuntimeException playerFeedbackFailure) {
            LOGGER.warn("Could not report noncanonical death quarantine owner={} characterId={}",
                    this._player.getUUID(), stableCharacterId(character), playerFeedbackFailure);
        }
        this.persistPendingFeedbackBestEffort();
    }

    DeathRespawnResult reconcileAfterDeath(
            AutomatoneEntity dying,
            Character character,
            String deathCause,
            DeathStateReceipt deathState,
            boolean interruptedTask) {
        if (dying == null || character == null || character.name() == null) {
            return new DeathRespawnResult(false, false);
        }
        CompanionRestoreContext deathContext = this.ineligibleRestoreContext(
                character, CompanionRestoreContext.RestoreTrigger.DEATH_RECOVERY,
                SpawnReason.DEATH_RESPAWN);
        UUID mappedUuid = this._companionMap.get(character.name());
        Located mappedLocated = this.resolveLoadedCompanion(mappedUuid);
        if (mappedLocated == null && mappedUuid != null && !mappedUuid.equals(dying.getUUID())) {
            mappedLocated = this.resolveViaLocationHint(mappedUuid);
            if (mappedLocated == null && CompanionLocationTracker.get(mappedUuid) != null) {
                this.queuePendingReload(
                        character,
                        interruptedTask ? DEATH_TASK_CANCELLED_MODEL_NOTE : null,
                        deathContext);
                return new DeathRespawnResult(false, false);
            }
        }
        List<Located> identityMatches = this.resolveLoadedCompanionsByIdentity(character);
        List<UUID> exactUuids = identityMatches.stream().map(match -> match.entity().getUUID()).toList();
        boolean mappedLoadedExact = mappedLocated != null
                && mappedLocated.entity().isAlive()
                && !mappedLocated.entity().isRemoved()
                && exactUuids.contains(mappedUuid);
        boolean exactSnapshot = this.hasExactDespawnedSnapshot(character);
        CompoundTag exactSnapshotState = exactSnapshot
                ? this.exactSnapshotState(character) : null;
        boolean dyingIdentityExact = deathState != null && deathState.exactIdentity();
        CompanionIdentityReconciliationPolicy.MappedAuthority currentMappedAuthority =
                this.mappedAuthority(character, mappedUuid);
        CompanionIdentityReconciliationPolicy.MappedAuthority currentSnapshotAuthority =
                this.snapshotAuthority(character, exactSnapshotState);
        boolean currentMappedStateUnchanged =
                this.unverifiedMappedStateUnchanged(character, mappedUuid, mappedLocated);
        CompanionIdentityReconciliationPolicy.Decision decision =
                CompanionIdentityReconciliationPolicy.decideAfterDeath(
                        mappedUuid,
                        dying.getUUID(),
                        dyingIdentityExact,
                        mappedLoadedExact,
                        exactSnapshot,
                        exactUuids,
                        currentMappedAuthority,
                        currentMappedStateUnchanged,
                        currentSnapshotAuthority);

        CompoundTag authoritativeState = null;
        boolean authoritativeSnapshotOverridesUnverifiedDeath = exactSnapshot
                && CompanionIdentityReconciliationPolicy
                        .authoritativeSnapshotMayOverrideDyingState(
                                currentMappedAuthority,
                                currentSnapshotAuthority,
                                currentMappedStateUnchanged);
        if (!authoritativeSnapshotOverridesUnverifiedDeath
                && CompanionIdentityReconciliationPolicy.mayUseDyingState(
                mappedUuid, dying.getUUID(), dyingIdentityExact, decision)) {
            if (deathState == null || !deathState.mappedAuthority()
                    || !deathState.stateReady() || deathState.inventoryState() == null) {
                RuntimeException missingState =
                        new IllegalStateException("Canonical post-death inventory state was unavailable");
                this.reportCompanionSpawnFailure(character, missingState);
                this.deferPreservedRecoveryFailure(identityMatches);
                return new DeathRespawnResult(false, false);
            }
            CompoundTag deathCheckpoint = PersistentDataManager.withLifecycleNote(
                    deathState.inventoryState(),
                    interruptedTask ? DEATH_TASK_CANCELLED_MODEL_NOTE : "");
            deathCheckpoint.putBoolean(KEY_DEATH_RESTORE, true);
            String boundedDeathCause = boundedSingleLine(deathCause, 256);
            if (!boundedDeathCause.isEmpty()) {
                deathCheckpoint.putString(KEY_DEATH_CAUSE, boundedDeathCause);
            }
            this._despawnedCompanionData.put(character.name(), deathCheckpoint);
            writeToNbt();
            authoritativeState = deathCheckpoint;
            // The newly durable exact checkpoint is now part of this transaction and is consumed
            // only after executeReconciliation receives state+world+note acknowledgement.
            decision = new CompanionIdentityReconciliationPolicy.Decision(
                    decision.action(),
                    decision.canonicalUuid(),
                    decision.discardAfterSuccess(),
                    true);
        } else if (decision.action() == CompanionIdentityReconciliationPolicy.Action.SPAWN_FRESH
                && exactSnapshot) {
            authoritativeState = exactSnapshotState;
        }
        if (!CompanionIdentityReconciliationPolicy.deathSpawnAuthorized(
                decision, authoritativeState != null)) {
            RuntimeException missingAuthority =
                    new IllegalStateException("Death recovery had no authoritative inventory state");
            this.reportCompanionSpawnFailure(character, missingAuthority);
            return new DeathRespawnResult(false, false);
        }

        if (deathState != null && deathState.mappedAuthority()
                && mappedUuid != null && mappedUuid.equals(dying.getUUID())
                && authoritativeState != null) {
            // The exact post-death checkpoint is now the authority; the dying UUID is known dead and
            // must not block snapshot retry as an ordinary unresolved live mapping.
            this.removeCanonical(character.name(), mappedUuid);
            this.queueSnapshotRestore(character, deathContext);
            writeToNbt();
        }

        ReconciliationOutcome outcome = this.executeReconciliation(
                character,
                mappedLocated,
                identityMatches,
                decision,
                SpawnReason.DEATH_RESPAWN,
                deathCause,
                authoritativeState,
                false,
                true,
                true,
                deathContext);
        return new DeathRespawnResult(outcome.canonical() != null, outcome.spawnedFresh());
    }

    private boolean isExactStableIdentity(AutomatoneEntity entity, Character requestedCharacter) {
        String requestedId = stableCharacterId(requestedCharacter);
        return entity != null
                && this._player.getUUID().equals(OwnerCharacterStoragePaths.ownerUuidOrNull(entity))
                && requestedId != null
                && requestedId.equals(stableCharacterId(entity.character));
    }

    /** @return whether an active orphan task was cancelled and must be reflected to the canonical model. */
    private boolean discardLoadedIdentityOrphan(AutomatoneEntity orphan) {
        boolean active = this.hasActiveWork(orphan);
        if (orphan.controller != null) {
            // The duplicate's queue is deleted below; report any cancellation to the retained
            // canonical model instead of enqueueing information onto a doomed queue.
            orphan.controller.stop();
            orphan.controller.unregisterFromGlobalRegistry();
        }
        ConversationManager.despwnCompanion(orphan.getUUID());
        CompanionLocationTracker.clear(orphan.getUUID());
        orphan.discard();
        return active;
    }

    private void reportCompanionSpawnFailure(Character character, RuntimeException failure) {
        if (character != null) {
            try {
                this._player.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.relocate_failed", character.shortName()));
            } catch (RuntimeException playerFeedbackFailure) {
                LOGGER.warn("Could not report companion restore failure owner={} characterId={}",
                        this._player.getUUID(), stableCharacterId(character), playerFeedbackFailure);
            }
            try {
                this.queuePendingModelNote(character, RESTORE_FAILURE_MODEL_NOTE);
                this.persistPendingFeedbackBestEffort();
            } catch (RuntimeException modelCheckpointFailure) {
                LOGGER.warn("Could not checkpoint companion restore failure owner={} characterId={}",
                        this._player.getUUID(), stableCharacterId(character), modelCheckpointFailure);
            }
        }
        LOGGER.warn("Failed to establish canonical companion for owner={} characterId={}",
                this._player.getUUID(), stableCharacterId(character), failure);
    }

    /**
     * Act on a resolved, alive companion: same dimension -&gt; teleport in place; different dimension -&gt;
     * relocate via dismiss+respawn (MC {@code moveTo} cannot cross levels). Shared by the direct
     * {@link #ensureCompanionExists} path and the deferred {@link #processReloadRetries} path so both treat
     * a reunion identically (and neither ever clones a still-alive companion).
     */
    private AutomatoneEntity teleportOrRelocate(
            Character character,
            Located located,
            CompanionRestoreContext restoreContext) {
        if (located == null || !located.entity().isAlive() || located.entity().isRemoved()) {
            return null;
        }
        AutomatoneEntity automatone = located.entity();
        if (restoreContext != null && restoreContext.canInspectReceipt()
                && restoreContext.target() != null) {
            if (!this.returnAttemptCurrent(character, restoreContext)) {
                return null;
            }
            return this.moveCanonicalToReturnTarget(
                    character, automatone, restoreContext.target(), restoreContext);
        }
        if (located.level() == this._player.serverLevel()) {
            LOGGER.info("ensureCompanionExists TP");
            if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
                return null;
            }
            // Same dimension: teleport in place (unchanged behavior).
            // Reattach owner: world load / server restart paths build the controller without an owner,
            // and prior teleport-on-rejoin left it unset. Without this, ConversationManager.process
            // skips the bot (owner != null filter) and the user must despawn+resummon to recover.
            automatone.reattachOwner(this._player);
            BlockPos spawnPos = this._player.blockPosition().offset(this._player.getRandom().nextInt(3) - 1, 1, this._player.getRandom().nextInt(3) - 1);
            automatone.moveTo((double) spawnPos.getX() + (double) 0.5F, (double) spawnPos.getY(), (double) spawnPos.getZ() + (double) 0.5F);
            System.out.println("Teleported existing companion: " + character.name() + " for player " + this._player.getName().getString());
            return automatone;
        } else {
            LOGGER.info("ensureCompanionExists RELOCATE");
            if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
                return null;
            }
            // Different dimension: MC moveTo cannot cross levels. Reuse the proven dismiss+respawn
            // path (the exact mechanism run on every relog) to bring the companion to the player's
            // current dimension, preserving inventory through an acknowledged in-memory transfer. The
            // companion UUID changes — already normal on relog.
            return this.relocateAcrossDimension(character, automatone);
        }
    }

    /**
     * Bring a still-alive companion currently loaded in a DIFFERENT dimension to the owner's current
     * dimension. MC {@code moveTo} cannot move an entity between levels, so we reuse the proven
     * dismiss+respawn mechanism, but transactionally: capture authoritative inventory state, construct,
     * synchronously apply it, and verify the replacement in the owner's current level before cleanup.
     * A rejected replacement therefore leaves the original canonical alive and recoverable.
     */
    private AutomatoneEntity relocateAcrossDimension(Character character, AutomatoneEntity oldCompanion) {
        // Reattach first so both persistence and the replacement use the same owner+character path even
        // when this entity was loaded while its owner was offline.
        oldCompanion.reattachOwner(this._player);
        PersistentDataManager.InventoryStateReceipt inventoryState =
                PersistentDataManager.captureInventoryStateNow(oldCompanion);
        boolean interruptedTask = this.hasActiveWork(oldCompanion);
        if (!inventoryState.ready() || inventoryState.state() == null) {
            RuntimeException missingState =
                    new IllegalStateException("Canonical relocation inventory state was unavailable");
            this.reportCompanionSpawnFailure(character, missingState);
            if (oldCompanion.controller != null) {
                AiConversationFeedback.deferInfo(oldCompanion.controller,
                        "You could not relocate because your inventory state could not be transferred."
                                + " You remained in your original dimension.");
            }
            return null;
        }
        if (!PersistentDataManager.saveInventoryNowWithReceipt(oldCompanion)) {
            LOGGER.warn("Relocation inventory could not be persisted synchronously for owner={} characterId={};"
                            + " using acknowledged in-memory transfer",
                    this._player.getUUID(), stableCharacterId(character));
        }
        CompoundTag relocationState = this.carryCurrentLineage(
                character, oldCompanion.getUUID(), inventoryState.state());
        AutomatoneEntity replacement;
        try {
            replacement = this.spawnCompanionVerified(
                    character,
                    SpawnReason.DIMENSION_RELOCATE,
                    null,
                    relocationState).entity();
        } catch (RuntimeException spawnFailure) {
            this.reportCompanionSpawnFailure(character, spawnFailure);
            if (oldCompanion.controller != null) {
                AiConversationFeedback.deferInfo(oldCompanion.controller,
                        "You could not relocate to your owner, so you remained in your original dimension."
                                + " The owner can try summoning you again.");
            }
            return null;
        }
        if (oldCompanion.controller != null) {
            oldCompanion.controller.stopWithRespawnNotification(this._player);
            oldCompanion.controller.unregisterFromGlobalRegistry();
        }
        ConversationManager.despwnCompanion(oldCompanion.getUUID());
        CompanionLocationTracker.clear(oldCompanion.getUUID());
        oldCompanion.discard();
        if (interruptedTask && replacement.controller != null) {
            AiConversationFeedback.deferInfo(replacement.controller,
                    "You were relocated across dimensions while a task was running. That task was cancelled"
                            + " and did not complete.");
        }
        writeToNbt();
        System.out.println("Relocated companion across dimension: " + character.name() + " for player " + this._player.getName().getString());
        return replacement;
    }

    public void spawnCompanion(Character character){
        spawnCompanionVerified(character, SpawnReason.RETURNING, null, null);
    }

    public void spawnCompanion(Character character, SpawnReason reason, String deathCause){
        spawnCompanionVerified(character, reason, deathCause, null);
    }

    private SpawnedCompanion spawnCompanionVerified(
            Character character,
            SpawnReason reason,
            String deathCause,
            CompoundTag authoritativeState){
        return this.spawnCompanionVerified(character, reason, deathCause, authoritativeState, null, null);
    }

    private SpawnedCompanion spawnCompanionVerified(
            Character character,
            SpawnReason reason,
            String deathCause,
            CompoundTag authoritativeState,
            CompanionRestoreContext.SpawnTarget explicitTarget) {
        return this.spawnCompanionVerified(
                character, reason, deathCause, authoritativeState, explicitTarget, null);
    }

    private SpawnedCompanion spawnCompanionVerified(
            Character character,
            SpawnReason reason,
            String deathCause,
            CompoundTag authoritativeState,
            CompanionRestoreContext.SpawnTarget explicitTarget,
            CompanionRestoreContext restoreContext) {
        return this.spawnCompanionVerified(
                character, reason, deathCause, authoritativeState, explicitTarget,
                restoreContext, false);
    }

    private SpawnedCompanion spawnCompanionVerified(
            Character character,
            SpawnReason reason,
            String deathCause,
            CompoundTag authoritativeState,
            CompanionRestoreContext.SpawnTarget explicitTarget,
            CompanionRestoreContext restoreContext,
            boolean deferControllerInitialization) {
        if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
            throw new IllegalStateException("Stale disconnect-return attempt");
        }
        UUID priorMappedUuid = this._companionMap.get(character.name());
        CompanionCanonicalProvenance.Entry priorLineage = authoritativeState == null
                ? this.exactCanonicalProvenance(character, priorMappedUuid)
                : null;
        if (authoritativeState == null && priorMappedUuid != null && priorLineage == null) {
            // Pre-upgrade/corruptly missing provenance is unknown, not permission to mint a new
            // "unchanged" disk baseline while replacing an unresolved mapped body.
            priorLineage = CompanionCanonicalProvenance.legacyUnknown(
                    this._player.getUUID(), stableCharacterId(character), priorMappedUuid);
        }
        ServerLevel targetLevel = explicitTarget == null ? this._player.serverLevel() : explicitTarget.level();
        Vec3 targetPosition = explicitTarget == null
                ? new Vec3(
                        this._player.blockPosition().getX() + this._player.getRandom().nextInt(3) - 0.5D,
                        this._player.blockPosition().getY() + 1.0D,
                        this._player.blockPosition().getZ() + this._player.getRandom().nextInt(3) - 0.5D)
                : explicitTarget.position();
        float targetYaw = explicitTarget == null ? this._player.getYRot() : explicitTarget.yaw();
        float targetPitch = explicitTarget == null ? 0.0F : explicitTarget.pitch();
        AutomatoneEntity newCompanion = new AutomatoneEntity(
                targetLevel,
                character,
                this._player,
                reason,
                deathCause,
                true,
                deferControllerInitialization);
        if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
            this.teardownRejectedSpawn(newCompanion);
            throw new IllegalStateException("Stale disconnect-return attempt");
        }
        PersistentDataManager.InventoryStateReceipt stateReceipt = authoritativeState != null
                ? new PersistentDataManager.InventoryStateReceipt(true, authoritativeState)
                : PersistentDataManager.loadInventoryStateNow(newCompanion);
        boolean stateReady = stateReceipt.ready() && stateReceipt.state() != null
                && PersistentDataManager.applyInventoryStateNow(
                        newCompanion, stateReceipt.state());
        if (!stateReady) {
            this.teardownRejectedSpawn(newCompanion);
            throw new IllegalStateException(
                    "Persisted companion state was unavailable or rejected");
        }
        if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
            this.teardownRejectedSpawn(newCompanion);
            throw new IllegalStateException("Stale disconnect-return attempt");
        }
        newCompanion.moveTo(targetPosition.x(), targetPosition.y(), targetPosition.z(), targetYaw, targetPitch);
        boolean added;
        try {
            if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
                this.teardownRejectedSpawn(newCompanion);
                throw new IllegalStateException("Stale disconnect-return attempt");
            }
            added = targetLevel.addFreshEntity(newCompanion);
        } catch (RuntimeException addFailure) {
            this.teardownRejectedSpawn(newCompanion);
            throw addFailure;
        }
        if (!added) {
            this.teardownRejectedSpawn(newCompanion);
            throw new IllegalStateException("Server rejected companion entity spawn");
        }
        if (targetLevel.getEntity(newCompanion.getUUID()) != newCompanion) {
            this.teardownRejectedSpawn(newCompanion);
            throw new RetryableSpawnAdmissionException(
                    "Spawn admission readback did not return the canonical entity");
        }
        if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
            this.teardownRejectedSpawn(newCompanion);
            throw new IllegalStateException("Stale disconnect-return attempt");
        }
        CompanionCanonicalProvenance.Source canonicalSource;
        CompoundTag fallbackBaseline = null;
        if (authoritativeState != null) {
            CompanionCanonicalProvenance.Entry carriedLineage =
                    CompanionCanonicalProvenance.fromStateOrLegacy(
                            authoritativeState,
                            this._player.getUUID(),
                            stableCharacterId(character),
                            newCompanion.getUUID());
            canonicalSource = carriedLineage.source();
            fallbackBaseline = carriedLineage.baselineMutationState();
        } else {
            PersistentDataManager.InventoryStateReceipt committedState =
                    PersistentDataManager.captureInventoryStateNow(newCompanion);
            if (committedState.ready() && committedState.state() != null) {
                fallbackBaseline = PersistentDataManager.mutationAuthorityFingerprint(
                        committedState.state());
            }
            CompanionCanonicalProvenance.Entry replacementLineage =
                    CompanionCanonicalProvenance.diskBackedReplacement(
                            priorLineage,
                            this._player.getUUID(),
                            stableCharacterId(character),
                            newCompanion.getUUID(),
                            fallbackBaseline);
            canonicalSource = replacementLineage.source();
            fallbackBaseline = replacementLineage.baselineMutationState();
        }
        if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
            this.teardownRejectedSpawn(newCompanion);
            throw new IllegalStateException("Stale disconnect-return attempt before canonical publication");
        }
        this.commitCanonical(character, newCompanion.getUUID(), canonicalSource, fallbackBaseline);
        if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
            // Publication already happened on this server-thread turn; leave the admitted canonical
            // intact and suppress only optional location/controller side effects.
            return new SpawnedCompanion(newCompanion,
                    CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(true, true, stateReady));
        }
        CompanionLocationTracker.record(
                newCompanion.getUUID(), targetLevel.dimension(), newCompanion.blockPosition());
        try {
            if (!deferControllerInitialization) {
                if (restoreContext != null && !this.returnAttemptCurrent(character, restoreContext)) {
                    return new SpawnedCompanion(newCompanion,
                            CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(true, true, stateReady));
                }
                newCompanion.finishManagedSpawnInitialization(reason, deathCause, this._player);
            }
        } catch (RuntimeException lifecycleMessageFailure) {
            // World + full-state receipts are already committed. A greeting failure is a bounded
            // communication degradation, not permission to tear down or duplicate the canonical.
            LOGGER.warn("Canonical companion lifecycle message failed owner={} characterId={}",
                    this._player.getUUID(), stableCharacterId(character), lifecycleMessageFailure);
            this.reportPostCommitLifecycleDegradation(newCompanion, character);
        }
        CompanionIdentityReconciliationPolicy.CanonicalReceipt receipt =
                CompanionIdentityReconciliationPolicy.CanonicalReceipt.spawned(
                        true, true, stateReady);
        return new SpawnedCompanion(newCompanion, receipt);
    }

    /** Post-commit feedback is best-effort and must never invalidate an accepted canonical entity. */
    private void reportPostCommitLifecycleDegradation(
            AutomatoneEntity companion, Character character) {
        try {
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.lifecycle_message_degraded",
                    character.shortName()));
        } catch (RuntimeException playerFeedbackFailure) {
            LOGGER.warn("Could not report lifecycle-message degradation to player owner={} characterId={}",
                    this._player.getUUID(), stableCharacterId(character), playerFeedbackFailure);
        }
        if (companion.controller != null) {
            try {
                AiConversationFeedback.deferInfo(companion.controller,
                        "Your persisted state was restored and you are active, but the initial lifecycle"
                                + " message could not be delivered.");
            } catch (RuntimeException modelFeedbackFailure) {
                LOGGER.warn("Could not defer lifecycle-message degradation owner={} characterId={}",
                        this._player.getUUID(), stableCharacterId(character), modelFeedbackFailure);
            }
        }
    }

    private void teardownRejectedSpawn(AutomatoneEntity rejected) {
        if (rejected.controller != null) {
            rejected.controller.stop();
            rejected.controller.unregisterFromGlobalRegistry();
        }
        ConversationManager.despwnCompanion(rejected.getUUID());
        CompanionLocationTracker.clear(rejected.getUUID());
        rejected.discard();
    }

    public void dismissCompanion(String characterName) {
        this.dismissCompanion(characterName, true, null);
    }

    public void dismissCompanion(Character character) {
        if (character != null) {
            this.disconnectCompanionManually(character);
        }
    }

    /** Explicit manual Disconnect capture; keeps the barrier until a later canonical-ready Connect. */
    public synchronized void disconnectCompanionManually(Character character) {
        if (character == null || character.name() == null) {
            return;
        }
        UUID mappedUuid = this._companionMap.get(character.name());
        UUID generation = this.manualDismissGeneration(character);
        if (generation == null) {
            generation = UUID.randomUUID();
            this.storeManualDismissBarrier(character, mappedUuid, generation);
        }
        boolean locationCaptureAccepted = !this.returnLocationEnabled();
        if (this.returnLocationEnabled()) {
            Located located = this.resolveLoadedCompanion(mappedUuid);
            if (located == null && mappedUuid != null) {
                located = this.resolveViaLocationHint(mappedUuid);
            }
            DisconnectReturnReceipt receipt = located == null
                    ? this.coarseReturnReceipt(character, mappedUuid, generation,
                            DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT,
                            DisconnectReturnReceipt.Eligibility.MANUAL_ONLY)
                    : this.exactReturnReceipt(character, located.entity(), generation,
                            DisconnectReturnReceipt.DisconnectCause.MANUAL_DISCONNECT,
                            DisconnectReturnReceipt.Eligibility.MANUAL_ONLY);
            if (receipt != null) {
                this._disconnectReturnStore.capture(receipt);
                locationCaptureAccepted = true;
            } else {
                this.queueReturnNotice(character, generation,
                        DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL);
            }
        }
        if (!locationCaptureAccepted) {
            if (mappedUuid != null) {
                this.engageQuiescenceForMapped(mappedUuid);
            }
            this.writeToNbt();
            return;
        }
        boolean teardownCompleted = this.dismissCompanion(character.name(), true, character, true);
        if (!teardownCompleted) {
            this.queueReturnNotice(character, generation,
                    DisconnectReturnNotice.NoticeCode.CAPTURE_UNAVAILABLE_ON_MANUAL);
        }
        this.writeToNbt();
    }

    private boolean dismissCompanion(
            String characterName,
            boolean manualSummonRequired,
            Character requestedCharacter) {
        return this.dismissCompanion(
                characterName, manualSummonRequired, requestedCharacter, false);
    }

    private boolean dismissCompanion(
            String characterName,
            boolean manualSummonRequired,
            Character requestedCharacter,
            boolean explicitRequest) {
        this._pendingReloads.remove(characterName);
        this._pendingUnresolved.remove(characterName);
        this._pendingSnapshotRestores.remove(characterName);
        UUID companionUuid = this._companionMap.get(characterName);
        if (this._player.getServer() == null) {
            return false;
        }
        if (companionUuid == null) {
            String requestedId = stableCharacterId(requestedCharacter);
            boolean exactRequestedCharacter = requestedCharacter != null
                    && characterName != null
                    && characterName.equals(requestedCharacter.name())
                    && requestedId != null;
            CompoundTag exactSnapshot = exactRequestedCharacter
                    ? this.exactSnapshotState(requestedCharacter) : null;
            boolean exactAuthoritativeSnapshot = exactSnapshot != null
                    && this.hasExactDespawnedSnapshot(requestedCharacter)
                    && PersistentDataManager.isFullStateForIdentity(
                            exactSnapshot, this._player.getUUID(), requestedId);
            if (!ManualDismissBarrierPolicy.canCommitMaplessDismiss(
                    explicitRequest, exactRequestedCharacter, exactAuthoritativeSnapshot)) {
                return false;
            }

            // The exact snapshot is already the durable world/inventory receipt. Making that receipt
            // manual-only records stable owner+character intent without inventing an entity UUID.
            exactSnapshot.putBoolean(KEY_MANUAL_SUMMON_REQUIRED, true);
            this._despawnedCompanionData.put(characterName, exactSnapshot);
            this._pendingManualDismissals.remove(characterName);
            writeToNbt();
            return true;
        }

        Located located = this.resolveLoadedCompanion(companionUuid);
        if (located == null && manualSummonRequired && requestedCharacter != null
                && characterName.equals(requestedCharacter.name())
                && stableCharacterId(requestedCharacter) != null) {
            located = this.resolveViaLocationHint(companionUuid);
        }
        if (located == null) {
            // Persist the operator's intent without deleting an entity whose live receipt is merely
            // unloaded. Automatic join restore is blocked while a bounded reload/cleanup attempt runs.
            if (manualSummonRequired && requestedCharacter != null
                    && characterName.equals(requestedCharacter.name())
                    && stableCharacterId(requestedCharacter) != null) {
                this.storeManualDismissBarrier(requestedCharacter, companionUuid);
                this.queuePendingManualDismiss(requestedCharacter, companionUuid);
            }
            return false;
        }

        AutomatoneEntity automatone = located.entity();
        if (!companionUuid.equals(automatone.getUUID())
                || !this.isMappedPersistenceAuthority(automatone)
                || (requestedCharacter != null
                        && !this.isExactStableIdentity(automatone, requestedCharacter))) {
            if (manualSummonRequired && requestedCharacter != null) {
                this.storeManualDismissBarrier(requestedCharacter, companionUuid);
                this.queuePendingManualDismiss(requestedCharacter, companionUuid);
            }
            return false;
        }
        if (CompanionExperienceRegistry.isRecoveryBlocked(
                automatone, CompanionEnchantRecoveryGate.Domain.UNLOAD)) {
            // A prepared journal owns the body until XP-first/inventory-second recovery reaches the
            // terminal after-image; do not turn a quarantined live body into a stale unload snapshot.
            automatone.setLifecycleQuiescent(true);
            return false;
        }

        UUID inheritedManualBarrier = this.manualDismissBarrier(automatone.character);
        boolean effectiveManualSummonRequired = manualSummonRequired
                || companionUuid.equals(inheritedManualBarrier);
        Character effectiveRequestedCharacter = requestedCharacter != null
                ? requestedCharacter
                : effectiveManualSummonRequired ? automatone.character : null;

        PersistentDataManager.InventoryStateReceipt state =
                PersistentDataManager.captureInventoryStateNow(automatone);
        if (!state.ready() || state.state() == null) {
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.relocate_failed", automatone.character.shortName()));
            if (effectiveManualSummonRequired && effectiveRequestedCharacter != null) {
                this.storeManualDismissBarrier(effectiveRequestedCharacter, companionUuid);
                this.queuePendingManualDismiss(effectiveRequestedCharacter, companionUuid);
            }
            return false;
        }
        boolean persisted = PersistentDataManager.saveInventoryNowWithReceipt(automatone);
        boolean interruptedTask = this.hasActiveWork(automatone);
        String lifecycleNote = effectiveManualSummonRequired
                ? (interruptedTask
                        ? OPERATOR_DISMISS_TASK_MODEL_NOTE : OPERATOR_DISMISS_MODEL_NOTE)
                : (interruptedTask
                        ? SESSION_UNLOAD_TASK_MODEL_NOTE : SESSION_UNLOAD_MODEL_NOTE);
        if (!persisted) {
            lifecycleNote += " The separate inventory backup could not be updated; restoration used"
                    + " the exact dismissal snapshot.";
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.dismiss_persistence_degraded",
                    automatone.character.shortName()));
        }
        CompoundTag savedState = PersistentDataManager.withLifecycleNote(
                this.carryCurrentLineage(
                        automatone.character, companionUuid, state.state()),
                lifecycleNote);
        if (effectiveManualSummonRequired) {
            savedState.putBoolean(KEY_MANUAL_SUMMON_REQUIRED, true);
        }
        this._despawnedCompanionData.put(characterName, savedState);

        if (automatone.controller != null) {
            if (interruptedTask) {
                this._player.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.despawned_with_task",
                        automatone.character.shortName()));
            }
            automatone.controller.stop();
            automatone.controller.unregisterFromGlobalRegistry();
        }
        ConversationManager.despwnCompanion(automatone.getUUID());
        this.removeCanonical(characterName, companionUuid);
        this._pendingUnresolved.remove(characterName);
        automatone.discard();
        if (effectiveRequestedCharacter != null && !effectiveManualSummonRequired) {
            this.clearManualDismissBarrier(effectiveRequestedCharacter, companionUuid);
        }
        this._pendingManualDismissals.remove(characterName);
        System.out.println("Dismissed companion: " + characterName
                + " for player " + this._player.getName().getString());
        writeToNbt();
        return true;
    }

    public void dismissAllCompanions() {
        // Each dismissCompanion already maintains _companionMap on its own: it removes the mapping in the
        // branch where the entity was positively found, and deliberately FAIL-OPENs (leaves the mapping
        // intact) for a merely-unloaded companion it could not confirm. An unconditional _companionMap.clear()
        // here would wipe those fail-open-preserved mappings, re-introducing the under-count / orphan the
        // revised dismissCompanion exists to prevent — so it is intentionally omitted.
        List<String> names = new ArrayList(this._companionMap.keySet());
        names.forEach(name -> this.dismissCompanion(name, false, null));
    }

    /** Removes companion map and despawned snapshot entries without spawning discard logic (used when purging storage). */
    public void removeCompanionMapping(String characterName) {
        if (characterName == null) {
            return;
        }
        this.removeCanonical(characterName, null);
        this._despawnedCompanionData.remove(characterName);
        this._pendingModelNotes.remove(characterName);
        this._pendingUnresolved.remove(characterName);
        this._pendingSnapshotRestores.remove(characterName);
        writeToNbt();
    }

    public enum DefaultStateBodyStatus {
        CANONICAL,
        UNLOADED,
        IDENTITY_CONFLICT
    }

    public record DefaultStateBody(DefaultStateBodyStatus status, AutomatoneEntity entity) {
        public DefaultStateBody {
            Objects.requireNonNull(status, "status");
            if ((status == DefaultStateBodyStatus.CANONICAL) != (entity != null)) {
                throw new IllegalArgumentException("only a canonical result may carry an entity");
            }
        }
    }

    /**
     * Resolves a live target for behavior-state application without trusting names or observation order.
     * Only one exact owner/id body backed by this manager's current persisted mapping provenance is
     * canonical. Inventory-lineage freshness is intentionally orthogonal to live behavior authority.
     */
    public DefaultStateBody resolveDefaultStateBody(String characterId) {
        if (!com.player2.playerengine.state.CompanionCharacterId.isValid(characterId)
                || this._player.getServer() == null) {
            return new DefaultStateBody(DefaultStateBodyStatus.IDENTITY_CONFLICT, null);
        }

        List<AutomatoneEntity> exactBodies = new ArrayList<>();
        for (ServerLevel level : this._player.getServer().getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof AutomatoneEntity auto)
                        || !auto.isAlive() || auto.isRemoved()
                        || auto.character == null
                        || !characterId.equals(stableCharacterId(auto.character))
                        || !this._player.getUUID().equals(
                                OwnerCharacterStoragePaths.ownerUuidOrNull(auto))) {
                    continue;
                }
                exactBodies.add(auto);
            }
        }
        List<CompanionCanonicalProvenance.Entry> provenance = this._canonicalProvenance.values().stream()
                .filter(entry -> defaultStateIdentityProvenanceMatches(
                        entry, this._player.getUUID(), characterId))
                .toList();
        boolean mappedIdentityMismatch = provenance.stream().anyMatch(entry -> {
            Located located = this.resolveLoadedCompanion(entry.mappedUuid());
            return located != null
                    && (!located.entity().isAlive()
                            || located.entity().isRemoved()
                            || located.entity().character == null
                            || !characterId.equals(stableCharacterId(located.entity().character))
                            || !this._player.getUUID().equals(
                                    OwnerCharacterStoragePaths.ownerUuidOrNull(located.entity())));
        });
        if (exactBodies.isEmpty()) {
            DefaultStateBodyStatus emptyStatus = classifyDefaultStateBody(
                    0, provenance.size(), !mappedIdentityMismatch);
            return new DefaultStateBody(emptyStatus, null);
        }
        AutomatoneEntity candidate = exactBodies.size() == 1 ? exactBodies.get(0) : null;
        CompanionCanonicalProvenance.Entry mappedProvenance =
                provenance.size() == 1 ? provenance.get(0) : null;
        boolean exactMappedProvenance = candidate != null
                && mappedProvenance != null
                && candidate.character.name() != null
                && !hasDefaultStateBindingConflict(candidate)
                && candidate.getUUID().equals(mappedProvenance.mappedUuid())
                && candidate.getUUID().equals(this._companionMap.get(candidate.character.name()));
        DefaultStateBodyStatus status = classifyDefaultStateBody(
                exactBodies.size(), provenance.size(), exactMappedProvenance);
        if (status != DefaultStateBodyStatus.CANONICAL) {
            return new DefaultStateBody(DefaultStateBodyStatus.IDENTITY_CONFLICT, null);
        }
        return new DefaultStateBody(DefaultStateBodyStatus.CANONICAL, candidate);
    }

    /**
     * Provenance source describes inventory freshness, not whether the current owner/id mapping may
     * control default-state policy. Live authority is proven separately by the exact mapped body,
     * canonical controller binding, and duplicate checks in {@link #resolveDefaultStateBody(String)}.
     */
    static boolean defaultStateIdentityProvenanceMatches(
            CompanionCanonicalProvenance.Entry entry,
            UUID ownerUuid,
            String characterId) {
        return entry != null
                && ownerUuid != null
                && ownerUuid.equals(entry.ownerUuid())
                && characterId != null
                && characterId.equals(entry.characterId());
    }

    private static boolean hasDefaultStateBindingConflict(AutomatoneEntity candidate) {
        if (candidate == null || candidate.controller == null) {
            return false;
        }
        try {
            return candidate.controller.getCompanionDefaultStateView().executionStatus()
                    == com.player2.playerengine.state.CompanionDefaultExecutionStatus.IDENTITY_CONFLICT;
        } catch (RuntimeException unavailableView) {
            return true;
        }
    }

    static DefaultStateBodyStatus classifyDefaultStateBody(
            int exactBodyCount, int matchingProvenanceCount, boolean exactMappedProvenance) {
        if (exactBodyCount == 0) {
            return matchingProvenanceCount <= 1 && exactMappedProvenance
                    ? DefaultStateBodyStatus.UNLOADED
                    : DefaultStateBodyStatus.IDENTITY_CONFLICT;
        }
        return exactBodyCount == 1 && matchingProvenanceCount == 1 && exactMappedProvenance
                ? DefaultStateBodyStatus.CANONICAL
                : DefaultStateBodyStatus.IDENTITY_CONFLICT;
    }

    /**
     * The owner's loaded companion entities (alive, resolved across all levels). Returns the actual
     * {@link AutomatoneEntity} objects, so by nature it can only ever include companions whose chunk is
     * currently loaded — an alive-but-unloaded companion has no entity object to return and is omitted.
     *
     * <p>Do NOT use {@code getActiveCompanions().size()} for spawn-cap or liveness decisions: it
     * undercounts a live-but-unloaded companion (the bug fixed on 2026-07-03). Use
     * {@link #getLiveCompanionCount()} for any count/cap check. This method is kept only for callers that
     * need the real loaded entity objects.
     */
    public List<AutomatoneEntity> getActiveCompanions() {
        List<AutomatoneEntity> companions = new ArrayList();
        if (this._player.getServer() == null) {
            return companions;
        } else {
            for(UUID uuid : this._companionMap.values()) {
                for(ServerLevel world : this._player.getServer().getAllLevels()) {
                    Entity entity = world.getEntity(uuid);
                    if (entity instanceof AutomatoneEntity) {
                        AutomatoneEntity companion = (AutomatoneEntity)entity;
                        if (companion.isAlive()) {
                            companions.add(companion);
                            break;
                        }
                    }
                }
            }

            return companions;
        }
    }

    /**
     * Owner-scoped count of this player's companions that are currently LIVE for spawn-cap purposes.
     * Unlike {@link #getActiveCompanions()} (which enumerates only entities loaded in some level via
     * {@link ServerLevel#getEntity}), this is hint-aware: a canonical companion counts as live if it is
     * EITHER loaded-and-alive in any dimension OR has a live {@link CompanionLocationTracker} hint — the
     * exact "alive-but-unloaded, will relocate not clone" signal {@link #classifySummon} already treats as
     * TELEPORT_ALIVE (the hint is cleared only at terminal removal, never on a mere chunk unload). This
     * closes the follow-up noted in bugfixing-logs/2026-07-03-companion-cross-dimension-clone.md, where a
     * companion temporarily unloaded in another dimension was undercounted, letting a different character be
     * summoned on top of it past the configured cap.
     *
     * <p>Iterates {@code this._companionMap} once per character NAME, so a companion that is simultaneously
     * loaded AND hinted contributes exactly 1 (single OR, never a sum). Owner-scoped by construction — only
     * this manager's map is consulted, never another owner's companions.
     */
    public int getLiveCompanionCount() {
        if (this._player.getServer() == null) {
            return 0;
        }
        int count = 0;
        for (UUID uuid : this._companionMap.values()) {
            Located located = this.resolveLoadedCompanion(uuid);
            boolean live = (located != null && located.entity().isAlive())
                    || CompanionLocationTracker.get(uuid) != null;
            if (live) {
                count++;
            }
        }
        return count;
    }

    public void serverTick() {
        if (this._serverShutdownEpoch != null) {
            return;
        }
        this.recoverAfterOwnerRespawn(false);
        if (this._needsToSummon && this._assignedCharacters.isEmpty()) {
            this.deliverPendingDisconnectReturnNotices(true);
        }
        if (this._needsToSummon && !this._assignedCharacters.isEmpty()) {
            this.summonCompanions();
            this._needsToSummon = false;
        }
        if (!this._pendingManualDismissals.isEmpty()) {
            this.processPendingManualDismissals();
        }
        if (!this._pendingReloads.isEmpty()) {
            this.processReloadRetries();
        }
        if (!this._pendingUnresolved.isEmpty()) {
            this.processPendingUnresolved();
        }
        if (!this._pendingReturnRetirements.isEmpty()) {
            this.processPendingReturnRetirements();
        }
        if (!this._pendingSnapshotRestores.isEmpty()) {
            this.processSnapshotRestoreRetries();
        }
        if (!this._pendingIdentityRescans.isEmpty()) {
            this.processIdentityRescans();
        }
    }

    /** Bounded server-thread retry for a superseded body whose post-A retirement previously failed. */
    private void processPendingReturnRetirements() {
        for (Map.Entry<String, PendingReturnRetirement> entry
                : this._pendingReturnRetirements.entrySet()) {
            PendingReturnRetirement pending = entry.getValue();
            if (--pending.ticksLeft > 0) {
                continue;
            }
            String characterName = pending.character.name();
            UUID canonicalUuid = this._companionMap.get(characterName);
            if (!retirementRetryCanonicalMatches(pending.canonicalUuid, canonicalUuid)) {
                // A later reconciliation superseded the replacement. Enter typed recovery while the
                // record still fences controller binding; never drop the old/replacement bodies or
                // record merely because the UUID changed.
                pending.stage = ReturnRetirementStage.TYPED_RECOVERY;
                if (this.recoverPendingReturnRetirement(pending, "canonical_mismatch")) {
                    Located recovered = this.resolveLoadedCompanion(
                            this._companionMap.get(characterName));
                    if (recovered != null) {
                        DisconnectReturnCompletion completion = this.completeDisconnectReturnRestore(
                                pending.character,
                                pending.restoreContext.automaticJoin(),
                                recovered.entity(), pending.restoreContext);
                        if (completion.status() == DisconnectReturnCompletionStatus.RETRYABLE) {
                            pending.ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
                        }
                    }
                } else {
                    pending.ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
                }
                continue;
            }
            if (this.retireAdmittedReturnBody(entry.getKey(), pending.restoreContext)) {
                // Recovery may intentionally adopt a canonical UUID different from the original
                // replacement. Complete B only against the mapping that survived typed recovery.
                Located canonical = this.resolveLoadedCompanion(
                        this._companionMap.get(pending.character.name()));
                if (canonical != null) {
                    DisconnectReturnCompletion completion = this.completeDisconnectReturnRestore(
                            pending.character,
                            pending.restoreContext.automaticJoin(),
                            canonical.entity(), pending.restoreContext);
                    if (completion.status() == DisconnectReturnCompletionStatus.RETRYABLE) {
                        pending.ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
                    }
                } else {
                    pending.ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
                }
                continue;
            }
            if (--pending.attemptsLeft <= 0) {
                // Exhaustion is a transition into typed recovery, not permission to discard the
                // record. Recovery either establishes one canonical authority or quarantines both
                // recorded bodies and removes the record only after that cleanup succeeds.
                pending.stage = ReturnRetirementStage.TYPED_RECOVERY;
                pending.attemptsLeft = MAX_RETURN_RETIREMENT_RETRY_ATTEMPTS;
                pending.ticksLeft = 1;
            } else {
                pending.ticksLeft = RETURN_RETIREMENT_RETRY_TICKS;
            }
        }
    }

    /**
     * Drives the deferred reunion for a hinted-but-unloaded companion whose async chunk+entity reload was
     * kicked off by {@link #ensureCompanionExists}. Each tick: if the entity has finished loading, relocate/TP
     * it; if the hint proves stale after {@link #MAX_RELOAD_RETRY_TICKS} ticks, clear it. Both terminal paths
     * enter {@link #reconcileCompanion} so a loaded stable-identity candidate or exact snapshot can never be
     * bypassed by a direct replacement spawn.
     */
    private void processReloadRetries() {
        List<String> done = new ArrayList();
        for (Map.Entry<String, PendingReload> entry : this._pendingReloads.entrySet()) {
            String name = entry.getKey();
            PendingReload pending = entry.getValue();
            UUID uuid = this._companionMap.get(name);
            if (uuid == null) {
                // Mapping was cleared elsewhere (dismiss / storage purge); nothing to reunite.
                done.add(name);
                continue;
            }
            Located located = this.resolveLoadedCompanion(uuid);
            if (located != null && located.entity().isAlive()) {
                boolean automatic = pending.restoreContext.automaticJoin();
                if (pending.restoreContext.canInspectReceipt()
                        && !this.restorationPreflight(pending.character, automatic).allowed()) {
                    done.add(name);
                    continue;
                }
                ReconciliationOutcome outcome =
                        this.reconcileCompanion(
                                pending.character, uuid, located, true, true, automatic,
                                pending.restoreContext);
                DisconnectReturnCompletion completion = outcome.canonical() == null
                        ? DisconnectReturnCompletion.notAttempted()
                        : this.completeDisconnectReturnRestore(
                                pending.character, automatic, outcome.canonical(), pending.restoreContext);
                if (completion.status() == DisconnectReturnCompletionStatus.RETRYABLE) {
                    pending.ticksLeft = MAX_RELOAD_RETRY_TICKS;
                    continue;
                }
                done.add(name);
                this.completeExplicitBarrierRestore(pending.character, outcome.canonical());
                this.deliverPendingLifecycleNote(
                        pending,
                        outcome.canonical() != null ? outcome.canonical() : located.entity());
                continue;
            }
            if (--pending.ticksLeft <= 0) {
                CompanionLocationTracker.clear(uuid);
                LOGGER.info("processReloadRetries: hint stale for {}; reconciling live identity receipts", name);
                boolean automatic = pending.restoreContext.automaticJoin();
                if (pending.restoreContext.canInspectReceipt()
                        && !this.restorationPreflight(pending.character, automatic).allowed()) {
                    continue;
                }
                ReconciliationOutcome outcome =
                        this.reconcileCompanion(
                                pending.character, uuid, null, true, true, automatic,
                                pending.restoreContext);
                DisconnectReturnCompletion completion = outcome.canonical() == null
                        ? DisconnectReturnCompletion.notAttempted()
                        : this.completeDisconnectReturnRestore(
                                pending.character, automatic, outcome.canonical(), pending.restoreContext);
                if (completion.status() == DisconnectReturnCompletionStatus.RETRYABLE) {
                    pending.ticksLeft = MAX_RELOAD_RETRY_TICKS;
                    continue;
                }
                done.add(name);
                this.completeExplicitBarrierRestore(pending.character, outcome.canonical());
                this.deliverPendingLifecycleNote(pending, outcome.canonical());
            }
        }
        done.forEach(this._pendingReloads::remove);
    }

    private void processPendingUnresolved() {
        List<String> done = new ArrayList<>();
        Map<String, DisconnectReturnCompletionStatus> completionStatuses = new HashMap<>();
        for (Map.Entry<String, PendingUnresolved> entry : this._pendingUnresolved.entrySet()) {
            String characterName = entry.getKey();
            PendingUnresolved pending = entry.getValue();
            UUID mappedUuid = this._companionMap.get(characterName);
            Located mappedLocated = this.resolveLoadedCompanion(mappedUuid);
            boolean exactSnapshot = this.hasExactDespawnedSnapshot(pending.character);
            List<Located> exactMatches = this.resolveLoadedCompanionsByIdentity(pending.character);
            boolean mappedLoadedExact = mappedLocated != null
                    && mappedLocated.entity().isAlive()
                    && !mappedLocated.entity().isRemoved()
                    && exactMatches.stream().anyMatch(
                            match -> match.entity().getUUID().equals(mappedUuid));
            if (mappedUuid != null && !mappedUuid.equals(pending.originalMappedUuid)) {
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
                continue;
            }
            if (pendingExactBodyShouldReconcile(
                    mappedLoadedExact,
                    !exactMatches.isEmpty(),
                    exactSnapshot,
                    mappedUuid != null,
                    pending.lastReturnTargetKind)) {
                boolean automatic = pending.restoreContext.automaticJoin();
                if (pending.restoreContext.canInspectReceipt()
                        && !this.restorationPreflight(pending.character, automatic).allowed()) {
                    done.add(characterName);
                    completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
                    continue;
                }
                ReconciliationOutcome outcome = this.reconcileCompanion(
                        pending.character,
                        mappedUuid,
                        mappedLocated,
                        false,
                        true,
                        automatic,
                        pending.restoreContext);
                if (outcome.canonical() != null) {
                    DisconnectReturnCompletion completion = this.completeDisconnectReturnRestore(
                            pending.character, automatic, outcome.canonical(), pending.restoreContext);
                    if (completion.status() == DisconnectReturnCompletionStatus.COMMITTED
                            || completion.status() == DisconnectReturnCompletionStatus.ABANDONED) {
                        done.add(characterName);
                        completionStatuses.put(characterName, completion.status());
                    } else {
                        pending.ticksLeft = MAX_UNRESOLVED_RETRY_TICKS;
                    }
                } else if (outcome.spawnAdmissionRetry() == SpawnAdmissionRetry.EXHAUSTED) {
                    done.add(characterName);
                    completionStatuses.put(
                            characterName, DisconnectReturnCompletionStatus.ABANDONED);
                } else if (outcome.action()
                        == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT) {
                    done.add(characterName);
                    completionStatuses.put(
                            characterName, DisconnectReturnCompletionStatus.ABANDONED);
                } else {
                    pending.ticksLeft = MAX_UNRESOLVED_RETRY_TICKS;
                }
                continue;
            }
            CompanionReturnPositionResolver.ResultKind pendingTargetKind =
                    this.refreshPendingReturnTarget(pending);
            if (pendingTargetKind != null) {
                long nowTick = this._player.level() == null
                        ? 0L : this._player.level().getGameTime();
                CompanionReturnPositionResolver.ResultKind previousTargetKind =
                        pending.lastReturnTargetKind;
                pending.lastReturnTargetKind = pendingTargetKind;
                if (!pendingReturnTargetShouldReconcile(
                        previousTargetKind, pendingTargetKind,
                        pending.restoreContext.expired(nowTick))) {
                    continue;
                }
                // Re-enter below in this same tick. reconcileCompanion resolves the target again,
                // so the readiness receipt and entity admission cannot be separated by a tick.
                pending.ticksLeft = 1;
            }
            if (--pending.ticksLeft > 0) {
                continue;
            }
            boolean automatic = pending.restoreContext.automaticJoin();
            if (pending.restoreContext.canInspectReceipt()
                    && !this.restorationPreflight(pending.character, automatic).allowed()) {
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
                continue;
            }
            if (exactSnapshot && mappedUuid != null) {
                // The snapshot and the still-unresolved mapping are competing receipts. Never let the
                // timeout convert that uncertainty into a stale snapshot or disk-backed replacement.
                this.reportIdentityConflict(pending.character, null, exactMatches);
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
                continue;
            }
            if (mappedLocated != null && mappedLocated.entity().isAlive()
                    && !mappedLocated.entity().isRemoved() && !mappedLoadedExact) {
                // A loaded UUID that fails stable-identity validation is a conflict, not an
                // unresolved body. Terminal fallback must never overwrite this evidence.
                this.reportIdentityConflict(pending.character, mappedLocated, exactMatches);
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
                continue;
            }
            long nowTick = this._player.level() == null ? 0L : this._player.level().getGameTime();
            if (pending.restoreContext.canInspectReceipt()
                    && pending.restoreContext.expired(nowTick)
                    && !this.isTerminalReturnFallback(pending.character, pending.restoreContext)
                    && !this.authorizeTerminalReturnFallback(
                            pending.character, mappedUuid, mappedLocated, pending.restoreContext)) {
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
                continue;
            }
            // Timeout recovery re-enters the same prepared reconciliation state machine. It may only
            // spawn after target preparation has explicitly converted a terminal retry to fallback and
            // beginReturnAttempt has installed the matching receipt claim/fence.
            ReconciliationOutcome outcome = this.reconcileCompanion(
                    pending.character, mappedUuid, mappedLocated, false, true, automatic,
                    pending.restoreContext);
            if (outcome.canonical() != null) {
                if (this.isTerminalReturnFallback(pending.character, pending.restoreContext)
                        && !pending.terminalFallbackNoticeSent) {
                    pending.terminalFallbackNoticeSent = true;
                    this.queuePendingModelNote(pending.character, UNRESOLVED_FALLBACK_MODEL_NOTE);
                    try {
                        this._player.sendSystemMessage(Component.translatable(
                                "message.player2npc.companion.restore_unresolved_disk_fallback",
                                pending.character.shortName()));
                    } catch (RuntimeException playerFeedbackFailure) {
                        LOGGER.warn("Could not report unresolved fallback owner={} characterId={}",
                                this._player.getUUID(), stableCharacterId(pending.character));
                    }
                }
                DisconnectReturnCompletion completion = this.completeDisconnectReturnRestore(
                        pending.character, automatic, outcome.canonical(), pending.restoreContext);
                if (completion.status() == DisconnectReturnCompletionStatus.COMMITTED
                        || completion.status() == DisconnectReturnCompletionStatus.ABANDONED) {
                    done.add(characterName);
                    completionStatuses.put(characterName, completion.status());
                } else {
                    pending.ticksLeft = MAX_UNRESOLVED_RETRY_TICKS;
                }
            } else if (outcome.spawnAdmissionRetry() == SpawnAdmissionRetry.QUEUED) {
                pending.ticksLeft = MAX_UNRESOLVED_RETRY_TICKS;
            } else if (outcome.spawnAdmissionRetry() == SpawnAdmissionRetry.EXHAUSTED) {
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
            } else if (--pending.fallbackAttemptsLeft <= 0) {
                done.add(characterName);
                completionStatuses.put(characterName, DisconnectReturnCompletionStatus.ABANDONED);
            } else {
                pending.ticksLeft = MAX_UNRESOLVED_RETRY_TICKS;
            }
        }
        done.forEach(characterName -> {
            PendingUnresolved removed = this._pendingUnresolved.remove(characterName);
            if (removed != null) {
                DisconnectReturnCompletionStatus status = completionStatuses.get(characterName);
                if (status == DisconnectReturnCompletionStatus.ABANDONED
                        && completionMayReleasePending(status)) {
                    // A failed terminal fallback and its claim/marker retire as one explicit typed
                    // abandonment; checkpoint retry keeps all three pieces intact.
                    this.releaseTerminalFallbackAttempt(removed.character, removed.restoreContext);
                }
            }
        });
    }

    private void processSnapshotRestoreRetries() {
        List<String> done = new ArrayList<>();
        for (Map.Entry<String, PendingSnapshotRestore> entry
                : this._pendingSnapshotRestores.entrySet()) {
            String characterName = entry.getKey();
            PendingSnapshotRestore pending = entry.getValue();
            if (this._companionMap.get(characterName) != null) {
                done.add(characterName);
                continue;
            }
            CompoundTag snapshot = this.exactSnapshotState(pending.character);
            if (snapshot == null
                    || !this.hasExactDespawnedSnapshot(pending.character)
                    || !PersistentDataManager.isFullStateForIdentity(
                            snapshot,
                            this._player.getUUID(),
                            stableCharacterId(pending.character))
                    || !snapshot.getBoolean(KEY_DEATH_RESTORE)
                    || snapshot.getBoolean(KEY_MANUAL_SUMMON_REQUIRED)) {
                done.add(characterName);
                continue;
            }
            if (--pending.ticksLeft > 0) {
                continue;
            }
            if (pending.restoreContext.canInspectReceipt()
                    && this.manualDismissBarrier(pending.character) != null) {
                done.add(characterName);
                continue;
            }
            boolean automatic = pending.restoreContext.automaticJoin();
            if (pending.restoreContext.canInspectReceipt()
                    && !this.restorationPreflight(pending.character, automatic).allowed()) {
                if (--pending.attemptsLeft <= 0) {
                    done.add(characterName);
                } else {
                    pending.ticksLeft = SNAPSHOT_RESTORE_RETRY_TICKS;
                }
                continue;
            }
            ReconciliationOutcome outcome = this.reconcileCompanion(
                    pending.character, null, null, false, true, automatic,
                    pending.restoreContext);
            if (outcome.canonical() != null
                    || outcome.action()
                            == CompanionIdentityReconciliationPolicy.Action.DEFER_CONFLICT
                    || --pending.attemptsLeft <= 0) {
                done.add(characterName);
            } else {
                pending.ticksLeft = SNAPSHOT_RESTORE_RETRY_TICKS;
            }
        }
        done.forEach(this._pendingSnapshotRestores::remove);
    }

    private void processPendingManualDismissals() {
        List<String> done = new ArrayList<>();
        for (Map.Entry<String, PendingManualDismiss> entry
                : this._pendingManualDismissals.entrySet()) {
            String name = entry.getKey();
            PendingManualDismiss pending = entry.getValue();
            UUID barrier = this.manualDismissBarrier(pending.character);
            if (barrier == null) {
                done.add(name);
                continue;
            }
            if (!pending.forceLoadPhase && --pending.ticksLeft > 0) {
                continue;
            }
            if (!pending.forceLoadPhase) {
                pending.ticksLeft = PASSIVE_MANUAL_DISMISS_POLL_TICKS;
            }
            UUID currentMapped = this._companionMap.get(name);
            UUID cleanupTarget = currentMapped != null ? currentMapped : pending.mappedUuid;
            Located located = this.resolveLoadedCompanion(cleanupTarget);
            if (located == null && pending.forceLoadPhase) {
                located = this.resolveViaLocationHint(cleanupTarget);
            }
            if (located != null && located.entity().isAlive()
                    && this.dismissCompanion(name, true, pending.character)) {
                done.add(name);
                continue;
            }
            if (pending.forceLoadPhase && --pending.ticksLeft <= 0) {
                pending.forceLoadPhase = false;
                pending.ticksLeft = PASSIVE_MANUAL_DISMISS_POLL_TICKS;
                // Passive monitoring never force-loads. It cheaply catches a later natural chunk load
                // while the sticky barrier continues blocking automatic restore.
                LOGGER.info("Manual dismiss force-load phase ended; retaining passive monitor character={}",
                        name);
            }
        }
        done.forEach(this._pendingManualDismissals::remove);
    }

    private void completeExplicitBarrierRestore(
            Character character, AutomatoneEntity canonical) {
        if (character == null || character.name() == null || canonical == null
                || !this._explicitBarrierRestorePending.remove(character.name())) {
            return;
        }
        UUID barrier = this.manualDismissBarrier(character);
        if (barrier != null && (stableCharacterId(character) == null
                || this._disconnectReturnStore.receipt(stableCharacterId(character)).isEmpty())) {
            this.clearManualDismissBarrier(character, barrier);
        }
    }

    private void deliverPendingLifecycleNote(PendingReload pending, AutomatoneEntity canonical) {
        if (pending != null && pending.deferredLifecycleNote != null
                && canonical != null && canonical.isAlive() && !canonical.isRemoved()
                && canonical.controller != null) {
            try {
                AiConversationFeedback.deferInfo(
                        canonical.controller,
                        boundedSingleLine(pending.deferredLifecycleNote, 240));
            } catch (RuntimeException modelFeedbackFailure) {
                LOGGER.warn("Could not deliver deferred lifecycle note owner={} uuid={}",
                        this._player.getUUID(), canonical.getUUID(), modelFeedbackFailure);
                this.queuePendingModelNote(
                        pending.character, pending.deferredLifecycleNote);
                this.persistPendingFeedbackBestEffort();
            }
        }
    }

    private void scheduleIdentityRescan(Character character) {
        String characterId = stableCharacterId(character);
        if (characterId == null) {
            return;
        }
        // A successful reconciliation starts a fresh bounded observation window. Reusing an older,
        // nearly-expired window could miss a clone whose chunk begins loading after this summon.
        this._pendingIdentityRescans.put(
                characterId,
                new PendingIdentityRescan(
                        character,
                        IDENTITY_RESCAN_INTERVAL_TICKS,
                        MAX_IDENTITY_RESCAN_ATTEMPTS));
    }

    private void processIdentityRescans() {
        List<String> done = new ArrayList<>();
        for (Map.Entry<String, PendingIdentityRescan> entry : this._pendingIdentityRescans.entrySet()) {
            PendingIdentityRescan pending = entry.getValue();
            if (--pending.ticksLeft > 0) {
                continue;
            }
            this.cleanupDelayedIdentityExtras(pending.character);
            if (--pending.attemptsLeft <= 0) {
                done.add(entry.getKey());
            } else {
                pending.ticksLeft = IDENTITY_RESCAN_INTERVAL_TICKS;
            }
        }
        done.forEach(this._pendingIdentityRescans::remove);
    }

    /**
     * Delayed observation pass. Every destructive decision is recomputed with durable provenance;
     * ambiguous or mutated disk-fallback conflicts are reported and preserved.
     */
    private void cleanupDelayedIdentityExtras(Character character) {
        if (character == null || character.name() == null) {
            return;
        }
        // A delayed observation is still an automatic recovery attempt. Re-check every live
        // operator/config barrier before the policy can consume a snapshot or construct a body;
        // in particular, a rescan queued before an explicit dismiss must not auto-restore that
        // now-manual-only snapshot.
        if (!this.restorationPreflight(character, true).allowed()) {
            return;
        }
        UUID mappedUuid = this._companionMap.get(character.name());
        Located mapped = this.resolveLoadedCompanion(mappedUuid);
        List<Located> exactMatches = this.resolveLoadedCompanionsByIdentity(character);
        if (exactMatches.isEmpty()) {
            return;
        }
        // Re-enter the provenance-aware policy. An authoritative mapping may retire exact extras; an
        // unverified disk fallback may adopt one unchanged predecessor or preserve every conflict.
        CompanionRestoreContext ordinaryContext = this.ineligibleRestoreContext(
                character,
                CompanionRestoreContext.RestoreTrigger.ORDINARY_RECONCILIATION,
                SpawnReason.RETURNING);
        if (ordinaryContext != null) {
            this.reconcileCompanion(
                    character, mappedUuid, mapped, false, false, true, ordinaryContext);
        }
    }

    public void readFromNbt() {
        CompoundTag tag = ((IEntityPersistentData)_player).getPersistentData();
        this._disconnectReturnStore = DisconnectReturnStore.load(tag, this._player.getUUID());
        this._companionMap.clear();
        this._despawnedCompanionData.clear();
        this._knownCharacters.clear();
        this._canonicalProvenance.clear();
        this._pendingModelNotes.clear();
        this._reportedQuarantineTombstones.clear();
        if (!tag.isEmpty()) {
        CompoundTag companionsTag = tag.getCompound(KEY_COMPANIONS);

        for(String key : companionsTag.getAllKeys()) {
            this._companionMap.put(key, companionsTag.getUUID(key));
        }

        CompoundTag despawnedTag = tag.getCompound(KEY_DESPAWNED_COMPANIONS);

        for(String key : despawnedTag.getAllKeys()) {
            this._despawnedCompanionData.put(key, despawnedTag.getCompound(key));
        }

        CompoundTag knownCharactersTag = tag.getCompound(KEY_KNOWN_CHARACTERS);
        int knownCount = 0;
        for (String key : knownCharactersTag.getAllKeys()) {
            if (++knownCount > 128 || !knownCharactersTag.contains(key, 10)
                    || key.isBlank() || key.length() > 128) {
                continue;
            }
            CompoundTag encoded = knownCharactersTag.getCompound(key);
            String id = boundedSingleLine(encoded.getString("id"),
                    DisconnectReturnReceipt.MAX_CHARACTER_ID_LENGTH);
            String shortName = boundedSingleLine(encoded.getString("shortName"), 128);
            if (id.isEmpty() || shortName.isEmpty()) {
                continue;
            }
            this._knownCharacters.put(key, new Character(
                    id, key, shortName, "", "", "", new String[0]));
        }

        this._canonicalProvenance.putAll(CompanionCanonicalProvenance.decode(
                tag.getCompound(KEY_CANONICAL_PROVENANCE), this._player.getUUID()));
        this._canonicalProvenance.entrySet().removeIf(entry ->
                !entry.getValue().mappedUuid().equals(this._companionMap.get(entry.getKey())));

        CompoundTag pendingNotes = tag.getCompound(KEY_PENDING_MODEL_NOTES);
        for (String characterName : pendingNotes.getAllKeys()) {
            if (!pendingNotes.contains(characterName, 10)) {
                continue;
            }
            CompoundTag encoded = pendingNotes.getCompound(characterName);
            String ordinaryNote = boundedSingleLine(
                    encoded.getString(KEY_PENDING_NOTE_ORDINARY_TEXT), 240);
            String authoritativeNote = boundedSingleLine(
                    encoded.getString(KEY_PENDING_NOTE_AUTHORITATIVE_TEXT), 240);
            if (ordinaryNote.isEmpty() && authoritativeNote.isEmpty()) {
                String legacyNote = boundedSingleLine(
                        encoded.getString(KEY_PENDING_NOTE_TEXT), 240);
                if (encoded.getBoolean(KEY_PENDING_NOTE_AUTHORITATIVE)) {
                    authoritativeNote = legacyNote;
                } else {
                    ordinaryNote = legacyNote;
                }
            }
            if (encoded.hasUUID(KEY_PENDING_NOTE_OWNER)
                    && this._player.getUUID().equals(encoded.getUUID(KEY_PENDING_NOTE_OWNER))
                    && encoded.contains(KEY_PENDING_NOTE_CHARACTER_ID, 8)
                    && !encoded.getString(KEY_PENDING_NOTE_CHARACTER_ID).isBlank()
                    && (!ordinaryNote.isEmpty() || !authoritativeNote.isEmpty())) {
                this._pendingModelNotes.put(characterName, new PendingModelNote(
                        encoded.getString(KEY_PENDING_NOTE_CHARACTER_ID),
                        ordinaryNote,
                        authoritativeNote));
            }
        }

        CompoundTag reportedQuarantines =
                tag.getCompound(KEY_REPORTED_QUARANTINE_TOMBSTONES);
        for (String uuidKey : reportedQuarantines.getAllKeys()) {
            try {
                UUID reportedUuid = UUID.fromString(uuidKey);
                if (reportedQuarantines.getBoolean(uuidKey)) {
                    this._reportedQuarantineTombstones.add(reportedUuid);
                }
            } catch (IllegalArgumentException malformedUuid) {
                LOGGER.warn("Skipping malformed reported quarantine UUID for owner={}",
                        this._player.getUUID());
            }
        }

        // Restore persisted location hints into the (session-scoped) tracker. Without this a post-CRASH
        // restart (no clean PLAYER_QUIT -> dismissAllCompanions ran) would leave the tracker EMPTY, so a
        // companion saved in an unloaded far/other-dimension chunk would resolve as "gone" and be CLONED —
        // the exact bug for the very scenario the hint exists to cover. Persisting the last-known coarse
        // dimension+position makes a crash restart no worse than a mid-session unload.
        CompoundTag locationsTag = tag.getCompound(KEY_COMPANION_LOCATIONS);
        for (String uuidKey : locationsTag.getAllKeys()) {
            try {
                UUID uuid = UUID.fromString(uuidKey);
                CompoundTag h = locationsTag.getCompound(uuidKey);
                ResourceLocation dimLoc = ResourceLocation.tryParse(h.getString("dim"));
                if (dimLoc == null) {
                    continue;
                }
                ResourceKey<Level> dim = ResourceKey.create(Registries.DIMENSION, dimLoc);
                CompanionLocationTracker.record(uuid, dim, new BlockPos(h.getInt("x"), h.getInt("y"), h.getInt("z")));
            } catch (IllegalArgumentException malformed) {
                // Malformed UUID / dimension string in stored NBT — skip this ONE hint, never crash readback.
                // Log the offending (bounded) NBT key so a corrupt hint is diagnosable; no unbounded strings.
                LOGGER.warn("Skipping malformed persisted companion location hint for key {}", uuidKey);
            }
        }
        }
        this.reconcileOfflineDeathTombstones();
    }

    /**
     * Imports offline death receipts only when their dying UUID is still the owner's mapped
     * authority. Non-matching tombstones remain untouched for diagnosis/recovery and can never
     * overwrite a newer canonical companion.
     */
    private void reportOfflineQuarantinedDeath(
            OfflineDeathTombstoneStorage.Tombstone tombstone) {
        if (tombstone == null
                || !this._reportedQuarantineTombstones.add(tombstone.dyingUuid())) {
            return;
        }
        Character character = tombstone.character();
        boolean interruptedTask = tombstone.lifecycleModelNote().contains("task was cancelled");
        String modelNote = boundedSingleLine(
                NONCANONICAL_DEATH_QUARANTINED_MODEL_NOTE
                        + (interruptedTask
                                ? " The alternate body's interrupted task was cancelled and did not complete."
                                : ""),
                240);
        this.queuePendingModelNote(character, modelNote);
        Located mapped = this.resolveLoadedCompanion(
                this._companionMap.get(tombstone.stableCharacterName()));
        if (mapped != null && this.isExactStableIdentity(mapped.entity(), character)) {
            this.deliverPendingOrdinaryModelNote(character, mapped.entity());
        }
        try {
            this._player.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.noncanonical_death_quarantined",
                    character.shortName()));
            if (interruptedTask) {
                this._player.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.despawned_with_task",
                        character.shortName()));
            }
        } catch (RuntimeException playerFeedbackFailure) {
            LOGGER.warn("Could not report offline quarantined death owner={} dyingUuid={}",
                    this._player.getUUID(), tombstone.dyingUuid(), playerFeedbackFailure);
        }
        this.persistPendingFeedbackBestEffort();
    }

    private void reconcileOfflineDeathTombstones() {
        MinecraftServer server = this._player.getServer();
        if (server == null) {
            return;
        }
        for (OfflineDeathTombstoneStorage.Tombstone tombstone
                : OfflineDeathTombstoneStorage.loadForOwner(server, this._player.getUUID())) {
            Character character = tombstone.character();
            String characterName = tombstone.stableCharacterName();
            String characterId = tombstone.stableCharacterId();
            UUID dyingUuid = tombstone.dyingUuid();
            CompoundTag tombstoneState = tombstone.state();
            boolean exactTombstoneIdentity = character != null
                    && characterName != null
                    && characterId != null
                    && characterName.equals(character.name())
                    && characterId.equals(stableCharacterId(character))
                    && PersistentDataManager.isFullStateForIdentity(
                            tombstoneState, this._player.getUUID(), characterId);
            if (!exactTombstoneIdentity) {
                continue;
            }
            String expectedCharacterId = this.expectedCharacterId(characterName, dyingUuid);
            if (expectedCharacterId != null
                    && !expectedCharacterId.equals(characterId)) {
                this.reportOfflineQuarantinedDeath(tombstone);
                continue;
            }
            CompoundTag importedSnapshot = this._despawnedCompanionData.get(characterName);
            boolean alreadyImported = importedSnapshot != null
                    && importedSnapshot.hasUUID(KEY_TOMBSTONE_UUID)
                    && dyingUuid.equals(importedSnapshot.getUUID(KEY_TOMBSTONE_UUID))
                    && this.hasExactDespawnedSnapshot(character);
            if (!dyingUuid.equals(this._companionMap.get(characterName))) {
                if (alreadyImported) {
                    continue;
                }
                this.reportOfflineQuarantinedDeath(tombstone);
                continue;
            }
            boolean exactManualDismissBarrier =
                    dyingUuid.equals(this.manualDismissBarrier(character));

            boolean banned = PermadeathBanStorage.isBanned(
                    server, this._player.getUUID(), characterId);
            PermadeathBanStorage.TerminalBanReceipt banReceipt = null;
            if (tombstone.permadeathKill() && tombstone.botPermadeath()) {
                banReceipt = PermadeathBanStorage.recordTerminalBan(
                        server, this._player.getUUID(), characterId);
                banned = banReceipt.terminalDenied();
            }
            ManualDismissBarrierPolicy.DeathDecision manualDismissDeath =
                    ManualDismissBarrierPolicy.afterDeath(exactManualDismissBarrier, banned);

            if (banned) {
                this.removeCanonical(characterName, dyingUuid);
                this._despawnedCompanionData.remove(characterName);
                this._pendingModelNotes.remove(characterName);
                this._pendingReloads.remove(characterName);
                this._pendingUnresolved.remove(characterName);
                this._pendingSnapshotRestores.remove(characterName);
                this._pendingIdentityRescans.remove(characterId);
                for (Located exact : this.resolveLoadedCompanionsByIdentity(character)) {
                    AutomatoneEntity duplicate = exact.entity();
                    if (duplicate.isAlive() && !duplicate.isRemoved()) {
                        this.discardLoadedIdentityOrphan(duplicate);
                    }
                }
                writeToNbt();
                OfflineDeathTombstoneStorage.delete(server, tombstone);
                if (manualDismissDeath.clearBarrier()) {
                    this.clearManualDismissBarrier(character, dyingUuid);
                }
                this._player.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.died_permadeath", character.shortName()));
                if (banReceipt != null && !banReceipt.persisted()) {
                    this._player.sendSystemMessage(Component.translatable(
                            "message.player2npc.companion.permadeath_persistence_degraded",
                            character.shortName()));
                }
                continue;
            }

            // The entity can die while its owner is offline, so the tombstone writer cannot see the
            // owner-scoped provenance map. Reattach that still-current mapping lineage before removing
            // the map entry. In particular, an unverified disk fallback must retain its ORIGINAL
            // baseline across offline death instead of being upgraded (or re-baselined) on restore.
            CompoundTag snapshot = PersistentDataManager.withLifecycleNote(
                    this.carryCurrentLineage(character, dyingUuid, tombstoneState),
                    tombstone.lifecycleModelNote());
            snapshot.putBoolean(KEY_DEATH_RESTORE, true);
            if (!tombstone.deathCause().isBlank()) {
                snapshot.putString(KEY_DEATH_CAUSE, tombstone.deathCause());
            }
            snapshot.putUUID(KEY_TOMBSTONE_UUID, dyingUuid);
            if (!tombstone.autoRespawn() || manualDismissDeath.requireManualRestore()) {
                snapshot.putBoolean(KEY_MANUAL_SUMMON_REQUIRED, true);
            }
            this._despawnedCompanionData.put(characterName, snapshot);
            this.removeCanonical(characterName, dyingUuid);
            this._pendingReloads.remove(characterName);
            this._pendingUnresolved.remove(characterName);
            this._pendingSnapshotRestores.remove(characterName);
            this._pendingIdentityRescans.remove(characterId);
            writeToNbt();
            this._player.sendSystemMessage(Component.translatable(
                    manualDismissDeath.requireManualRestore()
                            ? "message.player2npc.companion.died_dismiss_pending"
                            : tombstone.autoRespawn()
                            ? "message.player2npc.companion.died"
                            : "message.player2npc.companion.died_no_respawn",
                    character.shortName()));
            // Non-terminal tombstones are consumed only after a future accepted world+state receipt
            // and successful lifecycle-note transfer; executeReconciliation owns that exact receipt.
        }
    }

    public void writeToNbt() {
        CompoundTag live = ((IEntityPersistentData) this._player).getPersistentData();
        CompoundTag rawBefore = live.copy();
        if (this._disconnectReturnStore == null) {
            this._disconnectReturnStore = new DisconnectReturnStore(this._player.getUUID());
        }
        DisconnectReturnStore.StateSnapshot storeBefore = this._disconnectReturnStore.snapshot();
        try {
            CompoundTag staged = live.copy();
            this.stageOwnedData(staged);
            replaceRoot(live, staged);
        } catch (RuntimeException writeFailure) {
            replaceRoot(live, rawBefore);
            this._disconnectReturnStore.restore(storeBefore);
            throw writeFailure;
        }
    }

    /** Builds all Player2NPC roots off to the side; no live owner compound is mutated while encoding. */
    private void stageOwnedData(CompoundTag staged) {
        CompoundTag companionsTag = new CompoundTag();
        this._companionMap.forEach(companionsTag::putUUID);
        staged.put(KEY_COMPANIONS, companionsTag);
        CompoundTag despawnedTag = new CompoundTag();
        this._despawnedCompanionData.forEach((name, value) -> {
            if (name != null && value != null) {
                despawnedTag.put(name, value.copy());
            }
        });
        staged.put(KEY_DESPAWNED_COMPANIONS, despawnedTag);
        Map<String, CompanionCanonicalProvenance.Entry> serializedProvenance = new HashMap<>();
        this._canonicalProvenance.forEach((name, entry) -> {
            if (name != null && entry != null && entry.mappedUuid() != null
                    && entry.mappedUuid().equals(this._companionMap.get(name))) {
                serializedProvenance.put(name, entry);
            }
        });
        staged.put(KEY_CANONICAL_PROVENANCE,
                CompanionCanonicalProvenance.encode(serializedProvenance));
        CompoundTag knownCharactersTag = new CompoundTag();
        int knownCount = 0;
        for (Map.Entry<String, Character> known : this._knownCharacters.entrySet()) {
            if (++knownCount > 128 || known.getKey() == null || known.getValue() == null) {
                break;
            }
            Character character = known.getValue();
            String id = boundedSingleLine(character.id(), DisconnectReturnReceipt.MAX_CHARACTER_ID_LENGTH);
            String shortName = boundedSingleLine(character.shortName(), 128);
            if (id.isEmpty() || shortName.isEmpty()) {
                continue;
            }
            CompoundTag encoded = new CompoundTag();
            encoded.putString("id", id);
            encoded.putString("shortName", shortName);
            knownCharactersTag.put(known.getKey(), encoded);
        }
        staged.put(KEY_KNOWN_CHARACTERS, knownCharactersTag);
        CompoundTag pendingNotes = new CompoundTag();
        this._pendingModelNotes.forEach((characterName, pending) -> {
            CompoundTag encoded = new CompoundTag();
            encoded.putUUID(KEY_PENDING_NOTE_OWNER, this._player.getUUID());
            encoded.putString(KEY_PENDING_NOTE_CHARACTER_ID, pending.characterId());
            if (!pending.ordinaryNote().isEmpty()) {
                encoded.putString(KEY_PENDING_NOTE_ORDINARY_TEXT,
                        boundedSingleLine(pending.ordinaryNote(), 240));
            }
            if (!pending.authoritativeNote().isEmpty()) {
                encoded.putString(KEY_PENDING_NOTE_AUTHORITATIVE_TEXT,
                        boundedSingleLine(pending.authoritativeNote(), 240));
            }
            pendingNotes.put(characterName, encoded);
        });
        staged.put(KEY_PENDING_MODEL_NOTES, pendingNotes);
        CompoundTag reportedQuarantines = new CompoundTag();
        for (UUID reportedUuid : this._reportedQuarantineTombstones) {
            reportedQuarantines.putBoolean(reportedUuid.toString(), true);
        }
        staged.put(KEY_REPORTED_QUARANTINE_TOMBSTONES, reportedQuarantines);
        CompoundTag locationsTag = new CompoundTag();
        this._companionMap.forEach((name, uuid) -> {
            CompanionLocationTracker.LocationHint hint = CompanionLocationTracker.get(uuid);
            if (hint != null) {
                CompoundTag h = new CompoundTag();
                h.putString("dim", hint.dimension().location().toString());
                h.putInt("x", hint.pos().getX());
                h.putInt("y", hint.pos().getY());
                h.putInt("z", hint.pos().getZ());
                locationsTag.put(uuid.toString(), h);
            }
        });
        staged.put(KEY_COMPANION_LOCATIONS, locationsTag);
        CompoundTag stagedStore = new CompoundTag();
        this._disconnectReturnStore.writeTo(stagedStore);
        staged.put(DisconnectReturnStore.KEY_DISCONNECT_RETURN_RECEIPTS,
                stagedStore.get(DisconnectReturnStore.KEY_DISCONNECT_RETURN_RECEIPTS) == null
                        ? new CompoundTag()
                        : stagedStore.get(DisconnectReturnStore.KEY_DISCONNECT_RETURN_RECEIPTS).copy());
        staged.put(DisconnectReturnStore.KEY_DISCONNECT_RETURN_NOTICES,
                stagedStore.get(DisconnectReturnStore.KEY_DISCONNECT_RETURN_NOTICES) == null
                        ? new CompoundTag()
                        : stagedStore.get(DisconnectReturnStore.KEY_DISCONNECT_RETURN_NOTICES).copy());
    }

    private static void replaceRoot(CompoundTag target, CompoundTag source) {
        for (String key : new ArrayList<>(target.getAllKeys())) {
            target.remove(key);
        }
        for (String key : source.getAllKeys()) {
            Tag value = source.get(key);
            if (value != null) {
                target.put(key, value.copy());
            }
        }
    }
}
