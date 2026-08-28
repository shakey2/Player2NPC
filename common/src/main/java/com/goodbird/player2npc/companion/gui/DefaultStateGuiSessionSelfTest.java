package com.goodbird.player2npc.companion.gui;

import com.goodbird.player2npc.companion.DefaultStateBodyPolicySelfTest;
import com.goodbird.player2npc.network.GuiDefaultStatePacketSelfTest;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.CompanionDefaultExecutionStatus;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Deterministic checks for generation ordering and the bounded action-id cache. */
public final class DefaultStateGuiSessionSelfTest {
    private DefaultStateGuiSessionSelfTest() {
    }

    public static void main(String[] args) {
        generationIsMonotonicPerSession();
        duplicateActionIsIdempotentAndPayloadConflictFailsClosed();
        insertionOrderedCacheEvictsAtSixtyFour();
        packetTokensAreBoundedEnums();
        storedStatusHonorsBanAndConflictPrecedence();
        sharedCharacterIdGrammarAndContainment();
        DefaultStateBodyPolicySelfTest.runAll();
        GuiDefaultStatePacketSelfTest.runAll();
        System.out.println("DefaultStateServerProtocolSelfTest: all checks passed");
    }

    private static void generationIsMonotonicPerSession() {
        Player2NpcGuiStateService.GuiSessionState first =
                new Player2NpcGuiStateService.GuiSessionState();
        check(first.nextGeneration() == 1L, "first generation");
        check(first.nextGeneration() == 2L, "second generation");
        Player2NpcGuiStateService.GuiSessionState reconnected =
                new Player2NpcGuiStateService.GuiSessionState();
        check(reconnected.nextGeneration() == 1L, "new session resets ordering domain");
    }

    private static void duplicateActionIsIdempotentAndPayloadConflictFailsClosed() {
        Player2NpcGuiStateService.GuiSessionState session =
                new Player2NpcGuiStateService.GuiSessionState();
        UUID actionId = UUID.fromString("00000000-0000-0000-0000-000000000101");
        Player2NpcGuiStateService.DefaultStateActionRequest request = request(actionId, "HERO", 4L);
        Player2NpcGuiSnapshot.DefaultStateActionResult result = result(actionId, "HERO", 5L);
        session.remember(request, result);

        Player2NpcGuiStateService.CachedActionLookup duplicate = session.find(request);
        check(duplicate.kind() == Player2NpcGuiStateService.CachedActionKind.DUPLICATE,
                "same action payload is duplicate");
        check(duplicate.result().revision() == 5L, "duplicate reuses authoritative result");

        Player2NpcGuiStateService.CachedActionLookup conflict = session.find(
                request(actionId, "IDLE", 5L));
        check(conflict.kind() == Player2NpcGuiStateService.CachedActionKind.IDENTITY_CONFLICT,
                "same action id with different payload conflicts");
    }

    private static void insertionOrderedCacheEvictsAtSixtyFour() {
        Player2NpcGuiStateService.GuiSessionState session =
                new Player2NpcGuiStateService.GuiSessionState();
        Player2NpcGuiStateService.DefaultStateActionRequest first = null;
        Player2NpcGuiStateService.DefaultStateActionRequest second = null;
        for (int i = 0; i < GuiProtocol.RECENT_STATE_ACTION_LIMIT + 1; i++) {
            UUID actionId = new UUID(0L, i + 1L);
            Player2NpcGuiStateService.DefaultStateActionRequest request =
                    request(actionId, "IDLE", i);
            if (i == 0) first = request;
            if (i == 1) second = request;
            session.remember(request, result(actionId, "IDLE", i + 1L));
        }
        check(session.recentActionCount() == GuiProtocol.RECENT_STATE_ACTION_LIMIT,
                "cache is capped at 64");
        check(session.find(first).kind() == Player2NpcGuiStateService.CachedActionKind.MISS,
                "eldest insertion is evicted");
        check(session.find(second).kind() == Player2NpcGuiStateService.CachedActionKind.DUPLICATE,
                "next insertion remains cached");
    }

