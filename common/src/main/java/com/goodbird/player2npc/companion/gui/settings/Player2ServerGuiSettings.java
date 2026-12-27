package com.goodbird.player2npc.companion.gui.settings;

import com.player2.playerengine.chunkloading.ChunkLoadingPolicy;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Player2 server-owned settings approved for the mod settings UI. */
final class Player2ServerGuiSettings {
    private static final GuiSettingSource SOURCE = GuiSettingSource.PLAYER2_SERVER;
    private static final String BEHAVIOR = "behavior";
    private static final String BUDGET = "budget";
    private static final String AI_MEMORY = "ai_memory";
    private static final String MOD_INTELLIGENCE = "mod_intelligence";
    private static final String BUILDING = "building";
    private static final GuiSettingEffect LIVE = GuiSettingEffect.LIVE;

    static final List<GuiSettingDefinition> ALL = List.of(
            enumerated("payerMode", BUDGET, GuiSettingSections.BILLING_ROUTING,
                    LIVE, "PROMPTER_PAYS", "OWNER_PAYS_ALL"),
            bool("ownerOfflineServerContinuation", BUDGET, GuiSettingSections.BILLING_ROUTING, LIVE),
            bool("callByNameChat", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS, LIVE),
            integer("maxSpawnedCompanionsPerPlayer", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS,
                    1, 20, false, GuiSettingZeroMeaning.NONE),
            integer("maxStoredCharacterIdsPerPlayer", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS,
                    0, 100, false, GuiSettingZeroMeaning.UNLIMITED),
            integer("chatCompletionMaxOutputTokens", BUDGET, GuiSettingSections.BILLING_ROUTING,
                    1, 100000, true, GuiSettingZeroMeaning.NONE),
            bool("serverOverridesPlayerConfig", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS, LIVE),
            bool("companionSpawnAtLastDisconnectLocation", BEHAVIOR,
                    GuiSettingSections.SURVIVAL_COMBAT_TRAVEL, LIVE),
            enumerated("botKeepInventoryOverride", BEHAVIOR, GuiSettingSections.SURVIVAL_COMBAT_TRAVEL,
                    LIVE, "FOLLOW_GAMERULE", "FORCE_KEEP", "FORCE_DROP"),
            bool("botTtsPlaybackAckEnabled", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS, LIVE),
            bool("peerTalkRestraintHardGateEnabled", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS, LIVE),
            integer("peerTalkRestraintGateThreshold", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS,
                    2, 20, false, GuiSettingZeroMeaning.NONE),
            integer("peerTalkRestraintCooldownSeconds", BEHAVIOR, GuiSettingSections.GENERAL_LIMITS,
                    1, 60, false, GuiSettingZeroMeaning.NONE),
            bool("ragLiveEnabled", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT, LIVE),
            bool("localizedCommandAliasesEnabled", AI_MEMORY,
                    GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT, LIVE),
            integer("ragMinGoalChars", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 16, false, GuiSettingZeroMeaning.NONE),
            integer("deepCheckMaxAttemptsPerTurn", AI_MEMORY,
                    GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    0, 3, false, GuiSettingZeroMeaning.OFF),
            integer("deepCheckCallsPerWindow", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    0, 100, false, GuiSettingZeroMeaning.UNLIMITED),
            integer("deepCheckWindowMinutes", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 1440, true, GuiSettingZeroMeaning.NONE),
            percent("deepCheckWeakTokenCoverage", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT),
            bool("enableCommandDecisions", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT, LIVE),
            bool("enableCommandDecisionRecovery", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT, LIVE),
            integer("decisionCallsPerWindow", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    0, 500, false, GuiSettingZeroMeaning.OFF),
            integer("decisionDeadlineMs", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1_000, 10_000, true, GuiSettingZeroMeaning.NONE),
            integer("decisionMaxInputTokens", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    500, 32_000, true, GuiSettingZeroMeaning.NONE),
            enumerated("decisionModel", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    LIVE, "jev-1.14.0", "jev-1.13.0"),
            bool("forceDeepCheckOnEmpty", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT, LIVE),
            integer("memoryWindowMinutes", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 1440, true, GuiSettingZeroMeaning.NONE),
            integer("memoryExtractionBatchMin", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 100, false, GuiSettingZeroMeaning.NONE),
            integer("memoryExtractionBatchMax", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 100, false, GuiSettingZeroMeaning.NONE),
            integer("memoryExtractionLengthThreshold", AI_MEMORY,
                    GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 32768, true, GuiSettingZeroMeaning.NONE),
            integer("memoryMaxHops", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 6, false, GuiSettingZeroMeaning.NONE),
            integer("memoryMaxEgoNodes", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 4096, true, GuiSettingZeroMeaning.NONE),
            integer("memoryBlockCharCap", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    0, 8000, false, GuiSettingZeroMeaning.NONE),
            percent("memoryMinConfidence", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT),
            GuiSettingDefinition.permille(SOURCE, "memoryDecayBase", AI_MEMORY,
                    GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT, 1, 1000, LIVE),
            integer("memoryRetrievalTopK", AI_MEMORY, GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 50, false, GuiSettingZeroMeaning.NONE),
            integer("reflectionImportanceThreshold", AI_MEMORY,
                    GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    1, 100000, true, GuiSettingZeroMeaning.NONE),
            integer("relationshipSummaryCharCap", AI_MEMORY,
                    GuiSettingSections.RAG_DEEPSEARCH_MEMORY_EXPERT,
                    0, 1000, false, GuiSettingZeroMeaning.OFF),
            GuiSettingDefinition.bool(SOURCE, "modIntelligenceInspectOnLaunch", MOD_INTELLIGENCE,
                    GuiSettingSections.MOD_INTELLIGENCE, GuiSettingEffect.NEXT_LAUNCH),
            integer("modIntelligenceMaxInspectEntriesPerLaunch", MOD_INTELLIGENCE,
                    GuiSettingSections.MOD_INTELLIGENCE,
                    0, 50000, false, GuiSettingZeroMeaning.UNLIMITED),
            integer("modIntelligenceMaxEnrichmentFailuresPerLaunch", MOD_INTELLIGENCE,
                    GuiSettingSections.MOD_INTELLIGENCE,
                    1, 500, false, GuiSettingZeroMeaning.NONE),
            integer("modIntelligenceQueryTopK", MOD_INTELLIGENCE, GuiSettingSections.MOD_INTELLIGENCE,
                    1, 50, false, GuiSettingZeroMeaning.NONE),
            percent("modIntelligenceMinQueryConfidence", MOD_INTELLIGENCE,
                    GuiSettingSections.MOD_INTELLIGENCE),
            bool("freeBuilding", BUILDING, GuiSettingSections.BUILDING_POLICY, LIVE),
            bool("ignoreBuildReach", BUILDING, GuiSettingSections.BUILDING_POLICY, LIVE),
            enumerated("defaultSuggestionPreset", "profiles_models", GuiSettingSections.MODEL_SUGGESTIONS,
                    LIVE, "budget-a", "budget-b", "budget-c", "balance-a", "balance-b", "balance-c",
                    "performance-a", "performance-b", "performance-c"),
            bool("serverOverridesChunkLoading", BEHAVIOR, GuiSettingSections.CHUNK_LOADING, LIVE),
            bool("serverChunkLoadingEnabled", BEHAVIOR, GuiSettingSections.CHUNK_LOADING, LIVE),
            integer("serverChunkLoadingMaxRange", BEHAVIOR, GuiSettingSections.CHUNK_LOADING,
                    ChunkLoadingPolicy.MIN_RANGE, ChunkLoadingPolicy.MAX_RANGE, false,
                    GuiSettingZeroMeaning.NONE));

