package com.goodbird.player2npc.companion;

import com.player2.playerengine.PlayerEngineController;
import com.player2.playerengine.player2api.AIPersistantData;
import com.player2.playerengine.player2api.AgentConversationData;
import com.player2.playerengine.player2api.ConversationHistory;
import com.player2.playerengine.player2api.ConversationHistory.SaveResult;
import com.player2.playerengine.player2api.ConversationLifecycleSelfTest;
import com.player2.playerengine.player2api.Event;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity.RemovalReason;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Workstream 1d history rules for Player2NPC (offline; no game, no Player2 call). The hand-over steps run through the
 * production {@link ReturnRetirementTransitions} (the disconnect-return stages, the retry/exhaustion driver, typed
 * recovery and quarantine, with injected body lookup, controller construction, quiescence and disposal), the
 * production {@link ConversationHandover} (hold-and-deliver, relocation orchestration, recovery and quarantine closes)
 * and the production {@link PersistentDataManager} relocation save chain, with real temp-file PlayerEngine histories,
 * real {@code AIPersistantData}/{@code AgentConversationData} fixtures, the real {@code closeLifecycleResources} close
 * chain and the real {@code reportHistoryNotSaved} report. Only live-entity steps (spawning, despawn, the player chat
 * sink) are recorded by the test.
 */
public final class ConversationHistoryLifecycleSelfTest {
    private ConversationHistoryLifecycleSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        deletionKeepsFolderAbsent();
        deletionThroughNonPersistingChain();
        orphanCloneAndRejectedBodiesNeverWrite();
        removalReasonSelectsClose();
        disconnectReturnDefersReplacementUntilAClosed();
        disconnectReturnRefusalsReachReplacementOnce();
        exhaustedRetriesRebuildClosedCanonical();
        openCanonicalReusedAndNoncanonicalQuarantined();
        noCanonicalQuarantineThenCanonicalRecovery();
        relocationMakesExactlyOneCheckedAttempt();
        relocationSuccessRetiresWithoutStaleSave();
        relocationSuccessReportsRefusalToReplacement();
        relocationEarlyExitStillSavesHistoryOnce();
        relocationFailuresKeepOldOpen();
        relocationFaultAfterReplacementKeepsLimitation();
        relocationPlayerReportFailureStillNotesModel();
        rebindSavesOnceAndContinues();
        System.out.println("ConversationHistoryLifecycleSelfTest passed");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Fixtures: one body = real history + real AIPersistantData + real conversation; ops = the real PE close/report
    // ---------------------------------------------------------------------------------------------------------------

    private static final class Body {
        final Path file;
        final ConversationHistory history;
        final AIPersistantData data;
        final AgentConversationData conversation;
        final List<Component> playerLines = new ArrayList<>();
        final List<Event.InfoMessage> modelNotes = new ArrayList<>();
        final AtomicInteger terminalCleanups = new AtomicInteger();
        int stops;
        boolean bound;

        Body(Path file) {
            this(new ConversationHistory("system", file));
        }

        Body(ConversationHistory history) {
            this.file = history.getHistoryFile();
            this.history = history;
            this.data = ConversationLifecycleSelfTest.lifecycleFixtureData(history);
            this.conversation = ConversationLifecycleSelfTest.lifecycleFixtureConversation(data);
        }

        boolean admitsNextTurn(String text) {
            return ConversationLifecycleSelfTest.fixtureAdmitsNextTurn(conversation, text);
        }
    }

    /** The production close chain and report helper, with the player sink recorded and the owner online. */
    private static final ConversationHandover.ControllerOps<Body> OPS = new ConversationHandover.ControllerOps<>() {
        @Override
        public SaveResult close(Body body, boolean preserveHistory, String reasonToken) {
            return PlayerEngineController.closeLifecycleResources(body.data, body.conversation,
                    body.terminalCleanups::incrementAndGet, () -> { },
                    preserveHistory ? reasonToken : "discard", preserveHistory);
        }

        @Override
        public boolean isClosed(Body body) {
            return body.conversation.isLifecycleClosed();
        }

        @Override
        public boolean report(Body receiver, SaveResult result) {
            return PlayerEngineController.reportHistoryNotSaved(result, () -> true, () -> receiver.conversation,
                    receiver.playerLines::add,
                    (conversation, note) -> receiver.modelNotes.add(note) && conversation.deferInfo(note));
        }
    };

    // ---------------------------------------------------------------------------------------------------------------
    // Deletion, orphan, removal reasons
    // ---------------------------------------------------------------------------------------------------------------

