package com.goodbird.player2npc.client.gui.telemetry;

import com.goodbird.player2npc.client.gui.telemetry.TelemetryUiState.Snapshot;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountFileState;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountFileView;
import com.player2.playerengine.telemetry.TelemetryClientApi.AccountView;
import com.player2.playerengine.telemetry.TelemetryClientApi.SaveResult;
import com.player2.playerengine.telemetry.consent.TelemetryCategory;
import com.player2.playerengine.telemetry.consent.TelemetryMode;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * Page 4 of the setup guide: which choice each control saves, when it is locked and why, and when "Don't collect my
 * data" goes on to the next page. The engine is a stand-in that records every write; a queue stands in for the
 * client thread.
 */
public final class OnboardingDataChoicesSelfTest {
    private static final String TAB = "screen.player2npc.ui.telemetry.";
    private static final String GUIDE = "screen.player2npc.ui.onboarding.data.";
    private static final AccountView SIGNED_IN = new AccountView(true, true, false, "id", "Test");

    private static JsonObject english;

    private OnboardingDataChoicesSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        try (InputStream stream = OnboardingDataChoicesSelfTest.class.getClassLoader()
                .getResourceAsStream("assets/player2npc/lang/en_us.json")) {
            check(stream != null, "en_us.json is on the test classpath");
            english = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        rows();
        switching();
        lockedChoices();
        rejectAll();
        rejectAllWhenNothingCanBeCollected();
        buildWithoutTheTab();
        System.out.println("OnboardingDataChoicesSelfTest: all checks passed");
    }

    private static void rows() {
        Engine engine = new Engine();
        engine.choices.put(TelemetryCategory.LANGUAGE, TelemetryMode.SEND);
        engine.newChoice = Set.of(TelemetryCategory.AI_USAGE);
        List<TelemetryGuideChoices.Row> rows = new TelemetryGuideChoices(engine).rows();
        check(rows.stream().map(TelemetryGuideChoices.Row::category).toList().equals(List.of(
                        TelemetryCategory.DIAGNOSTICS, TelemetryCategory.AI_USAGE, TelemetryCategory.LANGUAGE,
                        TelemetryCategory.FEATURE_OUTCOMES)),
                "the four visible categories in the tab's order, without the hidden one");
        for (TelemetryGuideChoices.Row row : rows) {
            String name = row.category().name().toLowerCase(java.util.Locale.ROOT);
            check(key(row.title()).equals(TAB + "category." + name + ".title")
                            && key(row.text()).equals(GUIDE + name + "_summary"),
                    "title and short summary of " + name);
            check((row.warning() != null) == (row.category() == TelemetryCategory.DIAGNOSTICS)
                            && (row.warning() == null || key(row.warning()).equals(GUIDE + "diagnostics_warning")),
                    "only diagnostics carries the personal-text warning");
            check((row.assurance() != null) == (row.category() != TelemetryCategory.DIAGNOSTICS)
                            && (row.assurance() == null || key(row.assurance()).equals(GUIDE + name + "_assurance")),
                    "the three other categories carry separate assurances");
            check(row.on() == (row.category() == TelemetryCategory.LANGUAGE), "switch state of " + name);
            check(row.active() && row.detailsActive() && row.reason() == null, "usable row " + name);
            check((row.note() != null) == (row.category() == TelemetryCategory.AI_USAGE), "new-choice note " + name);
        }
        check(engine.writes.isEmpty(), "showing the page writes nothing");
    }

    private static void switching() {
        Engine engine = new Engine();
        TelemetryGuideChoices choices = new TelemetryGuideChoices(engine);
        List<Boolean> results = new ArrayList<>();
        choices.set(TelemetryCategory.DIAGNOSTICS, true, results::add);
        check(engine.writes.equals(List.of("DIAGNOSTICS=SEND")), "on saves Send, as the details page does");
        check(choices.saving() && choices.rows().stream().noneMatch(TelemetryGuideChoices.Row::active),
                "every switch waits while a save runs");
        choices.set(TelemetryCategory.LANGUAGE, true, results::add);
        choices.turnAllOff(results::add);
        check(engine.writes.size() == 1 && results.isEmpty(), "nothing else is saved while a save runs");
        engine.run();
        check(!choices.saving() && results.equals(List.of(true)) && choices.rows().get(0).on(), "saved and shown");
        check(choices.notices().isEmpty(), "no notice after a save that worked");

        choices.set(TelemetryCategory.DIAGNOSTICS, false, results::add);
        engine.run();
        check(engine.writes.get(1).equals("DIAGNOSTICS=OFF") && !choices.rows().get(0).on(), "off saves Off");

        engine.fail.put(TelemetryCategory.LANGUAGE, SaveResult.WRITE_FAILED);
        choices.set(TelemetryCategory.LANGUAGE, true, results::add);
        engine.run();
        check(!results.get(results.size() - 1) && !choices.rows().get(2).on(), "a failed save changes nothing");
        check(keys(choices.notices()).equals(List.of(TAB + "status.consent_write_failed")),
                "a failed save says so");
        engine.fail.put(TelemetryCategory.LANGUAGE, SaveResult.ACCOUNT_FILE_SAVE_FAILED);
        choices.set(TelemetryCategory.LANGUAGE, true, results::add);
        engine.run();
        check(keys(choices.notices()).contains(TAB + "account_file.save_failed"),
                "an account file failure shows the details page's lines");
    }

