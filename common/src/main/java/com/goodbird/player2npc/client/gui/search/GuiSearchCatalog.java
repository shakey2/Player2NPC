package com.goodbird.player2npc.client.gui.search;

import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingDefinition;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingsCatalog;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Complete, immutable index of configuration controls that may be reached from Search. */
public final class GuiSearchCatalog {
    private static final Set<String> EXCLUDED_TABS = Set.of(
            "getting_started",
            "companions",
            "character_detail",
            "search",
            "unknown");

    private static final List<GuiSearchEntry> OVERVIEW_ENTRIES = buildOverviewEntries();
    private static final List<GuiSearchEntry> ALL = buildAll();
    private static final Map<String, GuiSearchEntry> BY_ID = buildById();

    private GuiSearchCatalog() {
    }

    public static List<GuiSearchEntry> all() {
        return ALL;
    }

    public static List<GuiSearchEntry> overviewEntries() {
        return OVERVIEW_ENTRIES;
    }

    public static Optional<GuiSearchEntry> find(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(BY_ID.get(id));
    }

    /** Tabs in these non-configuration surfaces never contribute search results. */
    public static boolean isExcludedTab(String tabWireName) {
        return tabWireName == null || EXCLUDED_TABS.contains(tabWireName);
    }

    /**
     * Finds entries using localized presentation text plus stable metadata. Whitespace-separated query
     * tokens are ANDed. Exact localized titles rank first, title prefixes second, and every bucket keeps
     * catalog order.
     */
    public static List<GuiSearchEntry> filter(
            String query, Function<String, String> localizer) {
        Objects.requireNonNull(localizer, "localizer");
        String normalizedQuery = normalize(query);
        if (normalizedQuery.isBlank()) {
            return ALL;
        }

        String[] tokens = normalizedQuery.split("\\s+");
        ArrayList<GuiSearchEntry> exactTitles = new ArrayList<>();
        ArrayList<GuiSearchEntry> titlePrefixes = new ArrayList<>();
        ArrayList<GuiSearchEntry> otherMatches = new ArrayList<>();

        for (GuiSearchEntry entry : ALL) {
            String title = normalize(localize(localizer, entry.titleKey()));
            String searchable = searchableText(entry, localizer, title);
            if (!containsEveryToken(searchable, tokens)) {
                continue;
            }
            if (title.equals(normalizedQuery)) {
                exactTitles.add(entry);
            } else if (title.startsWith(normalizedQuery)) {
                titlePrefixes.add(entry);
            } else {
                otherMatches.add(entry);
            }
        }

        ArrayList<GuiSearchEntry> result = new ArrayList<>(
                exactTitles.size() + titlePrefixes.size() + otherMatches.size());
        result.addAll(exactTitles);
        result.addAll(titlePrefixes);
        result.addAll(otherMatches);
        return List.copyOf(result);
    }

    private static List<GuiSearchEntry> buildAll() {
        ArrayList<GuiSearchEntry> entries = new ArrayList<>(
                GuiSettingsCatalog.all().size() + OVERVIEW_ENTRIES.size());
        for (GuiSettingDefinition definition : GuiSettingsCatalog.all()) {
            if (isExcludedTab(definition.tabWireName())) {
                continue;
            }
            entries.add(new GuiSearchEntry(
                    "settings." + definition.id(),
                    definition.tabWireName(),
                    definition.titleKey(),
                    definition.descriptionKey(),
                    definition.section().translationKey(),
                    GuiSearchEntry.View.SETTINGS,
                    definition.id(),
                    List.of(
                            splitIdentifier(definition.configKey()),
                            definition.source().name().toLowerCase(Locale.ROOT).replace('_', ' '),
                            definition.section().key().replace('_', ' '))));
        }
        entries.addAll(OVERVIEW_ENTRIES);
        return List.copyOf(entries);
    }

