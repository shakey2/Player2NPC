package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.ExternalLinks;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.settings.PresetChoices;
import com.goodbird.player2npc.client.gui.settings.SettingResultText;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryGuideChoices;
import java.util.Map;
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
        OnboardingConnectionProbe probe();
        TelemetryGuideChoices data();
        long tickNow();
        void refresh();
        void openDetails(TelemetryGuideChoices.Row row);
    }
    public static Component text(String key, Object... args) { return Component.translatable(KEY + key, args); }
    public static Component menuKey() { return Component.keybind("key.player2npc.open_character_screen"); }
    private static Component bold(Component text) { return text.copy().withStyle(ChatFormatting.BOLD); }
    public static String title(int page) {
        return switch (page) { case 1 -> "connect.title"; case 2 -> "routing.title";
            case 3 -> "companions.title"; case 4 -> "data.title"; default -> "help.title"; };
    }
    public static void build(Context screen, Column column) {
        var flow = screen.flow(); var controls = screen.controls(); var probe = screen.probe();
        if (!flow.pageSaved()) column.text(text("page_not_saved"));
        switch (flow.page()) {
            case 1 -> {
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
            case 2 -> {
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
            case 3 -> {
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
            case 4 -> {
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
            case 5 -> {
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
