package com.goodbird.player2npc.companion;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.player2.playerengine.autonomy.AutonomyPolicy;
import com.player2.playerengine.autonomy.CompanionAutonomy;
import com.player2.playerengine.autonomy.OwnerOverride;
import com.player2.playerengine.player2api.Player2NpcOwnerSettingsReader;
import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Deterministic persistence checks for owner settings and command-language policy. */
public final class OwnerUserSettingsStorageSelfTest {
    private OwnerUserSettingsStorageSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        runAll();
        System.out.println("OwnerUserSettingsStorageSelfTest: all checks passed");
    }

    public static void runAll() throws Exception {
        Path root = Files.createTempDirectory("player2npc-owner-settings-");
        try {
            unknownKeysAndCommandLanguageSurviveAtomicSave(root);
            staleCommandLanguageSurvivesUnrelatedSave(root);
            plainRoutingKeysSurviveSnapshotWriters(root);
            corruptInputIsReadOnlyUntilExplicitSave(root);
            modelRoutingKeyRules(root);
            allowlistIsExact();
            damagedFileReplacedByAnotherSettingKeepsAutonomyOff(root);
            badValueOfAnotherKeyLeavesTheOverride(root);
        } finally {
            try (var paths = Files.walk(root)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception error) {
                        throw new AssertionError("failed to clean self-test path " + path, error);
                    }
                });
            }
        }
    }

    private static void plainRoutingKeysSurviveSnapshotWriters(Path root) throws Exception {
        Path path = root.resolve("owners/routing/user-settings.json");
        Files.createDirectories(path.getParent());
        OwnerUserSettingsStorage.Snapshot initial = new OwnerUserSettingsStorage.Snapshot(
                OwnerUserSettingsStorage.ListMode.BLACKLIST, OwnerUserSettingsStorage.ListMode.WHITELIST,
                true, true, false, "de_de");
        OwnerUserSettingsStorage.saveSnapshot(path, initial);
        JsonObject withUnknown = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        withUnknown.addProperty("futureSetting", "keep");
        Files.writeString(path, withUnknown.toString(), StandardCharsets.UTF_8);
        JsonObject snapshotBeforePlainWrite = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
                .getAsJsonObject();
        OwnerUserSettingsStorage.savePlainKey(path, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET,
                new com.google.gson.JsonPrimitive("performance-b"));
        OwnerUserSettingsStorage.savePlainKey(path, OwnerUserSettingsStorage.KEY_SURGE_ROUTING,
                new com.google.gson.JsonPrimitive(false));
        JsonObject beforePlainWrite = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
                .getAsJsonObject();
        for (String key : List.of(OwnerUserSettingsStorage.KEY_USER_LIST_MODE,
                OwnerUserSettingsStorage.KEY_BOT_LIST_MODE, OwnerUserSettingsStorage.KEY_AUTO_EQUIP_ARMOR,
                OwnerUserSettingsStorage.KEY_AUTO_RESPAWN, OwnerUserSettingsStorage.KEY_BOT_PERMADEATH,
                OwnerUserSettingsStorage.KEY_COMMAND_LANGUAGE)) {
            check(snapshotBeforePlainWrite.get(key).equals(beforePlainWrite.get(key)),
                    "plain-key writes preserve snapshot key " + key);
        }

        List<OwnerUserSettingsStorage.Snapshot> snapshots = List.of(
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.BLACKLIST,
                        OwnerUserSettingsStorage.ListMode.WHITELIST, false, true, false, "de_de"),
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.WHITELIST,
                        OwnerUserSettingsStorage.ListMode.WHITELIST, false, true, false, "de_de"),
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.WHITELIST,
                        OwnerUserSettingsStorage.ListMode.BLACKLIST, false, true, false, "de_de"),
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.WHITELIST,
                        OwnerUserSettingsStorage.ListMode.BLACKLIST, true, true, false, "de_de"),
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.WHITELIST,
                        OwnerUserSettingsStorage.ListMode.BLACKLIST, true, false, false, "de_de"),
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.WHITELIST,
                        OwnerUserSettingsStorage.ListMode.BLACKLIST, true, false, true, "de_de"),
                new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.WHITELIST,
                        OwnerUserSettingsStorage.ListMode.BLACKLIST, true, false, true, "fr_fr"));
        for (OwnerUserSettingsStorage.Snapshot snapshot : snapshots) {
            OwnerUserSettingsStorage.saveSnapshot(path, snapshot);
            JsonObject saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            check("performance-b".equals(saved.get(OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET).getAsString()),
                    "snapshot writer preserves suggestionPreset");
            check(!saved.get(OwnerUserSettingsStorage.KEY_SURGE_ROUTING).getAsBoolean(),
                    "snapshot writer preserves surgeRouting");
        }
        JsonObject saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        check("fr_fr".equals(saved.get("commandLanguage").getAsString()),
                "plain-key writer leaves the six snapshot keys alone");
        check("keep".equals(saved.get("futureSetting").getAsString()),
                "plain-key writer preserves other unknown keys");

        Path nullSet = root.resolve("owners/null-set/user-settings.json");
        Files.createDirectories(nullSet.getParent());
        OwnerUserSettingsStorage.saveSnapshot(nullSet, new OwnerUserSettingsStorage.Snapshot(
                OwnerUserSettingsStorage.ListMode.BLACKLIST, OwnerUserSettingsStorage.ListMode.BLACKLIST,
                true, true, true, "follow_minecraft"));
        OwnerUserSettingsStorage.saveSnapshot(nullSet, new OwnerUserSettingsStorage.Snapshot(
                OwnerUserSettingsStorage.ListMode.BLACKLIST, OwnerUserSettingsStorage.ListMode.BLACKLIST,
                true, true, null, "follow_minecraft"));
        JsonObject nullAfterTrue = JsonParser.parseString(Files.readString(nullSet, StandardCharsets.UTF_8))
                .getAsJsonObject();
        check(nullAfterTrue.get(OwnerUserSettingsStorage.KEY_BOT_PERMADEATH).getAsBoolean(),
                "null permadeath keeps a previously saved true value");
        Path nullAbsent = root.resolve("owners/null-absent/user-settings.json");
        Files.createDirectories(nullAbsent.getParent());
        OwnerUserSettingsStorage.saveSnapshot(nullAbsent, OwnerUserSettingsStorage.Snapshot.defaults());
        check(!JsonParser.parseString(Files.readString(nullAbsent, StandardCharsets.UTF_8)).getAsJsonObject()
                        .has(OwnerUserSettingsStorage.KEY_BOT_PERMADEATH),
                "null permadeath stays absent in a fresh file");
    }

    private static void staleCommandLanguageSurvivesUnrelatedSave(Path root) throws Exception {
        Path path = root.resolve("owners/stale/user-settings.json");
        Files.createDirectories(path.getParent());
        Files.writeString(path,
                "{\"futureSetting\":\"keep-me\",\"commandLanguage\":\"legacy_locale\"}",
                StandardCharsets.UTF_8);

        OwnerUserSettingsStorage.Snapshot stale = OwnerUserSettingsStorage.loadResult(path).snapshot();
        check("legacy_locale".equals(stale.commandLanguage()), "stale locale remains observable");
        OwnerUserSettingsStorage.saveSnapshot(path, new OwnerUserSettingsStorage.Snapshot(
                stale.userListMode(), stale.botListMode(), false, stale.autoRespawn(),
                stale.botPermadeath(), stale.commandLanguage()));
        JsonObject saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        check("legacy_locale".equals(saved.get(OwnerUserSettingsStorage.KEY_COMMAND_LANGUAGE).getAsString()),
                "unrelated save preserves stale locale until explicit correction");
        check("keep-me".equals(saved.get("futureSetting").getAsString()),
                "unrelated save preserves unknown fields beside stale locale");

        boolean rejected = false;
        try {
            OwnerUserSettingsStorage.saveSnapshot(root.resolve("owners/new/user-settings.json"),
                    new OwnerUserSettingsStorage.Snapshot(OwnerUserSettingsStorage.ListMode.BLACKLIST,
                            OwnerUserSettingsStorage.ListMode.BLACKLIST, true, true, null, "legacy_locale"));
        } catch (IOException expected) {
            rejected = true;
        }
        check(rejected, "new stale locale cannot be introduced");
    }

    private static void unknownKeysAndCommandLanguageSurviveAtomicSave(Path root) throws Exception {
        Path path = root.resolve("owners/test/user-settings.json");
        Files.createDirectories(path.getParent());
        Files.writeString(path,
                "{\"futureSetting\":\"keep-me\",\"commandLanguage\":\"de_de\"}",
                StandardCharsets.UTF_8);

        OwnerUserSettingsStorage.Snapshot current = OwnerUserSettingsStorage.loadResult(path).snapshot();
        check("de_de".equals(current.commandLanguage()), "existing command language loads exactly");
        OwnerUserSettingsStorage.saveSnapshot(path, new OwnerUserSettingsStorage.Snapshot(
                OwnerUserSettingsStorage.ListMode.WHITELIST,
                OwnerUserSettingsStorage.ListMode.BLACKLIST,
                false,
                true,
                null,
                "fr_fr"));

        JsonObject saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        check("keep-me".equals(saved.get("futureSetting").getAsString()), "unknown key is retained");
        check("fr_fr".equals(saved.get(OwnerUserSettingsStorage.KEY_COMMAND_LANGUAGE).getAsString()),
                "command language is replaced atomically");
        try (var files = Files.list(path.getParent())) {
            check(files.noneMatch(candidate -> candidate.getFileName().toString().endsWith(".tmp")),
                    "temporary file is removed after commit");
        }
    }

    private static void corruptInputIsReadOnlyUntilExplicitSave(Path root) throws Exception {
        Path path = root.resolve("owners/corrupt/user-settings.json");
        Files.createDirectories(path.getParent());
        String corrupt = "{not-json";
        Files.writeString(path, corrupt, StandardCharsets.UTF_8);
        OwnerUserSettingsStorage.LoadResult loaded = OwnerUserSettingsStorage.loadResult(path);
        check(loaded.loadFailed(), "corrupt input is reported");
        check(OwnerUserSettingsStorage.DEFAULT_COMMAND_LANGUAGE.equals(loaded.snapshot().commandLanguage()),
                "corrupt input serves defaults");
        check(corrupt.equals(Files.readString(path, StandardCharsets.UTF_8)),
                "corrupt input remains untouched by load");

        OwnerUserSettingsStorage.saveSnapshot(path, OwnerUserSettingsStorage.Snapshot.defaults());
        check(Files.exists(path.resolveSibling("user-settings.json.corrupt")),
                "corrupt bytes are preserved beside an explicit save");
        check(corrupt.equals(Files.readString(
                        path.resolveSibling("user-settings.json.corrupt"), StandardCharsets.UTF_8)),
                "preserved corrupt bytes are exact");
        check(!OwnerUserSettingsStorage.loadResult(path).loadFailed(),
                "explicit valid save restores a readable file");
    }

    private static void modelRoutingKeyRules(Path root) throws Exception {
        Path fresh = root.resolve("owners/routing-fresh/user-settings.json");
        check(OwnerUserSettingsStorage.loadRoutingSettings(fresh).modelRouting(), "no file: routing on");
        savePreset(fresh);
        check(!object(fresh).has(OwnerUserSettingsStorage.KEY_MODEL_ROUTING)
                        && OwnerUserSettingsStorage.loadRoutingSettings(fresh).modelRouting(),
                "a missing file is not damaged and gets no routing key");
        saveRouting(fresh, false);
        OwnerUserSettingsStorage.saveSnapshot(fresh, OwnerUserSettingsStorage.Snapshot.defaults());
        check(!OwnerUserSettingsStorage.loadRoutingSettings(fresh).modelRouting(),
                "off is read back and survives the snapshot writer");
        boolean rejected = false;
        try {
            OwnerUserSettingsStorage.savePlainKey(fresh, OwnerUserSettingsStorage.KEY_MODEL_ROUTING,
                    new com.google.gson.JsonPrimitive("true"));
        } catch (IOException expected) {
            rejected = true;
        }
        check(rejected && !OwnerUserSettingsStorage.loadRoutingSettings(fresh).modelRouting(),
                "a text value is refused");
        Files.writeString(fresh, "{\"modelRouting\":\"false\"}", StandardCharsets.UTF_8);
        check(OwnerUserSettingsStorage.loadRoutingSettings(fresh).modelRouting(),
                "a value that isn't true or false means on");

        String damaged = "{not-json";
        Path repairedByOther = damagedFile(root, "routing-damaged-other", damaged);
        check(!OwnerUserSettingsStorage.loadRoutingSettings(repairedByOther).modelRouting()
                        && OwnerUserSettingsStorage.loadRoutingSettings(repairedByOther).unreadable(),
                "a damaged file reads as routing off");
        savePreset(repairedByOther);
        check(!OwnerUserSettingsStorage.loadRoutingSettings(repairedByOther).modelRouting()
                        && !OwnerUserSettingsStorage.loadRoutingSettings(repairedByOther).unreadable(),
                "saving another setting over a damaged file keeps routing off");
        check(damaged.equals(Files.readString(
                        repairedByOther.resolveSibling("user-settings.json.corrupt"), StandardCharsets.UTF_8)),
                "the damaged bytes are kept");

        Path repairedBySnapshot = damagedFile(root, "routing-damaged-snapshot", "[]");
        OwnerUserSettingsStorage.saveSnapshot(repairedBySnapshot, OwnerUserSettingsStorage.Snapshot.defaults());
        check(!OwnerUserSettingsStorage.loadRoutingSettings(repairedBySnapshot).modelRouting(),
                "the snapshot writer keeps routing off too");

        Path repairedBySwitch = damagedFile(root, "routing-damaged-switch", damaged);
        saveRouting(repairedBySwitch, true);
        check(OwnerUserSettingsStorage.loadRoutingSettings(repairedBySwitch).modelRouting(),
                "switching routing on over a damaged file wins");

        Path badOtherKey = damagedFile(root, "routing-bad-other", "{\"autoRespawn\":{},\"modelRouting\":false}");
        check(OwnerUserSettingsStorage.loadResult(badOtherKey).loadFailed()
                        && !OwnerUserSettingsStorage.loadRoutingSettings(badOtherKey).modelRouting(),
                "a bad value in another key leaves the stored routing value readable");
        savePreset(badOtherKey);
        check(object(badOtherKey).get("autoRespawn").isJsonObject()
                        && !object(badOtherKey).get("modelRouting").getAsBoolean()
                        && !Files.exists(badOtherKey.resolveSibling("user-settings.json.corrupt")),
                "that file is kept, not replaced");
        Path badOtherKeyOn = damagedFile(root, "routing-bad-other-on", "{\"autoRespawn\":{}}");
        check(OwnerUserSettingsStorage.loadRoutingSettings(badOtherKeyOn).modelRouting(),
                "a bad value in another key doesn't switch routing off");
    }

    private static Path damagedFile(Path root, String owner, String content) throws IOException {
        Path path = root.resolve("owners/" + owner + "/user-settings.json");
        Files.createDirectories(path.getParent());
        Files.writeString(path, content, StandardCharsets.UTF_8);
        return path;
    }

    private static void savePreset(Path path) throws IOException {
        OwnerUserSettingsStorage.savePlainKey(path, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET,
                new com.google.gson.JsonPrimitive("balance-a"));
    }

    private static void saveRouting(Path path, boolean on) throws IOException {
        OwnerUserSettingsStorage.savePlainKey(path, OwnerUserSettingsStorage.KEY_MODEL_ROUTING,
                new com.google.gson.JsonPrimitive(on));
    }

    private static JsonObject object(Path path) throws IOException {
        return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void damagedFileReplacedByAnotherSettingKeepsAutonomyOff(Path root) throws Exception {
        Path world = root.resolve("autonomy-damaged");
        UUID owner = UUID.randomUUID();
        Path path = Player2NpcPersistencePaths.userSettingsFile(world, owner);
        OwnerUserSettingsStorage.flipAutonomy(path, true);
        String flip = Player2NpcOwnerSettingsReader.autonomyOverride(world, owner).flipId();
        Files.writeString(path, "{not-json", StandardCharsets.UTF_8);
        OwnerUserSettingsStorage.savePlainKey(path, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET,
                new com.google.gson.JsonPrimitive("performance-b"));
        OwnerOverride replaced = Player2NpcOwnerSettingsReader.autonomyOverride(world, owner);
        check(Boolean.FALSE.equals(replaced.value()), "the replaced file says off");
        check(!AutonomyPolicy.effective(replaced, new CompanionAutonomy(null, null, null,
                CompanionAutonomy.State.MISSING), true), "off also where the starting value is on");
        check(!replaced.flipId().equals(flip) && !replaced.flipId().equals("initial"), "new flip id");
        check(Files.exists(path.resolveSibling("user-settings.json.corrupt")), "the damaged file is kept");
    }

    private static void badValueOfAnotherKeyLeavesTheOverride(Path root) throws Exception {
        Path world = root.resolve("autonomy-other-key");
        UUID owner = UUID.randomUUID();
        Path path = Player2NpcPersistencePaths.userSettingsFile(world, owner);
        OwnerUserSettingsStorage.flipAutonomy(path, true);
        JsonObject saved = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        saved.add(OwnerUserSettingsStorage.KEY_AUTO_RESPAWN, new com.google.gson.JsonArray());
        Files.writeString(path, saved.toString(), StandardCharsets.UTF_8);
        check(OwnerUserSettingsStorage.loadResult(path).loadFailed(), "the other key makes the whole load fail");
        OwnerOverride before = Player2NpcOwnerSettingsReader.autonomyOverride(world, owner);
        check(!before.unreadable() && before.value(), "the override is read as usual");
        OwnerUserSettingsStorage.savePlainKey(path, OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET,
                new com.google.gson.JsonPrimitive("performance-b"));
        check(before.equals(Player2NpcOwnerSettingsReader.autonomyOverride(world, owner)),
                "override stays true with the same flip id");
    }

    private static void allowlistIsExact() {
        List<String> expected = List.of(
                "follow_minecraft", "en_us", "fr_fr", "es_es", "de_de", "ru_ru", "zh_cn", "ar_sa");
        check(expected.size() == OwnerUserSettingsStorage.supportedCommandLanguages().size(),
                "allowlist has exactly eight tokens");
        for (String token : expected) {
            check(OwnerUserSettingsStorage.isSupportedCommandLanguage(token), "supported token: " + token);
        }
        check(!OwnerUserSettingsStorage.isSupportedCommandLanguage("FR_fr"), "case is not normalized on save");
        check(!OwnerUserSettingsStorage.isSupportedCommandLanguage("en-us"), "hyphen token is rejected");
        check(!OwnerUserSettingsStorage.isSupportedCommandLanguage(""), "blank token is rejected");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("OwnerUserSettingsStorageSelfTest failed: " + message);
        }
    }
}