    private static List<GuiSearchEntry> buildOverviewEntries() {
        ArrayList<GuiSearchEntry> entries = new ArrayList<>(28);

        entries.add(overview("behavior", "autoEquip",
                "screen.player2npc.ui.behavior.auto_equip", "", "automatic equipment"));
        entries.add(overview("behavior", "autoRespawn",
                "screen.player2npc.ui.behavior.auto_respawn", "", "death recovery"));
        entries.add(overview("behavior", "botPermadeath",
                "screen.player2npc.ui.behavior.bot_permadeath", "", "permanent death"));

        entries.add(overview("budget", "softCalls",
                "screen.player2npc.ui.budget.soft_calls", "", "call warning"));
        entries.add(overview("budget", "hardCalls",
                "screen.player2npc.ui.budget.hard_calls", "", "call limit"));
        entries.add(overview("budget", "windowMinutes",
                "screen.player2npc.ui.budget.window_minutes", "", "usage window"));
        entries.add(overview("budget", "softJoules",
                "screen.player2npc.ui.budget.soft_joules", "", "energy warning"));
        entries.add(overview("budget", "hardJoules",
                "screen.player2npc.ui.budget.hard_joules", "", "energy limit"));
        entries.add(overview("budget", "joulesRefreshSeconds",
                "screen.player2npc.ui.budget.joules_refresh", "", "energy refresh"));

        entries.add(overview("access_lists", "userListMode",
                "screen.player2npc.ui.behavior.user_list_mode", "", "player access mode"));
        entries.add(overview("access_lists", "botListMode",
                "screen.player2npc.ui.behavior.bot_list_mode", "", "companion access mode"));
        entries.add(overview("access_lists", "userWhitelist",
                "screen.player2npc.ui.access.user_whitelist", "", "allowed players"));
        entries.add(overview("access_lists", "userBlacklist",
                "screen.player2npc.ui.access.user_blacklist", "", "blocked players"));
        entries.add(overview("access_lists", "botWhitelist",
                "screen.player2npc.ui.access.bot_whitelist", "", "allowed companions"));
        entries.add(overview("access_lists", "botBlacklist",
                "screen.player2npc.ui.access.bot_blacklist", "", "blocked companions"));

        addDescribedOverview(entries, "mod_intelligence", "enabled",
                "screen.player2npc.ui.mod_intelligence.setting.enabled", "mod scanning");
        addDescribedOverview(entries, "mod_intelligence", "enrichmentEnabled",
                "screen.player2npc.ui.mod_intelligence.setting.enrichment", "metadata enrichment");
        addDescribedOverview(entries, "mod_intelligence", "maxEnrichmentCalls",
                "screen.player2npc.ui.mod_intelligence.setting.max_calls", "enrichment budget");
        addDescribedOverview(entries, "mod_intelligence", "bypassBudgetGate",
                "screen.player2npc.ui.mod_intelligence.setting.bypass", "ignore budget");

        addDescribedOverview(entries, "ai_memory", "deepsearchRetry",
                "screen.player2npc.ui.ai_memory.deepsearch_retry", "deep search retry");
        addDescribedOverview(entries, "ai_memory", "aliasLearning",
                "screen.player2npc.ui.ai_memory.alias_learning", "name aliases");
        addDescribedOverview(entries, "ai_memory", "deepsearchChatNotice",
                "screen.player2npc.ui.ai_memory.deepsearch_notice", "deep search chat message");
        addDescribedOverview(entries, "ai_memory", "toolRetrievalTopK",
                "screen.player2npc.ui.ai_memory.tool_top_k", "tool result count");
        addDescribedOverview(entries, "ai_memory", "graphMemory",
                "screen.player2npc.ui.ai_memory.graph_memory", "memory graph");
        addDescribedOverview(entries, "ai_memory", "companionMood",
                "screen.player2npc.ui.ai_memory.companion_mood", "mood memory");
        addDescribedOverview(entries, "ai_memory", "memoryCallsPerWindow",
                "screen.player2npc.ui.ai_memory.memory_calls", "memory call budget");

        entries.add(overview("profiles_models", "fallbackBehavior",
                "screen.player2npc.ui.profiles.soft_limit.title",
                "screen.player2npc.ui.profiles.soft_limit.description", "profile fallback behavior"));
        entries.add(overview("profiles_models", "fallbackProfile",
                "screen.player2npc.ui.profiles.fallback.title",
                "screen.player2npc.ui.profiles.fallback.description", "backup profile"));

        if (entries.size() != 28) {
            throw new IllegalStateException("Overview search catalog must contain exactly 28 controls");
        }
        return List.copyOf(entries);
    }

    private static void addDescribedOverview(
            List<GuiSearchEntry> entries,
            String tabWireName,
            String targetId,
            String titleKey,
            String... keywords) {
        entries.add(overview(tabWireName, targetId, titleKey, titleKey + ".description", keywords));
    }

    private static GuiSearchEntry overview(
            String tabWireName,
            String targetId,
            String titleKey,
            String descriptionKey,
            String... additionalKeywords) {
        ArrayList<String> keywords = new ArrayList<>(additionalKeywords.length + 1);
        keywords.add(splitIdentifier(targetId));
        Collections.addAll(keywords, additionalKeywords);
        return new GuiSearchEntry(
                "overview." + tabWireName + "." + targetId,
                tabWireName,
                titleKey,
                descriptionKey,
                "",
                GuiSearchEntry.View.OVERVIEW,
                targetId,
                keywords);
    }

    private static Map<String, GuiSearchEntry> buildById() {
        LinkedHashMap<String, GuiSearchEntry> entries = new LinkedHashMap<>();
        for (GuiSearchEntry entry : ALL) {
            GuiSearchEntry previous = entries.put(entry.id(), entry);
            if (previous != null) {
                throw new IllegalStateException("Duplicate search entry id: " + entry.id());
            }
            if (isExcludedTab(entry.tabWireName())) {
                throw new IllegalStateException("Search entry targets an excluded tab: " + entry.id());
            }
        }
        return Collections.unmodifiableMap(entries);
    }

    private static String searchableText(
            GuiSearchEntry entry,
            Function<String, String> localizer,
            String localizedTitle) {
        StringBuilder text = new StringBuilder(localizedTitle);
        append(text, localize(localizer, entry.descriptionKey()));
        append(text, localize(localizer, entry.sectionKey()));
        Player2NpcTab tab = Player2NpcTab.fromWireName(entry.tabWireName());
        append(text, localize(localizer, tab.translationKey()));
        append(text, entry.id());
        append(text, entry.targetId());
        append(text, entry.tabWireName());
        for (String keyword : entry.keywords()) {
            append(text, keyword);
        }
        return normalize(text.toString());
    }

    private static void append(StringBuilder text, String value) {
        if (value != null && !value.isBlank()) {
            text.append(' ').append(value);
        }
    }

    private static String localize(Function<String, String> localizer, String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        String localized = localizer.apply(key);
        return localized == null ? "" : localized;
    }

    private static boolean containsEveryToken(String searchable, String[] tokens) {
        for (String token : tokens) {
            if (!searchable.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private static String splitIdentifier(String value) {
        return value
                .replaceAll("(?<=[\\p{Ll}\\d])(?=\\p{Lu})", " ")
                .replace('_', ' ');
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }
}
