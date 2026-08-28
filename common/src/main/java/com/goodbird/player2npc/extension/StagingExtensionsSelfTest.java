package com.goodbird.player2npc.extension;

import com.goodbird.player2npc.companion.gui.CompanionActionRegistry;
import com.goodbird.player2npc.companion.gui.GuiActionResult;

/**
 * Checks the public extension stubs: the staging entry exists exactly in staging builds, the public build starts
 * nothing, and the companion action registry answers nothing for actions no build part registered.
 */
public final class StagingExtensionsSelfTest {
    private StagingExtensionsSelfTest() {
    }

    public static void main(String[] args) {
        boolean expectStaging = Boolean.getBoolean("stagingExtensionsSelfTest.expectStaging");
        check(StagingExtensions.present() == expectStaging,
                expectStaging ? "staging build must carry the staging entry" : "public build must not carry a staging entry");
        if (!expectStaging) {
            // Public build: both starts find nothing and return quietly, twice.
            StagingExtensions.initialize();
            StagingExtensions.initialize();
            StagingExtensions.initializeClient();
            StagingExtensions.initializeClient();
        }

        String action = "SELF_TEST_ACTION";
        check(CompanionActionRegistry.find(action) == null, "an unregistered companion action has no handler");
        check(CompanionActionRegistry.find(null) == null, "a missing action has no handler");
        CompanionActionRegistry.Handler handler = (server, player, request) -> GuiActionResult.ok(request.text());
        CompanionActionRegistry.register(action, handler);
        check(CompanionActionRegistry.find(action) == handler, "a registered companion action finds its handler");
        boolean duplicateRejected = false;
        try {
            CompanionActionRegistry.register(action, handler);
        } catch (IllegalStateException expected) {
            duplicateRejected = true;
        }
        check(duplicateRejected, "a companion action can be registered once");
        CompanionActionRegistry.Request request = new CompanionActionRegistry.Request(3, null, null, null);
        check(request.text().isEmpty() && request.correlationCharacterId().isEmpty() && request.correlationId() == null,
                "a request without correlation carries empty values");
        System.out.println("StagingExtensionsSelfTest passed (staging entry " + (expectStaging ? "present" : "absent") + ")");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
