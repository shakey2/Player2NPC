package com.goodbird.player2npc.extension;

/**
 * Starts the staging-only part of the mod when the build has one. Staging builds compile the {@code staging-only/}
 * folder in, which holds the two entry classes named below; the public build has no such classes, so both methods do
 * nothing there. Nothing else in the public code knows what the staging part does.
 */
public final class StagingExtensions {
    static final String COMMON_ENTRY = "com.goodbird.player2npc.staging.Player2NpcStaging";
    static final String CLIENT_ENTRY = "com.goodbird.player2npc.staging.Player2NpcStagingClient";
    private static boolean commonStarted;
    private static boolean clientStarted;

    private StagingExtensions() {
    }

    /** Idempotent. Called from the common start, before the mod's own lifecycle listeners register. */
    public static synchronized void initialize() {
        if (commonStarted) {
            return;
        }
        commonStarted = true;
        start(COMMON_ENTRY, "initialize");
    }

    /** Idempotent. Called from the client start, after the mod's own client receivers register. */
    public static synchronized void initializeClient() {
        if (clientStarted) {
            return;
        }
        clientStarted = true;
        start(CLIENT_ENTRY, "initializeClient");
    }

    /** True when this build carries the staging part (used by the self-test). */
    static boolean present() {
        return entry(COMMON_ENTRY) != null;
    }

    private static void start(String className, String method) {
        Class<?> entry = entry(className);
        if (entry == null) {
            return; // public build: nothing to start
        }
        try {
            entry.getMethod(method).invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("The staging part of Player2NPC failed to start", e);
        }
    }

    private static Class<?> entry(String className) {
        try {
            return Class.forName(className, false, StagingExtensions.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return null;
        }
    }
}
