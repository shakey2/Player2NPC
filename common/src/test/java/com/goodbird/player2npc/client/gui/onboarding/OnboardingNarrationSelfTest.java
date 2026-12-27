package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.telemetry.OnboardingPageTelemetryFixture;
import com.goodbird.player2npc.client.gui.settings.SettingResultText;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import com.player2.playerengine.telemetry.TelemetryClientApi.SaveResult;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.ScreenNarrationCollector;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

final class OnboardingNarrationSelfTest {
    static void runAll() {
        optionalHintsAndNextReason();
        for (int page = 1; page <= 6; page++) {
            var context = context(page);
            var narration = build(context);
            require(narration.message(), "title", OnboardingPages.title(page), "page");
            require(narration.message(), switch (page) {
                case 1 -> "connect.app_download"; case 2 -> "routing.intro";
                case 3 -> "companions.joules_warning"; case 4 -> "data.upload_account"; case 5 -> "limits.zero"; default -> "help.discord_contact";
            });
            context.flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "false"));
            require(build(context).message(), "page_not_saved");
        }
        var context = context(1);
        context.probe.show("server");
        for (String status : new String[]{"checking", "connected", "sign_in_failed", "check_failed"}) {
            // Use a fresh probe so the production success-wins fence doesn't mask later states.
            context = context(1); context.probe.show("server");
            context.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, status));
            require(build(context).message(), context.probe.status());
        }
        context = context(3);
        context.controls.accept(Player2NpcTab.BEHAVIOR, Map.of("dedicatedServer", "false"));
        var narration = build(context);
        require(narration.message(), "locked.unavailable");
        require(narration.explanation(OnboardingControls.CALL_BY_NAME.action()), "companions.shared_scope_heading", "companions.call_by_name");
        require(narration.explanation(OnboardingControls.CHUNKS.action()), "companions.shared_scope_heading", "companions.chunks_help");
        require(narration.explanation(OnboardingControls.AUTONOMY.action()), "companions.autonomy_scope",
                "companions.autonomous_scope_help", "companions.joules_warning", "companions.joules_label");
        for (String route : new String[]{"client", "server"}) {
            for (String dedicatedServer : new String[]{"false", "true"}) {
                context = context(3); context.probe.show(route);
                context.controls.accept(Player2NpcTab.BEHAVIOR, Map.of("dedicatedServer", dedicatedServer));
                require(build(context).message(), "companions.shared_scope_heading");
            }
        }
        context = context(3);
        narration = build(context);
        check(keys(narration.message()).contains(OnboardingPages.UI + "state.loading"), "locked controls' reasons are in page narration");
        context.controls.accept(Player2NpcTab.BEHAVIOR, Map.of(OnboardingControls.AUTONOMY.field(), "false", "settingsLoadFailed.owner", "true"));
        require(build(context).explanation(OnboardingControls.AUTONOMY.action()), "settings_unreadable");
        context = context(2);
        context.controls.accept(Player2NpcTab.PROFILES_MODELS, Map.of("canManageOwner", "true", OnboardingControls.ROUTING.field(), "false", OnboardingControls.PRESET.field(), "budget-a"));
        require(build(context).message(), "routing.preset_disabled");
        for (String result : new String[]{"save_failed", "invalid_value", "soft_calls_not_below_hard", "soft_joules_not_above_hard", "saved_live_apply_failed", "saved_live_pending"}) {
            context = context(2);
            context.controls.accept(Player2NpcTab.PROFILES_MODELS, Map.of("canManageOwner", "true", OnboardingControls.ROUTING.field(), "false"));
            check(context.controls.press(OnboardingControls.ROUTING, 0), "begin real setting transition");
            context.controls.accept(Player2NpcTab.PROFILES_MODELS, Map.of("actionResult", result));
            check(keys(build(context).message()).containsAll(keys(SettingResultText.actionResultComponent(result))), "setting outcome reaches page narration: " + result);
        }

        for (boolean ui : new boolean[]{true, false}) {
            var fixture = new OnboardingPageTelemetryFixture(); fixture.ui = ui; fixture.on = true;
            fixture.result = SaveResult.WRITE_FAILED;
            context = context(4); context.data = fixture.choices;
            fixture.choices.turnAllOff(goOn -> check(!goOn, "partial failure stays on page 4"));
            fixture.complete();
            narration = build(context);
            require(narration.message(), "data.partial");
            if (!ui) require(narration.message(), "data.no_ui");
            else {
                for (String id : new String[]{"diagnostics_summary", "diagnostics_warning", "ai_usage_summary",
                        "ai_usage_assurance", "language_summary", "language_assurance", "feature_outcomes_summary",
                        "feature_outcomes_assurance"}) require(narration.message(), "data." + id);
                require(narration.explanation("data.DIAGNOSTICS"), "data.diagnostics_summary", "data.diagnostics_warning", "data.upload_details");
                require(narration.explanation("data.DIAGNOSTICS.details"), "data.diagnostics_summary", "data.diagnostics_warning", "data.upload_details");
            }
        }
        Component pageOne = build(context(1)).message();
        check(!pageOne.getString().contains("•"), "code-drawn bullets never enter screen-reader narration");
        for (SaveResult failure : new SaveResult[]{SaveResult.WRITE_FAILED, SaveResult.ACCOUNT_FILE_READ_FAILED, SaveResult.ACCOUNT_FILE_SAVE_FAILED}) {
            var fixture = new OnboardingPageTelemetryFixture(); fixture.result = failure;
            context = context(4); context.data = fixture.choices;
            fixture.choices.set(com.player2.playerengine.telemetry.consent.TelemetryCategory.DIAGNOSTICS, true, saved -> check(!saved, "save fails"));
            fixture.complete();
            Set<String> expected = new HashSet<>(); fixture.choices.notices().forEach(line -> expected.addAll(keys(line)));
            check(!expected.isEmpty() && keys(build(context).message()).containsAll(expected), "each live adapter save-failure line reaches narration");
        }
        context = context(6); context.flow.finish(0);
        context.flow.accept(Map.of(OnboardingFields.DUE, "true", "actionResult", "save_failed"));
        require(build(context).message(), "finish_failed");
        deduplication(context);
        System.out.println("onboardingFlowSelfTest: narration cases passed");
    }
    private static void optionalHintsAndNextReason() {
        var context = context(1); context.probe.show("server");
        var narration = build(context);
        check(!keys(narration.message()).contains(OnboardingPages.KEY + "connect.next_locked"), "page body does not narrate duplicate Next reason");
        // This is the production fixedReason path: one footer reason also enters page narration.
        narration.describe("next", OnboardingPages.text("connect.next_locked"));
        require(narration.message(), "connect.next_locked");
        var hints = new java.util.ArrayList<String>();
        var output = new net.minecraft.client.gui.narration.NarrationElementOutput() {
            @Override public void add(NarratedElementType type, net.minecraft.client.gui.narration.NarrationThunk<?> contents) {
                if (type == NarratedElementType.HINT) contents.getText(hints::add);
            }
            @Override public net.minecraft.client.gui.narration.NarrationElementOutput nest() { return this; }
        };
        narration.narrateExplanation("back", output);
        check(hints.isEmpty(), "control without explanation emits no HINT element");
        narration.narrateExplanation("next", output);
        check(hints.equals(java.util.List.of(narration.explanation("next").getString())), "explained control emits its actual hint");
        try {
            String screen = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/com/goodbird/player2npc/client/gui/onboarding/OnboardingScreen.java"));
            check(screen.contains("narration.narrateExplanation(focused.id(), output)"), "screen uses tested optional hint emission");
        } catch (java.io.IOException failure) { throw new AssertionError(failure); }
    }
    private static void deduplication(OnboardingPageContentSelfTest.Context context) {
        var changes = new OnboardingNarration.Changes();
        var collector = new ScreenNarrationCollector();
        Component failed = build(context).message();
        check(changes.update(failed), "first content transition schedules native narration");
        collector.update(out -> out.add(NarratedElementType.TITLE, failed));
        check(!collector.collectNarrationText(false).isBlank(), "native collector reads page content");
        for (int i = 0; i < 100; i++) {
            Component same = build(context).message();
            check(!changes.update(same), "unchanged rebuild/timer schedules nothing");
            collector.update(out -> out.add(NarratedElementType.TITLE, same));
            check(collector.collectNarrationText(false).isEmpty(), "native collector does not repeat unchanged content");
        }
        context.flow.finish(101);
        check(changes.update(build(context).message()), "retry clears failure and announces state change");
        context.flow.tick(201);
        check(changes.update(build(context).message()), "new Finish failure announces once again");
    }
    static OnboardingPageContentSelfTest.Context context(int page) {
        var context = new OnboardingPageContentSelfTest.Context(page);
        context.data = new OnboardingPageTelemetryFixture().choices;
        return context;
    }
    static OnboardingNarration build(OnboardingPageContentSelfTest.Context context) {
        var narration = new OnboardingNarration(context.flow.page(), new OnboardingPageContentSelfTest.Column());
        OnboardingPages.build(context, narration);
        return narration;
    }
    private static void require(Component component, String... suffixes) {
        Set<String> keys = keys(component);
        for (String suffix : suffixes) check(keys.contains(OnboardingPages.KEY + suffix), "narration missing " + suffix);
    }
    static Set<String> keys(Component component) {
        Set<String> result = new HashSet<>();
        if (component.getContents() instanceof TranslatableContents text) {
            result.add(text.getKey());
            for (Object arg : text.getArgs()) if (arg instanceof Component nested) result.addAll(keys(nested));
        }
        for (Component sibling : component.getSiblings()) result.addAll(keys(sibling));
        return result;
    }
}
