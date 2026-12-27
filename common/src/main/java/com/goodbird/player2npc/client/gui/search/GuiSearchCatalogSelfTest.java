package com.goodbird.player2npc.client.gui.search;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryFeature;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryTabPanel;
import com.goodbird.player2npc.client.gui.telemetry.TelemetryUiState;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingDefinition;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingsCatalog;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.player2.playerengine.telemetry.TelemetryClientApi;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Deterministic catalog, navigation, filtering, and English-localization gate for GUI Search. */
public final class GuiSearchCatalogSelfTest {
    private static final Set<String> EXPECTED_OVERVIEW_TARGETS = Set.of(
            "autoEquip",
            "autoRespawn",
            "botPermadeath",
            "softCalls",
            "hardCalls",
            "windowMinutes",
            "softJoules",
            "hardJoules",
            "joulesRefreshSeconds",
            "userListMode",
            "botListMode",
            "userWhitelist",
            "userBlacklist",
            "botWhitelist",
            "botBlacklist",
            "enabled",
            "enrichmentEnabled",
            "maxEnrichmentCalls",
            "bypassBudgetGate",
            "deepsearchRetry",
            "aliasLearning",
            "deepsearchChatNotice",
            "toolRetrievalTopK",
            "graphMemory",
            "companionMood",
            "memoryCallsPerWindow",
            "telemetry.overview",
            "telemetry.category.diagnostics",
            "telemetry.category.ai_usage",
            "telemetry.category.language",
            "telemetry.category.feature_outcomes",
            "telemetry.status",
            "telemetry.view_data",
            "telemetry.export",
            "telemetry.delete",
            "telemetry.manual_deletion");

    private static final Map<String, String> EXPECTED_OVERVIEW_TABS = Map.ofEntries(
            Map.entry("autoEquip", "behavior"),
            Map.entry("autoRespawn", "behavior"),
            Map.entry("botPermadeath", "behavior"),
            Map.entry("softCalls", "budget"),
            Map.entry("hardCalls", "budget"),
            Map.entry("windowMinutes", "budget"),
            Map.entry("softJoules", "budget"),
            Map.entry("hardJoules", "budget"),
            Map.entry("joulesRefreshSeconds", "budget"),
            Map.entry("userListMode", "access_lists"),
            Map.entry("botListMode", "access_lists"),
            Map.entry("userWhitelist", "access_lists"),
            Map.entry("userBlacklist", "access_lists"),
            Map.entry("botWhitelist", "access_lists"),
            Map.entry("botBlacklist", "access_lists"),
            Map.entry("enabled", "mod_intelligence"),
            Map.entry("enrichmentEnabled", "mod_intelligence"),
            Map.entry("maxEnrichmentCalls", "mod_intelligence"),
            Map.entry("bypassBudgetGate", "mod_intelligence"),
            Map.entry("deepsearchRetry", "ai_memory"),
            Map.entry("aliasLearning", "ai_memory"),
            Map.entry("deepsearchChatNotice", "ai_memory"),
            Map.entry("toolRetrievalTopK", "ai_memory"),
            Map.entry("graphMemory", "ai_memory"),
            Map.entry("companionMood", "ai_memory"),
            Map.entry("memoryCallsPerWindow", "ai_memory"),
            Map.entry("telemetry.overview", "telemetry"),
            Map.entry("telemetry.category.diagnostics", "telemetry"),
            Map.entry("telemetry.category.ai_usage", "telemetry"),
            Map.entry("telemetry.category.language", "telemetry"),
            Map.entry("telemetry.category.feature_outcomes", "telemetry"),
            Map.entry("telemetry.status", "telemetry"),
            Map.entry("telemetry.view_data", "telemetry"),
            Map.entry("telemetry.export", "telemetry"),
            Map.entry("telemetry.delete", "telemetry"),
            Map.entry("telemetry.manual_deletion", "telemetry"));

