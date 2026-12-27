package com.goodbird.player2npc.client.gui.onboarding;

import static com.goodbird.player2npc.client.gui.onboarding.OnboardingFlowSelfTest.check;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.telemetry.OnboardingPageTelemetryFixture;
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
    record Line(String kind, Component text) { }
    record Number(String id, Component title, Component saved, String shown, Component empty, Consumer<String> typed, Runnable save) { }
    static final class Column implements OnboardingPages.Column {
        final List<Component> text = new ArrayList<>();
        final List<Line> lines = new ArrayList<>();
        final List<Action> actions = new ArrayList<>();
        final List<Number> numbers = new ArrayList<>();
        private void add(String kind, Component value) { text.add(value); lines.add(new Line(kind, value)); }
        @Override public void text(Component value) { add("text", value); }
        @Override public void heading(Component value) { add("heading", value); }
        @Override public void intro(Component value) { add("intro", value); }
        @Override public void bullet(Component value) { add("bullet", value); }
        @Override public void warning(Component value) { add("warning", value); }
        @Override public void assurance(Component value) { add("assurance", value); }
        @Override public void status(Component value, boolean connected, boolean checking) { add(connected ? "good" : checking ? "checking" : "status-warning", value); }
        @Override public void button(String id, Component title, boolean active, Runnable action) { actions.add(new Action(id, title, active, action)); }
        @Override public void toggle(String id, Component title, boolean on, boolean active, Component unknown, Runnable action) { actions.add(new Action(id, title, active, action)); }
        @Override public void number(String id, Component title, Component saved, String shown, Component empty, Consumer<String> typed, Runnable save) {
            numbers.add(new Number(id, title, saved, shown, empty, typed, save));
            lines.add(new Line("number", title));
            actions.add(new Action(id, title, true, () -> { }));
            actions.add(new Action(OnboardingPages.saveId(id), Component.translatable(OnboardingPages.UI + "action.save"), true, save));
        }
        @Override public void live(String id, Component value, boolean problem) { add(problem ? "live-problem" : "live", value); }
        boolean has(String key) { return text.stream().anyMatch(c -> key.equals(key(c))); }
        boolean hasKind(String kind, String key) { return lines.stream().anyMatch(line -> kind.equals(line.kind()) && key.equals(key(line.text()))); }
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
        boolean host = true;
        OnboardingLimits limits = new OnboardingLimits(new OnboardingLimits.Port() {
            @Override public void save(String action, int value) { sent.add("BUDGET:" + action + ":" + value); }
            @Override public void request() { }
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
        @Override public OnboardingLimits limits() { return limits; }
        @Override public boolean hostsWorld() { return host; }
        @Override public OnboardingConnectionProbe probe() { return probe; }
        @Override public TelemetryGuideChoices data() { if (data == null) throw new AssertionError("data fixture required"); return data; }
        @Override public long tickNow() { return 0; }
        @Override public void refresh() { }
        @Override public void openDetails(TelemetryGuideChoices.Row row) { throw new AssertionError("covered by adapter test"); }
    }
    static void runAll() {
        narrowLayout();
        var context = new Context(1); context.probe.show("server");
        var column = build(context);
        check(column.hasKind("heading", OnboardingPages.KEY + "connect.server_heading")
                && column.hasKind("bullet", OnboardingPages.KEY + "connect.server_app")
                && column.hasKind("bullet", OnboardingPages.KEY + "connect.server_authorize"), "server guidance is grouped into short heading and bullet items");
        check(column.hasKind("checking", OnboardingPages.KEY + "connect.checking"), "checking status uses its muted kind");
        check(column.actions.size() == 1 && column.actions.get(0).id().equals("authorize"), "server page omits the unused app link");
        check(!column.has(OnboardingPages.KEY + "connect.next_locked") && context.sent.isEmpty(), "Next reason belongs only below the footer; builder sends no authentication");
        column.action(OnboardingPages.UI + "action.authorize_mod").press().run();
        check(context.sent.equals(List.of("authorize")), "only explicit Authorize sends");
        context.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "connected"));
        column = build(context);
        check(!column.action(OnboardingPages.UI + "action.authorize_mod").active() && !column.has(OnboardingPages.KEY + "connect.next_locked")
                && column.hasKind("good", OnboardingPages.KEY + "connect.server_connected"), "connected authorization lock, status color and Next wording");
        context = new Context(1); context.probe.show("server");
        context.probe.accept(Map.of(OnboardingFields.CONNECTION_STATE, "sign_in_failed")); column = build(context);
        check(column.hasKind("status-warning", OnboardingPages.KEY + "connect.failed"), "failed connection status uses warning kind");
        context = new Context(1); context.probe.show("client"); column = build(context);
        check(column.hasKind("intro", OnboardingPages.KEY + "connect.one_way")
                && column.hasKind("heading", OnboardingPages.KEY + "connect.app_heading")
                && column.hasKind("heading", OnboardingPages.KEY + "connect.web_heading"), "client connection choices have grouped headings");
        check(column.actions.stream().anyMatch(action -> action.id().equals("app"))
                && column.actions.stream().anyMatch(action -> action.id().equals("authorize")), "client page offers the app and browser actions");
        for (String route : new String[]{"client", "server"}) {
            for (String dedicatedServer : new String[]{"false", "true"}) {
                var scope = new Context(3); scope.probe.show(route);
                scope.controls.accept(Player2NpcTab.BEHAVIOR, Map.of("dedicatedServer", dedicatedServer));
                column = build(scope);
                check(column.hasKind("heading", OnboardingPages.KEY + "companions.shared_scope_heading")
                        && !column.has(OnboardingPages.KEY + "companions.world_scope")
                        && !column.has(OnboardingPages.KEY + "companions.server_scope"),
                        "page 3 scope stays accurate across client, dedicated and LAN routes");
            }
        }
        context = new Context(2);
        context.controls.accept(Player2NpcTab.PROFILES_MODELS, Map.of("canManageOwner", "true", OnboardingControls.ROUTING.field(), "false", OnboardingControls.PRESET.field(), "budget-a"));
        column = build(context);
        check(column.has(OnboardingPages.KEY + "routing.preset_disabled") && column.hasKind("bullet", OnboardingPages.KEY + "routing.on")
                && column.hasKind("bullet", OnboardingPages.KEY + "routing.off"), "routing choices remain clear below the switch");
        check(boldArgument(column, "routing.on", "routing.on_label") && boldArgument(column, "routing.off", "routing.off_label"),
                "routing lead-ins are bold translatable arguments");
        check(context.sent.isEmpty(), "page 2 opening makes no write");
        column.action(OnboardingPages.UI + "settings.owner.modelRouting.title").press().run();
        check(context.sent.equals(List.of("PROFILES_MODELS:set.owner.modelRouting:true")), "page 2 toggle uses exact live writer");
        context = new Context(3);
        context.controls.accept(Player2NpcTab.BEHAVIOR, Map.of(AutonomyWiring.FIELD, "true", "canManageGlobal", "true",
                OnboardingControls.CALL_BY_NAME.field(), "true", OnboardingControls.CHUNKS.field(), "false",
                "dedicatedServer", "false", "setting.pe.chunkLoadingGlobalOverride", "true"));
        column = build(context);
        check(column.hasKind("warning", OnboardingPages.KEY + "companions.chunks_stopped")
                && column.hasKind("warning", OnboardingPages.KEY + "companions.chunks_forced")
                && column.hasKind("warning", OnboardingPages.KEY + "companions.joules_warning"), "page 3 warnings use warning presentation");
        check(boldArgument(column, "companions.joules_warning", "companions.joules_label"), "Joules label is a bold translatable argument");
        check(context.sent.isEmpty(), "autonomy never written by page construction");
        column.action(OnboardingPages.KEY + "companions.autonomous").press().run();
        check(context.sent.equals(List.of("BEHAVIOR:" + AutonomyWiring.ACTION + ":false")), "actual page 3 switch wiring");
        context = new Context(6); column = build(context);
        check(context.sent.isEmpty() && column.actions.size() == 2, "help has only website and Discord actions");
        for (Component text : column.text) {
            if (key(text).endsWith("_key")) {
                Object[] args = ((TranslatableContents) text.getContents()).getArgs();
                check(args.length == 1 && args[0] instanceof Component keybind && keybind.getContents() instanceof KeybindContents
                        && keybind.getStyle().isBold(), "help uses bold current keybind components");
            }
        }
        var data = new Context(4); data.data = new OnboardingPageTelemetryFixture().choices; column = build(data);
        check(column.hasKind("warning", OnboardingPages.KEY + "data.diagnostics_warning")
                && column.hasKind("assurance", OnboardingPages.KEY + "data.ai_usage_assurance")
                && column.hasKind("assurance", OnboardingPages.KEY + "data.language_assurance")
                && column.hasKind("assurance", OnboardingPages.KEY + "data.feature_outcomes_assurance"),
                "page 4 separates its exact warning from the three privacy assurances");
        check(boldArgument(column, "data.details_intro", "data.details")
                && boldArgument(column, "data.upload_details", "data.details"), "Details remains bold inside translated explanations");
        context.flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "false"));
        check(build(context).has(OnboardingPages.KEY + "page_not_saved"), "actual page content shows unsaved warning");
        context.flow.accept(Map.of(OnboardingFields.DUE, "true", OnboardingFields.PAGE_SAVED, "true"));
        check(!build(context).has(OnboardingPages.KEY + "page_not_saved"), "actual content removes warning");
    }
    static Column build(Context context) { var result = new Column(); OnboardingPages.build(context, result); return result; }
    static String key(Component component) { return component.getContents() instanceof TranslatableContents text ? text.getKey() : ""; }
    private static boolean boldArgument(Column column, String parentKey, String argumentKey) {
        for (Line line : column.lines) {
            if (!key(line.text()).equals(OnboardingPages.KEY + parentKey)
                    || !(line.text().getContents() instanceof TranslatableContents translated)) continue;
            Object[] args = translated.getArgs();
            return args.length > 0 && args[0] instanceof Component argument
                    && key(argument).equals(OnboardingPages.KEY + argumentKey) && argument.getStyle().isBold();
        }
        return false;
    }
    private static void narrowLayout() {
        check(OnboardingScreen.bulletMarkerForLine(true, 0) && !OnboardingScreen.bulletMarkerForLine(true, 1)
                && !OnboardingScreen.bulletMarkerForLine(false, 0), "hanging bullets show one marker on the first wrapped line");
        int headerHeight = OnboardingLayout.stackedHeaderHeight(4, 1);
        var narrow = OnboardingLayout.at(176, 200, 0, 0, headerHeight);
        check(narrow.columnWidth() == 136, "minimum dialog leaves the full 136-pixel text column");
        check(narrow.textWidth(0) == 130 && narrow.textWidth(8) == 122,
                "paragraphs and hanging bullets wrap to their measured narrow-column widths");
        check(narrow.headerHeight() == 58 && narrow.columnY() == narrow.y() + 58,
                "long translated titles and a stacked page counter reserve their header space");
        check(narrow.columnY() + narrow.columnHeight() <= narrow.footerY(), "expanded header cannot overlap the footer");
        check(OnboardingLayout.clampScroll(300, 260, narrow.columnHeight()) == 260 - narrow.columnHeight(),
                "the 136-pixel column scrolls tall guide content after header growth");
        check(OnboardingLayout.reveal(0, 240, 20, narrow.columnHeight()) == 240 + 20 - narrow.columnHeight(),
                "keyboard focus reveal still reaches controls near the end of long content");
    }
}
