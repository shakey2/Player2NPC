package com.goodbird.player2npc.companion;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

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
            corruptInputIsReadOnlyUntilExplicitSave(root);
            allowlistIsExact();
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