    private static final List<String> NEW_SEARCH_KEYS = List.of(
            "screen.player2npc.ui.tab.search",
            "screen.player2npc.ui.search.title",
            "screen.player2npc.ui.search.body",
            "screen.player2npc.ui.search.placeholder",
            "screen.player2npc.ui.search.no_results",
            "screen.player2npc.ui.search.result_count",
            "screen.player2npc.ui.search.result");

    private GuiSearchCatalogSelfTest() {
    }

    public static void main(String[] args) {
        runAll();
        System.out.println("GuiSearchCatalogSelfTest: all checks passed");
    }

    public static void runAll() {
        metadataContract();
        declarativeCoverageContract();
        ellieGpsSearchContract();
        ownerCommandLanguageSearchContract();
        overviewCoverageContract();
        telemetryAnchorContract();
        tabContract();
        filterContract();
        englishLocaleContract();
    }

    private static void metadataContract() {
        check(!GuiSearchCatalog.all().isEmpty(), "catalog is not empty");
        Set<String> ids = new HashSet<>();
        // Raw entries too: Telemetry entries are hidden from all() while ui_enabled is false, but must still be valid.
        List<GuiSearchEntry> rawEntries = new ArrayList<>(GuiSearchCatalog.all());
        for (GuiSearchEntry entry : GuiSearchCatalog.overviewEntries()) {
            if (!rawEntries.contains(entry)) {
                rawEntries.add(entry);
            }
        }
        for (GuiSearchEntry entry : rawEntries) {
            check(!entry.id().isBlank(), "entry id is nonblank");
            check(ids.add(entry.id()), "entry id is unique: " + entry.id());
            check(!entry.tabWireName().isBlank(), "tab is nonblank: " + entry.id());
            check(!entry.titleKey().isBlank(), "title key is nonblank: " + entry.id());
            check(entry.descriptionKey() != null, "description key is present: " + entry.id());
            check(entry.sectionKey() != null, "section key is present: " + entry.id());
            check(entry.view() != null, "view is present: " + entry.id());
            check(!entry.targetId().isBlank(), "target id is nonblank: " + entry.id());
            check(entry.keywords().size() <= 12, "keyword count is bounded: " + entry.id());
            for (String keyword : entry.keywords()) {
                check(!keyword.isBlank() && keyword.length() <= 64,
                        "keyword is valid: " + entry.id());
            }
            if (GuiSearchCatalog.all().contains(entry)) {
                check(GuiSearchCatalog.find(entry.id()).orElseThrow() == entry,
                        "find returns canonical entry: " + entry.id());
            }
            check(!GuiSearchCatalog.isExcludedTab(entry.tabWireName()),
                    "entry avoids excluded tab: " + entry.id());
        }
        check(GuiSearchCatalog.find(null).isEmpty(), "null id is absent");
        check(GuiSearchCatalog.find("missing.search.entry").isEmpty(), "unknown id is absent");

        ArrayList<String> source = new ArrayList<>(List.of("one"));
        GuiSearchEntry immutable = new GuiSearchEntry(
                "test.entry", "behavior", "test.title", "", "",
                GuiSearchEntry.View.OVERVIEW, "testTarget", source);
        source.add("two");
        check(immutable.keywords().equals(List.of("one")), "constructor defensively copies keywords");
        boolean rejectedMutation = false;
        try {
            immutable.keywords().add("two");
        } catch (UnsupportedOperationException expected) {
            rejectedMutation = true;
        }
        check(rejectedMutation, "entry keywords are immutable");
    }