    private static void lockedChoices() {
        Engine engine = new Engine();
        engine.sendAvailable = false;
        engine.choices.put(TelemetryCategory.DIAGNOSTICS, TelemetryMode.SEND);
        TelemetryGuideChoices choices = new TelemetryGuideChoices(engine);
        List<TelemetryGuideChoices.Row> rows = choices.rows();
        check(rows.get(0).active() && rows.get(0).reason() == null, "sending unavailable: an on switch still works");
        check(!rows.get(1).active() && key(rows.get(1).reason()).equals(TAB + "choice.send_unavailable"),
                "sending unavailable: an off switch is locked with the reason");
        check(choices.lockReason().isEmpty(), "that locks no row for every player");

        engine = new Engine();
        engine.available = false;
        assertLocked(engine, List.of(TAB + "status.engine_unavailable"), false);
        engine = new Engine();
        engine.account = new AccountView(false, false, false, "", "");
        assertLocked(engine, List.of(TAB + "account.not_signed_in"), true);
        engine = new Engine();
        engine.account = new AccountView(true, false, true, "id", "Test");
        assertLocked(engine, List.of(TAB + "account.offline_account"), true);
        engine = new Engine();
        engine.fileState = AccountFileState.READ_FAILED;
        check(keys(new TelemetryGuideChoices(engine).lockReason()).contains(TAB + "account_file.read_failed"),
                "an unreadable account file locks the switches with the tab's lines");
        check(new TelemetryGuideChoices(engine).rows().stream().noneMatch(TelemetryGuideChoices.Row::active),
                "no switch is usable with an unreadable account file");

        engine = new Engine();
        engine.reenableNotice = true;
        check(keys(new TelemetryGuideChoices(engine).notices()).equals(List.of(
                        TAB + "reenable.after_all", TAB + "reenable.after_all.body")),
                "the re-enable notice of the details page is shown");
    }

    private static void assertLocked(Engine engine, List<String> reason, boolean detailsActive) {
        TelemetryGuideChoices choices = new TelemetryGuideChoices(engine);
        check(keys(choices.lockReason()).equals(reason), "lock reason " + reason);
        for (TelemetryGuideChoices.Row row : choices.rows()) {
            check(!row.active() && !row.on() && row.detailsActive() == detailsActive,
                    "locked and off with " + reason);
        }
    }

    private static void rejectAll() {
        Engine engine = new Engine();
        engine.choices.put(TelemetryCategory.DIAGNOSTICS, TelemetryMode.SEND);
        engine.choices.put(TelemetryCategory.FEATURE_OUTCOMES, TelemetryMode.SEND);
        engine.choices.put(TelemetryCategory.JEV_ROUTING, TelemetryMode.SEND);
        TelemetryGuideChoices choices = new TelemetryGuideChoices(engine);
        List<Boolean> goOn = new ArrayList<>();
        choices.turnAllOff(goOn::add);
        check(engine.writes.size() == 1 && goOn.isEmpty() && choices.saving(), "one write at a time");
        engine.run();
        check(engine.writes.equals(List.of("DIAGNOSTICS=OFF", "FEATURE_OUTCOMES=OFF", "JEV_ROUTING=OFF")),
                "Off for each category that was on, the hidden one too, and nothing else: " + engine.writes);
        check(goOn.equals(List.of(true)) && !choices.saving(), "all saved: go on");

        choices.turnAllOff(goOn::add);
        check(engine.writes.size() == 3 && goOn.equals(List.of(true, true)), "all off already: go on, no write");

        engine.choices.put(TelemetryCategory.DIAGNOSTICS, TelemetryMode.SEND);
        engine.choices.put(TelemetryCategory.LANGUAGE, TelemetryMode.SEND);
        engine.fail.put(TelemetryCategory.DIAGNOSTICS, SaveResult.WRITE_FAILED);
        goOn.clear();
        engine.writes.clear();
        choices.turnAllOff(goOn::add);
        engine.run();
        check(engine.writes.equals(List.of("DIAGNOSTICS=OFF", "LANGUAGE=OFF")), "after a failure the rest is tried");
        check(goOn.equals(List.of(false)), "a failed save: stay");
        check(keys(choices.notices()).contains(GUIDE + "partial"), "the page says some weren't saved");
        check(choices.rows().get(0).on() && !choices.rows().get(2).on(), "the switches show what is still on");

        engine.fail.clear();
        engine.fileState = AccountFileState.SAVE_FAILED;
        goOn.clear();
        engine.writes.clear();
        choices.turnAllOff(goOn::add);
        engine.run();
        check(engine.writes.equals(List.of("DIAGNOSTICS=OFF")) && goOn.equals(List.of(true)),
                "with a broken account file Off is still saved");
        check(!keys(choices.notices()).contains(GUIDE + "partial"), "the earlier failure notice is gone");
    }