    private static void packetTokensAreBoundedEnums() {
        UUID actionId = UUID.fromString("00000000-0000-0000-0000-000000000202");
        Player2NpcGuiSnapshot.DefaultStateActionResult sanitized =
                new Player2NpcGuiSnapshot.DefaultStateActionResult(
                        actionId, false, "hero\nraw", 3L, "bad status", "stack trace", 7L);
        check("IDLE".equals(sanitized.desiredState()), "desired token fallback");
        check("UNKNOWN".equals(sanitized.observedExecutionStatus()), "status token fallback");
        check("REJECTED".equals(sanitized.reasonToken()), "reason token fallback");
        check(sanitized.atGeneration(9L).snapshotGeneration() == 9L,
                "result generation follows authoritative snapshot");
    }

    private static void storedStatusHonorsBanAndConflictPrecedence() {
        Player2NpcGuiStateService.StoredDefaultStateProjection offline =
                Player2NpcGuiStateService.projectStoredDefaultState(
                        false, false, CompanionDefaultExecutionStatus.UNLOADED, "");
        check(offline.executionStatus() == CompanionDefaultExecutionStatus.UNLOADED
                        && offline.actionAllowed(),
                "valid offline character remains editable");

        Player2NpcGuiStateService.StoredDefaultStateProjection banned =
                Player2NpcGuiStateService.projectStoredDefaultState(
                        false, true, CompanionDefaultExecutionStatus.UNLOADED, "");
        check(banned.executionStatus() == CompanionDefaultExecutionStatus.BANNED
                        && banned.actionAllowed(),
                "permadeath-retained character projects banned while remaining editable");

        Player2NpcGuiStateService.StoredDefaultStateProjection conflict =
                Player2NpcGuiStateService.projectStoredDefaultState(
                        true, true, CompanionDefaultExecutionStatus.UNLOADED, "");
        check(conflict.executionStatus() == CompanionDefaultExecutionStatus.IDENTITY_CONFLICT
                        && !conflict.actionAllowed()
                        && "IDENTITY_CONFLICT".equals(conflict.reasonToken()),
                "identity conflict overrides banned and disables mutation");

        Player2NpcGuiStateService.StoredDefaultStateProjection newerSchema =
                Player2NpcGuiStateService.projectStoredDefaultState(
                        false, true, CompanionDefaultExecutionStatus.UNLOADED, "NEWER_SCHEMA");
        check(newerSchema.executionStatus() == CompanionDefaultExecutionStatus.BANNED
                        && !newerSchema.actionAllowed(),
                "newer behavior schema remains non-editable even when banned");
    }

    private static void sharedCharacterIdGrammarAndContainment() {
        check(CompanionCharacterId.tryParse("safe-character").isPresent(), "safe id accepted");
        check(CompanionCharacterId.tryParse("../escape").isEmpty(), "traversal id rejected");
        check(CompanionCharacterId.tryParse("CON").isEmpty(), "device id rejected");
        Path ownerDirectory = null;
        try {
            ownerDirectory = Files.createTempDirectory("player2npc-state-id-");
            Path child = CompanionCharacterId.of("safe-character")
                    .resolveContainedChild(ownerDirectory, ownerDirectory);
            check(child.getParent().equals(ownerDirectory.toAbsolutePath().normalize()),
                    "resolved id remains one owner child");
        } catch (IOException failure) {
            throw new AssertionError("character-id containment self-test could not run", failure);
        } finally {
            if (ownerDirectory != null) {
                try {
                    Files.deleteIfExists(ownerDirectory);
                } catch (IOException failure) {
                    throw new AssertionError("character-id containment self-test cleanup failed", failure);
                }
            }
        }
    }

    private static Player2NpcGuiStateService.DefaultStateActionRequest request(
            UUID actionId, String desiredState, long expectedRevision) {
        return new Player2NpcGuiStateService.DefaultStateActionRequest(
                actionId, "character-safe", desiredState, expectedRevision);
    }

    private static Player2NpcGuiSnapshot.DefaultStateActionResult result(
            UUID actionId, String desiredState, long revision) {
        return new Player2NpcGuiSnapshot.DefaultStateActionResult(
                actionId, true, desiredState, revision, "UNLOADED", "OK", 0L);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Default-state GUI session self-test failed: " + message);
        }
    }
}