    private static void declarativeCoverageContract() {
        Map<String, List<GuiSearchEntry>> settingsByTarget = new LinkedHashMap<>();
        for (GuiSearchEntry entry : GuiSearchCatalog.all()) {
            if (entry.view() == GuiSearchEntry.View.SETTINGS) {
                settingsByTarget.computeIfAbsent(entry.targetId(), ignored -> new ArrayList<>()).add(entry);
            }
        }

        int eligibleDefinitions = 0;
        for (GuiSettingDefinition definition : GuiSettingsCatalog.all()) {
            List<GuiSearchEntry> matches = settingsByTarget.getOrDefault(definition.id(), List.of());
            if (GuiSearchCatalog.isExcludedTab(definition.tabWireName())) {
                check(matches.isEmpty(), "excluded definition is absent: " + definition.id());
                continue;
            }
            eligibleDefinitions++;
            check(matches.size() == 1, "eligible definition maps exactly once: " + definition.id());
            GuiSearchEntry entry = matches.get(0);
            check(entry.id().equals("settings." + definition.id()),
                    "declarative entry id is stable: " + definition.id());
            check(entry.tabWireName().equals(definition.tabWireName()),
                    "declarative tab is preserved: " + definition.id());
            check(entry.titleKey().equals(definition.titleKey()),
                    "declarative title is derived: " + definition.id());
            check(entry.descriptionKey().equals(definition.descriptionKey()),
                    "declarative description is derived: " + definition.id());
            check(entry.sectionKey().equals(definition.section().translationKey()),
                    "declarative section is derived: " + definition.id());
        }
        check(settingsByTarget.size() == eligibleDefinitions,
                "there are no extra declarative entries");
    }

    private static void overviewCoverageContract() {
        check(GuiSearchCatalog.overviewEntries().size() == 36,
                "overview catalog contains exactly 36 controls");
        Set<String> actualTargets = new HashSet<>();
        for (GuiSearchEntry entry : GuiSearchCatalog.overviewEntries()) {
            check(entry.view() == GuiSearchEntry.View.OVERVIEW,
                    "overview list contains only overview entries: " + entry.id());
            check(actualTargets.add(entry.targetId()),
                    "overview target is unique: " + entry.targetId());
            check(entry.id().equals(
                            "overview." + entry.tabWireName() + "." + entry.targetId()),
                    "overview id is stable: " + entry.targetId());
            check(entry.tabWireName().equals(EXPECTED_OVERVIEW_TABS.get(entry.targetId())),
                    "overview target uses the correct tab: " + entry.targetId());
        }
        check(actualTargets.equals(EXPECTED_OVERVIEW_TARGETS),
                "overview target set is exact: " + actualTargets);
    }

    /**
     * Runs on the raw overview list, so it holds while {@code ui_enabled} hides the entries from search, and on the
     * anchors the real tab layout produces (not a second declared list).
     */
    private static void telemetryAnchorContract() {
        TelemetryUiState.Snapshot available = new TelemetryUiState.Snapshot(
                true,
                new TelemetryClientApi.AccountView(true, true, false, "00000000-0000-0000-0000-000000000000", "Test"),
                true, Map.of(), Set.of(),
                new TelemetryClientApi.StatusView(0, null, 0, 0, null, false, false, false, false),
                new TelemetryClientApi.AccountFileView(TelemetryClientApi.AccountFileState.OK,
                        java.nio.file.Path.of("account"), null, false),
                new TelemetryClientApi.DeletionView(TelemetryClientApi.DeletionState.NONE, null, null, null, false));
        TelemetryUiState.Snapshot unavailable = new TelemetryUiState.Snapshot(
                false, null, false, Map.of(), Set.of(), null, null, null);
        Set<String> entryTargets = new HashSet<>();
        for (GuiSearchEntry entry : GuiSearchCatalog.overviewEntries()) {
            if (entry.tabWireName().equals(Player2NpcTab.TELEMETRY.wireName())) {
                entryTargets.add(entry.targetId());
            }
        }
        Set<String> produced = TelemetryTabPanel.layoutAnchors(available);
        check(produced.equals(entryTargets),
                "available Telemetry layout produces exactly the search targets: " + produced + " vs " + entryTargets);
        Set<String> fallbackLayout = TelemetryTabPanel.layoutAnchors(unavailable);
        check(fallbackLayout.equals(Set.of(TelemetryTabPanel.TARGET_OVERVIEW)),
                "unavailable Telemetry layout produces only the overview anchor: " + fallbackLayout);
        for (String target : entryTargets) {
            check(TelemetryTabPanel.revealTarget(available, target),
                    "available Telemetry layout reveals: " + target);
            check(TelemetryTabPanel.revealTarget(unavailable, target),
                    "unavailable Telemetry layout falls back to the top and reveals: " + target);
        }
        check(!TelemetryTabPanel.revealTarget(available, "telemetry.unknown"),
                "unknown Telemetry target is not revealed");
        check(!TelemetryTabPanel.revealTarget(unavailable, "telemetry.unknown"),
                "unknown Telemetry target is not revealed when unavailable");
    }

