package com.goodbird.player2npc.companion.onboarding;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Page 1 of the setup guide when the server makes the player's requests: the connection check and the sign-in of one
 * session (one join of one player). Everything runs on the server thread, except the check itself.
 */
final class OnboardingServerConnection {
    interface Port {
        /** Called on the server thread. The returned check runs off it and may block. */
        Callable<Boolean> connectionCheck();

        /** Starts this player's sign-in or joins the one that runs. {@code onLink} may be called on any thread. */
        CompletableFuture<?> authenticate(Consumer<String> onLink);

        void runOffThread(Runnable task);

        void runOnServer(Runnable task);

        /** Sends this player a snapshot with {@code answerFields} added. */
        void sendSnapshot(Map<String, String> answerFields);

        void warn(String message, Throwable cause);
    }

    private enum SignIn { NONE, RUNNING, FAILED }

    private final Port port;
    /** Shared by all sessions of the player: a check from before a rejoin can still be running. */
    private final AtomicBoolean checkRunning;
    /** Read off the server thread too: a stopped server runs handed-over tasks on the caller's thread. */
    private volatile boolean closed;
    private String lastCheck = OnboardingFields.CONNECTION_CHECKING;
    private SignIn signIn = SignIn.NONE;
    private CompletableFuture<?> runningSignIn;
    private int completedSignIns;
    private boolean failureLogged;

    OnboardingServerConnection(Port port, AtomicBoolean checkRunning) {
        this.port = port;
        this.checkRunning = checkRunning;
    }

    /** The {@code onboarding.connectionState} value. */
    String state() {
        if (OnboardingFields.CONNECTION_CONNECTED.equals(lastCheck)) {
            return lastCheck;
        }
        return switch (signIn) {
            case RUNNING -> OnboardingFields.CONNECTION_SIGNING_IN;
            case FAILED -> OnboardingFields.CONNECTION_SIGN_IN_FAILED;
            case NONE -> lastCheck;
        };
    }

    /** Starts a check unless one runs. The caller's answer carries the last known state. */
    void check() {
        if (closed || !checkRunning.compareAndSet(false, true)) {
            return;
        }
        int signInsBefore = completedSignIns;
        try {
            Callable<Boolean> check = port.connectionCheck();
            port.runOffThread(() -> {
                boolean connected = false;
                Throwable failure = null;
                try {
                    connected = check.call();
                } catch (Throwable thrown) {
                    failure = thrown;
                } finally {
                    checkRunning.set(false);
                }
                boolean result = connected;
                Throwable cause = failure;
                onServer(() -> checkEnded(result, cause, signInsBefore));
            });
        } catch (RuntimeException refused) {
            checkRunning.set(false);
            checkFailed(refused);
        }
    }

    /** One press of Authorize mod. Each press gets the link once, if the sign-in has one by then. */
    void authorize() {
        if (closed) {
            return;
        }
        signIn = SignIn.RUNNING;
        CompletableFuture<?> future;
        try {
            future = port.authenticate(link -> onServer(() -> sendLink(link)));
        } catch (RuntimeException refused) {
            runningSignIn = null;
            signIn = SignIn.FAILED;
            return;
        }
        if (future != runningSignIn) {
            runningSignIn = future;
            future.whenComplete((token, error) -> onServer(() -> signInEnded(future, error == null)));
        }
    }

    /** The session ended. Nothing that is still running reaches the player any more. */
    void close() {
        closed = true;
    }

    private void checkEnded(boolean connected, Throwable failure, int signInsBefore) {
        String before = state();
        if (failure != null) {
            checkFailed(failure);
        } else if (connected) {
            connected();
        } else if (completedSignIns == signInsBefore) {
            // Otherwise a sign-in succeeded while this check ran, and its answer is out of date.
            lastCheck = OnboardingFields.CONNECTION_NOT_CONNECTED;
        }
        sendIfNew(before);
    }

    private void checkFailed(Throwable failure) {
        if (!OnboardingFields.CONNECTION_CONNECTED.equals(lastCheck)) {
            lastCheck = OnboardingFields.CONNECTION_CHECK_FAILED;
        }
        if (!failureLogged) {
            failureLogged = true;
            port.warn("Setup guide: a Player2 connection check failed", failure);
        }
    }

    private void signInEnded(CompletableFuture<?> ended, boolean success) {
        if (ended != runningSignIn) {
            return;
        }
        String before = state();
        if (success) {
            completedSignIns++;
            connected();
        } else {
            // The engine has logged why. The guide only says that it didn't work.
            runningSignIn = null;
            signIn = SignIn.FAILED;
        }
        sendIfNew(before);
    }

    /** The first success wins, whichever check or sign-in it came from. */
    private void connected() {
        lastCheck = OnboardingFields.CONNECTION_CONNECTED;
        signIn = SignIn.NONE;
        runningSignIn = null;
    }

    private void sendLink(String link) {
        if (link != null && !link.isBlank() && !OnboardingFields.CONNECTION_CONNECTED.equals(state())) {
            send(Map.of(OnboardingFields.SIGN_IN_LINK, link));
        }
    }

    private void sendIfNew(String before) {
        if (!before.equals(state())) {
            send(Map.of());
        }
    }

    private void send(Map<String, String> answerFields) {
        try {
            port.sendSnapshot(answerFields);
        } catch (RuntimeException failed) {
            port.warn("Setup guide: could not send the connection state", failed);
        }
    }

    private void onServer(Runnable task) {
        try {
            port.runOnServer(() -> {
                if (!closed) {
                    task.run();
                }
            });
        } catch (RuntimeException serverGone) {
            // Nobody is left to tell.
        }
    }
}
