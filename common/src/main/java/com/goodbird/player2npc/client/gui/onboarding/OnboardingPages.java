package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.ExternalLinks;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.settings.PresetChoices;
import com.goodbird.player2npc.client.gui.settings.SettingResultText;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryGuideChoices;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/** Page content only; the screen owns geometry and clips every row. */
public final class OnboardingPages {
    public static final String KEY = "screen.player2npc.ui.onboarding.";
    public static final String UI = "screen.player2npc.ui.";
    private OnboardingPages() { }
    public interface Column {
        void text(Component text);
        void button(String id, Component title, boolean active, Runnable action);
        void toggle(String id, Component title, boolean on, boolean active, Component unknown, Runnable action);
        /**
         * A field for a number and its Save button, {@link #saveId}.
         *
         * @param shown the text in the field: the player's draft, or the saved number
         * @param empty what it means that the field is empty
         */
        void number(String id, Component title, Component saved, String shown, Component empty,
                    Consumer<String> typed, Runnable save);
        /** A line that follows the player's typing. It is told with its control, not as a change of the page. */
        default void live(String id, Component text, boolean problem) { text(text); }
        default void heading(Component text) { text(text); }
        default void intro(Component text) { text(text); }
        default void bullet(Component text) { text(text); }
        default void warning(Component text) { text(text); }
        default void assurance(Component text) { text(text); }
        default void status(Component text, boolean connected, boolean checking) { text(text); }
        default void gap(int pixels) { }
        default void explanation(String id, Component text) { text(text); }
        default void context(String id, Component... text) { }
    }
    public interface Context {
        OnboardingFlow flow();
        OnboardingControls controls();
        OnboardingLimits limits();
        /** The player opened this world on their own computer. */
        boolean hostsWorld();
        OnboardingConnectionProbe probe();
        TelemetryGuideChoices data();
        long tickNow();
        void refresh();
        void openDetails(TelemetryGuideChoices.Row row);
    }
    public static Component text(String key, Object... args) { return Component.translatable(KEY + key, args); }
    public static Component menuKey() { return Component.keybind("key.player2npc.open_character_screen"); }
    private static Component bold(Component text) { return text.copy().withStyle(ChatFormatting.BOLD); }
    static String saveId(String id) { return id + ".save"; }
    public static String title(int page) {
        return switch (OnboardingPage.of(page)) { case CONNECT -> "connect.title"; case ROUTING -> "routing.title";
            case COMPANIONS -> "companions.title"; case DATA -> "data.title"; case LIMITS -> "limits.title";
            case HELP -> "help.title"; };
    }
    public static void build(Context screen, Column column) {
        var flow = screen.flow(); var controls = screen.controls(); var probe = screen.probe();
        if (!flow.pageSaved()) column.text(text("page_not_saved"));
        if (screen.limits().lostAfterLeaving()) {
            column.warning(text("limits.not_saved", bold(menuKey()), bold(budgetTab())));
        }
        switch (OnboardingPage.of(flow.page())) {
            case CONNECT -> {
                column.text(text("connect.ai_chat"));
                column.context("authorize", text("connect.ai_chat"));
                if (probe.server()) {
                    column.heading(text("connect.server_heading"));
                    column.bullet(text("connect.server_app"));
                    column.bullet(text("connect.server_authorize"));
                    column.gap(3);
                    column.context("authorize", text("connect.server_heading"), text("connect.server_app"), text("connect.server_authorize"));
                } else {
                    column.intro(text("connect.one_way"));
                    column.heading(text("connect.app_heading"));
                    column.bullet(text("connect.app_download"));
                    column.bullet(text("connect.app_sign_in"));
                    column.gap(3);
                    column.button("app", text("connect.app_button"), true, () -> ExternalLinks.openUrl(ExternalLinks.PLAYER2_WEBSITE_URL));
                    column.context("app", text("connect.app_heading"), text("connect.app_download"), text("connect.app_sign_in"));
                    column.gap(6);
                    column.heading(text("connect.web_heading"));
                    column.bullet(text("connect.web_authorize"));
                    column.gap(3);
                }
                column.button("authorize", Component.translatable(UI + "action.authorize_mod"), !probe.connected(), probe::authorize);
                if (!probe.server()) column.context("authorize", text("connect.web_heading"), text("connect.web_authorize"));
                String status = probe.status();
                boolean connected = status.equals("connect.app_connected") || status.equals("connect.web_connected")
                        || status.equals("connect.server_connected");
                boolean checking = status.equals("connect.checking") || status.equals("connect.authorizing");
                Component statusText = text(status);
                column.status(statusText, connected, checking);
                column.context("authorize", statusText);
            }
            case ROUTING -> {
                column.intro(text("routing.intro"));
                column.text(text("routing.benefit"));
                setting(screen, column, OnboardingControls.ROUTING, UI + "settings.owner.modelRouting.title");
                Component onLabel = bold(text("routing.on_label"));
                Component offLabel = bold(text("routing.off_label"));
                column.bullet(text("routing.on", onLabel));
                column.bullet(text("routing.off", offLabel));
                column.gap(3);
                column.gap(7);
                column.context(OnboardingControls.ROUTING.action(), text("routing.intro"), text("routing.benefit"),
                        text("routing.on", onLabel), text("routing.off", offLabel));
                setting(screen, column, OnboardingControls.PRESET, UI + "settings.owner.suggestionPreset.title");
                column.warning(text("routing.web_warning"));
                column.context(OnboardingControls.PRESET.action(), text("routing.web_warning"));
                column.text(text("routing.later", bold(menuKey())));
            }
            case COMPANIONS -> {
                Map<String, String> fields = controls.snapshot(Player2NpcTab.BEHAVIOR);
                Component sharedScope = text("companions.shared_scope_heading");
                column.heading(sharedScope);
                setting(screen, column, OnboardingControls.CALL_BY_NAME, UI + "getting_started.call_by_name_chat");
                column.context(OnboardingControls.CALL_BY_NAME.action(), sharedScope);
                column.explanation(OnboardingControls.CALL_BY_NAME.action(), text("companions.call_by_name"));
                column.gap(7);
                setting(screen, column, OnboardingControls.CHUNKS, UI + "settings.pe.chunkLoadingEnabled.title");
                column.context(OnboardingControls.CHUNKS.action(), sharedScope);
                column.explanation(OnboardingControls.CHUNKS.action(), text("companions.chunks_help"));
                boolean all = fields != null && !"true".equals(fields.get("dedicatedServer"))
                        && "true".equals(fields.get("setting.pe.chunkLoadingGlobalOverride"));
                column.warning(text("companions.chunks_stopped"));
                column.context(OnboardingControls.CHUNKS.action(), text("companions.chunks_help"), text("companions.chunks_stopped"));
                if (all) {
                    column.warning(text("companions.chunks_forced"));
                    column.context(OnboardingControls.CHUNKS.action(), text("companions.chunks_forced"));
                } else {
                    column.text(text("companions.chunks_off_help"));
                    column.context(OnboardingControls.CHUNKS.action(), text("companions.chunks_off_help"));
                }
                column.gap(7);
                column.heading(text("companions.autonomy_scope"));
                setting(screen, column, OnboardingControls.AUTONOMY, KEY + "companions.autonomous");
                column.explanation(OnboardingControls.AUTONOMY.action(), text("companions.autonomous_scope_help"));
                Component joules = bold(text("companions.joules_label"));
                Component warning = text("companions.joules_warning", joules);
                column.warning(warning);
                column.context(OnboardingControls.AUTONOMY.action(), text("companions.autonomy_scope"),
                        text("companions.autonomous_scope_help"), warning);
            }
            case DATA -> {
                TelemetryGuideChoices data = screen.data();
                if (!data.uiEnabled()) {
                    column.text(text("data.no_ui"));
                    data.notices().forEach(column::text);
                    break;
                }
                column.intro(text("data.switch_intro"));
                Component detailsLabel = bold(text("data.details"));
                column.intro(text("data.details_intro", detailsLabel));
                column.heading(text("data.uploads_heading"));
                column.bullet(text("data.upload_account"));
                column.bullet(text("data.upload_session"));
                column.gap(3);
                Component uploadDetailsLabel = bold(text("data.details"));
                column.text(text("data.upload_details", uploadDetailsLabel));
                column.gap(7);
                column.context("reject", text("data.switch_intro"), text("data.details_intro", detailsLabel),
                        text("data.uploads_heading"), text("data.upload_account"), text("data.upload_session"),
                        text("data.upload_details", uploadDetailsLabel));
                data.lockReason().forEach(column::text);
                data.notices().forEach(column::text);
                for (var row : data.rows()) {
                    String id = "data." + row.category().name();
                    column.toggle(id, row.title(), row.on(), row.active(), null, () -> {
                        data.set(row.category(), !row.on(), saved -> screen.refresh());
                        screen.refresh();
                    });
                    if (row.reason() != null) column.explanation(id, row.reason());
                    if (!row.active() && row.reason() == null) {
                        if (data.saving()) column.explanation(id, Component.translatable(UI + "state.loading"));
                        else if (data.lockReason().isEmpty()) column.explanation(id, text("locked.unavailable"));
                        else data.lockReason().forEach(reason -> column.explanation(id, reason));
                    }
                    column.explanation(id, row.text());
                    if (row.warning() != null) {
                        column.warning(row.warning());
                        column.context(id, row.warning());
                    }
                    if (row.assurance() != null) {
                        column.assurance(row.assurance());
                        column.context(id, row.assurance());
                    }
                    column.context(id, text("data.upload_details", uploadDetailsLabel));
                    if (row.note() != null) column.explanation(id, row.note());
                    column.button(id + ".details", text("data.details"), row.detailsActive(), () -> screen.openDetails(row));
                    column.context(id + ".details", row.title(), row.text(),
                            row.warning() == null ? text("data.upload_details", uploadDetailsLabel) : row.warning(),
                            row.assurance() == null ? text("data.upload_details", uploadDetailsLabel) : row.assurance());
                    if (!row.detailsActive()) {
                        if (data.lockReason().isEmpty()) column.explanation(id + ".details", text("locked.unavailable"));
                        else data.lockReason().forEach(reason -> column.explanation(id + ".details", reason));
                    }
                    column.gap(6);
                }
                column.text(text("data.later_hint"));
            }
            case LIMITS -> limits(screen, column);
            case HELP -> {
                column.heading(text("help.keys_heading"));
                column.bullet(text("help.menu_key", bold(menuKey())));
                column.bullet(text("help.voice_key", bold(Component.keybind("key.player2npc.tts_toggle"))));
                column.bullet(text("help.talk_key", bold(Component.keybind("key.player2npc.stt_toggle"))));
                column.gap(3);
                column.gap(7);
                column.heading(text("help.contact_heading"));
                Component discordLabel = bold(text("help.discord_label"));
                Component curseForgeLabel = bold(text("help.curseforge_label"));
                column.bullet(text("help.discord_contact", discordLabel));
                column.bullet(text("help.curseforge_contact", curseForgeLabel));
                column.gap(3);
                column.button("website", text("help.website"), true, () -> ExternalLinks.openUrl(ExternalLinks.PLAYER2_WEBSITE_URL));
                column.button("discord", Component.translatable(UI + "action.player2_discord"), true,
                        () -> ExternalLinks.openUrl(ExternalLinks.PLAYER2_DISCORD_URL));
                column.context("discord", text("help.contact_heading"), text("help.discord_contact", discordLabel));
                if (flow.finishFailed()) column.text(text("finish_failed"));
                if (flow.finishing()) column.text(Component.translatable(UI + "state.loading"));
            }
        }
        if (OnboardingControls.tab(flow.page()) != null && controls.result() != null) {
            column.text("unavailable".equals(controls.result()) || "version_mismatch".equals(controls.result())
                    ? text("locked.unavailable") : SettingResultText.actionResultComponent(controls.result()));
        }
    }
    private static Component budgetTab() { return Component.translatable(UI + "tab.budget"); }
    /** Two limits only, both of them stops. The soft limits and the length of the time stay in the Budget tab. */
    private static void limits(Context screen, Column column) {
        var limits = screen.limits();
        boolean editable = limits.access() == OnboardingLimits.Access.EDITABLE;
        if (editable || limits.access() == OnboardingLimits.Access.LOADING) {
            column.intro(text("limits.intro"));
            column.text(text("limits.zero"));
        }
        switch (limits.access()) {
            case LOADING -> column.text(Component.translatable(UI + "state.loading"));
            case UNAVAILABLE -> column.text(text("locked.unavailable"));
            case READ_ONLY -> column.warning(Component.translatable("command.player2npc.budget.shared_host_or_op_required"));
            case LOAD_FAILED -> column.warning(SettingResultText.actionResultComponent("load_failed"));
            case EDITABLE -> column.text(text(!limits.shared() ? "limits.scope_own"
                    : screen.hostsWorld() ? "limits.scope_shared" : "limits.scope_server"));
        }
        if (limits.access() != OnboardingLimits.Access.LOADING && limits.access() != OnboardingLimits.Access.UNAVAILABLE) {
            int minutes = limits.windowMinutes();
            column.gap(7);
            limit(screen, column, OnboardingLimits.CALLS,
                    minutes == 60 ? text("limits.calls_hour") : text("limits.calls_minutes", String.valueOf(minutes)),
                    text("limits.calls_help"));
            column.gap(7);
            limit(screen, column, OnboardingLimits.JOULES, text("limits.joules"), text("limits.joules_help"));
        }
        if (!editable) return;
        column.gap(7);
        column.text(text("limits.later", bold(menuKey()), bold(budgetTab()),
                Component.translatable(UI + "budget.hard_calls"), Component.translatable(UI + "budget.hard_joules")));
    }
    private static void limit(Context screen, Column column, OnboardingLimits.Limit limit, Component title, Component help) {
        var limits = screen.limits();
        String id = "limits." + limit.id();
        boolean off = limits.saved(limit) == 0;
        Component saved = off ? text("limits.none") : Component.literal(String.valueOf(limits.saved(limit)));
        column.heading(title);
        if (limits.access() != OnboardingLimits.Access.EDITABLE) {
            column.intro(saved);
            column.text(help);
        } else {
            column.number(id, title, saved, limits.text(limit), off ? saved : Component.empty(),
                    typed -> { limits.type(limit, typed); screen.refresh(); },
                    () -> { limits.save(limit, screen.tickNow()); screen.refresh(); });
            limitStatus(limits, column, id, limit);
            column.explanation(id, help);
        }
        if (limits.soft(limit) > 0) {
            column.explanation(id, text("limits.soft_note", String.valueOf(limits.soft(limit)), bold(budgetTab())));
        }
    }
    /** At most one line under a field: what is wrong with the typed number, or what became of the last one. */
    private static void limitStatus(OnboardingLimits limits, Column column, String id, OnboardingLimits.Limit limit) {
        Component problem = switch (limits.problem(limit)) {
            case NONE -> null;
            case NOT_A_NUMBER -> text("limits.error_number");
            case TOO_HIGH -> text("limits.error_max", String.valueOf(limit.maximum()));
            case NOT_ABOVE_SOFT -> text("limits.error_soft", String.valueOf(limits.soft(limit)), bold(budgetTab()));
            case NOT_BELOW_SOFT -> text("limits.error_soft_joules", String.valueOf(limits.soft(limit)), bold(budgetTab()));
        };
        String result = limits.result(limit);
        if (limits.waiting(limit) && !limits.changed(limit)) {
            column.live(id, Component.translatable(UI + "state.loading"), false);
        } else if (problem != null) {
            column.live(id, problem, true);
        } else if (OnboardingLimits.OK.equals(result)) {
            Component done = SettingResultText.actionResultComponent(result);
            column.status(done, true, false);
            column.context(id, done);
        } else if (OnboardingLimits.UNCHANGED.equals(result)) {
            column.explanation(id, text("limits.unchanged"));
        } else if (result != null) {
            Component failed = OnboardingLimits.UNAVAILABLE.equals(result) ? text("locked.unavailable")
                    : "invalid_value".equals(result) ? text("limits.refused", bold(budgetTab()))
                    : SettingResultText.actionResultComponent(result);
            column.warning(failed);
            column.context(id, failed);
        } else if (limits.changed(limit)) {
            column.live(id, text("limits.unsaved", bold(Component.translatable(UI + "action.save")), bold(text("next")),
                    bold(Component.translatable(UI + "action.back"))), false);
        }
    }
    private static void setting(Context screen, Column column, OnboardingControls.Entry entry, String title) {
        var view = screen.controls().view(entry);
        Runnable action = () -> { screen.controls().press(entry, screen.tickNow()); screen.refresh(); };
        if (entry == OnboardingControls.PRESET) {
            var fields = screen.controls().snapshot(entry.tab());
            var choices = PresetChoices.read(fields == null ? Map.of() : fields, "suggestionPreset");
            Component heading = Component.translatable(title);
            column.heading(heading);
            column.context(entry.action(), heading);
            column.button(entry.action(), PresetChoices.current(choices, view.value()).label(), view.active(), action);
        } else {
            boolean known = "true".equals(view.value()) || "false".equals(view.value());
            column.toggle(entry.action(), Component.translatable(title), "true".equals(view.value()), view.active(),
                    known ? null : text("locked.unavailable"), action);
        }
        if (view.reason() != null) column.explanation(entry.action(), Component.translatable(view.reason()));
    }
}