    private static void ellieGpsSearchContract() {
        GuiSearchEntry entry = GuiSearchCatalog.find(
                        "settings.pe.ellieGpsUseCharacterScopedStorage")
                .orElseThrow(() -> new AssertionError("missing EllieGPS scoped-storage search entry"));
        check(entry.targetId().equals("pe.ellieGpsUseCharacterScopedStorage"),
                "EllieGPS scoped-storage search target is exact");
        check(entry.tabWireName().equals("automation_items"),
                "EllieGPS scoped-storage search tab is Automation & Items");
        check(entry.sectionKey().equals("screen.player2npc.ui.settings.section.ellie_gps"),
                "EllieGPS scoped-storage search section is EllieGPS");
        check(entry.view() == GuiSearchEntry.View.SETTINGS,
                "EllieGPS scoped-storage search opens settings view");
        check(GuiSearchCatalog.filter("character EllieGPS", Function.identity()).contains(entry),
                "EllieGPS scoped-storage search keywords are discoverable");
    }

    private static void ownerCommandLanguageSearchContract() {
        GuiSearchEntry entry = GuiSearchCatalog.find("settings.owner.commandLanguage")
                .orElseThrow(() -> new AssertionError("missing owner command-language search entry"));
        check(entry.targetId().equals("owner.commandLanguage"),
                "owner command-language search target is exact");
        check(entry.tabWireName().equals("ai_memory"),
                "owner command-language search tab is AI & Memory");
        check(entry.sectionKey().equals("screen.player2npc.ui.settings.section.command_input"),
                "owner command-language search section is Command Input");
        check(entry.view() == GuiSearchEntry.View.SETTINGS,
                "owner command-language search opens settings view");
        check(GuiSearchCatalog.filter("command language", Function.identity()).contains(entry),
                "owner command-language search keywords are discoverable");
    }

