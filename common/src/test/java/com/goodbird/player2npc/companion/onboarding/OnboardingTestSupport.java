package com.goodbird.player2npc.companion.onboarding;

import com.goodbird.player2npc.companion.OwnerCharacterStoragePaths;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.player2.playerengine.agentic.elliegps.EllieGPSMigrationAtomicFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** What the setup guide's server self-tests share: named cases, and one server with a fake port and real files. */
final class OnboardingTestSupport {
    interface Case {
        void run() throws Exception;
    }

    /** Runs every case, so that one run shows every failure. */
    static final class Cases {
        private final String name;
        private final List<Throwable> failures = new ArrayList<>();
        private int count;

        Cases(String name) {
            this.name = name;
        }

        void run(String title, Case body) {
            count++;
            try {
                body.run();
            } catch (Exception | AssertionError failure) {
                failures.add(new AssertionError(title + ": " + failure, failure));
            }
        }

        void finish() {
            if (!failures.isEmpty()) {
                AssertionError error = new AssertionError(name + ": " + failures.size() + " of " + count
                        + " cases failed; first: " + failures.get(0).getMessage());
                failures.forEach(error::addSuppressed);
                throw error;
            }
            System.out.println(name + ": " + count + " cases passed");
        }
    }

    /** One running server. {@link #events} holds everything that left the session logic, in order. */
    static final class Server implements OnboardingService.Port, AutoCloseable {
        final Path root;
        final List<String> events = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        final OnboardingService.Sessions sessions;
        boolean saveFails;
        boolean snapshotFails;
        boolean autonomous;
        Error releaseFailure;
        Error autonomousFailure;
        Error lineFailure;
        Error warningFailure;
        String checkedBy = OnboardingFields.CHECKED_BY_CLIENT;

        Server() throws IOException {
            root = Files.createTempDirectory("onboarding");
            sessions = new OnboardingService.Sessions(this, new OnboardingStorage((file, bytes) -> {
                if (saveFails) {
                    events.add("save failed");
                    throw new IOException("disk full");
                }
                EllieGPSMigrationAtomicFiles.writeAtomically(file, bytes);
                events.add("saved");
            }));
        }

        Path file(UUID player) {
            return OwnerCharacterStoragePaths.onboardingFile(root, player);
        }

        void write(UUID player, String text) throws IOException {
            Files.createDirectories(file(player).getParent());
            Files.writeString(file(player), text);
        }

        void stored(UUID player, int page, boolean finished, boolean protectionUsed) throws IOException {
            write(player, text(page, finished, protectionUsed));
        }

        String read(UUID player) throws IOException {
            return Files.readString(file(player));
        }

        void join(UUID player) {
            sessions.join(player, file(player));
        }

        void rejoin(UUID player) {
            sessions.quit(player);
            join(player);
        }

        void ticks(int count) {
            for (int i = 0; i < count; i++) {
                sessions.tick();
            }
        }

        GuiActionResult send(UUID player, String action, Object text) {
            return sessions.applyUpdate(player, action, String.valueOf(text));
        }

        void ok(UUID player, String action, Object text) {
            equal("ok", send(player, action, text).reasonCode(), action + " " + text);
        }

        void opened(UUID player) {
            ok(player, OnboardingFields.OPENED, 1);
        }

        void page(UUID player, int... pages) {
            for (int page : pages) {
                ok(player, OnboardingFields.PAGE, page);
            }
        }

        void closed(UUID player) {
            ok(player, OnboardingFields.CLOSED, 1);
        }

        Map<String, String> fields(UUID player) {
            Map<String, String> fields = new LinkedHashMap<>();
            sessions.appendFields(player, fields);
            return fields;
        }

        /** {@code due}, {@code page} and {@code pageSaved} as the player's client gets them. */
        void shows(UUID player, boolean due, int page, boolean saved) {
            Map<String, String> fields = fields(player);
            equal(due + " " + page + " " + saved, fields.get(OnboardingFields.DUE) + " "
                    + fields.get(OnboardingFields.PAGE) + " " + fields.get(OnboardingFields.PAGE_SAVED),
                    "due, page, pageSaved");
        }

        /** One player's events that start with {@code kind}, in order and without the UUID. */
        List<String> of(UUID player, String kind) {
            return events.stream().filter(event -> event.startsWith(kind) && event.endsWith(" " + player))
                    .map(event -> event.substring(0, event.length() - 37)).toList();
        }

        @Override public String checkedBy(UUID player) { return checkedBy; }

        @Override public void sendSnapshot(UUID player) {
            if (snapshotFails) {
                throw new IllegalStateException("no channel");
            }
            events.add("snapshot " + fields(player).get(OnboardingFields.DUE) + " " + player);
        }

        @Override public void setHeld(UUID player, boolean held) {
            events.add("held " + held + " " + player);
            if (!held && releaseFailure != null) throw releaseFailure;
        }

        @Override public boolean autonomousModeOn(UUID player) {
            if (autonomousFailure != null) throw autonomousFailure;
            return autonomous;
        }

        @Override public void sendLine(UUID player, OnboardingService.ChatLine line) {
            if (lineFailure != null) throw lineFailure;
            events.add("line " + line + " " + player);
        }

        @Override public void startProtection(UUID player) { events.add("start " + player); }

        @Override public void endProtection(UUID player, OnboardingService.ProtectionEnd reason) {
            events.add("end " + reason + " " + player);
        }

        @Override public OnboardingServerConnection.Port connection(UUID player) {
            return new OnboardingServerConnection.Port() {
                @Override public Callable<Boolean> connectionCheck() { return () -> true; }

                @Override public CompletableFuture<?> authenticate(Consumer<String> onLink) {
                    events.add("sign-in " + player);
                    return new CompletableFuture<>();
                }

                @Override public void runOffThread(Runnable task) {
                    events.add("check " + player);
                    task.run();
                }

                @Override public void runOnServer(Runnable task) { task.run(); }

                @Override public void sendSnapshot(Map<String, String> answerFields) { }

                @Override public void warn(String message, Throwable cause) { warnings.add(message); }
            };
        }

        @Override public void warn(String message, Throwable cause) {
            if (warningFailure != null) throw warningFailure;
            warnings.add(message);
        }

        @Override public void close() throws IOException { delete(root); }
    }

    private OnboardingTestSupport() {
    }

    static String text(int page, boolean finished, boolean protectionUsed) {
        String name = List.of("connect", "routing", "companions", "data", "limits", "help").get(page - 1);
        return "{\"schemaVersion\":1,\"page\":" + page + ",\"pageName\":\"" + name + "\",\"finished\":" + finished
                + ",\"protectionUsed\":" + protectionUsed + "}";
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static void delete(Path folder) throws IOException {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
