package com.goodbird.player2npc.companion.gui.settings;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Deterministic schema/catalog/localization gate for the final farming settings surface. */
public final class FarmingSettingsUiSelfTest {
    private static final String PREFIX = "screen.player2npc.ui.settings.pe.";
    private static final String REPLANT_TITLE = PREFIX + "replantCrops.title";
    private static final String REPLANT_DESCRIPTION = PREFIX + "replantCrops.description";
    private static final String ELLIE_ENABLED_DESCRIPTION =
            PREFIX + "ellieGpsEnabled.description";
    private static final String ELLIE_SCOPED_TITLE =
            PREFIX + "ellieGpsUseCharacterScopedStorage.title";
    private static final String ELLIE_SCOPED_DESCRIPTION =
            PREFIX + "ellieGpsUseCharacterScopedStorage.description";
    private static final String ELLIE_MODEL_TITLE =
            PREFIX + "ellieGpsUseModelDescription.title";
    private static final String ELLIE_MODEL_DESCRIPTION =
            PREFIX + "ellieGpsUseModelDescription.description";
    private static final String DISCONNECT_RETURN_KEY = "companionSpawnAtLastDisconnectLocation";
    private static final String DISCONNECT_RETURN_TITLE =
            "screen.player2npc.ui.settings.server.companionSpawnAtLastDisconnectLocation.title";
    private static final String DISCONNECT_RETURN_DESCRIPTION =
            "screen.player2npc.ui.settings.server.companionSpawnAtLastDisconnectLocation.description";
    private static final String DISCONNECT_RETURN_CAPTURE_FAILED =
            "message.player2npc.companion.disconnect_return.capture_failed";
    private static final String DISCONNECT_RETURN_DEFERRED_CAPTURE_FAILED =
            "message.player2npc.companion.disconnect_return.deferred_capture_failed";
    private static final String DISCONNECT_RETURN_FALLBACK =
            "message.player2npc.companion.disconnect_return.fallback";

    private static final String PINNED_ENABLED =
            "Enable inventory and farm waypoint creation, lookup, auditing, and memory.";
    private static final String PINNED_MODEL_TITLE =
            "Model-polished inventory waypoint descriptions";
    private static final String PINNED_MODEL_DESCRIPTION =
            "Use asynchronous summarization to polish inventory and storage waypoint descriptions. "
                    + "Farm descriptions stay deterministic.";
    private static final String PINNED_SCOPED_TITLE = "Character-specific EllieGPS storage";
    private static final String PINNED_SCOPED_DESCRIPTION =
            "Keep a separate EllieGPS dataset for each owner and character. Turn this off to use the shared "
                    + "legacy global dataset. Switching does not synchronize datasets.";
    private static final String PINNED_DISCONNECT_RETURN_TITLE =
            "Return companions to their disconnect location";
    private static final String PINNED_DISCONNECT_RETURN_DESCRIPTION =
            "On: after you log out, disconnect them or the server shuts down, companions come back where they were. Off: they come back near you.";
    private static final String PINNED_DISCONNECT_RETURN_CAPTURE_FAILED =
            "%s disconnected, but its exact return location could not be saved.";
    private static final String PINNED_DISCONNECT_RETURN_DEFERRED_CAPTURE_FAILED =
            "%s's previous disconnect location was unavailable, so normal return behavior was used.";
    private static final String PINNED_DISCONNECT_RETURN_FALLBACK =
            "The saved location for %s was unavailable or unsafe, so the companion returned near its owner.";

    private static final List<String> LOCALES = List.of(
            "ar_sa", "de_de", "en_us", "es_cl", "es_es", "es_mx", "fr_fr", "hi_in",
            "id_id", "it_it", "ja_jp", "ko_kr", "pt_br", "pt_pt", "ru_ru", "ta_in",
            "tr_tr", "zh_cn", "zh_hk", "zh_tw");

    private FarmingSettingsUiSelfTest() {
    }

    public static void main(String[] args) {
        catalogAndSchemaContract();
        removedActionCannotMutate();
        ellieGpsDefinitions();
        disconnectReturnDefinition();
        localeContract();
        System.out.println("FarmingSettingsUiSelfTest: all checks passed");
    }

