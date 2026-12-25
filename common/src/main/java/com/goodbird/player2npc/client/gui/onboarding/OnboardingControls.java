package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.ChunkLoadingRowLocks;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.settings.PresetChoices;
import com.goodbird.player2npc.client.gui.settings.SettingAccess;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingsCatalog;
import com.goodbird.player2npc.companion.onboarding.AutonomyWiring;
import com.goodbird.player2npc.companion.onboarding.OnboardingPage;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** The one table used by page controls and tests. Values are never changed optimistically. */
public final class OnboardingControls {
    public record Entry(String id, Player2NpcTab tab) {
        public String field() { return "setting." + id; }
        public String action() { return "set." + id; }
    }
    public static final Entry ROUTING = new Entry("owner.modelRouting", Player2NpcTab.PROFILES_MODELS);
    public static final Entry PRESET = new Entry("owner.suggestionPreset", Player2NpcTab.PROFILES_MODELS);
    public static final Entry CALL_BY_NAME = new Entry("server.callByNameChat", Player2NpcTab.BEHAVIOR);
    public static final Entry CHUNKS = new Entry("pe.chunkLoadingEnabled", Player2NpcTab.BEHAVIOR);
    public static final Entry AUTONOMY = new Entry(AutonomyWiring.FIELD.substring("setting.".length()), Player2NpcTab.BEHAVIOR);
    public static final List<Entry> ALL = List.of(ROUTING, PRESET, CALL_BY_NAME, CHUNKS, AUTONOMY);
    public record View(String value, boolean active, String reason) { }
    public interface Port {
        void send(Player2NpcTab tab, String action, String value);
        void request(Player2NpcTab tab);
    }
    private final Port port;
    private final Map<Player2NpcTab, Map<String, String>> snapshots = new EnumMap<>(Player2NpcTab.class);
    private Player2NpcTab waiting;
    private Player2NpcTab timedOut;
    private long sentAt;
    private String result;

    public OnboardingControls(Port port) { this.port = port; }
    public void reset() { snapshots.clear(); waiting = null; timedOut = null; result = null; }
    public void open(int page) {
        Player2NpcTab tab = tab(page);
        result = null;
        if (tab != null) port.request(tab);
    }
    public static Player2NpcTab tab(int page) {
        return OnboardingPage.ROUTING.is(page) ? Player2NpcTab.PROFILES_MODELS
                : OnboardingPage.COMPANIONS.is(page) ? Player2NpcTab.BEHAVIOR : null;
    }
    public void accept(Player2NpcTab tab, Map<String, String> fields) {
        boolean mismatch = tab == Player2NpcTab.UNKNOWN && "version_mismatch".equals(fields.get("state"));
        if (mismatch) {
            snapshots.put(Player2NpcTab.BEHAVIOR, Map.copyOf(fields));
            snapshots.put(Player2NpcTab.PROFILES_MODELS, Map.copyOf(fields));
        } else if (tab == Player2NpcTab.BEHAVIOR || tab == Player2NpcTab.PROFILES_MODELS) {
            snapshots.put(tab, Map.copyOf(fields));
            if (timedOut == tab) timedOut = null;
        }
        if (waiting != null && (mismatch || tab == waiting && fields.containsKey("actionResult"))) {
            result = mismatch ? "version_mismatch" : fields.get("actionResult");
            waiting = null;
        }
    }
    public boolean tick(long tick) {
        if (waiting == null || tick - sentAt < 100) return false;
        timedOut = waiting;
        waiting = null;
        result = "unavailable";
        port.request(timedOut);
        return true;
    }
    public Map<String, String> snapshot(Player2NpcTab tab) { return snapshots.get(tab); }
    public boolean waiting() { return waiting != null; }
    public String result() { return result; }
    public View view(Entry entry) {
        Map<String, String> fields = snapshots.get(entry.tab());
        String value = fields == null ? "" : fields.getOrDefault(entry.field(), "");
        String reason;
        boolean active;
        if (entry == AUTONOMY) {
            AutonomySwitchState state = AutonomySwitchState.read(fields);
            value = fields == null ? "" : fields.getOrDefault(entry.field(), "");
            active = state.active(); reason = state.reason();
        } else if (fields == null) {
            active = false; reason = "screen.player2npc.ui.state.loading";
        } else if ("version_mismatch".equals(fields.get("state")) || !fields.containsKey(entry.field())) {
            active = false; reason = OnboardingPages.KEY + "locked.unavailable";
        } else {
            var definition = GuiSettingsCatalog.find(entry.id()).orElseThrow();
            value = ChunkLoadingRowLocks.shownValue(definition, fields);
            active = SettingAccess.canEdit(definition, fields);
            reason = SettingAccess.lockReason(definition, fields).orElse(null);
            if (entry == PRESET && !PresetChoices.read(fields, "suggestionPreset").available()) {
                active = false;
                if (reason == null) reason = OnboardingPages.KEY + "locked.unavailable";
            }
            if (active && entry == ROUTING && "true".equals(fields.get("settingsLoadFailed.owner"))) {
                reason = OnboardingPages.KEY + "settings_unreadable";
            }
        }
        if (waiting != null) { active = false; reason = "screen.player2npc.ui.state.loading"; }
        if (timedOut == entry.tab()) { active = false; reason = OnboardingPages.KEY + "locked.unavailable"; }
        return new View(value, active, reason);
    }
    public boolean press(Entry entry, long tick) {
        View view = view(entry);
        if (!view.active()) return false;
        String next = entry == PRESET
                ? PresetChoices.next(PresetChoices.read(snapshots.get(entry.tab()), "suggestionPreset"), view.value())
                : String.valueOf(!Boolean.parseBoolean(view.value()));
        waiting = entry.tab(); sentAt = tick; result = null;
        try { port.send(entry.tab(), entry.action(), next); }
        catch (RuntimeException failure) { waiting = null; timedOut = entry.tab(); result = "unavailable"; }
        return true;
    }
}
