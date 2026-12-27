package com.goodbird.player2npc.companion.gui.settings;

import com.goodbird.player2npc.client.gui.ChunkLoadingRowLocks;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.onboarding.OnboardingControls;
import com.goodbird.player2npc.client.gui.onboarding.OnboardingPages;
import com.goodbird.player2npc.client.gui.settings.SettingAccess;
import com.google.gson.JsonParser;
import com.player2.playerengine.PlayerEnginePaths;
import com.player2.playerengine.PlayerEngineSettingsAdminService;
import com.player2.playerengine.player2api.config.Player2ServerConfigAdminService;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;

public final class OnboardingControlsSelfTest {
    private static final class Port implements OnboardingControls.Port {
        final List<String> sent = new ArrayList<>();
        @Override public void send(Player2NpcTab tab, String action, String value) { sent.add(tab + ":" + action + ":" + value); }
        @Override public void request(Player2NpcTab tab) { }
    }
    public static void main(String[] args) throws Exception {
        for (var entry : OnboardingControls.ALL) {
            if (entry == OnboardingControls.AUTONOMY) continue; // Team B's catalogue is deliberately absent.
            var definition = GuiSettingsCatalog.find(entry.id()).orElseThrow();
            check(entry.tab().wireName().equals(definition.tabWireName()) && entry.action().equals(definition.action())
                    && entry.field().equals(definition.snapshotField()), "one live catalogue contract " + entry.id());
        }
        locks(); waiting();
        Path root = Files.createTempDirectory(Files.createDirectories(Path.of("build")), "onboarding-controls-");
        try { ownerWriters(root); sharedWriters(root); }
        finally { try (var paths = Files.walk(root)) { paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); } }
        System.out.println("onboardingControlsSelfTest: passed");
    }
    private static void locks() {
        var controls = new OnboardingControls(new Port());
        for (var entry : OnboardingControls.ALL) check(!controls.view(entry).active() && controls.view(entry).reason().endsWith("state.loading"), "missing snapshot locks " + entry.id());
        for (boolean dedicated : new boolean[]{false, true}) for (boolean allowed : new boolean[]{false, true})
            for (boolean serverRule : new boolean[]{false, true}) {
                var fields = new LinkedHashMap<String, String>();
                fields.put("dedicatedServer", String.valueOf(dedicated));
                fields.put("canManageGlobal", String.valueOf(allowed));
                fields.put(OnboardingControls.CALL_BY_NAME.field(), "true");
                fields.put(OnboardingControls.CHUNKS.field(), "false");
                fields.put("setting.server.serverOverridesChunkLoading", String.valueOf(serverRule));
                fields.put("setting.server.serverChunkLoadingEnabled", "true");
                controls.accept(Player2NpcTab.BEHAVIOR, fields);
                var chat = controls.view(OnboardingControls.CALL_BY_NAME); var chunks = controls.view(OnboardingControls.CHUNKS);
                check(chat.active() == allowed, "host/operator and guest chat");
                check(chunks.active() == (allowed && !(dedicated && serverRule)), "host, LAN guests and dedicated chunk matrix");
                if (dedicated && serverRule) check(ChunkLoadingRowLocks.SERVER_DECIDES.equals(chunks.reason()) && chunks.value().equals("true"), "server rule value and reason");
                else if (!allowed) check(SettingAccess.HOST_OR_OPERATOR_REASON.equals(chunks.reason()), "host/operator reason");
                if (!dedicated) check(!ChunkLoadingRowLocks.SERVER_DECIDES.equals(chunks.reason()), "no server-decides on LAN");
            }
        controls.accept(Player2NpcTab.PROFILES_MODELS, Map.of("canManageOwner", "true", OnboardingControls.ROUTING.field(), "false", OnboardingControls.PRESET.field(), "budget-a"));
        check(controls.view(OnboardingControls.ROUTING).active(), "own routing editable");
        check(!controls.view(OnboardingControls.PRESET).active() && SettingAccess.ROUTING_OFF_REASON.equals(controls.view(OnboardingControls.PRESET).reason()), "routing off preserves preset and explains lock");
    }
    private static void waiting() {
        var port = new Port(); var controls = new OnboardingControls(port);
        Map<String, String> fields = Map.of("canManageGlobal", "true", OnboardingControls.CALL_BY_NAME.field(), "true", OnboardingControls.CHUNKS.field(), "true", "dedicatedServer", "false");
        controls.accept(Player2NpcTab.BEHAVIOR, fields);
        check(controls.press(OnboardingControls.CHUNKS, 0), "usable click sends");
        check(controls.view(OnboardingControls.CHUNKS).value().equals("true"), "click never changes shown value");
        check(!controls.press(OnboardingControls.CALL_BY_NAME, 1) && port.sent.size() == 1, "second click serialized");
        controls.accept(Player2NpcTab.BEHAVIOR, fields);
        check(controls.waiting(), "ordinary snapshot cannot acknowledge edit");
        check(!controls.tick(99) && controls.tick(100) && !controls.view(OnboardingControls.CHUNKS).active(), "timeout refreshes and shows unavailable");
        controls.accept(Player2NpcTab.BEHAVIOR, fields);
        check(controls.view(OnboardingControls.CHUNKS).active(), "fresh answer unlocks");
        controls.press(OnboardingControls.CHUNKS, 101);
        controls.accept(Player2NpcTab.UNKNOWN, Map.of("state", "version_mismatch"));
        check(!controls.waiting() && !controls.view(OnboardingControls.CHUNKS).active(), "UNKNOWN mismatch ends wait");
        controls.reset(); check(controls.snapshot(Player2NpcTab.BEHAVIOR) == null && !controls.waiting(), "quit forgets everything");
    }
    private static void ownerWriters(Path root) throws Exception {
        Path path = root.resolve("user-settings.json"); UUID owner = new UUID(0, 1);
        ModelSuggestionStore.reload(root.resolve("models"));
        for (String raw : List.of("{\"autoRespawn\":{},\"modelRouting\":false}", "[]", "{\"modelRouting\":true}")) {
            Files.writeString(path, raw);
            boolean damaged = raw.equals("[]");
            for (boolean on : new boolean[]{true, false}) {
                var before = OwnerUserGuiSettings.snapshot(path);
                var fields = new LinkedHashMap<String, String>();
                fields.put("canManageOwner", "true");
                fields.put("settingsLoadFailed.owner", String.valueOf(before.loadFailed()));
                fields.put(OnboardingControls.ROUTING.field(), before.values().get("modelRouting"));
                var controls = new OnboardingControls(new Port()); controls.accept(Player2NpcTab.PROFILES_MODELS, fields);
                check(controls.view(OnboardingControls.ROUTING).active(), "damaged owner file remains editable");
                check((OnboardingPages.KEY + "settings_unreadable").equals(controls.view(OnboardingControls.ROUTING).reason()) == before.loadFailed(), "real unreadable notice");
                check(OwnerUserGuiSettings.update(path, owner, owner, "modelRouting", String.valueOf(on)).success(), "own writer saves routing");
                check(OwnerUserGuiSettings.snapshot(path).values().get("modelRouting").equals(String.valueOf(on)), "stored routing");
                if (raw.contains("autoRespawn")) check(JsonParser.parseString(Files.readString(path)).getAsJsonObject().get("autoRespawn").isJsonObject(), "malformed other key preserved");
            }
            Path corrupt = path.resolveSibling("user-settings.json.corrupt");
            check(Files.exists(corrupt) == damaged, "backup only for non-object");
            if (damaged) { check(Files.readString(corrupt).equals(raw), "backup exact old bytes"); Files.delete(corrupt); }
        }
        for (String preset : List.of("budget-a", "performance-a")) {
            check(OwnerUserGuiSettings.update(path, owner, owner, "suggestionPreset", preset).success(), "preset uses its writer");
            check(OwnerUserGuiSettings.snapshot(path).values().get("suggestionPreset").equals(preset), "preset persists");
        }
    }
    private static void sharedWriters(Path root) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        String oldPaths = System.getProperty("playerengine.selftest.paths"); String oldRoot = System.getProperty("playerengine.selftest.root");
        System.setProperty("playerengine.selftest.paths", "true"); System.setProperty("playerengine.selftest.root", root.toAbsolutePath().toString());
        try {
            Path companion = root.resolve("chunk_loading.json"); Files.writeString(companion, "{\"enabled\":true,\"range\":3}");
            byte[] companionBytes = Files.readAllBytes(companion);
            Files.writeString(PlayerEnginePaths.userFile("playerengine_settings.json"), "{\"chunkLoadingEnabled\":true,\"chunkLoadingGlobalOverride\":true}");
            var serverWrite = Player2ServerConfigAdminService.class.getDeclaredMethod("updateForSelfTest", String.class, String.class);
            serverWrite.setAccessible(true);
            for (boolean on : new boolean[]{false, true}) {
                var outcome = PlayerEngineSettingsAdminService.update("chunkLoadingEnabled", String.valueOf(on), BlockPos.ZERO);
                check(outcome != PlayerEngineSettingsAdminService.UpdateResult.SAVE_FAILED && outcome != PlayerEngineSettingsAdminService.UpdateResult.INVALID_VALUE, "chunk production writer " + outcome);
                var saved = JsonParser.parseString(Files.readString(PlayerEnginePaths.userFile("playerengine_settings.json"))).getAsJsonObject();
                check(saved.get("chunkLoadingEnabled").getAsBoolean() == on && saved.get("chunkLoadingGlobalOverride").getAsBoolean(), "chunk switch leaves override");
                check(Arrays.equals(companionBytes, Files.readAllBytes(companion)), "companion record unchanged byte for byte");
                Object result = serverWrite.invoke(null, "callByNameChat", String.valueOf(on));
                check(result.toString().equals("OK"), "server production writer " + result);
                check(Player2ServerConfigHolder.freshLoadResult().config().isCallByNameChat() == on, "call-by-name persists");
            }
        } finally {
            if (oldPaths == null) System.clearProperty("playerengine.selftest.paths"); else System.setProperty("playerengine.selftest.paths", oldPaths);
            if (oldRoot == null) System.clearProperty("playerengine.selftest.root"); else System.setProperty("playerengine.selftest.root", oldRoot);
        }
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
