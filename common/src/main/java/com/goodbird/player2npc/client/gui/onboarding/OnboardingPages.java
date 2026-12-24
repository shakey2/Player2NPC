package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.ExternalLinks;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.settings.PresetChoices;
import com.goodbird.player2npc.client.gui.settings.SettingResultText;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryGuideChoices;
import java.util.Map;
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
        default void explanation(String id, Component text) { text(text); }
        default void context(String id, Component... text) { }
    }
    public interface Context {
        OnboardingFlow flow();
        OnboardingControls controls();
        OnboardingConnectionProbe probe();
        TelemetryGuideChoices data();
        long tickNow();
        void refresh();
        void openDetails(TelemetryGuideChoices.Row row);
    }
    public static Component text(String key, Object... args) { return Component.translatable(KEY + key, args); }
    public static Component menuKey() { return Component.keybind("key.player2npc.open_character_screen"); }
    public static String title(int page) {
        return switch (page) { case 1 -> "connect.title"; case 2 -> "routing.title";
            case 3 -> "companions.title"; case 4 -> "data.title"; default -> "help.title"; };
    }
    public static void build(Context screen, Column column) {
        var flow = screen.flow(); var controls = screen.controls(); var probe = screen.probe();
        if (!flow.pageSaved()) column.text(text("page_not_saved"));
        switch (flow.page()) {
            case 1 -> {
                if (probe.server()) column.text(text("connect.server_side"));
                else {
                    column.text(text("connect.intro"));
                    column.text(text("connect.app_help"));
                }
                column.button("app", text("connect.app_button"), true, () -> ExternalLinks.openUrl(ExternalLinks.PLAYER2_WEBSITE_URL));
                column.context("app", text(probe.server() ? "connect.server_side" : "connect.app_help"));
                if (!probe.server()) column.text(text("connect.web_help"));
                column.button("authorize", Component.translatable(UI + "action.authorize_mod"), !probe.connected(), probe::authorize);
                column.context("authorize", text(probe.server() ? "connect.server_side" : "connect.web_help"));
                column.explanation("authorize", text(probe.status()));
            }
            case 2 -> {
                column.text(text("routing.description"));
                setting(screen, column, OnboardingControls.ROUTING, UI + "settings.owner.modelRouting.title");
                column.context(OnboardingControls.ROUTING.action(), text("routing.description"));
                column.explanation(OnboardingControls.ROUTING.action(), text("routing.off_help"));
                setting(screen, column, OnboardingControls.PRESET, UI + "settings.owner.suggestionPreset.title");
                column.text(text("routing.web"));
                column.context(OnboardingControls.PRESET.action(), text("routing.description"), text("routing.web"));
                column.text(text("routing.later", menuKey()));
            }
            case 3 -> {
                setting(screen, column, OnboardingControls.CALL_BY_NAME, UI + "getting_started.call_by_name_chat");
                column.explanation(OnboardingControls.CALL_BY_NAME.action(), text("companions.call_by_name_help"));
                setting(screen, column, OnboardingControls.CHUNKS, UI + "settings.pe.chunkLoadingEnabled.title");
                column.explanation(OnboardingControls.CHUNKS.action(), text("companions.chunks_help"));
                Map<String, String> fields = controls.snapshot(Player2NpcTab.BEHAVIOR);
                boolean all = fields != null && !"true".equals(fields.get("dedicatedServer"))
                        && "true".equals(fields.get("setting.pe.chunkLoadingGlobalOverride"));
                column.explanation(OnboardingControls.CHUNKS.action(), text(all ? "companions.chunks_warning_all" : "companions.chunks_warning"));
                column.text(text("companions.shared_scope"));
                column.context(OnboardingControls.CALL_BY_NAME.action(), text("companions.shared_scope"));
                column.context(OnboardingControls.CHUNKS.action(), text("companions.shared_scope"));
                setting(screen, column, OnboardingControls.AUTONOMY, KEY + "companions.autonomous");
                column.explanation(OnboardingControls.AUTONOMY.action(), text("companions.autonomous_help"));
                column.explanation(OnboardingControls.AUTONOMY.action(), text("companions.autonomous_warning"));
            }
            case 4 -> {
                TelemetryGuideChoices data = screen.data();
                if (!data.uiEnabled()) {
                    column.text(text("data.no_ui"));
                    data.notices().forEach(column::text);
                    break;
                }
                column.text(text("data.intro"));
                column.text(text("data.shared"));
                column.context("reject", text("data.intro"), text("data.shared"));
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
                    column.context(id, text("data.shared"));
                    if (row.note() != null) column.explanation(id, row.note());
                    column.button(id + ".details", text("data.details"), row.detailsActive(), () -> screen.openDetails(row));
                    column.context(id + ".details", row.title(), row.text(), text("data.shared"));
                    if (!row.detailsActive()) {
                        if (data.lockReason().isEmpty()) column.explanation(id + ".details", text("locked.unavailable"));
                        else data.lockReason().forEach(reason -> column.explanation(id + ".details", reason));
                    }
                }
                column.text(text("data.later"));
            }
            case 5 -> {
                column.text(text("help.menu_key", menuKey()));
                column.text(text("help.voice_key", Component.keybind("key.player2npc.tts_toggle")));
                column.text(text("help.talk_key", Component.keybind("key.player2npc.stt_toggle")));
                column.text(text("help.contact"));
                column.text(text("help.curseforge"));
                column.button("website", text("help.website"), true, () -> ExternalLinks.openUrl(ExternalLinks.PLAYER2_WEBSITE_URL));
                column.button("discord", Component.translatable(UI + "action.player2_discord"), true,
                        () -> ExternalLinks.openUrl(ExternalLinks.PLAYER2_DISCORD_URL));
                column.context("discord", text("help.contact"));
                if (flow.finishFailed()) column.text(text("finish_failed"));
                if (flow.finishing()) column.text(Component.translatable(UI + "state.loading"));
            }
            default -> throw new IllegalStateException("invalid page");
        }
        if ((flow.page() == 2 || flow.page() == 3) && controls.result() != null) {
            column.text("unavailable".equals(controls.result()) || "version_mismatch".equals(controls.result())
                    ? text("locked.unavailable") : SettingResultText.actionResultComponent(controls.result()));
        }
    }
    private static void setting(Context screen, Column column, OnboardingControls.Entry entry, String title) {
        var view = screen.controls().view(entry);
        Runnable action = () -> { screen.controls().press(entry, screen.tickNow()); screen.refresh(); };
        if (entry == OnboardingControls.PRESET) {
            var fields = screen.controls().snapshot(entry.tab());
            var choices = PresetChoices.read(fields == null ? Map.of() : fields, "suggestionPreset");
            column.text(Component.translatable(title));
            column.button(entry.action(), PresetChoices.current(choices, view.value()).label(), view.active(), action);
        } else {
            boolean known = "true".equals(view.value()) || "false".equals(view.value());
            column.toggle(entry.action(), Component.translatable(title), "true".equals(view.value()), view.active(),
                    known ? null : text("locked.unavailable"), action);
        }
        if (view.reason() != null) column.explanation(entry.action(), Component.translatable(view.reason()));
    }
}