    private Player2ServerGuiSettings() {
    }

    private static GuiSettingDefinition bool(
            String key, String tab, GuiSettingSection section, GuiSettingEffect effect) {
        return GuiSettingDefinition.bool(SOURCE, key, tab, section, effect);
    }

    private static GuiSettingDefinition integer(
            String key,
            String tab,
            GuiSettingSection section,
            int minimum,
            int maximum,
            boolean logarithmicHint,
            GuiSettingZeroMeaning zeroMeaning) {
        return GuiSettingDefinition.integer(SOURCE, key, tab, section, minimum, maximum, 1,
                logarithmicHint, LIVE, zeroMeaning);
    }

    private static GuiSettingDefinition percent(
            String key, String tab, GuiSettingSection section) {
        return GuiSettingDefinition.percent(SOURCE, key, tab, section, LIVE);
    }

    private static GuiSettingDefinition enumerated(
            String key,
            String tab,
            GuiSettingSection section,
            GuiSettingEffect effect,
            String... tokens) {
        List<GuiSettingOption> options = Arrays.stream(tokens)
                .map(token -> new GuiSettingOption(token, optionKey(key, token)))
                .toList();
        return GuiSettingDefinition.enumerated(SOURCE, key, tab, section, options, effect);
    }

    private static String optionKey(String key, String token) {
        return "screen.player2npc.ui.settings.option.server." + key + "."
                + token.toLowerCase(Locale.ROOT);
    }
}
