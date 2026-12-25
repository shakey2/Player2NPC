package com.goodbird.player2npc.companion.onboarding;

import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.check;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.equal;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * The setup guide and the autonomous mode. This is the server's part: the hold on autonomy messages, its limit and the
 * two chat lines. The switch on page 3 adds its rows with its own {@code CASES.run} calls.
 */
public final class OnboardingAutonomySelfTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final List<String> SET = List.of("held true");
    private static final List<String> SET_AND_RELEASED = List.of("held true", "held false");
    private static final List<String> NONE = List.of();
    private static final List<String> EARLY_CLOSE = List.of("line EARLY_CLOSE");
    private static final List<String> NO_GUIDE = List.of("line NO_GUIDE");

    private static final OnboardingTestSupport.Cases CASES =
            new OnboardingTestSupport.Cases("onboardingAutonomySelfTest");

    private interface ServerCase {
        void run(OnboardingTestSupport.Server server) throws Exception;
    }

    private OnboardingAutonomySelfTest() {
    }

    public static void main(String[] args) throws Exception {
        com.goodbird.player2npc.client.gui.onboarding.OnboardingAutonomyPageSelfTest.runAll();
        hold();
        releaseFailures();
        warningBeforePage4();
        lines();
        order();
        CASES.finish();
    }

    /** Autonomous mode is on unless the case says otherwise. */
    private static void run(String title, ServerCase body) {
        CASES.run(title, () -> {
            try (OnboardingTestSupport.Server server = new OnboardingTestSupport.Server()) {
                server.autonomous = true;
                body.run(server);
            }
        });
    }

    private static void expect(OnboardingTestSupport.Server server, UUID player, List<String> holds,
                               List<String> lines) {
        equal(holds, server.of(player, "held"), "hold");
        equal(lines, server.of(player, "line"), "chat lines");
    }

    private static void releaseFailures() {
        for (String failure : List.of("settings", "chat", "diagnostic", "release")) {
            run("timeout survives failed " + failure, server -> {
                server.stored(A, 4, false, true);
                server.join(A);
                server.join(B);
                if (failure.equals("release")) {
                    server.releaseFailure = new AssertionError("companion callback unavailable");
                    server.autonomous = false;
                } else if (failure.equals("chat")) server.lineFailure = new AssertionError("chat unavailable");
                else server.autonomousFailure = new AssertionError("platform unavailable");
                if (failure.equals("diagnostic")) server.warningFailure = new AssertionError("logger unavailable");
                server.ticks(1_200);
                expect(server, A, SET_AND_RELEASED, NONE);
                expect(server, B, SET_AND_RELEASED, NONE);
                server.ticks(1);
                server.opened(A);
                server.closed(A);
                equal(List.of("held true", "held false", "held true", "held false"), server.of(A, "held"),
                        "a late opening can hold and release again after the failed warning");
            });
        }
    }

    private static void hold() {
        run("join without a record", server -> {
            server.join(A);
            expect(server, A, SET, NONE);
            check(server.events.indexOf("held true " + A) < server.events.indexOf("snapshot true " + A),
                    "held before the client is told");
        });
        for (int page = 1; page <= 6; page++) {
            int stored = page;
            run("join with stored page " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                expect(server, A, SET, NONE);
            });
        }
        run("join when finished", server -> {
            server.stored(A, 1, true, true);
            server.join(A);
            server.ticks(1_200);
            expect(server, A, NONE, NONE);
        });
        run("page 3 reached", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2, 3);
            expect(server, A, SET, NONE);
        });
        run("forward to page 4 when the page can't be saved", server -> {
            server.stored(A, 3, false, true);
            server.join(A);
            server.opened(A);
            server.saveFails = true;
            server.page(A, 4);
            expect(server, A, SET, NONE);
        });
        run("open without a limit", server -> {
            server.join(A);
            server.ticks(1_199);
            server.opened(A);
            server.ticks(5_000);
            expect(server, A, SET, NONE);
            server.closed(A);
            expect(server, A, SET_AND_RELEASED, EARLY_CLOSE);
        });
        run("the guide never opens", server -> {
            server.join(A);
            server.ticks(1_199);
            expect(server, A, SET, NONE);
            server.ticks(1);
            expect(server, A, SET_AND_RELEASED, NO_GUIDE);
            server.ticks(5_000);
            expect(server, A, SET_AND_RELEASED, NO_GUIDE);
        });
        run("the guide opens after the limit", server -> {
            server.join(A);
            server.ticks(1_200);
            server.opened(A);
            expect(server, A, List.of("held true", "held false", "held true"), NO_GUIDE);
            server.page(A, 2);
            server.closed(A);
            expect(server, A, List.of("held true", "held false", "held true", "held false"),
                    List.of("line NO_GUIDE", "line EARLY_CLOSE"));
        });
        for (int page = 1; page <= 6; page++) {
            int stored = page;
            run("the screen throws while opening on page " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                server.closed(A);
                expect(server, A, SET_AND_RELEASED, NO_GUIDE);
                server.ticks(1_200);
                expect(server, A, SET_AND_RELEASED, NO_GUIDE);
            });
        }
        for (int page : new int[] {4, 5, 6}) {
            int stored = page;
            run("late-page hold until close " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                server.opened(A);
                server.ticks(5_000);
                expect(server, A, SET, NONE);
                server.closed(A);
                server.closed(A);
                expect(server, A, SET_AND_RELEASED, NONE);
            });
            run("late-page disconnect " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                server.opened(A);
                server.sessions.quit(A);
                expect(server, A, SET_AND_RELEASED, NONE);
            });
            run("late-page server stop " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                server.opened(A);
                server.sessions.clear();
                expect(server, A, SET_AND_RELEASED, NONE);
            });
        }
        run("Finish releases only after a successful save", server -> {
            server.stored(A, 6, false, true);
            server.join(A);
            server.opened(A);
            server.saveFails = true;
            equal("save_failed", server.send(A, OnboardingFields.FINISH, 6).reasonCode(), "failed Finish");
            expect(server, A, SET, NONE);
            server.saveFails = false;
            server.ok(A, OnboardingFields.FINISH, 6);
            server.ok(A, OnboardingFields.FINISH, 6);
            server.closed(A);
            server.opened(A);
            expect(server, A, SET_AND_RELEASED, NONE);
        });
        for (int page = 1; page <= 6; page++) {
            int stored = page;
            run("explicit close cannot be reopened by a delayed notification " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                server.opened(A);
                server.closed(A);
                server.opened(A);
                server.ticks(5_000);
                expect(server, A, SET_AND_RELEASED, stored <= 3 ? EARLY_CLOSE : NONE);
            });
            run("failed opening cannot be reopened by a delayed notification " + page, server -> {
                server.stored(A, stored, false, true);
                server.join(A);
                server.closed(A);
                server.opened(A);
                server.ticks(5_000);
                expect(server, A, SET_AND_RELEASED, NO_GUIDE);
            });
        }
        run("disconnect", server -> {
            server.join(A);
            server.opened(A);
            server.sessions.quit(A);
            server.ticks(1_200);
            expect(server, A, SET_AND_RELEASED, NONE);
        });
        run("server stop", server -> {
            server.join(A);
            server.sessions.clear();
            server.ticks(1_200);
            expect(server, A, SET_AND_RELEASED, NONE);
        });
        run("the next join is a new session", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2);
            server.closed(A);
            server.events.clear();
            server.rejoin(A);
            expect(server, A, SET, NONE);
            server.opened(A);
            server.page(A, 3, 4);
            server.events.clear();
            server.rejoin(A);
            expect(server, A, List.of("held false", "held true"), NONE);
        });
        run("a join whose last quit was missed", server -> {
            server.join(A);
            server.join(A);
            expect(server, A, List.of("held true", "held false", "held true"), NONE);
        });
        run("second player", server -> {
            server.join(A);
            server.ticks(600);
            server.join(B);
            server.opened(A);
            server.closed(A);
            expect(server, A, SET_AND_RELEASED, EARLY_CLOSE);
            expect(server, B, SET, NONE);
            server.ticks(1_199);
            expect(server, B, SET, NONE);
            server.ticks(1);
            expect(server, B, SET_AND_RELEASED, NO_GUIDE);
            expect(server, A, SET_AND_RELEASED, EARLY_CLOSE);
        });
        run("mode off, or its field missing", server -> {
            server.autonomous = false;
            server.join(A);
            server.opened(A);
            server.closed(A);
            server.join(B);
            server.ticks(1_200);
            expect(server, A, SET_AND_RELEASED, NONE);
            expect(server, B, SET_AND_RELEASED, NONE);
        });
    }

    private static void warningBeforePage4() {
        for (int page = 1; page <= 3; page++) {
            int last = page;
            run("closed on page " + page, server -> {
                server.join(A);
                server.opened(A);
                for (int next = 2; next <= last; next++) {
                    server.page(A, next);
                }
                server.closed(A);
                server.closed(A);
                expect(server, A, SET_AND_RELEASED, EARLY_CLOSE);
            });
        }
        run("forward from page 3 to page 4", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2, 3, 4);
            expect(server, A, SET, NONE);
            server.closed(A);
            expect(server, A, SET_AND_RELEASED, NONE);
        });
        run("forward to page 4, back to page 3, closed", server -> {
            server.join(A);
            server.opened(A);
            server.page(A, 2, 3, 4, 3);
            server.closed(A);
            expect(server, A, SET_AND_RELEASED, NONE);
        });
        run("starts at stored page 3 and closes there", server -> {
            server.stored(A, 3, false, true);
            server.join(A);
            server.opened(A);
            server.closed(A);
            expect(server, A, SET_AND_RELEASED, EARLY_CLOSE);
        });
    }

    private static void lines() throws Exception {
        JsonObject english;
        try (InputStream in = OnboardingAutonomySelfTest.class.getResourceAsStream("/assets/player2npc/lang/en_us.json")) {
            english = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        CASES.run("the names agreed with the autonomous mode", () -> {
            equal("setting.owner.autonomousModeOverride", AutonomyWiring.FIELD, "field");
            equal("set.owner.autonomousModeOverride", AutonomyWiring.ACTION, "action");
        });
        CASES.run("early_close.autonomous", () -> {
            TranslatableContents line = contents(OnboardingService.ChatLine.EARLY_CLOSE);
            equal("screen.player2npc.ui.onboarding.early_close.autonomous", line.getKey(), "key");
            equal("Autonomous mode is on and can use a lot of Joules. Turn it off in the mod menu (%s), under Behavior. "
                    + "This guide opens again next time you join.", english.get(line.getKey()).getAsString(), "English");
        });
        CASES.run("no_guide.autonomous, readable without the key", () -> {
            TranslatableContents line = contents(OnboardingService.ChatLine.NO_GUIDE);
            equal("screen.player2npc.ui.onboarding.no_guide.autonomous", line.getKey(), "key");
            equal(english.get(line.getKey()).getAsString(), line.getFallback(), "fallback");
        });
    }

    /** The line's contents, after checking that it names the current menu key. */
    private static TranslatableContents contents(OnboardingService.ChatLine line) {
        TranslatableContents contents = (TranslatableContents) line.text().getContents();
        equal(1, contents.getArgs().length, "arguments");
        KeybindContents key = (KeybindContents) ((Component) contents.getArgs()[0]).getContents();
        equal("key.player2npc.open_character_screen", key.getName(), "menu key");
        return contents;
    }

    private static void order() {
        CASES.run("Player2NPC sets the hold before the companions are summoned", () -> {
            String source = Files.readString(Path.of("src/main/java/com/goodbird/player2npc/Player2NPC.java"));
            int join = source.indexOf("PlayerEvent.PLAYER_JOIN.register(");
            int guide = source.indexOf("OnboardingService.onJoin(player);");
            int manager = source.indexOf("CompanionManager.get(player);");
            int summon = source.indexOf("summonAllCompanionsAsync();");
            check(join >= 0 && join < guide && guide < manager && manager < summon,
                    "order in the join listener: " + List.of(join, guide, manager, summon));
        });
    }
}