    private static void tabContract() {
        check(GuiSearchCatalog.isExcludedTab("getting_started"), "Getting Started is excluded");
        check(GuiSearchCatalog.isExcludedTab("companions"), "Companions is excluded");
        check(GuiSearchCatalog.isExcludedTab("character_detail"), "Character Detail is excluded");
        check(GuiSearchCatalog.isExcludedTab("search"), "Search is excluded");
        check(GuiSearchCatalog.isExcludedTab("unknown"), "unknown tab is excluded");

        Player2NpcTab[] visible = Player2NpcTab.visibleTabs();
        check(visible.length >= 2
                        && visible[0] == Player2NpcTab.GETTING_STARTED
                        && visible[1] == Player2NpcTab.SEARCH,
                "Search is immediately below Getting Started");
        check(Player2NpcTab.SEARCH.id() == 9, "Search keeps its new wire id 9");
        check(!Player2NpcTab.SEARCH.isServerBacked(), "Search is client-only");
        check(Player2NpcTab.TELEMETRY.id() == 11, "Telemetry takes the next free wire id 11");
        check(!Player2NpcTab.TELEMETRY.isServerBacked(), "Telemetry is client-only");
        check(Player2NpcTab.TELEMETRY.wireName().equals("telemetry"), "Telemetry wire name is stable");

        Map<Player2NpcTab, Integer> stableIds = Map.ofEntries(
                Map.entry(Player2NpcTab.UNKNOWN, -1),
                Map.entry(Player2NpcTab.GETTING_STARTED, 0),
                Map.entry(Player2NpcTab.COMPANIONS, 1),
                Map.entry(Player2NpcTab.BEHAVIOR, 2),
                Map.entry(Player2NpcTab.BUDGET, 3),
                Map.entry(Player2NpcTab.ACCESS_LISTS, 4),
                Map.entry(Player2NpcTab.MOD_INTELLIGENCE, 5),
                Map.entry(Player2NpcTab.AI_MEMORY, 6),
                Map.entry(Player2NpcTab.PROFILES_MODELS, 7),
                Map.entry(Player2NpcTab.AUTOMATION_ITEMS, 8),
                Map.entry(Player2NpcTab.BUILDING, 10),
                Map.entry(Player2NpcTab.TELEMETRY, 11));
        for (Map.Entry<Player2NpcTab, Integer> stable : stableIds.entrySet()) {
            check(stable.getKey().id() == stable.getValue(),
                    "existing tab id stays stable: " + stable.getKey());
            if (stable.getKey() != Player2NpcTab.UNKNOWN && stable.getKey() != Player2NpcTab.TELEMETRY) {
                check(stable.getKey().isServerBacked(),
                        "existing visible tab remains server-backed: " + stable.getKey());
            }
        }
        boolean telemetryShown = TelemetryFeature.uiEnabled();
        check(Arrays.asList(visible).contains(Player2NpcTab.TELEMETRY) == telemetryShown,
                "Telemetry tab visibility follows the release flag");
        for (GuiSearchEntry entry : GuiSearchCatalog.overviewEntries()) {
            if (entry.tabWireName().equals(Player2NpcTab.TELEMETRY.wireName())) {
                check(GuiSearchCatalog.find(entry.id()).isPresent() == telemetryShown,
                        "Telemetry search entry visibility follows the release flag: " + entry.id());
            }
        }
        check(Arrays.stream(visible).filter(tab -> tab == Player2NpcTab.SEARCH).count() == 1,
                "Search appears exactly once in visible tabs");
    }