    /** Discard, then delete the character folder; later remove, prune, stop and late saves never recreate it. */
    private static void deletionKeepsFolderAbsent() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-delete-");
        try {
            Path characterFolder = root.resolve("owner").resolve("character");
            ConversationHistory history = new ConversationHistory("system", characterFolder.resolve("conversation.jsonl"));
            history.addUserMessage("before deletion", null);
            history.saveNow();
            check(ConversationHistory.closeWithoutSaveForLifecycle(history, "discard") == SaveResult.SKIPPED,
                    "deletion discard must close the history as SKIPPED");
            deleteTree(characterFolder);
            ConversationHistory.flushForLifecycle(history, "controller_unregistered");
            ConversationHistory.flushForLifecycle(history, "controller_pruned");
            ConversationHistory.flushForLifecycle(history, "server_stopping");
            PersistentDataManager.saveConversationStep(null, history::saveNow, () -> { });
            for (int i = 0; i < 9; i++) history.addAssistantMessage("late-" + i, null);
            history.clear();
            check(!Files.exists(characterFolder), "a deleted character folder must stay absent");
            check(history.saveNowChecked() == SaveResult.SKIPPED, "the cached SKIPPED result must survive");
        } finally {
            deleteTree(root);
        }
    }

    /**
     * Deletion/orphan through the real non-persisting chain ({@code closeLifecycleResources(..., false)}, the body of
     * {@code unregisterFromGlobalRegistryWithoutHistorySave}): SKIPPED before terminal cleanup, then every later
     * preserving close (remove, prune, stop) and the entity-unload conversation step keep it without I/O.
     */
    private static void deletionThroughNonPersistingChain() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-delete-chain-");
        try {
            Path characterFolder = root.resolve("owner").resolve("character");
            Body body = new Body(characterFolder.resolve("conversation.jsonl"));
            body.history.addUserMessage("before deletion", null);
            body.history.saveNow();
            check(ConversationHandover.discardHistory(body, OPS) == SaveResult.SKIPPED
                            && body.terminalCleanups.get() == 1 && body.conversation.isLifecycleClosed(),
                    "the deletion close must be the non-persisting chain with one terminal cleanup");
            deleteTree(characterFolder);
            check(OPS.close(body, true, "controller_unregistered") == SaveResult.SKIPPED
                            && OPS.close(body, true, "controller_pruned") == SaveResult.SKIPPED
                            && OPS.close(body, true, "server_stopping") == SaveResult.SKIPPED
                            && body.terminalCleanups.get() == 1,
                    "later removal, prune and stop closes keep SKIPPED without a second teardown");
            for (int i = 0; i < 9; i++) body.history.addAssistantMessage("late-" + i, null);
            check(PersistentDataManager.saveConversationFor(body.data, null), "the unload conversation step runs");
            check(!Files.exists(characterFolder), "a deleted character folder must stay absent");
            check(!body.admitsNextTurn("after deletion"), "the discarded conversation never reopens");
        } finally {
            deleteTree(root);
        }
    }

    /** A body that is the current path authority but is being thrown away leaves canonical bytes unchanged. */
    private static void orphanCloneAndRejectedBodiesNeverWrite() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-orphan-");
        try {
            Path path = root.resolve("conversation.jsonl");
            ConversationHistory canonical = new ConversationHistory("system", path);
            canonical.addUserMessage("canonical turn", null);
            canonical.saveNow();
            byte[] canonicalBytes = Files.readAllBytes(path);
            for (String kind : new String[] {"orphan", "clone", "rejected"}) {
                // The newest instance on the path is the current authority.
                Body thrownAway = new Body(path);
                check(ConversationHandover.discardHistory(thrownAway, OPS) == SaveResult.SKIPPED,
                        kind + ": skip-save must report SKIPPED");
                for (int i = 0; i < 9; i++) {
                    thrownAway.history.addUserMessage(kind + "-user-" + i, null);
                    thrownAway.history.addAssistantMessage(kind + "-assistant-" + i, null);
                }
                thrownAway.data.saveHistoryNow();
                check(OPS.close(thrownAway, true, "controller_unregistered") == SaveResult.SKIPPED,
                        kind + ": a later preserving close must keep SKIPPED");
                check(Arrays.equals(canonicalBytes, Files.readAllBytes(path)),
                        kind + ": canonical file bytes must stay unchanged");
            }
        } finally {
            deleteTree(root);
        }
    }

    /** AutomatoneEntity#remove: DISCARDED and a rejected unload skip-save; everything else preserves. */
    private static void removalReasonSelectsClose() {
        check(!PersistentDataManager.preservesHistoryOnRemoval(RemovalReason.DISCARDED, true),
                "DISCARDED must use the non-persisting close");
        check(!PersistentDataManager.preservesHistoryOnRemoval(RemovalReason.DISCARDED, false),
                "DISCARDED must use the non-persisting close");
        for (RemovalReason unload : new RemovalReason[] {RemovalReason.UNLOADED_TO_CHUNK, RemovalReason.UNLOADED_WITH_PLAYER}) {
            check(!PersistentDataManager.preservesHistoryOnRemoval(unload, false),
                    unload + ": an unload the canonical-persistence policy rejects must use the non-persisting close");
            check(PersistentDataManager.preservesHistoryOnRemoval(unload, true),
                    unload + ": an eligible unload must keep the preserving close");
        }
        // cc-source-r1 F3: the policy gates unloads only; every other reason saves.
        for (RemovalReason other : new RemovalReason[] {RemovalReason.CHANGED_DIMENSION, RemovalReason.KILLED}) {
            check(PersistentDataManager.preservesHistoryOnRemoval(other, false)
                            && PersistentDataManager.preservesHistoryOnRemoval(other, true),
                    other + " must keep the preserving close even when the unload policy is false");
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Disconnect-return retirement and recovery through the production ReturnRetirementTransitions
    // ---------------------------------------------------------------------------------------------------------------

    private static final String CHARACTER = "alex";
    private static final String RESTORE_CONTEXT = "RETURNING";

    /**
     * A companion body for {@link ReturnRetirementTransitions}. Its controller is a {@link Body} with a real history on
     * the character's path, built when the transitions construct it.
     */
    private static final class Entity {
        final UUID uuid = UUID.randomUUID();
        final Path historyPath;
        Body controller;
        boolean removed;
        boolean quiescent;
        boolean ownerAttached;
        boolean discardFails;
        int controllersBuilt;
        int spawnInits;
        int despawns;
        int locationRecords;

        Entity(Path historyPath) {
            this.historyPath = historyPath;
        }

        Body buildController() {
            controller = historyPath == null ? new Body(new ConversationHistory("system")) : new Body(historyPath);
            return controller;
        }

        /**
         * The next player message reaches the model only through a live body whose controller ticks and is open:
         * {@code AutomatoneEntity#tick} stops a quiescent body's controller instead of running {@code serverTick}.
         */
        boolean admitsNextPlayerMessage(String text) {
            return !removed && !quiescent && controller != null && controller.admitsNextTurn(text);
        }
    }

    /** Body lookup, controller construction, quiescence and disposal for the transitions; history ops are {@link #OPS}. */
    private static final class World implements ReturnRetirementTransitions.Env<Entity, Body, String, String> {
        final Map<String, UUID> companionMap = new HashMap<>();
        final Map<UUID, Entity> loaded = new HashMap<>();
        Function<String, Entity> reconciler = character -> null;
        int reconciles;
        int conflictReports;
        int completions;

        World(Entity... bodies) {
            for (Entity body : bodies) {
                loaded.put(body.uuid, body);
            }
        }

        ReturnRetirementTransitions.Record<Entity, String, String> retire(Entity oldBody, Entity replacement) {
            companionMap.put(CHARACTER, replacement.uuid);
            oldBody.quiescent = true; // moveCanonicalToReturnTarget quiesces A when B is admitted
            return new ReturnRetirementTransitions.Record<>(CHARACTER, oldBody, replacement.uuid, RESTORE_CONTEXT);
        }

        /** Ticks until the record's next retry fires (one production retry round; a spent countdown fires next tick). */
        void retryRound(ReturnRetirementTransitions.Record<Entity, String, String> record) {
            for (int ticks = Math.max(1, record.ticksLeft); ticks > 0; ticks--) {
                ReturnRetirementTransitions.tick(record, this);
            }
        }

        @Override
        public ConversationHandover.ControllerOps<Body> historyOps() {
            return OPS;
        }

        @Override
        public boolean attemptCurrent(String character, String restoreContext) {
            return true;
        }

        @Override
        public boolean receiptConsumed(String character) {
            return false;
        }

        @Override
        public UUID mappedUuid(String character) {
            return companionMap.get(character);
        }

        @Override
        public Entity resolveLoaded(UUID uuid) {
            Entity body = uuid == null ? null : loaded.get(uuid);
            return body == null || body.removed ? null : body;
        }

        @Override
        public String characterId(String character) {
            return character;
        }

        @Override
        public ReturnRetirementTransitions.Reconciled<Entity> reconcile(String character, String reason) {
            reconciles++;
            Entity canonical = reconciler.apply(character);
            if (canonical != null) {
                companionMap.put(character, canonical.uuid);
            }
            return new ReturnRetirementTransitions.Reconciled<>(canonical, () -> conflictReports++);
        }

        @Override
        public boolean completeRestoreRetryable(
                ReturnRetirementTransitions.Record<Entity, String, String> record, Entity canonical) {
            completions++;
            return false;
        }

        @Override
        public UUID uuid(Entity body) {
            return body.uuid;
        }

        @Override
        public boolean live(Entity body) {
            return !body.removed;
        }

        @Override
        public boolean removed(Entity body) {
            return body.removed;
        }

        @Override
        public Body controller(Entity body) {
            return body.controller;
        }

        @Override
        public void clearController(Entity body) {
            body.controller = null;
        }

        @Override
        public void initializeController(Entity body) {
            body.controllersBuilt++;
            body.buildController();
        }

        @Override
        public void finishSpawnInitialization(Entity body, String restoreContext) {
            body.spawnInits++;
        }

        @Override
        public void reportLifecycleDegradation(Entity body, String character) {
        }

        @Override
        public void reattachOwner(Entity body) {
            body.ownerAttached = true;
        }

        @Override
        public void setQuiescent(Entity body, boolean quiescent) {
            body.quiescent = quiescent;
        }

        @Override
        public void despawn(Entity body) {
            body.despawns++;
        }

        @Override
        public void clearLocation(Entity body) {
        }

        @Override
        public void recordLocation(Entity body) {
            body.locationRecords++;
        }

        @Override
        public void discard(Entity body) {
            if (!body.discardFails) {
                body.removed = true;
            }
        }

        @Override
        public void stop(Body controller) {
            controller.stops++;
        }

        @Override
        public boolean authorizeBinding(Body controller) {
            controller.bound = true;
            return true;
        }

        @Override
        public boolean hasBinding(Body controller) {
            return controller.bound;
        }

        @Override
        public void warn(String message, String character, String reason) {
        }

        @Override
        public void warnBody(String message, Entity body) {
        }
    }

    /**
     * Disconnect-return: the first retirement attempt cannot remove A, so B stays controller-less; the retry makes A's
     * preserving close idempotently, removes A, then builds B's controller, which loads A's last admitted entry.
     */
    private static void disconnectReturnDefersReplacementUntilAClosed() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-return-");
        try {
            Path path = root.resolve("conversation.jsonl");
            Entity a = new Entity(path);
            Body aController = a.buildController();
            aController.history.addUserMessage("periodic", null);
            aController.history.saveNow();
            aController.history.addUserMessage("unsaved entry admitted by A", null);
            Entity b = new Entity(path);
            World world = new World(a, b);
            ReturnRetirementTransitions.Record<Entity, String, String> record = world.retire(a, b);

            a.discardFails = true;
            check(!ReturnRetirementTransitions.advance(record, RESTORE_CONTEXT, world)
                            && record.stage == ReturnRetirementTransitions.Stage.RETIRE_OLD_BODY,
                    "A that could not be removed keeps the retirement at RETIRE_OLD_BODY");
            check(record.heldHistoryResult.held() == SaveResult.SAVED && aController.terminalCleanups.get() == 1,
                    "RETIRE_OLD_BODY makes A's preserving close with its one checked save and holds SAVED");
            check(b.controller == null && b.controllersBuilt == 0, "B gets no controller while A is not removed");

            a.discardFails = false;
            world.retryRound(record);
            check(record.stage == ReturnRetirementTransitions.Stage.READY_FOR_CHECKPOINT_B && world.completions == 1,
                    "the retry retires A, initializes and binds B, then completes the restore");
            check(a.removed && a.controller == null && aController.terminalCleanups.get() == 1
                            && aController.history.closeResult() == SaveResult.SAVED,
                    "A's close ran once; the retry kept its first result and cleared A's controller");
            check(b.controllersBuilt == 1 && b.spawnInits == 1 && b.controller.bound,
                    "B's controller is built once, after A's close");
            check(contains(b.controller.history, "unsaved entry admitted by A"), "B holds A's last admitted entry");
            check(record.heldHistoryResult.held() == null && b.controller.playerLines.isEmpty()
                            && aController.playerLines.isEmpty(),
                    "a SAVED hand-over is consumed without a report");
            check(!aController.admitsNextTurn("into retired A"), "A's closed history never reopens");
            check(b.admitsNextPlayerMessage("next after return"), "B admits the next player message");

            byte[] bBytes = Files.readAllBytes(path);
            aController.history.addUserMessage("late A append", null);
            aController.data.saveHistoryNow();
            check(Arrays.equals(bBytes, Files.readAllBytes(path)), "A can never overwrite B");
            world.retryRound(record);
            check(world.completions == 2 && aController.terminalCleanups.get() == 1
                            && b.controllersBuilt == 1 && b.controller.playerLines.isEmpty(),
                    "a later READY round neither closes, rebuilds nor reports again");
        } finally {
            deleteTree(root);
        }
    }

    /** DURABILITY_DISABLED, WRITE_FAILED and NO_FILE complete the return; B, not A, gets exactly one report. */
    private static void disconnectReturnRefusalsReachReplacementOnce() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-return-refused-");
        try {
            Path doubtPath = root.resolve("doubt.jsonl");
            writeReceiptDoubtFile(doubtPath);
            byte[] doubtBytes = Files.readAllBytes(doubtPath);
            returnRefusalCase(doubtPath, SaveResult.DURABILITY_DISABLED);
            check(Arrays.equals(doubtBytes, Files.readAllBytes(doubtPath)), "receipt doubt must leave bytes unchanged");

            Path parentIsFile = root.resolve("not-a-directory");
            Files.writeString(parentIsFile, "x", StandardCharsets.UTF_8);
            returnRefusalCase(parentIsFile.resolve("c.jsonl"), SaveResult.WRITE_FAILED);
            returnRefusalCase(null, SaveResult.NO_FILE);
        } finally {
            deleteTree(root);
        }
    }

    private static void returnRefusalCase(Path path, SaveResult expected) {
        Entity a = new Entity(path);
        Body aController = a.buildController();
        aController.history.addUserMessage("lost tail", null);
        Entity b = new Entity(path);
        World world = new World(a, b);
        ReturnRetirementTransitions.Record<Entity, String, String> record = world.retire(a, b);
        check(ReturnRetirementTransitions.advance(record, RESTORE_CONTEXT, world),
                expected + ": the return completes through every stage");
        check(aController.history.closeResult() == expected && aController.terminalCleanups.get() == 1,
                expected + ": A's preserving close made its one attempt");
        check(!contains(b.controller.history, "lost tail"), expected + ": B loads only what is on disk");
        Body bController = b.controller;
        check(bController.playerLines.size() == 1 && bController.modelNotes.size() == 1
                        && PlayerEngineController.HISTORY_NOT_SAVED_MODEL_NOTE.equals(bController.modelNotes.get(0).message())
                        && aController.playerLines.isEmpty() && aController.modelNotes.isEmpty(),
                expected + ": B, not A, gets exactly one player line and one model note");
        world.retryRound(record);
        check(bController.playerLines.size() == 1 && aController.terminalCleanups.get() == 1,
                expected + ": the report is delivered once and the refused save is never retried");
        check(b.admitsNextPlayerMessage("after refused return"), expected + ": B admits the next player message");
    }

    /**
     * Retry exhaustion: A's discard keeps failing, so three retry rounds exhaust into TYPED_RECOVERY. Typed recovery
     * selects A, whose attached controller the first RETIRE_OLD_BODY closed: the controller is cleared and rebuilt
     * (never reopened), A is un-quiesced and admits the next message, and the noncanonical B is quarantined. A refused
     * close result held since RETIRE_OLD_BODY reaches the recovered A exactly once.
     */
    private static void exhaustedRetriesRebuildClosedCanonical() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-exhausted-");
        try {
            exhaustedRetriesCase(root.resolve("conversation.jsonl"), SaveResult.SAVED);
            Path doubtPath = root.resolve("doubt.jsonl");
            writeReceiptDoubtFile(doubtPath);
            exhaustedRetriesCase(doubtPath, SaveResult.DURABILITY_DISABLED);
        } finally {
            deleteTree(root);
        }
    }

    private static void exhaustedRetriesCase(Path path, SaveResult expected) {
        Entity a = new Entity(path);
        Body closedController = a.buildController();
        closedController.history.addUserMessage("periodic", null);
        closedController.history.saveNow();
        closedController.history.addUserMessage("tail before the partial retirement", null);
        a.discardFails = true;
        Entity b = new Entity(path);
        World world = new World(a, b);
        world.reconciler = character -> a;
        ReturnRetirementTransitions.Record<Entity, String, String> record = world.retire(a, b);

        check(!ReturnRetirementTransitions.advance(record, RESTORE_CONTEXT, world), expected + ": first attempt fails");
        for (int round = 1; round <= ReturnRetirementTransitions.MAX_RETRY_ATTEMPTS; round++) {
            world.retryRound(record);
        }
        check(record.stage == ReturnRetirementTransitions.Stage.TYPED_RECOVERY && world.reconciles == 0
                        && closedController.terminalCleanups.get() == 1
                        && closedController.history.closeResult() == expected,
                expected + ": exhausted retries enter TYPED_RECOVERY; A's close ran once and kept its first result");
        check(a.controller == closedController && a.quiescent,
                expected + ": the partial retirement left A's closed controller attached and A quiescent");

        world.retryRound(record);
        check(world.reconciles == 1 && record.stage == READY && world.completions == 1
                        && record.canonicalUuid.equals(a.uuid),
                expected + ": typed recovery selects A and completes against it");
        check(a.controller != closedController && a.controllersBuilt == 1 && a.spawnInits == 1
                        && closedController.terminalCleanups.get() == 1
                        && closedController.history.closeResult() == expected,
                expected + ": the attached closed controller is cleared and rebuilt without a second teardown");
        check(!closedController.admitsNextTurn("into the closed controller"),
                expected + ": the closed controller is never reopened");
        check(!a.quiescent && a.ownerAttached && a.controller.bound && a.admitsNextPlayerMessage("after recovery"),
                expected + ": recovered A is un-quiesced, bound and admits the next player message");
        check(expected != SaveResult.SAVED
                        || contains(a.controller.history, "tail before the partial retirement"),
                expected + ": the rebuilt controller loads the tail A's close saved");
        int reports = expected == SaveResult.SAVED ? 0 : 1;
        check(a.controller.playerLines.size() == reports && a.controller.modelNotes.size() == reports
                        && closedController.playerLines.isEmpty() && record.heldHistoryResult.held() == null,
                expected + ": the held close result reaches the recovered controller exactly once");
        check(b.quiescent && b.controller == null && b.controllersBuilt == 0 && b.locationRecords == 1,
                expected + ": the noncanonical B is quarantined without a controller");
        world.retryRound(record);
        check(a.controllersBuilt == 1 && a.controller.playerLines.size() == reports && world.completions == 2,
                expected + ": a later round neither rebuilds nor reports again");
    }

    private static final ReturnRetirementTransitions.Stage READY =
            ReturnRetirementTransitions.Stage.READY_FOR_CHECKPOINT_B;

    /**
     * Canonical mismatch: a later reconciliation mapped the character back to A. Typed recovery reuses A's open
     * controller (no close, no rebuild) and un-quiesces A; quarantining the noncanonical B makes B's non-saving close
     * and leaves A's history, bytes and path authority untouched.
     */
    private static void openCanonicalReusedAndNoncanonicalQuarantined() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-open-canonical-");
        try {
            Path path = root.resolve("conversation.jsonl");
            Entity b = new Entity(path);
            Body bController = b.buildController();
            bController.history.addUserMessage("noncanonical B tail", null);
            Entity a = new Entity(path);
            Body aController = a.buildController();
            aController.history.addUserMessage("canonical A turn", null);
            aController.history.saveNow();
            byte[] aBytes = Files.readAllBytes(path);
            World world = new World(a, b);
            world.reconciler = character -> a;
            ReturnRetirementTransitions.Record<Entity, String, String> record = world.retire(a, b);
            world.companionMap.put(CHARACTER, a.uuid);

            world.retryRound(record);
            check(world.reconciles == 1 && record.stage == READY && world.completions == 1,
                    "the canonical mismatch runs typed recovery and completes against A");
            check(a.controller == aController && a.controllersBuilt == 0 && a.spawnInits == 0
                            && aController.stops == 0 && aController.terminalCleanups.get() == 0
                            && !aController.conversation.isLifecycleClosed(),
                    "A's open canonical controller is reused without a stop, close or rebuild");
            check(!a.quiescent && a.ownerAttached && aController.bound && a.admitsNextPlayerMessage("next for A"),
                    "A is un-quiesced, bound and admits the next player message");
            check(b.quiescent && b.controller == null && bController.stops == 1
                            && bController.terminalCleanups.get() == 1
                            && bController.history.closeResult() == SaveResult.SKIPPED
                            && !bController.admitsNextTurn("into quarantined B"),
                    "the noncanonical B is quarantined with the non-persisting close");
            check(Arrays.equals(aBytes, Files.readAllBytes(path)), "B's quarantine leaves canonical bytes unchanged");
            aController.history.addUserMessage("A entry after recovery", null);
            check(aController.data.saveHistoryNowChecked() == SaveResult.SAVED
                            && contains(new ConversationHistory("system", path), "A entry after recovery"),
                    "A keeps its path authority");
            check(aController.playerLines.isEmpty() && bController.playerLines.isEmpty(),
                    "nothing was refused, so nothing is reported");
        } finally {
            deleteTree(root);
        }
    }

    /**
     * No canonical: typed recovery quarantines both recorded bodies (A's non-persisting close, conflict reported once)
     * and keeps the record in TYPED_RECOVERY. A later pass selects B: B's controller is built, B is un-quiesced and
     * admits the next message; A's closed history never reopens. A's tail since its last save is lost (accepted).
     */
    private static void noCanonicalQuarantineThenCanonicalRecovery() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-no-canonical-");
        try {
            Path path = root.resolve("conversation.jsonl");
            Entity a = new Entity(path);
            Body aController = a.buildController();
            aController.history.addUserMessage("periodic", null);
            aController.history.saveNow();
            aController.history.addUserMessage("tail since periodic save", null);
            byte[] bytes = Files.readAllBytes(path);
            Entity b = new Entity(path);
            World world = new World(a, b);
            ReturnRetirementTransitions.Record<Entity, String, String> record = world.retire(a, b);
            world.companionMap.put(CHARACTER, UUID.randomUUID()); // superseded by an unresolved reconciliation

            for (int pass = 1; pass <= 2; pass++) {
                world.retryRound(record);
                check(world.reconciles == pass && record.stage == ReturnRetirementTransitions.Stage.TYPED_RECOVERY
                                && world.completions == 0,
                        "pass " + pass + ": no canonical keeps the record in TYPED_RECOVERY");
                check(world.conflictReports == 1, "pass " + pass + ": the identity conflict is reported once");
                check(a.quiescent && a.controller == null && aController.stops == 1
                                && aController.terminalCleanups.get() == 1
                                && aController.history.closeResult() == SaveResult.SKIPPED
                                && Arrays.equals(bytes, Files.readAllBytes(path)),
                        "pass " + pass + ": A is quarantined once with the non-persisting close and no write");
                check(b.quiescent && b.controller == null && !a.removed && !b.removed,
                        "pass " + pass + ": B is quarantined; both identities stay loaded");
                check(!a.admitsNextPlayerMessage("to A") && !b.admitsNextPlayerMessage("to B"),
                        "pass " + pass + ": no quarantined body admits messages");
            }

            world.reconciler = character -> b;
            world.retryRound(record);
            check(record.stage == READY && record.canonicalUuid.equals(b.uuid)
                            && world.completions == 1,
                    "the later canonical recovery completes against B");
            check(b.controllersBuilt == 1 && b.spawnInits == 1 && !b.quiescent && b.ownerAttached && b.controller.bound,
                    "B's controller is built once, then B is un-quiesced and bound");
            check(b.admitsNextPlayerMessage("after recovery"), "B admits the next player message");
            check(contains(b.controller.history, "periodic") && !contains(b.controller.history, "tail since periodic save"),
                    "B loads the last periodic save; the quarantined tail is lost (accepted)");
            check(!aController.admitsNextTurn("into quarantined A") && aController.terminalCleanups.get() == 1,
                    "A's closed history never reopens and is not torn down twice");
        } finally {
            deleteTree(root);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Relocation
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * runRelocationSave unit cases: exactly one checked history attempt for SAVED, DURABILITY_DISABLED and
     * WRITE_FAILED, none more after a mood or later failure; an early exit makes one fallback attempt.
     */
    private static void relocationMakesExactlyOneCheckedAttempt() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-relocation-");
        try {
            Path path = root.resolve("conversation.jsonl");
            ConversationHistory history = new ConversationHistory("system", path);
            history.addUserMessage("relocation tail", null);
            relocationCase(history, SaveResult.SAVED, false, false, false);
            check(contains(new ConversationHistory("system", path), "relocation tail"),
                    "the relocation's checked save must reach disk");

            Path doubtPath = root.resolve("doubt.jsonl");
            writeReceiptDoubtFile(doubtPath);
            relocationCase(new ConversationHistory("system", doubtPath), SaveResult.DURABILITY_DISABLED, false, false, false);
            Path parentIsFile = root.resolve("not-a-directory");
            Files.writeString(parentIsFile, "x", StandardCharsets.UTF_8);
            relocationCase(new ConversationHistory("system", parentIsFile.resolve("c.jsonl")),
                    SaveResult.WRITE_FAILED, false, false, false);
            relocationCase(new ConversationHistory("system", root.resolve("mood.jsonl")), SaveResult.SAVED,
                    true, false, false);
            relocationCase(new ConversationHistory("system", root.resolve("early.jsonl")), SaveResult.SAVED,
                    false, true, false);
            relocationCase(new ConversationHistory("system", root.resolve("throws.jsonl")), SaveResult.SAVED,
                    false, false, true);
        } finally {
            deleteTree(root);
        }
    }

    private static void relocationCase(ConversationHistory history, SaveResult expected, boolean moodFails,
            boolean earlyExit, boolean throwsAfterHistory) {
        AtomicInteger checkedSaves = new AtomicInteger();
        AtomicInteger combinedRuns = new AtomicInteger();
        AtomicInteger moodRuns = new AtomicInteger();
        Supplier<SaveResult> realCheckedSave = () -> {
            checkedSaves.incrementAndGet();
            return history.saveNowChecked();
        };
        PersistentDataManager.RelocationHistoryAttempt attempt =
                new PersistentDataManager.RelocationHistoryAttempt(realCheckedSave);
        PersistentDataManager.RelocationSaveOutcome outcome = PersistentDataManager.runRelocationSave(attempt, () -> {
            combinedRuns.incrementAndGet();
            if (earlyExit) {
                return false; // inventory/display step refused before the history position
            }
            try {
                PersistentDataManager.saveConversationStep(attempt, () -> {
                    throw new AssertionError("the relocation must not use the void history save");
                }, () -> {
                    moodRuns.incrementAndGet();
                    if (moodFails) throw new IllegalStateException("simulated mood failure");
                });
            } catch (IllegalStateException moodFailure) {
                return false;
            }
            if (throwsAfterHistory) throw new IllegalStateException("simulated failure after history");
            return true;
        });
        String label = "relocation(expected=" + expected + ", moodFails=" + moodFails + ", earlyExit=" + earlyExit
                + ", throws=" + throwsAfterHistory + ")";
        check(outcome.historyResult() == expected, label + ": history result");
        check(checkedSaves.get() == 1 && attempt.attempts() == 1, label + ": exactly one checked history attempt");
        check(combinedRuns.get() == 1, label + ": inventory and display are never retried");
        check(moodRuns.get() == (earlyExit ? 0 : 1), label + ": mood runs at most once and is skipped by an early exit");
        check(outcome.stateSaved() == (!earlyExit && !moodFails && !throwsAfterHistory), label + ": state result");
        check(!history.isClosed(), label + ": the relocation save is non-closing");
    }

    private enum RelocationFault {
        NONE, DISPLAY_THROWS, LINEAGE, SPAWN_BEFORE_B, REJECTED, AFTER_B_CONSTRUCTED
    }

    /**
     * One relocation of A through {@link ConversationHandover#relocate}. The save is the production relocation save
     * chain ({@code saveForRelocation} -> {@code writeCombinedState} -> {@code saveConversationFor} -> A's real
     * {@code AIPersistantData}); building B constructs a real history on A's path, as B's controller does.
     */
    private static final class RelocationRun implements ConversationHandover.RelocationSteps<Body, CompoundTag, Body> {
        final Body a;
        final Path inventoryFile;
        final RelocationFault fault;
        boolean playerReportThrows;
        Body replacement;
        boolean fencedDuringSpawn;
        boolean fenceReleasedBeforePlayerReport;
        boolean stateSaved;
        int playerReports;
        int oldNotes;
        int stops;
        int removals;
        int completions;

        RelocationRun(Body a, Path inventoryFile, RelocationFault fault) {
            this.a = a;
            this.inventoryFile = inventoryFile;
            this.fault = fault;
        }

        @Override
        public PersistentDataManager.RelocationSaveOutcome save() {
            PersistentDataManager.RelocationSaveOutcome outcome = PersistentDataManager.saveForRelocation(
                    a.data::saveHistoryNowChecked, attempt -> {
                        try {
                            return PersistentDataManager.writeCombinedState(inventoryFile, new CompoundTag(), folder -> {
                                if (fault == RelocationFault.DISPLAY_THROWS) {
                                    throw new java.io.IOException("simulated display metadata failure");
                                }
                                Files.writeString(folder.resolve("display.json"), "{}", StandardCharsets.UTF_8);
                            }, () -> PersistentDataManager.saveConversationFor(a.data, attempt), "relocation-test");
                        } catch (Exception failed) {
                            return false; // saveStateInternal's catch
                        }
                    });
            stateSaved = outcome.stateSaved();
            return outcome;
        }

        @Override
        public CompoundTag carryLineage() {
            if (fault == RelocationFault.LINEAGE) throw new IllegalStateException("simulated lineage failure");
            return new CompoundTag();
        }

        @Override
        public Body spawnReplacement(CompoundTag lineageState) {
            fencedDuringSpawn = a.conversation.isRelocationFenced();
            if (fault == RelocationFault.SPAWN_BEFORE_B) throw new IllegalStateException("simulated spawn failure");
            if (fault == RelocationFault.REJECTED) return null;
            replacement = a.file == null ? new Body(new ConversationHistory("system")) : new Body(a.file);
            if (fault == RelocationFault.AFTER_B_CONSTRUCTED) {
                throw new IllegalStateException("simulated fault after B's construction");
            }
            return replacement;
        }

        @Override
        public Body replacementController(Body built) {
            return built;
        }

        @Override
        public void reportSpawnFailure(RuntimeException failure) {
            fenceReleasedBeforePlayerReport = !a.conversation.isRelocationFenced();
            playerReports++;
            if (playerReportThrows) {
                throw new IllegalStateException("simulated player report failure");
            }
        }

        @Override
        public void noteOldStayed(Body controller) {
            oldNotes++;
            controller.conversation.deferInfo(new Event.InfoMessage(
                    "You could not relocate to your owner, so you remained in your original dimension."));
        }

        @Override
        public void stopOld(Body controller) {
            stops++;
        }

        @Override
        public void removeOldBody() {
            removals++;
        }

        @Override
        public void noteReplacement(Body built) {
        }

        @Override
        public void complete(Body built) {
            completions++;
        }

        Body relocate() {
            return ConversationHandover.relocate(a.conversation, a, OPS, this);
        }
    }

    /** Success: B loads the saved snapshot; A is retired by the non-persisting close and can never write again. */
    private static void relocationSuccessRetiresWithoutStaleSave() throws Exception {
        Path root = Files.createTempDirectory("player2npc-relocation-success-");
        try {
            Path path = root.resolve("conversation.jsonl");
            Body a = new Body(path);
            a.history.addUserMessage("relocation tail", null);
            RelocationRun run = new RelocationRun(a, root.resolve("inventory.dat"), RelocationFault.NONE);
            Body b = run.relocate();
            check(b != null && b == run.replacement && run.fencedDuringSpawn && run.stateSaved,
                    "success returns B; A was fenced while B was built");
            check(Files.exists(root.resolve("inventory.dat")) && Files.exists(root.resolve("display.json")),
                    "inventory and display were written before the history position");
            check(contains(b.history, "relocation tail"), "B loads the snapshot the relocation saved");
            check(a.conversation.isLifecycleClosed() && a.history.closeResult() == SaveResult.SKIPPED
                            && a.terminalCleanups.get() == 1 && run.stops == 1 && run.removals == 1
                            && run.completions == 1,
                    "A is stopped, retired by the non-persisting close and removed once");
            check(b.playerLines.isEmpty() && a.playerLines.isEmpty(), "a SAVED relocation sends no report");
            b.history.addUserMessage("b-entry", null);
            check(b.data.saveHistoryNowChecked() == SaveResult.SAVED, "B saves on the shared path");
            byte[] bBytes = Files.readAllBytes(path);
            a.history.addAssistantMessage("stale A entry", null);
            a.data.saveHistoryNow();
            check(a.data.flushHistoryForLifecycle("controller_unregistered") == SaveResult.SKIPPED
                            && Arrays.equals(bBytes, Files.readAllBytes(path)),
                    "no stale A save after success");
            check(!a.admitsNextTurn("to retired A") && b.admitsNextTurn("to B"), "B, not A, admits the next message");
        } finally {
            deleteTree(root);
        }
    }

    /** Success with a refused history save: B gets exactly one report, A none. */
    private static void relocationSuccessReportsRefusalToReplacement() throws Exception {
        Path root = Files.createTempDirectory("player2npc-relocation-refused-");
        try {
            Path doubtPath = root.resolve("doubt.jsonl");
            writeReceiptDoubtFile(doubtPath);
            Body a = new Body(doubtPath);
            a.history.addUserMessage("unsaved doubt tail", null);
            RelocationRun run = new RelocationRun(a, root.resolve("inventory.dat"), RelocationFault.NONE);
            Body b = run.relocate();
            check(b != null && b.playerLines.size() == 1 && b.modelNotes.size() == 1 && a.playerLines.isEmpty(),
                    "the DURABILITY_DISABLED result is reported once to B after a successful relocation");
            check(!contains(b.history, "unsaved doubt tail"), "B loads only what is on disk");
        } finally {
            deleteTree(root);
        }
    }

    /** A display failure before the history position: the fallback makes the one history attempt; no retry. */
    private static void relocationEarlyExitStillSavesHistoryOnce() throws Exception {
        Path root = Files.createTempDirectory("player2npc-relocation-early-");
        try {
            Path path = root.resolve("conversation.jsonl");
            Body a = new Body(path);
            a.history.addUserMessage("tail before display failure", null);
            RelocationRun run = new RelocationRun(a, root.resolve("inventory.dat"), RelocationFault.DISPLAY_THROWS);
            Body b = run.relocate();
            check(b != null && !run.stateSaved, "the relocation continues with an unsaved state result");
            check(contains(b.history, "tail before display failure"), "the fallback history attempt saved A's tail");
        } finally {
            deleteTree(root);
        }
    }

    /** Lineage, spawn and rejected-B failures: fence released before the report, A open and admitting, note sent. */
    private static void relocationFailuresKeepOldOpen() throws Exception {
        for (RelocationFault fault : new RelocationFault[] {
                RelocationFault.LINEAGE, RelocationFault.SPAWN_BEFORE_B, RelocationFault.REJECTED}) {
            Path root = Files.createTempDirectory("player2npc-relocation-failure-");
            try {
                Path path = root.resolve("conversation.jsonl");
                Body a = new Body(path);
                a.history.addUserMessage("tail before " + fault, null);
                int notesBefore = ConversationLifecycleSelfTest.fixtureDeferredInfoCount(a.conversation);
                RelocationRun run = new RelocationRun(a, root.resolve("inventory.dat"), fault);
                check(run.relocate() == null, fault + ": a failed relocation returns null");
                check(run.fenceReleasedBeforePlayerReport && !a.conversation.isRelocationFenced()
                                && run.playerReports == 1,
                        fault + ": the fence is released before the player report");
                check(run.oldNotes == 1
                                && ConversationLifecycleSelfTest.fixtureDeferredInfoCount(a.conversation) == notesBefore + 1,
                        fault + ": A's model note is delivered");
                check(a.playerLines.isEmpty(), fault + ": a SAVED history sends no history report");
                check(!a.conversation.isLifecycleClosed() && a.terminalCleanups.get() == 0 && run.stops == 0
                                && run.removals == 0,
                        fault + ": A is neither closed nor removed");
                check(a.admitsNextTurn("next after " + fault), fault + ": A admits the next player message");
                a.history.addUserMessage("entry after " + fault, null);
                check(a.data.saveHistoryNowChecked() == SaveResult.SAVED
                                && contains(new ConversationHistory("system", path), "entry after " + fault),
                        fault + ": A's next admitted entry reaches disk");
            } finally {
                deleteTree(root);
            }
        }
    }

    /**
     * A fault after B's construction: A stays open and admits messages, but B took the path's write authority, so A's
     * later saves are refused (the accepted same-path limitation; reopening A does not restore its authority).
     */
    private static void relocationFaultAfterReplacementKeepsLimitation() throws Exception {
        Path root = Files.createTempDirectory("player2npc-relocation-after-b-");
        try {
            Path path = root.resolve("conversation.jsonl");
            Body a = new Body(path);
            a.history.addUserMessage("tail before B", null);
            RelocationRun run = new RelocationRun(a, root.resolve("inventory.dat"), RelocationFault.AFTER_B_CONSTRUCTED);
            check(run.relocate() == null && run.replacement != null, "the fault came after B's construction");
            check(!a.conversation.isLifecycleClosed() && !a.conversation.isRelocationFenced()
                            && run.fenceReleasedBeforePlayerReport && a.admitsNextTurn("next after late fault"),
                    "A stays open with its fence released");
            byte[] bytes = Files.readAllBytes(path);
            a.history.addUserMessage("A entry without authority", null);
            check(a.data.saveHistoryNowChecked() == SaveResult.STALE_AUTHORITY
                            && Arrays.equals(bytes, Files.readAllBytes(path)),
                    "accepted limitation: B holds the path authority, so A's later save is refused");
        } finally {
            deleteTree(root);
        }
    }

    /** The player report throws: the model note and the history report to A still run, then the fault surfaces. */
    private static void relocationPlayerReportFailureStillNotesModel() throws Exception {
        Path root = Files.createTempDirectory("player2npc-relocation-report-");
        try {
            Path doubtPath = root.resolve("doubt.jsonl");
            writeReceiptDoubtFile(doubtPath);
            Body a = new Body(doubtPath);
            RelocationRun run = new RelocationRun(a, root.resolve("inventory.dat"), RelocationFault.REJECTED);
            run.playerReportThrows = true;
            boolean thrown = false;
            try {
                run.relocate();
            } catch (IllegalStateException expected) {
                thrown = true;
            }
            check(thrown, "the player report failure surfaces");
            check(run.oldNotes == 1 && a.playerLines.size() == 1 && a.modelNotes.size() == 1,
                    "A still gets its relocation note and the DURABILITY_DISABLED history report");
            check(!a.conversation.isRelocationFenced() && !a.conversation.isLifecycleClosed()
                            && a.admitsNextTurn("after report failure"),
                    "A stays open and admits the next message");
        } finally {
            deleteTree(root);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Rebind (the full serialized rebind, target-wins and every-result cases run in PlayerEngine's
    // ConversationLifecycleSelfTest, where the package-private rebind seam lives)
    // ---------------------------------------------------------------------------------------------------------------

    /** Owner rebind: one checked, non-closing save; every result continues. */
    private static void rebindSavesOnceAndContinues() throws Exception {
        Path root = Files.createTempDirectory("player2npc-history-rebind-");
        try {
            ConversationHistory healthy = new ConversationHistory("system", root.resolve("old.jsonl"));
            healthy.addUserMessage("old scope tail", null);
            check(AIPersistantData.rebindSaveOldHistory(healthy) == SaveResult.SAVED && !healthy.isClosed(),
                    "a healthy rebind save must report SAVED and keep the history open");
            check(AIPersistantData.rebindSaveOldHistory(new ConversationHistory("system")) == SaveResult.NO_FILE,
                    "a null-path fallback has no disk tail to carry");
            Path doubtPath = root.resolve("doubt.jsonl");
            writeReceiptDoubtFile(doubtPath);
            byte[] doubtBytes = Files.readAllBytes(doubtPath);
            check(AIPersistantData.rebindSaveOldHistory(new ConversationHistory("system", doubtPath))
                            == SaveResult.DURABILITY_DISABLED && Arrays.equals(doubtBytes, Files.readAllBytes(doubtPath)),
                    "receipt doubt must refuse without metadata repair");
            Path parentIsFile = root.resolve("not-a-directory");
            Files.writeString(parentIsFile, "x", StandardCharsets.UTF_8);
            check(AIPersistantData.rebindSaveOldHistory(new ConversationHistory("system", parentIsFile.resolve("c.jsonl")))
                    == SaveResult.WRITE_FAILED, "a failed rebind save reports WRITE_FAILED and continues");
        } finally {
            deleteTree(root);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------------------------

    private static boolean contains(ConversationHistory history, String text) {
        return history.getListJSON().stream().anyMatch(row -> row.has("content")
                && row.get("content").getAsString().contains(text));
    }

    private static void writeReceiptDoubtFile(Path file) throws Exception {
        Files.writeString(file,
                "{\"_playerengine_internal\":{\"v\":1}}\n{\"_playerengine_internal\":{\"v\":1}}\n"
                        + "{\"role\":\"system\",\"content\":\"system\"}\n{\"role\":\"user\",\"content\":\"doubt-seed\"}\n",
                StandardCharsets.UTF_8);
    }

    private static void deleteTree(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