    private static void rejectAllWhenNothingCanBeCollected() {
        Engine noEngine = new Engine();
        noEngine.available = false;
        Engine signedOut = new Engine();
        signedOut.account = new AccountView(false, false, false, "", "");
        Engine offline = new Engine();
        offline.account = new AccountView(true, false, true, "id", "Test");
        for (Engine engine : List.of(noEngine, signedOut, offline)) {
            engine.choices.put(TelemetryCategory.DIAGNOSTICS, TelemetryMode.SEND);
            List<Boolean> goOn = new ArrayList<>();
            TelemetryGuideChoices choices = new TelemetryGuideChoices(engine);
            choices.turnAllOff(goOn::add);
            check(engine.writes.isEmpty() && goOn.equals(List.of(true)) && !choices.saving(),
                    "nothing can be collected: go on without a write");
        }
    }

    private static void buildWithoutTheTab() {
        Engine engine = new Engine();
        engine.uiEnabled = false;
        engine.choices.put(TelemetryCategory.AI_USAGE, TelemetryMode.SEND);
        TelemetryGuideChoices choices = new TelemetryGuideChoices(engine);
        check(!choices.uiEnabled() && choices.rows().isEmpty() && choices.lockReason().isEmpty()
                && choices.notices().isEmpty(), "no rows and no tab texts");
        List<Boolean> goOn = new ArrayList<>();
        choices.turnAllOff(goOn::add);
        engine.run();
        check(engine.writes.equals(List.of("AI_USAGE=OFF")) && goOn.equals(List.of(true)), "the button still works");
    }

    /** The engine and the client thread, as far as the guide sees them. */
    private static final class Engine implements TelemetryGuideChoices.Port {
        boolean uiEnabled = true;
        boolean available = true;
        boolean sendAvailable = true;
        boolean reenableNotice;
        AccountView account = SIGNED_IN;
        AccountFileState fileState = AccountFileState.OK;
        Set<TelemetryCategory> newChoice = Set.of();
        final Map<TelemetryCategory, TelemetryMode> choices = new EnumMap<>(TelemetryCategory.class);
        final Map<TelemetryCategory, SaveResult> fail = new EnumMap<>(TelemetryCategory.class);
        final List<String> writes = new ArrayList<>();
        private final Queue<Runnable> clientThread = new ArrayDeque<>();

        @Override
        public boolean uiEnabled() {
            return uiEnabled;
        }

        @Override
        public Snapshot read() {
            if (!available) {
                return Snapshot.UNAVAILABLE;
            }
            return new Snapshot(true, account, sendAvailable, Map.copyOf(choices), newChoice, null,
                    new AccountFileView(fileState, Path.of("folder"),
                            reenableNotice ? Instant.parse("2026-01-02T03:04:05Z") : null, reenableNotice),
                    null);
        }

        @Override
        public CompletableFuture<SaveResult> setChoice(TelemetryCategory category, TelemetryMode mode) {
            writes.add(category.name() + "=" + mode.name());
            SaveResult result = fail.getOrDefault(category, SaveResult.OK);
            if (result == SaveResult.OK) {
                choices.put(category, mode);
            }
            return CompletableFuture.completedFuture(result);
        }

        @Override
        public <T> void whenDone(CompletableFuture<T> future, BiConsumer<T, Throwable> onClientThread) {
            future.whenComplete((result, failure) -> clientThread.add(() -> onClientThread.accept(result, failure)));
        }

        void run() {
            while (!clientThread.isEmpty()) {
                clientThread.remove().run();
            }
        }
    }

    private static List<String> keys(List<Component> lines) {
        // The account file lines include the folder path as a literal line, which has no key.
        return lines.stream().filter(line -> line.getContents() instanceof TranslatableContents)
                .map(OnboardingDataChoicesSelfTest::key).toList();
    }

    /** The key of a line, after checking that the English file has it. */
    private static String key(Component line) {
        String key = ((TranslatableContents) line.getContents()).getKey();
        check(english.has(key), "missing English text: " + key);
        return key;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("OnboardingDataChoicesSelfTest failed: " + message);
        }
    }
}