    private static void catalogAndSchemaContract() {
        GuiSettingsCatalog.validateCatalog();
        check(GuiSettingsCatalog.all().size() == 129, "catalog total is 129");
        long playerEngineCount = GuiSettingsCatalog.all().stream()
                .filter(definition -> definition.source() == GuiSettingSource.PLAYER_ENGINE)
                .count();
        long serverCount = GuiSettingsCatalog.all().stream()
                .filter(definition -> definition.source() == GuiSettingSource.PLAYER2_SERVER)
                .count();
        long ownerCount = GuiSettingsCatalog.all().stream()
                .filter(definition -> definition.source() == GuiSettingSource.OWNER_USER)
                .count();
        check(playerEngineCount == 73 && serverCount == 50 && ownerCount == 6,
                "source counts are 73/50/6");
        check(GuiSettingsCatalog.find(GuiSettingSource.PLAYER_ENGINE, "replantCrops").isEmpty(),
                "replant row is absent");
        check(GuiSettingsCatalog.all().stream().noneMatch(definition ->
                        "setting.pe.replantCrops".equals(definition.snapshotField())
                                || "set.pe.replantCrops".equals(definition.action())),
                "replant snapshot field and action are absent");
        check("2".equals(Player2NpcConfigService.settingsSchemaVersionForTest()),
                "settings schema is version 2");
    }

    private static void removedActionCannotMutate() {
        int[] mutations = {0};
        GuiActionResult result = Player2NpcConfigService.resolveAction(
                Player2NpcTab.AUTOMATION_ITEMS,
                "set.pe.replantCrops",
                definition -> {
                    mutations[0]++;
                    return GuiActionResult.ok();
                });
        check(!result.success() && "unsupported_action".equals(result.reasonCode()),
                "removed action is rejected as unsupported");
        check(mutations[0] == 0, "removed action never invokes mutation callback");
    }

    private static void ellieGpsDefinitions() {
        assertEllieDefinition("ellieGpsEnabled", GuiSettingType.BOOLEAN);
        assertEllieDefinition("ellieGpsUseCharacterScopedStorage", GuiSettingType.BOOLEAN);
        assertEllieDefinition("ellieGpsSnapshotSlotThreshold", GuiSettingType.INTEGER);
        assertEllieDefinition("ellieGpsUseModelDescription", GuiSettingType.BOOLEAN);
    }

    private static void assertEllieDefinition(String key, GuiSettingType type) {
        GuiSettingDefinition definition = GuiSettingsCatalog
                .find(GuiSettingSource.PLAYER_ENGINE, key)
                .orElseThrow(() -> new AssertionError("missing EllieGPS setting " + key));
        check("automation_items".equals(definition.tabWireName()), key + " tab");
        check(GuiSettingSections.ELLIE_GPS.equals(definition.section()), key + " section");
        check(definition.type() == type, key + " type");
        check(definition.effect() == GuiSettingEffect.LIVE, key + " live effect");
    }

    private static void disconnectReturnDefinition() {
        GuiSettingDefinition definition = GuiSettingsCatalog
                .find(GuiSettingSource.PLAYER2_SERVER, DISCONNECT_RETURN_KEY)
                .orElseThrow(() -> new AssertionError("missing disconnect-return setting"));
        check(DISCONNECT_RETURN_KEY.equals(definition.configKey()),
                "disconnect-return config key");
        check(("server." + DISCONNECT_RETURN_KEY).equals(definition.id()),
                "disconnect-return stable id");
        check("behavior".equals(definition.tabWireName()), "disconnect-return tab");
        check(GuiSettingSections.SURVIVAL_COMBAT_TRAVEL.equals(definition.section()),
                "disconnect-return section");
        check(definition.type() == GuiSettingType.BOOLEAN, "disconnect-return type");
        check(definition.minimum() == 0 && definition.maximum() == 1 && definition.step() == 1,
                "disconnect-return boolean metadata");
        check(definition.effect() == GuiSettingEffect.LIVE, "disconnect-return live effect");
        check(("setting." + definition.id()).equals(definition.snapshotField()),
                "disconnect-return snapshot binding");
        check(("set." + definition.id()).equals(definition.action()),
                "disconnect-return action binding");

        Player2ServerRuntimeConfig config = new Player2ServerRuntimeConfig();
        check(config.isCompanionSpawnAtLastDisconnectLocation(),
                "disconnect-return runtime default");
        config.setCompanionSpawnAtLastDisconnectLocation(false);
        check(!config.isCompanionSpawnAtLastDisconnectLocation(),
                "disconnect-return runtime setter binding");
    }

