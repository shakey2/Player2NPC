package com.goodbird.player2npc.companion.onboarding;

import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.check;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.equal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/** Page 1 of the setup guide with {@code checkedBy=server}: no server and no network, both threads by hand. */
public final class OnboardingServerConnectionSelfTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final String LINK = "https://player2.game/link";

    private OnboardingServerConnectionSelfTest() {
    }

    /**
     * The sessions on a server whose two threads run only when told to. The sign-in behaves as
     * {@code AuthenticationManager#authenticate}: a second call joins the one that runs, and gets its link only if it
     * is there by then.
     */
    private static final class Game implements OnboardingService.Port, AutoCloseable {
        final OnboardingTestSupport.Server files = new OnboardingTestSupport.Server();
        final OnboardingService.Sessions sessions = new OnboardingService.Sessions(this,
                new OnboardingStorage((file, bytes) -> { }));
        final Deque<Runnable> offThread = new ArrayDeque<>();
        final Deque<Runnable> onServer = new ArrayDeque<>();
        /** What the player's client got outside an answer: the state, and the link if there is one. */
        final List<String> sent = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        final Map<UUID, CompletableFuture<String>> signIns = new HashMap<>();
        final Map<UUID, String> links = new HashMap<>();
        final Map<UUID, List<Consumer<String>>> waiting = new HashMap<>();
        String checkedBy = OnboardingFields.CHECKED_BY_SERVER;
        /** true, false, or null for a check that throws. */
        Boolean connected = false;
        boolean refuses;
        boolean offServerThread;
        int checks;
        int signInsStarted;

        Game() throws Exception {
            join(A);
            sent.clear();
        }

        void join(UUID player) {
            sessions.join(player, files.file(player));
        }

        String ask(UUID player) {
            return sessions.applyUpdate(player, OnboardingFields.CHECK, "").reasonCode();
        }

        String press(UUID player) {
            return sessions.applyUpdate(player, OnboardingFields.AUTHORIZE, "").reasonCode();
        }

        String state(UUID player) {
            Map<String, String> fields = new HashMap<>();
            sessions.appendFields(player, fields);
            return fields.get(OnboardingFields.CONNECTION_STATE);
        }

        void runCheck() {
            offServerThread = true;
            offThread.remove().run();
            offServerThread = false;
        }

        void runServer() {
            while (!onServer.isEmpty()) {
                onServer.remove().run();
            }
        }

        /** One whole check with the given result. */
        void checked(UUID player, Boolean result) {
            connected = result;
            equal("ok", ask(player), "the check is accepted");
            runCheck();
            runServer();
        }

        void linkArrives(UUID player) {
            links.put(player, LINK);
            waiting.getOrDefault(player, List.of()).forEach(press -> press.accept(LINK));
            waiting.remove(player);
        }

        void signInEnds(UUID player, boolean success) {
            CompletableFuture<String> signIn = signIns.remove(player);
            links.remove(player);
            if (success) {
                signIn.complete("token");
            } else {
                signIn.completeExceptionally(new IllegalStateException("refused"));
            }
            runServer();
        }

        List<String> take() {
            List<String> taken = List.copyOf(sent);
            sent.clear();
            return taken;
        }

        @Override public OnboardingServerConnection.Port connection(UUID player) {
            return new OnboardingServerConnection.Port() {
                @Override public Callable<Boolean> connectionCheck() {
                    check(!offServerThread, "the check is prepared on the server thread");
                    return () -> {
                        check(offServerThread, "the check runs off the server thread");
                        checks++;
                        if (connected == null) {
                            throw new IllegalStateException("no answer");
                        }
                        return connected;
                    };
                }

                @Override public CompletableFuture<?> authenticate(Consumer<String> onLink) {
                    CompletableFuture<String> running = signIns.get(player);
                    if (running == null) {
                        signInsStarted++;
                        waiting.computeIfAbsent(player, ignored -> new ArrayList<>()).add(onLink);
                        running = new CompletableFuture<>();
                        signIns.put(player, running);
                    } else if (links.containsKey(player)) {
                        onLink.accept(links.get(player));
                    }
                    return running;
                }

                @Override public void runOffThread(Runnable task) {
                    if (refuses) {
                        throw new RejectedExecutionException("shut down");
                    }
                    offThread.add(task);
                }

                @Override public void runOnServer(Runnable task) { onServer.add(task); }

                @Override public void sendSnapshot(Map<String, String> answerFields) {
                    check(!offServerThread, "snapshots are sent on the server thread");
                    sent.add(name(player) + " " + state(player)
                            + (answerFields.isEmpty() ? "" : " " + answerFields.get(OnboardingFields.SIGN_IN_LINK)));
                }

                @Override public void warn(String message, Throwable cause) { warnings.add(message); }
            };
        }

        @Override public String checkedBy(UUID player) { return checkedBy; }
        @Override public void sendSnapshot(UUID player) { sent.add(name(player) + " joined"); }
        @Override public void setHeld(UUID player, boolean held) { }
        @Override public boolean autonomousModeOn(UUID player) { return false; }
        @Override public void sendLine(UUID player, OnboardingService.ChatLine line) { }
        @Override public void startProtection(UUID player) { }
        @Override public void endProtection(UUID player, OnboardingService.ProtectionEnd reason) { }
        @Override public void warn(String message, Throwable cause) { warnings.add(message); }
        @Override public void close() throws Exception { files.close(); }

        private static String name(UUID player) {
            return player.equals(A) ? "A" : "B";
        }
    }

    private interface GameCase {
        void run(Game game) throws Exception;
    }

    private static final OnboardingTestSupport.Cases CASES =
            new OnboardingTestSupport.Cases("onboardingServerConnectionSelfTest");

    private static void run(String title, GameCase body) {
        CASES.run(title, () -> {
            try (Game game = new Game()) {
                body.run(game);
            }
        });
    }

    public static void main(String[] args) {
        run("one check at a time, off the server thread", game -> {
            equal("checking", game.state(A), "before the first check");
            check(game.offThread.isEmpty(), "a snapshot starts no check");
            equal("ok", game.ask(A), "ask");
            equal("ok", game.ask(A), "ask again");
            equal(1, game.offThread.size(), "checks started");
            equal(0, game.checks, "nothing ran on the server thread");
            game.runCheck();
            equal("checking", game.state(A), "the result waits for the server thread");
            game.runServer();
            equal(List.of("A not_connected"), game.take(), "sent");
            game.ask(A);
            equal(1, game.offThread.size(), "a new check after the last one");
        });
        run("a state is sent only when it is new", game -> {
            game.checked(A, false);
            game.checked(A, false);
            equal(List.of("A not_connected"), game.take(), "sent");
            game.checked(A, true);
            game.checked(A, true);
            equal(List.of("A connected"), game.take(), "sent");
            game.checked(A, false);
            equal(List.of("A not_connected"), game.take(), "sent after the sign-in is gone");
        });
        run("each player for themselves", game -> {
            game.join(B);
            game.take();
            game.ask(A);
            game.ask(B);
            equal(2, game.offThread.size(), "one check each");
            game.connected = true;
            game.runCheck();
            game.runServer();
            equal(List.of("A connected"), game.take(), "sent to A alone");
            equal("checking", game.state(B), "B still waits");
        });
        run("a result after quit is dropped", game -> {
            game.connected = true;
            game.ask(A);
            game.sessions.quit(A);
            game.runCheck();
            game.runServer();
            equal(List.of(), game.take(), "sent");
        });
        run("a result after a rejoin is dropped, and there is still one check", game -> {
            game.connected = true;
            game.ask(A);
            game.sessions.quit(A);
            game.join(A);
            game.take();
            equal("ok", game.ask(A), "ask in the new session");
            equal(1, game.offThread.size(), "the old check still runs, so no second one");
            game.runCheck();
            game.runServer();
            equal(List.of(), game.take(), "sent");
            equal("checking", game.state(A), "the new session knows nothing yet");
            game.checked(A, true);
            equal(List.of("A connected"), game.take(), "the new session's own check");
        });
        run("a result after server stop is dropped", game -> {
            game.connected = true;
            game.ask(A);
            game.press(A);
            game.sessions.clear();
            game.runCheck();
            game.linkArrives(A);
            game.signInEnds(A, true);
            equal(List.of(), game.take(), "sent");
        });
        run("a thrown check", game -> {
            game.checked(A, null);
            equal(List.of("A check_failed"), game.take(), "sent");
            game.checked(A, null);
            equal(List.of(), game.take(), "sent again");
            equal(1, game.warnings.size(), "one warning per session");
            game.checked(A, false);
            equal(List.of("A not_connected"), game.take(), "the next check counts");
        });
        run("a refused executor", game -> {
            game.refuses = true;
            equal("ok", game.ask(A), "ask");
            equal("check_failed", game.state(A), "the answer says so");
            game.refuses = false;
            game.checked(A, true);
            equal("connected", game.state(A), "not stuck");
        });
        run("two presses get the same link and one sign-in", game -> {
            equal("ok", game.press(A), "press");
            equal("signing_in", game.state(A), "the answer says so");
            game.linkArrives(A);
            game.runServer();
            game.press(A);
            game.runServer();
            equal(List.of("A signing_in " + LINK, "A signing_in " + LINK), game.take(), "links");
            equal(1, game.signInsStarted, "sign-ins");
            game.signInEnds(A, true);
            equal(List.of("A connected"), game.take(), "sent once at the end");
        });
        run("a press before the link exists", game -> {
            game.press(A);
            game.press(A);
            equal(List.of(), game.take(), "no link yet");
            game.linkArrives(A);
            game.runServer();
            equal(List.of("A signing_in " + LINK), game.take(), "the first press gets it");
            game.press(A);
            game.runServer();
            equal(List.of("A signing_in " + LINK), game.take(), "and so does the next press");
        });
        run("a failed sign-in, then a new one", game -> {
            game.checked(A, false);
            game.press(A);
            game.take();
            game.signInEnds(A, false);
            equal(List.of("A sign_in_failed"), game.take(), "sent");
            game.checked(A, false);
            equal("sign_in_failed", game.state(A), "until the next press");
            game.press(A);
            equal("signing_in", game.state(A), "after the next press");
            equal(2, game.signInsStarted, "sign-ins");
            game.signInEnds(A, true);
            equal("connected", game.state(A), "the new one counts");
        });
        run("the app is opened while a sign-in runs", game -> {
            game.press(A);
            game.checked(A, true);
            equal(List.of("A connected"), game.take(), "the check wins");
            game.linkArrives(A);
            game.signInEnds(A, false);
            equal(List.of(), game.take(), "neither the late link nor the failure is sent");
            equal("connected", game.state(A), "still connected");
        });
        run("a check from before the sign-in doesn't undo it", game -> {
            game.press(A);
            game.connected = false;
            game.ask(A);
            game.runCheck();
            Runnable late = game.onServer.remove();
            game.signInEnds(A, true);
            late.run();
            equal("connected", game.state(A), "state");
        });
        run("refused when the guide isn't on page 1, not due, or checked by the client", game -> {
            game.sessions.applyUpdate(A, OnboardingFields.PAGE, "2");
            refused(game, "page 2");
            game.sessions.applyUpdate(A, OnboardingFields.PAGE, "1");
            game.checkedBy = OnboardingFields.CHECKED_BY_CLIENT;
            refused(game, "checked by the client");
            equal(null, game.state(A), "no connectionState with checkedBy=client");
            game.checkedBy = OnboardingFields.CHECKED_BY_SERVER;
            game.sessions.quit(A);
            refused(game, "no session");
            game.files.stored(A, 1, true, true);
            game.join(A);
            refused(game, "finished");
            game.sessions.quit(A);
            game.files.stored(A, 1, false, true);
            game.join(A);
            equal("ok", game.ask(A), "the same check on page 1");
            equal("ok", game.press(A), "the same press on page 1");
        });
        CASES.finish();
    }

    private static void refused(Game game, String when) {
        equal("invalid_value", game.ask(A), "check, " + when);
        equal("invalid_value", game.press(A), "authorize, " + when);
        check(game.offThread.isEmpty() && game.signInsStarted == 0, "nothing was started, " + when);
    }
}
