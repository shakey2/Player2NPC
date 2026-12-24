package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryGuideChoices;
import com.goodbird.player2npc.companion.onboarding.AutonomyWiring;
import com.goodbird.player2npc.companion.onboarding.OnboardingFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.KeybindContents;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Exercises the same page builders as the screen, without a game, font, or network. */
final class OnboardingPageContentSelfTest {
    record Action(String id, Component title, boolean active, Runnable press) { }
    static final class Column implements OnboardingPages.Column {
        final List<Component> text = new ArrayList<>();
        final List<Action> actions = new ArrayList<>();
        @Override public void text(Component value) { text.add(value); }
        @Override public void button(String id, Component title, boolean active, Runnable action) { actions.add(new Action(id, title, active, action)); }
        @Override public void toggle(String id, Component title, boolean on, boolean active, Component unknown, Runnable action) { actions.add(new Action(id, title, active, action)); }
        boolean has(String key) { return text.stream().anyMatch(c -> key.equals(key(c))); }
        Action action(String key) { return actions.stream().filter(a -> key.equals(key(a.title()))).findFirst().orElseThrow(); }
    }
    static final class Context implements OnboardingPages.Context {
        final OnboardingFlow flow;
        TelemetryGuideChoices data;
        final List<String> sent = new ArrayList<>();
        final OnboardingControls controls = new OnboardingControls(new OnboardingControls.Port() {
            @Override public void send(Player2NpcTab tab, String action, String value) { sent.add(tab + ":" + action + ":" + value); }
            @Override public void request(Player2NpcTab tab) { }
        });
        final OnboardingConnectionProbe probe = new OnboardingConnectionProbe(new OnboardingConnectionProbe.Port() {
            @Override public OnboardingConnectionProbe.Connection check() { throw new AssertionError("builder cannot check"); }
            @Override public void serverCheck() { }
            @Override public void authorize(boolean server, Consumer<String> link, Consumer<Boolean> done) { sent.add("authorize"); }
            @Override public void openLink(String url, boolean server) { throw new AssertionError("builder cannot open links"); }
            @Override public void warning(Throwable failure) { }
        }, () -> 0, work -> { }, Runnable::run, () -> { });
        Context(int page) { flow = OnboardingFlowSelfTest.due(page); }
        @Override public OnboardingFlow flow() { return flow; }
        @Override public OnboardingControls controls() { return controls; }
        @Override public OnboardingConnectionProbe probe() { return probe; }
        @Override public TelemetryGuideChoices data() { if (data == null) throw new AssertionError("data fixture required"); return data; }
        @Override public long tickNow() { return 0; }
        @Override public void refresh() { }
        @Override public void openDetails(TelemetryGuideChoices.Row row) { throw new AssertionError("covered by adapter test"); }
    }
    static void runAll() {
        var context = new Context(1); context.probe.show("server");
        var column = build(context);
        check(column.has(OnboardingPages.KEY + "connect.server_side") && !column.has(OnboardingPages.KEY + "connect.intro"), "server wording replaces client help");
        check(!column.has(OnboardingPages.KEY + "connect.next_locked") && context.sent.isEmpty(), "Next reason belongs only below the footer; builder sends no authentication");
        column.action(OnboardingPages.UI + "action.authorize_mod").press().run();
        check(context.sent.equals(List.of("authorize")), "only explicit Authorize sends");
        context.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "connected"));
        column = build(context);
        check(!column.action(OnboardingPages.UI + "action.authorize_mod").active() && !column.has(OnboardingPages.KEY + "connect.next_locked"), "connected authorization lock and Next wording");
        context = new Context(2);
        context.controls.accept(Player2NpcTab.PROFILES_MODELS, Map.of("canManageOwner", "true", OnboardingControls.ROUTING.field(), "false", OnboardingControls.PRESET.field(), "budget-a"));
        column = build(context);
        check(column.has(OnboardingPages.KEY + "routing.preset_disabled") && column.has(OnboardingPages.KEY + "routing.off_help"), "routing-off explanation below locked preset");
        check(context.sent.isEmpty(), "page 2 opening makes no write");
        column.action(OnboardingPages.UI + "settings.owner.modelRouting.title").press().run();
        check(context.sent.equals(List.of("PROFILES_MODELS:set.owner.modelRouting:true")), "page 2 toggle uses exact live writer");
        context = new Context(3);
        context.controls.accept(Player2NpcTab.BEHAVIOR, Map.of(AutonomyWiring.FIELD, "true", "canManageGlobal", "true",
                OnboardingControls.CALL_BY_NAME.field(), "true", OnboardingControls.CHUNKS.field(), "false",
                "dedicatedServer", "false", "setting.pe.chunkLoadingGlobalOverride", "true"));
        column = build(context);
        check(column.has(OnboardingPages.KEY + "companions.chunks_warning_all") && column.has(OnboardingPages.KEY + "companions.autonomous_warning"), "both exact page 3 warnings");
        check(context.sent.isEmpty(), "autonomy never written by page construction");
        column.action(OnboardingPages.KEY + "companions.autonomous").press().run();
        check(context.sent.equals(List.of("BEHAVIOR:" + AutonomyWiring.ACTION + ":false")), "actual page 3 switch wiring");
        context = new Context(5); column = build(context);
        check(context.sent.isEmpty() && column.actions.size() == 2, "help has only website and Discord actions");
        for (Component text : column.text) {
            if (key(text).endsWith("_key")) {
                Object[] args = ((TranslatableContents) text.getContents()).getArgs();
                check(args.length == 1 && args[0] instanceof Component keybind && keybind.getContents() instanceof KeybindContents, "help uses current keybind components");
            }
        }
        context.flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "false"));
        check(build(context).has(OnboardingPages.KEY + "page_not_saved"), "actual page content shows unsaved warning");
        context.flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "true"));
        check(!build(context).has(OnboardingPages.KEY + "page_not_saved"), "actual content removes warning");
    }
    private static Column build(Context context) { var result = new Column(); OnboardingPages.build(context, result); return result; }
    private static String key(Component component) { return component.getContents() instanceof TranslatableContents text ? text.getKey() : ""; }
}