    private static void localeContract() {
        JsonObject english = loadLocale("en_us");
        check(PINNED_ENABLED.equals(value(english, ELLIE_ENABLED_DESCRIPTION)),
                "pinned English EllieGPS master description");
        check(PINNED_MODEL_TITLE.equals(value(english, ELLIE_MODEL_TITLE)),
                "pinned English model-polish title");
        check(PINNED_MODEL_DESCRIPTION.equals(value(english, ELLIE_MODEL_DESCRIPTION)),
                "pinned English model-polish description");
        check(PINNED_SCOPED_TITLE.equals(value(english, ELLIE_SCOPED_TITLE)),
                "pinned English character-scoped title");
        check(PINNED_SCOPED_DESCRIPTION.equals(value(english, ELLIE_SCOPED_DESCRIPTION)),
                "pinned English character-scoped description");
        check(PINNED_DISCONNECT_RETURN_TITLE.equals(value(english, DISCONNECT_RETURN_TITLE)),
                "pinned English disconnect-return title");
        check(PINNED_DISCONNECT_RETURN_DESCRIPTION.equals(value(english, DISCONNECT_RETURN_DESCRIPTION)),
                "pinned English disconnect-return description");
        check(PINNED_DISCONNECT_RETURN_CAPTURE_FAILED.equals(value(english, DISCONNECT_RETURN_CAPTURE_FAILED)),
                "pinned English disconnect-return capture failure");
        check(PINNED_DISCONNECT_RETURN_DEFERRED_CAPTURE_FAILED.equals(
                        value(english, DISCONNECT_RETURN_DEFERRED_CAPTURE_FAILED)),
                "pinned English deferred disconnect-return failure");
        check(PINNED_DISCONNECT_RETURN_FALLBACK.equals(value(english, DISCONNECT_RETURN_FALLBACK)),
                "pinned English disconnect-return fallback");
        check(!english.has(REPLANT_TITLE) && !english.has(REPLANT_DESCRIPTION),
                "removed English replant keys are absent");

        for (GuiSettingDefinition definition : GuiSettingsCatalog.all()) {
            requireNonblank(english, definition.titleKey(), "English title");
            requireNonblank(english, definition.descriptionKey(), "English description");
            if (isNumeric(definition.type())) {
                requireNonblank(english, definition.unitKey(), "English numeric unit");
            }
        }

        for (String locale : LOCALES) {
            JsonObject translated = loadLocale(locale);
            check(!translated.has(REPLANT_TITLE) && !translated.has(REPLANT_DESCRIPTION),
                    locale + " removed replant keys");
            requireNonblank(translated, ELLIE_ENABLED_DESCRIPTION, locale);
            requireNonblank(translated, ELLIE_MODEL_TITLE, locale);
            requireNonblank(translated, ELLIE_MODEL_DESCRIPTION, locale);
            requireNonblank(translated, ELLIE_SCOPED_TITLE, locale);
            requireNonblank(translated, ELLIE_SCOPED_DESCRIPTION, locale);
            requireNonblank(translated, DISCONNECT_RETURN_TITLE, locale);
            requireNonblank(translated, DISCONNECT_RETURN_DESCRIPTION, locale);
            requireNonblank(translated, DISCONNECT_RETURN_CAPTURE_FAILED, locale);
            requireNonblank(translated, DISCONNECT_RETURN_DEFERRED_CAPTURE_FAILED, locale);
            requireNonblank(translated, DISCONNECT_RETURN_FALLBACK, locale);
            if (!"en_us".equals(locale)) {
                check(!PINNED_ENABLED.equals(value(translated, ELLIE_ENABLED_DESCRIPTION)),
                        locale + " master description is translated");
                check(!PINNED_MODEL_TITLE.equals(value(translated, ELLIE_MODEL_TITLE)),
                        locale + " model title is translated");
                check(!PINNED_MODEL_DESCRIPTION.equals(value(translated, ELLIE_MODEL_DESCRIPTION)),
                        locale + " model description is translated");
            }
        }
    }

    private static JsonObject loadLocale(String locale) {
        String resource = "assets/player2npc/lang/" + locale + ".json";
        InputStream stream = FarmingSettingsUiSelfTest.class.getClassLoader()
                .getResourceAsStream(resource);
        if (stream == null) {
            throw new AssertionError("missing locale resource " + resource);
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                throw new AssertionError("locale is not a JSON object: " + locale);
            }
            return parsed.getAsJsonObject();
        } catch (java.io.IOException error) {
            throw new AssertionError("failed reading locale " + locale, error);
        }
    }

    private static void requireNonblank(JsonObject locale, String key, String context) {
        check(locale.has(key) && !value(locale, key).isBlank(), context + " missing " + key);
    }

    private static String value(JsonObject locale, String key) {
        JsonElement value = locale.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static boolean isNumeric(GuiSettingType type) {
        return type == GuiSettingType.INTEGER
                || type == GuiSettingType.PERCENT
                || type == GuiSettingType.PERMILLE;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Farming settings UI self-test failed: " + message);
        }
    }
}