    private static void filterContract() {
        GuiSearchEntry declarative = GuiSearchCatalog.find("settings.pe.autoEat")
                .orElseThrow(() -> new AssertionError("missing representative declarative entry"));
        GuiSearchEntry overview = GuiSearchCatalog.find("overview.ai_memory.graphMemory")
                .orElseThrow(() -> new AssertionError("missing representative overview entry"));

        check(GuiSearchCatalog.filter("pe auto eat", Function.identity()).contains(declarative),
                "identity localization finds declarative metadata");
        check(GuiSearchCatalog.filter("overview graph memory", Function.identity()).contains(overview),
                "identity localization finds overview metadata and keywords");

        Map<String, String> localized = new HashMap<>();
        localized.put(declarative.titleKey(), "Declarative Alpha");
        localized.put(declarative.descriptionKey(), "Detail Beta");
        localized.put(declarative.sectionKey(), "Section Gamma");
        localized.put(Player2NpcTab.fromWireName(declarative.tabWireName()).translationKey(),
                "Destination Delta");
        localized.put(overview.titleKey(), "Overview Epsilon");
        localized.put(overview.descriptionKey(), "Explanation Zeta");
        Function<String, String> localizer = key -> localized.getOrDefault(key, key);

        check(GuiSearchCatalog.filter(
                        "declarative detail section destination", localizer).contains(declarative),
                "localized title, description, section, and tab tokens are ANDed");
        check(GuiSearchCatalog.filter("overview explanation", localizer).contains(overview),
                "localized overview title and description are searchable");
        check(!GuiSearchCatalog.filter("declarative missingtoken", localizer).contains(declarative),
                "all query tokens are required");

        List<GuiSearchEntry> behavior = GuiSearchCatalog.overviewEntries().subList(0, 3);
        GuiSearchEntry other = behavior.get(0);
        GuiSearchEntry prefix = behavior.get(1);
        GuiSearchEntry exact = behavior.get(2);
        Map<String, String> rankedText = new HashMap<>();
        rankedText.put(other.titleKey(), "Unrelated title");
        rankedText.put(prefix.titleKey(), "rankprobe extended");
        rankedText.put(exact.titleKey(), "rankprobe");
        rankedText.put(Player2NpcTab.BEHAVIOR.translationKey(), "rankprobe destination");
        List<GuiSearchEntry> ranked = GuiSearchCatalog.filter(
                "rankprobe", key -> rankedText.getOrDefault(key, key));
        check(ranked.size() >= 3 && ranked.get(0) == exact && ranked.get(1) == prefix,
                "exact and prefix titles rank ahead of other matches");
        int previousCatalogIndex = -1;
        for (int i = 2; i < ranked.size(); i++) {
            int catalogIndex = GuiSearchCatalog.all().indexOf(ranked.get(i));
            check(catalogIndex > previousCatalogIndex,
                    "other matches preserve stable catalog order");
            previousCatalogIndex = catalogIndex;
        }
        check(ranked.contains(other), "non-title tab match remains in results");
        check(GuiSearchCatalog.filter(" \t ", Function.identity()).equals(GuiSearchCatalog.all()),
                "blank query returns the stable full catalog");
    }

    private static void englishLocaleContract() {
        JsonObject english = loadEnglishLocale();
        for (GuiSearchEntry entry : GuiSearchCatalog.all()) {
            requireNonblank(english, entry.titleKey(), "entry title");
            if (!entry.descriptionKey().isBlank()) {
                requireNonblank(english, entry.descriptionKey(), "entry description");
            }
            if (!entry.sectionKey().isBlank()) {
                requireNonblank(english, entry.sectionKey(), "entry section");
            }
            Player2NpcTab tab = Player2NpcTab.fromWireName(entry.tabWireName());
            check(tab != Player2NpcTab.UNKNOWN, "entry tab is recognized: " + entry.id());
            requireNonblank(english, tab.translationKey(), "entry tab");
        }
        // Telemetry entries stay out of all() while the release flag hides the tab; their keys are still required.
        for (GuiSearchEntry entry : GuiSearchCatalog.overviewEntries()) {
            requireNonblank(english, entry.titleKey(), "overview entry title");
            if (!entry.descriptionKey().isBlank()) {
                requireNonblank(english, entry.descriptionKey(), "overview entry description");
            }
            requireNonblank(english, Player2NpcTab.fromWireName(entry.tabWireName()).translationKey(),
                    "overview entry tab");
        }
        for (String key : NEW_SEARCH_KEYS) {
            requireNonblank(english, key, "Search UI");
        }
    }

    private static JsonObject loadEnglishLocale() {
        String resource = "assets/player2npc/lang/en_us.json";
        InputStream stream = GuiSearchCatalogSelfTest.class.getClassLoader()
                .getResourceAsStream(resource);
        if (stream == null) {
            throw new AssertionError("missing locale resource " + resource);
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                throw new AssertionError("locale is not a JSON object: en_us");
            }
            return parsed.getAsJsonObject();
        } catch (java.io.IOException error) {
            throw new AssertionError("failed reading locale en_us", error);
        }
    }

    private static void requireNonblank(JsonObject locale, String key, String context) {
        check(locale.has(key) && !value(locale, key).isBlank(), context + " missing " + key);
    }

    private static String value(JsonObject locale, String key) {
        JsonElement value = locale.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("GUI Search self-test failed: " + message);
        }
    }
}
