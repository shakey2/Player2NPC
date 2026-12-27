package com.goodbird.player2npc.companion.gui;

import com.goodbird.player2npc.client.gui.CompanionAutonomyGui;
import com.goodbird.player2npc.client.gui.CompanionChunkLoadingGui;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.settings.Player2NpcConfigService;
import com.goodbird.player2npc.companion.AutomatoneEntity;
import com.goodbird.player2npc.companion.BotBlacklistStorage;
import com.goodbird.player2npc.companion.BotWhitelistStorage;
import com.goodbird.player2npc.companion.CharacterStorageOperations;
import com.goodbird.player2npc.companion.CompanionManager;
import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.companion.PermadeathBanStorage;
import com.goodbird.player2npc.companion.UserBlacklistStorage;
import com.goodbird.player2npc.companion.UserWhitelistStorage;
import com.goodbird.player2npc.companion.onboarding.OnboardingService;
import com.player2.playerengine.PlayerEngineController;
import com.player2.playerengine.PlayerEngineSettingsAdminService;
import com.player2.playerengine.agentic.AgenticRunRegistry;
import com.player2.playerengine.agentic.AgenticRunSnapshot;
import com.player2.playerengine.autonomy.AutonomyOrder;
import com.player2.playerengine.autonomy.AutonomyService;
import com.player2.playerengine.autonomy.CompanionAutonomy;
import com.player2.playerengine.autonomy.CompanionAutonomyStore;
import com.player2.playerengine.chunkloading.ChunkLoadingGlobals;
import com.player2.playerengine.chunkloading.CompanionChunkSettings;
import com.player2.playerengine.chunkloading.CompanionChunkSettingsStore;
import com.player2.playerengine.automaton.api.entity.LivingEntityInventory;
import com.player2.playerengine.executor.StepExecution;
import com.player2.playerengine.memory.MemoryGraph;
import com.player2.playerengine.memory.MemoryDurableFactClassifier;
import com.player2.playerengine.memory.MemoryNode;
import com.player2.playerengine.memory.MemoryScope;
import com.player2.playerengine.memory.MemoryStore;
import com.player2.playerengine.memory.MemoryStoreRegistry;
import com.player2.playerengine.modintelligence.ModIntelligenceAdminService;
import com.player2.playerengine.modintelligence.ModIntelligenceService;
import com.player2.playerengine.modintelligence.ModIntelligenceStatus;
import com.player2.playerengine.modintelligence.query.CapabilityHit;
import com.player2.playerengine.player2api.Character;
import com.player2.playerengine.executor.BudgetTracker;
import com.player2.playerengine.player2api.BotLifecycleSettings;
import com.player2.playerengine.player2api.BotLifecycleSettingsResolver;
import com.player2.playerengine.player2api.BudgetLimitChange;
import com.player2.playerengine.player2api.BudgetThresholdsResolver;
import com.player2.playerengine.player2api.JoulesCache;
import com.player2.playerengine.player2api.PlayerBudgetConfigHolder;
import com.player2.playerengine.player2api.AIPersistantData;
import com.player2.playerengine.player2api.config.BudgetThresholds;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import com.player2.playerengine.player2api.config.Player2PayerMode;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore.PresetMenuEntry;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore.SuggestionSnapshot;
import com.player2.playerengine.player2api.routing.ModelSuggestionStore.State;
import com.player2.playerengine.player2api.config.PlayerBudgetConfig;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.CompanionDefaultExecutionStatus;
import com.player2.playerengine.state.CompanionDefaultState;
import com.player2.playerengine.state.CompanionDefaultStateService;
import com.player2.playerengine.state.CompanionDefaultStateServiceRegistry;
import com.player2.playerengine.state.CompanionDefaultStateTransitionRequest;
import com.player2.playerengine.state.CompanionDefaultStateTransitionResult;
import com.player2.playerengine.state.CompanionDefaultStateView;
import com.player2.playerengine.state.DefaultStateRuntimeEvent;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

public final class Player2NpcGuiStateService {
    private static final int MEMORY_FACT_MAX_LINES = 6;
    private static final int MEMORY_FACT_MAX_CHARS = 160;
    private static final int MEMORY_FACTS_FIELD_MAX_CHARS = 900;
    private static final int ACCESS_LIST_MAX_ENTRIES = 128;
    private static final int ACCESS_LIST_MAX_TOKEN_LENGTH = 96;
    private static final int ACCESS_LIST_MAX_CHARACTER_LENGTH = 80;
    private static final int MOD_INTELLIGENCE_RESULT_TEXT_LIMIT = 180;
    private static final int BUDGET_CALLS_MAX = 999_999;
    private static final int BUDGET_JOULES_MAX = 999_999_999;
    private static final int BUDGET_WINDOW_MINUTES_MAX = 1_440;
    private static final int BUDGET_REFRESH_SECONDS_MIN = 60;
    private static final int BUDGET_REFRESH_SECONDS_MAX = 86_400;
    private static final int AI_MEMORY_CALLS_MAX = 1_000;
    private static final Object GUI_SESSION_LOCK = new Object();
    private static final Map<MinecraftServer, Map<UUID, GuiSessionState>> GUI_SESSIONS =
            new IdentityHashMap<>();
    private static final UUID INVALID_ACTION_ID = new UUID(0L, 0L);
    private static final String GUI_STATE_SOURCE = "player2npc.gui";

    private Player2NpcGuiStateService() {
    }

    public static void clearOwnerSession(ServerPlayer player) {
        if (player == null) {
            return;
        }
        synchronized (GUI_SESSION_LOCK) {
            MinecraftServer server = player.getServer();
            if (server != null) {
                Map<UUID, GuiSessionState> sessions = GUI_SESSIONS.get(server);
                if (sessions != null) {
                    sessions.remove(player.getUUID());
                    if (sessions.isEmpty()) {
                        GUI_SESSIONS.remove(server);
                    }
                }
            } else {
                GUI_SESSIONS.values().forEach(sessions -> sessions.remove(player.getUUID()));
                GUI_SESSIONS.entrySet().removeIf(entry -> entry.getValue().isEmpty());
            }
        }
    }

    public static void clearServerSessions(MinecraftServer server) {
        if (server == null) {
            return;
        }
        synchronized (GUI_SESSION_LOCK) {
            GUI_SESSIONS.remove(server);
        }
    }

    private static GuiSessionState sessionFor(MinecraftServer server, UUID ownerUuid) {
        synchronized (GUI_SESSION_LOCK) {
            return GUI_SESSIONS.computeIfAbsent(server, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(ownerUuid, ignored -> new GuiSessionState());
        }
    }

    public static Player2NpcGuiSnapshot snapshot(ServerPlayer player, Player2NpcTab tab) {
        return snapshot(player, tab, "", Map.of());
    }

    /**
     * @param chunkCharacterId the companion whose screen is open, or empty
     * @param answerFields the fields that answer a request, kept when the snapshot is full
     */
    public static Player2NpcGuiSnapshot snapshot(
            ServerPlayer player,
            Player2NpcTab tab,
            String chunkCharacterId,
            Map<String, String> answerFields) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            LinkedHashMap<String, String> fields = new LinkedHashMap<>(answerFields);
            fields.put("state", "no_server");
            return new Player2NpcGuiSnapshot(tab, fields);
        }
        long generation = sessionFor(server, player.getUUID()).nextGeneration();
        LinkedHashMap<String, String> leading = new LinkedHashMap<>();
        if (tab == Player2NpcTab.COMPANIONS && chunkCharacterId != null && !chunkCharacterId.isEmpty()) {
            chunkLoadingAnswer(server, player.getUUID(), chunkCharacterId)
                    .ifPresent(value -> leading.put(CompanionChunkLoadingGui.SNAPSHOT_FIELD, value));
        }
        leading.putAll(answerFields);
        return snapshot(player, tab, generation, null, leading);
    }

    private static Player2NpcGuiSnapshot snapshot(
            ServerPlayer player,
            Player2NpcTab tab,
            long generation,
            Player2NpcGuiSnapshot.DefaultStateActionResult stateActionResult,
            Map<String, String> leading) {
        // The snapshot keeps the first MAX_FIELDS entries, so what answers a request goes in before the rest.
        LinkedHashMap<String, String> fields = new LinkedHashMap<>(leading);
        LinkedHashMap<String, CompoundTag> itemFields = new LinkedHashMap<>();
        MinecraftServer server = player.getServer();
        SuggestionSnapshot suggestionSnapshot = tab == Player2NpcTab.PROFILES_MODELS
                ? ModelSuggestionStore.snapshot() : null;
        if (server == null) {
            fields.put("state", "no_server");
            return new Player2NpcGuiSnapshot(tab, fields);
        }
        switch (tab) {
            case COMPANIONS -> companionSnapshot(server, player, fields, itemFields);
            case BEHAVIOR -> behaviorSnapshot(server, player, fields);
            case BUDGET -> budgetSnapshot(server, player, fields);
            case ACCESS_LISTS -> accessListSnapshot(server, player, fields);
            case MOD_INTELLIGENCE -> modIntelligenceSnapshot(server, player, fields);
            case AI_MEMORY -> aiMemorySnapshot(player, fields);
            case PROFILES_MODELS -> aiModelsSnapshot(server, player, fields, suggestionSnapshot);
            case GETTING_STARTED -> gettingStartedSnapshot(server, player, fields);
            case AUTOMATION_ITEMS -> fields.put("state", "ready");
            case BUILDING -> fields.put("state", "ready");
            case SEARCH, TELEMETRY, UNKNOWN -> fields.put("state", "unsupported_tab");
        }
        Player2NpcConfigService.appendSnapshot(server, player, tab, fields, suggestionSnapshot);
        // Experience is appended after all tab/config fields so its row budget sees the actual
        // remaining GuiProtocol.MAX_FIELDS capacity; the constructor will not silently truncate it.
        if (tab == Player2NpcTab.COMPANIONS) {
            CompanionManager manager = CompanionManager.get(player);
            List<CharacterStorageOperations.StoredCharacterRow> stored =
                    CharacterStorageOperations.listStoredCharacters(server, player.getUUID());
            CompanionExperienceSnapshotProjection.append(
                    server, player.getUUID(), stored, manager.getActiveCompanions(), fields);
        }
        // An answer field wins over a tab field of the same name; it keeps its place at the front.
        fields.putAll(leading);
        Player2NpcGuiSnapshot.DefaultStateActionResult result = stateActionResult == null
                ? null : stateActionResult.atGeneration(generation);
        return new Player2NpcGuiSnapshot(tab, fields, itemFields, generation, result);
    }

    static final class GuiSessionState {
        private long generation;
        private final LinkedHashMap<UUID, CachedDefaultStateAction> recentActions =
                new LinkedHashMap<>();

        synchronized long nextGeneration() {
            generation = Math.incrementExact(generation);
            return generation;
        }

        synchronized CachedActionLookup find(DefaultStateActionRequest request) {
            CachedDefaultStateAction cached = recentActions.get(request.actionId());
            if (cached == null) {
                return new CachedActionLookup(CachedActionKind.MISS, null);
            }
            return cached.request().equals(request)
                    ? new CachedActionLookup(CachedActionKind.DUPLICATE, cached.result())
                    : new CachedActionLookup(CachedActionKind.IDENTITY_CONFLICT, null);
        }

        synchronized void remember(
                DefaultStateActionRequest request,
                Player2NpcGuiSnapshot.DefaultStateActionResult result) {
            if (recentActions.containsKey(request.actionId())) {
                return;
            }
            recentActions.put(request.actionId(), new CachedDefaultStateAction(request, result));
            while (recentActions.size() > GuiProtocol.RECENT_STATE_ACTION_LIMIT) {
                recentActions.remove(recentActions.keySet().iterator().next());
            }
        }

        synchronized int recentActionCount() {
            return recentActions.size();
        }
    }

    record DefaultStateActionRequest(
            UUID actionId, String characterId, String desiredState, long expectedBehaviorRevision) {
    }

    private record CachedDefaultStateAction(
            DefaultStateActionRequest request,
            Player2NpcGuiSnapshot.DefaultStateActionResult result) {
    }

    enum CachedActionKind {
        MISS,
        DUPLICATE,
        IDENTITY_CONFLICT
    }

    record CachedActionLookup(
            CachedActionKind kind,
            Player2NpcGuiSnapshot.DefaultStateActionResult result) {
    }

    public static GuiActionResult applyUpdate(ServerPlayer player, Player2NpcTab tab, String action, int value) {
        return applyUpdate(player, tab, action, value, "");
    }

    public static Player2NpcGuiSnapshot setDefaultState(
            ServerPlayer player,
            UUID actionId,
            String rawCharacterId,
            String rawDesiredState,
            long expectedBehaviorRevision) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            Player2NpcGuiSnapshot.DefaultStateActionResult result = rejectedStateResult(
                    actionId, "IDLE", 0L, "STOPPED", "NO_SERVER");
            return new Player2NpcGuiSnapshot(
                    Player2NpcTab.COMPANIONS,
                    Map.of("state", "no_server"),
                    Map.of(),
                    0L,
                    result);
        }

        GuiSessionState session = sessionFor(server, player.getUUID());
        String safeRawId = rawCharacterId == null
                || rawCharacterId.length() > GuiProtocol.MAX_CHARACTER_ID_LENGTH
                ? "" : rawCharacterId;
        String safeRawState = rawDesiredState == null
                || rawDesiredState.length() > GuiProtocol.MAX_ENUM_TOKEN_LENGTH
                ? "" : rawDesiredState;
        DefaultStateActionRequest cacheRequest = actionId == null ? null : new DefaultStateActionRequest(
                actionId, safeRawId, safeRawState, expectedBehaviorRevision);
        if (cacheRequest != null) {
            CachedActionLookup cached = session.find(cacheRequest);
            if (cached.kind() == CachedActionKind.DUPLICATE) {
                long generation = session.nextGeneration();
                return snapshot(
                        player, Player2NpcTab.COMPANIONS, generation, cached.result(), Map.of());
            }
            if (cached.kind() == CachedActionKind.IDENTITY_CONFLICT) {
                long generation = session.nextGeneration();
                return snapshot(
                        player,
                        Player2NpcTab.COMPANIONS,
                        generation,
                        rejectedStateResult(
                                actionId, "IDLE", 0L, "IDENTITY_CONFLICT", "ACTION_ID_CONFLICT"),
                        Map.of());
            }
        }

        Optional<CompanionCharacterId> parsedId = CompanionCharacterId.tryParse(safeRawId);
        Optional<CompanionDefaultState> parsedState = parseDefaultState(safeRawState);
        Player2NpcGuiSnapshot.DefaultStateActionResult result;
        if (actionId == null) {
            result = rejectedStateResult(
                    null, "IDLE", 0L, "STOPPED", "INVALID_ACTION_ID");
        } else if (parsedId.isEmpty()) {
            result = rejectedStateResult(
                    actionId, "IDLE", 0L, "STOPPED", "INVALID_CHARACTER_ID");
        } else if (parsedState.isEmpty()) {
            result = rejectedStateResult(
                    actionId, "IDLE", 0L, "STOPPED", "INVALID_DEFAULT_STATE");
        } else if (expectedBehaviorRevision < 0L) {
            result = rejectedStateResult(
                    actionId,
                    parsedState.get().name(),
                    0L,
                    "STOPPED",
                    "INVALID_REVISION");
        } else if (CharacterStorageOperations.findStoredCharacter(
                server, player.getUUID(), parsedId.get()).isEmpty()) {
            result = rejectedStateResult(
                    actionId,
                    parsedState.get().name(),
                    0L,
                    "UNLOADED",
                    "CHARACTER_NOT_FOUND");
        } else {
            try {
                CompanionManager.DefaultStateBody body =
                        CompanionManager.get(player).resolveDefaultStateBody(parsedId.get().value());
                if (body.status() == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT) {
                    CompanionDefaultStateView current = CompanionDefaultStateServiceRegistry.forServer(server)
                            .view(player.getUUID(), parsedId.get());
                    result = rejectedStateResult(
                            actionId,
                            current.desiredState().name(),
                            current.persistenceRevision(),
                            CompanionDefaultExecutionStatus.IDENTITY_CONFLICT.name(),
                            "IDENTITY_CONFLICT");
                } else {
                    CompanionDefaultStateTransitionRequest request =
                            new CompanionDefaultStateTransitionRequest(
                                    player.getUUID(),
                                    parsedId.get(),
                                    parsedState.get(),
                                    OptionalLong.of(expectedBehaviorRevision),
                                    GUI_STATE_SOURCE,
                                    // GUI actionId idempotency ends at this session's 64-entry cache.
                                    // A replay after eviction must reach revision CAS, not a wider service cache.
                                    UUID.randomUUID());
                    CompanionDefaultStateService service =
                            CompanionDefaultStateServiceRegistry.forServer(server);
                    CompanionDefaultStateTransitionResult transition;
                    if (body.status() == CompanionManager.DefaultStateBodyStatus.CANONICAL
                            && body.entity().controller != null) {
                        transition = service.transition(request, body.entity().controller);
                    } else {
                        transition = service.transitionExpectingNoBinding(request);
                    }
                    result = stateActionResult(actionId, transition);
                }
            } catch (RuntimeException containedFailure) {
                CompanionDefaultStateView fallback;
                try {
                    fallback = CompanionDefaultStateServiceRegistry.forServer(server)
                            .view(player.getUUID(), parsedId.get());
                } catch (RuntimeException viewFailure) {
                    fallback = new CompanionDefaultStateView(
                            CompanionDefaultState.IDLE,
                            CompanionDefaultExecutionStatus.APPLY_FAILED,
                            0L,
                            Optional.of("STATE_SERVICE_FAILED"));
                }
                result = rejectedStateResult(
                        actionId,
                        fallback.desiredState().name(),
                        fallback.persistenceRevision(),
                        fallback.executionStatus().name(),
                        "STATE_SERVICE_FAILED");
            }
        }

        if (cacheRequest != null) {
            session.remember(cacheRequest, result);
        }
        long generation = session.nextGeneration();
        return snapshot(player, Player2NpcTab.COMPANIONS, generation, result, Map.of());
    }

    private static Optional<CompanionDefaultState> parseDefaultState(String token) {
        try {
            return Optional.of(CompanionDefaultState.valueOf(token));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return Optional.empty();
        }
    }

    private static Player2NpcGuiSnapshot.DefaultStateActionResult stateActionResult(
            UUID clientActionId,
            CompanionDefaultStateTransitionResult transition) {
        boolean accepted = switch (transition.outcome()) {
            case UNCHANGED, SAVED_ACTIVE, SAVED_DEFERRED, SAVED_APPLY_PENDING -> true;
            case REJECTED, STALE_REVISION -> false;
        };
        String reasonToken = transition.controlledReasonToken().orElseGet(() -> switch (transition.outcome()) {
            case REJECTED -> "REJECTED";
            case UNCHANGED -> "UNCHANGED";
            case STALE_REVISION -> "STALE_REVISION";
            case SAVED_ACTIVE, SAVED_DEFERRED -> "OK";
            case SAVED_APPLY_PENDING -> "APPLY_PENDING";
        });
        CompanionDefaultStateView current = transition.currentView();
        String executionStatus = current.executionStatus().name();
        if ("BINDING_MISMATCH".equals(reasonToken)
                || "BINDING_PRESENT".equals(reasonToken)) {
            executionStatus = CompanionDefaultExecutionStatus.IDENTITY_CONFLICT.name();
            reasonToken = "IDENTITY_CONFLICT";
        }
        return new Player2NpcGuiSnapshot.DefaultStateActionResult(
                clientActionId,
                accepted,
                current.desiredState().name(),
                current.persistenceRevision(),
                executionStatus,
                reasonToken,
                0L);
    }

    private static Player2NpcGuiSnapshot.DefaultStateActionResult rejectedStateResult(
            UUID actionId,
            String desiredState,
            long revision,
            String executionStatus,
            String reasonToken) {
        return new Player2NpcGuiSnapshot.DefaultStateActionResult(
                actionId == null ? INVALID_ACTION_ID : actionId,
                false,
                desiredState,
                revision,
                executionStatus,
                reasonToken,
                0L);
    }

    public static GuiActionResult applyUpdate(ServerPlayer player, Player2NpcTab tab, String action, int value, String text) {
        return applyUpdate(player, tab, action, value, text, null, "");
    }

    /** As above, with the packet's optional request correlation, passed on to registered companion actions. */
    public static GuiActionResult applyUpdate(ServerPlayer player, Player2NpcTab tab, String action, int value, String text,
                                              UUID correlationId, String correlationCharacterId) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return GuiActionResult.rejected("no_server");
        }
        if (action == null || action.isBlank()) {
            return GuiActionResult.rejected("missing_action");
        }
        if (action.startsWith("set.") || action.startsWith("set-current.")) {
            return Player2NpcConfigService.applyUpdate(server, player, tab, action, text);
        }
        return switch (tab) {
            case BEHAVIOR -> updateBehavior(server, player, action);
            case BUDGET -> updateBudget(server, player, action, value);
            case COMPANIONS -> updateCompanion(server, player, action,
                    new CompanionActionRegistry.Request(value, text, correlationId, correlationCharacterId));
            case ACCESS_LISTS -> updateAccessLists(server, player, action, text);
            case MOD_INTELLIGENCE -> updateModIntelligence(server, player, action, value, text);
            case AI_MEMORY -> updateAiMemory(player, action, value);
            case GETTING_STARTED -> OnboardingService.applyUpdate(server, player, action, text);
            case PROFILES_MODELS -> GuiActionResult.rejected("unsupported_action");
            case AUTOMATION_ITEMS -> GuiActionResult.rejected("unsupported_action");
            case BUILDING -> GuiActionResult.rejected("unsupported_action");
            default -> GuiActionResult.rejected("unsupported_action");
        };
    }

    private static void gettingStartedSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields) {
        fields.put("state", "ready");
        OnboardingService.appendFields(server, player, fields);
    }

    private static void companionSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields, Map<String, CompoundTag> itemFields) {
        CompanionManager manager = CompanionManager.get(player);
        List<CharacterStorageOperations.StoredCharacterRow> stored = CharacterStorageOperations.listStoredCharacters(server, player.getUUID());
        fields.put("storedCount", String.valueOf(stored.size()));
        appendStoredAdditionalPrompts(server, player, stored, fields);
        appendStoredDefaultStates(server, player, manager, stored, fields);
        appendStoredAutonomy(server, player.getUUID(), stored, fields);
        fields.put("liveCount", String.valueOf(manager.getLiveCompanionCount()));
        fields.put("canManageGlobal", String.valueOf(Player2NpcConfigService.canManageGlobal(server, player)));
        Map<String, CompanionStats> activeStats = activeCompanionStats(manager);
        fields.put("activeCount", String.valueOf(activeStats.size()));
        int index = 0;
        for (Map.Entry<String, CompanionStats> entry : activeStats.entrySet()) {
            CompanionStats stats = entry.getValue();
            fields.put("activeName." + index, entry.getKey());
            Character character = stats.companion().getCharacter();
            if (character != null && character.id() != null && !character.id().isBlank()) {
                fields.put("activeCharacterId." + index, character.id());
                String prompt = activeAdditionalPrompt(stats.companion());
                if (!prompt.isBlank()) {
                    fields.put("activeAdditionalPrompt." + index, prompt);
                }
            }
            fields.put("activeHealth." + index, String.valueOf(stats.health()));
            fields.put("activeMaxHealth." + index, String.valueOf(stats.maxHealth()));
            fields.put("activeFood." + index, String.valueOf(stats.foodLevel()));
            if (!stats.taskChainStatus().isBlank()) {
                fields.put("activeTaskChain." + index, stats.taskChainStatus());
            }
            appendInventorySnapshot(server.registryAccess(), index, stats.companion(), fields, itemFields);
            appendMemoryFactsSnapshot(server, index, stats.companion(), fields);
            index++;
        }
    }

    private static void appendStoredAdditionalPrompts(MinecraftServer server, ServerPlayer player,
                                                      List<CharacterStorageOperations.StoredCharacterRow> stored,
                                                      Map<String, String> fields) {
        int limit = Math.min(stored.size(), 40);
        for (int i = 0; i < limit; i++) {
            CharacterStorageOperations.StoredCharacterRow row = stored.get(i);
            if (row.characterId() == null || row.characterId().isBlank()) {
                continue;
            }
            fields.put("storedCharacterId." + i, row.characterId());
            if (!row.exactDisplayIdentity()) {
                continue;
            }
            String prompt = AIPersistantData.readAdditionalPrompt(server, player.getUUID(), row.characterId());
            if (!prompt.isBlank()) {
                fields.put("storedAdditionalPrompt." + i, prompt);
            }
        }
    }

    private static void appendStoredDefaultStates(
            MinecraftServer server,
            ServerPlayer player,
            CompanionManager manager,
            List<CharacterStorageOperations.StoredCharacterRow> stored,
            Map<String, String> fields) {
        CompanionDefaultStateService service = CompanionDefaultStateServiceRegistry.forServer(server);
        PlayerEngineSettingsAdminService.SnapshotResult legacySettings;
        try {
            legacySettings = PlayerEngineSettingsAdminService.snapshotResult();
        } catch (RuntimeException settingsFailure) {
            legacySettings = null;
        }
        Set<String> bannedCharacterIds = PermadeathBanStorage.load(server, player.getUUID());
        int limit = Math.min(stored.size(), 40);
        for (int i = 0; i < limit; i++) {
            CharacterStorageOperations.StoredCharacterRow row = stored.get(i);
            if (!row.exactDisplayIdentity()) {
                fields.put("storedDefaultStateAllowed." + i, "false");
                fields.put("storedDefaultStateReason." + i, "CHARACTER_ID_MISMATCH");
                continue;
            }
            Optional<CompanionCharacterId> parsed = CompanionCharacterId.tryParse(row.characterId());
            if (parsed.isEmpty()) {
                fields.put("storedDefaultStateAllowed." + i, "false");
                fields.put("storedDefaultStateReason." + i, "INVALID_CHARACTER_ID");
                continue;
            }
            try {
                CompanionManager.DefaultStateBody body = manager.resolveDefaultStateBody(row.characterId());
                String legacyIdleCommand = null;
                if (body.status() == CompanionManager.DefaultStateBodyStatus.CANONICAL
                        && body.entity().controller != null) {
                    legacyIdleCommand = body.entity().controller.getModSettings().getIdleCommand();
                } else if (legacySettings != null && !legacySettings.loadFailed()) {
                    legacyIdleCommand = legacySettings.values().getOrDefault("idleCommand", "");
                }
                CompanionDefaultStateView view = legacyIdleCommand == null
                        ? service.view(player.getUUID(), parsed.get())
                        : service.loadOrMigrate(
                                player.getUUID(),
                                parsed.get(),
                                legacyIdleCommand,
                                player.getGameProfile().getName());
                boolean offlineMigration = body.status()
                        == CompanionManager.DefaultStateBodyStatus.UNLOADED
                        || (body.status() == CompanionManager.DefaultStateBodyStatus.CANONICAL
                                && body.entity().controller == null);
                if (legacyIdleCommand != null && offlineMigration) {
                    String migrationReason = view.controlledReasonToken().orElse("");
                    Optional<DefaultStateRuntimeEvent> migrationEvent =
                            DefaultStateRuntimeEvent.fromMigrationReasonToken(migrationReason);
                    if (migrationEvent.isPresent()
                            && row.fullName() != null
                            && !row.fullName().isBlank()
                            && !"(unknown)".equals(row.fullName())
                            && service.claimMigrationNotice(
                                    player.getUUID(), parsed.get(), migrationReason)) {
                        manager.queueDefaultStateMigrationNotice(
                                row.fullName(), parsed.get(), migrationReason);
                        player.sendSystemMessage(Component.translatable(
                                migrationEvent.get().playerTranslationKey()));
                    }
                }
                boolean bindingConflict = body.status()
                        == CompanionManager.DefaultStateBodyStatus.IDENTITY_CONFLICT;
                if (!bindingConflict
                        && body.status() == CompanionManager.DefaultStateBodyStatus.CANONICAL
                        && body.entity().controller != null) {
                    bindingConflict = !service.isBoundController(
                            player.getUUID(), parsed.get(), body.entity().controller);
                } else if (!bindingConflict
                        && (body.status() == CompanionManager.DefaultStateBodyStatus.UNLOADED
                                || body.entity().controller == null)) {
                    bindingConflict = view.executionStatus() != CompanionDefaultExecutionStatus.UNLOADED
                            && view.executionStatus() != CompanionDefaultExecutionStatus.BANNED
                            && view.executionStatus() != CompanionDefaultExecutionStatus.APPLY_PENDING
                            && view.executionStatus() != CompanionDefaultExecutionStatus.APPLY_FAILED
                            && view.executionStatus() != CompanionDefaultExecutionStatus.STOPPED;
                }
                StoredDefaultStateProjection projection = projectStoredDefaultState(
                        bindingConflict,
                        bannedCharacterIds.contains(parsed.get().value()),
                        view.executionStatus(),
                        view.controlledReasonToken().orElse(""));
                fields.put("storedDesiredDefaultState." + i, view.desiredState().name());
                fields.put("storedDefaultStateRevision." + i, String.valueOf(view.persistenceRevision()));
                fields.put("storedDefaultExecutionStatus." + i,
                        projection.executionStatus().name());
                fields.put("storedDefaultStateAllowed." + i,
                        String.valueOf(projection.actionAllowed()));
                if (!projection.reasonToken().isBlank()) {
                    fields.put("storedDefaultStateReason." + i,
                            GuiProtocol.enumToken(
                                    projection.reasonToken(), "STATE_UNAVAILABLE"));
                }
            } catch (RuntimeException containedFailure) {
                fields.put("storedDesiredDefaultState." + i, CompanionDefaultState.IDLE.name());
                fields.put("storedDefaultStateRevision." + i, "0");
                fields.put("storedDefaultExecutionStatus." + i,
                        CompanionDefaultExecutionStatus.APPLY_FAILED.name());
                fields.put("storedDefaultStateAllowed." + i, "false");
                fields.put("storedDefaultStateReason." + i, "STATE_UNAVAILABLE");
            }
        }
    }

    private static void appendStoredAutonomy(
            MinecraftServer server,
            UUID ownerUuid,
            List<CharacterStorageOperations.StoredCharacterRow> stored,
            Map<String, String> fields) {
        fields.put(CompanionAutonomyGui.AVAILABLE_FIELD, "true");
        int limit = Math.min(stored.size(), 40);
        for (int i = 0; i < limit; i++) {
            CharacterStorageOperations.StoredCharacterRow row = stored.get(i);
            Optional<CompanionCharacterId> parsed = CompanionCharacterId.tryParse(row.characterId());
            if (!row.exactDisplayIdentity() || parsed.isEmpty()) {
                continue;
            }
            String characterId = parsed.get().value();
            boolean newerFile = CompanionAutonomyStore.read(server, ownerUuid, characterId).state()
                    == CompanionAutonomy.State.NEWER;
            boolean effective = AutonomyService.effective(server, ownerUuid, characterId);
            boolean stopped = effective && AutonomyService.pulse(server, ownerUuid, characterId).stopHeld();
            fields.put(CompanionAutonomyGui.SNAPSHOT_FIELD_PREFIX + i, CompanionAutonomyGui.snapshotValue(
                    newerFile, effective, stopped,
                    AutonomyService.order(server, ownerUuid, characterId)
                            .map(AutonomyOrder::state).orElse(null)));
        }
    }

    record StoredDefaultStateProjection(
            CompanionDefaultExecutionStatus executionStatus,
            String reasonToken,
            boolean actionAllowed) {
    }

    static StoredDefaultStateProjection projectStoredDefaultState(
            boolean identityConflict,
            boolean permadeathBanned,
            CompanionDefaultExecutionStatus serviceStatus,
            String serviceReasonToken) {
        CompanionDefaultExecutionStatus projectedStatus = identityConflict
                ? CompanionDefaultExecutionStatus.IDENTITY_CONFLICT
                : permadeathBanned
                        ? CompanionDefaultExecutionStatus.BANNED
                        : serviceStatus;
        String projectedReason = identityConflict
                ? "IDENTITY_CONFLICT"
                : serviceReasonToken == null ? "" : serviceReasonToken;
        boolean actionAllowed = !identityConflict
                && !"NEWER_SCHEMA".equals(projectedReason);
        return new StoredDefaultStateProjection(
                projectedStatus, projectedReason, actionAllowed);
    }

    private static String activeAdditionalPrompt(AutomatoneEntity companion) {
        try {
            PlayerEngineController controller = companion.controller;
            return controller == null || controller.getAIPersistantData() == null
                    ? ""
                    : controller.getAIPersistantData().getAdditionalPrompt();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static Map<String, CompanionStats> activeCompanionStats(CompanionManager manager) {
        LinkedHashMap<String, CompanionStats> stats = new LinkedHashMap<>();
        for (AutomatoneEntity companion : manager.getActiveCompanions()) {
            Character character = companion.getCharacter();
            if (character != null && character.name() != null && !character.name().isBlank()) {
                int maxHealth = Math.max(1, (int) Math.ceil(companion.getMaxHealth()));
                int health = clamp((int) Math.ceil(companion.getHealth()), 0, maxHealth);
                int foodLevel = companion.getHungerManager() == null ? 0 : clamp(companion.getHungerManager().getFoodLevel(), 0, 20);
                stats.put(character.name(), new CompanionStats(companion, health, maxHealth, foodLevel, currentTaskChainStatus(companion)));
            }
        }
        return stats;
    }

    private static void appendInventorySnapshot(RegistryAccess access, int index, AutomatoneEntity companion,
                                                Map<String, String> fields, Map<String, CompoundTag> itemFields) {
        LivingEntityInventory inventory = companion.getLivingInventory();
        if (inventory == null) {
            return;
        }
        fields.put("activeSelectedSlot." + index, String.valueOf(clamp(inventory.selectedSlot, 0, 8)));
        for (int slot = 0; slot < inventory.main.size(); slot++) {
            putItemField(access, itemFields, "activeInventory.main." + index + "." + slot, inventory.main.get(slot));
        }
        for (int slot = 0; slot < inventory.armor.size(); slot++) {
            putItemField(access, itemFields, "activeInventory.armor." + index + "." + slot, inventory.armor.get(slot));
        }
        if (!inventory.offHand.isEmpty()) {
            putItemField(access, itemFields, "activeInventory.offhand." + index, inventory.offHand.get(0));
        }
    }

    private static void putItemField(RegistryAccess access, Map<String, CompoundTag> itemFields, String key, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        Tag saved = stack.save(access, new CompoundTag());
        if (saved instanceof CompoundTag tag && !tag.isEmpty()) {
            itemFields.put(key, tag);
        }
    }

    private static void appendMemoryFactsSnapshot(MinecraftServer server, int index, AutomatoneEntity companion,
                                                  Map<String, String> fields) {
        List<String> facts = currentMemoryFacts(server, companion);
        if (!facts.isEmpty()) {
            fields.put("activeMemoryFacts." + index, joinMemoryFacts(facts));
        }
    }

    private static List<String> currentMemoryFacts(MinecraftServer server, AutomatoneEntity companion) {
        List<String> facts = new ArrayList<>(MEMORY_FACT_MAX_LINES);
        MemoryScope scope = memoryScope(companion);
        try {
            MemoryStore store = scope == null ? null : MemoryStoreRegistry.getOrLoad(server, scope);
            MemoryStore.Snapshot snapshot = store == null ? null : store.snapshot();
            MemoryGraph graph = snapshot == null ? null : snapshot.graph();
            if (graph == null || graph.nodeCount() == 0) {
                return facts;
            }
            List<MemoryNode> nodes = new ArrayList<>(graph.nodes());
            nodes.removeIf(node -> !isDisplayableFactNode(node));
            nodes.sort(Player2NpcGuiStateService::compareFactNodes);
            for (MemoryNode node : nodes) {
                String text = memoryFactText(node);
                if (!text.isBlank()) {
                    addUniqueFact(facts, text);
                }
                if (facts.size() >= MEMORY_FACT_MAX_LINES) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            // Read-only UI snapshot; leave facts empty when permanent memory is unavailable.
        }
        return facts;
    }

    private static MemoryScope memoryScope(AutomatoneEntity companion) {
        if (companion == null) {
            return null;
        }
        PlayerEngineController controller = companion.controller;
        Character character = controller != null && controller.getAIPersistantData() != null
                ? controller.getAIPersistantData().getCharacter()
                : companion.getCharacter();
        String companionId = character != null ? character.id() : null;
        if (companionId == null || companionId.isBlank()) {
            return null;
        }
        UUID ownerUuid = controller != null && controller.getOwner() != null
                ? controller.getOwner().getUUID()
                : companion.getOwnerUuid();
        if (ownerUuid != null) {
            return MemoryScope.of(ownerUuid, companionId);
        }
        if (controller != null && controller.getPlayer() != null) {
            return MemoryScope.ofEntityFallback(controller.getPlayer().getUUID(), companionId);
        }
        return MemoryScope.ofEntityFallback(companion.getUUID(), companionId);
    }

    private static boolean isDisplayableFactNode(MemoryNode node) {
        return MemoryDurableFactClassifier.isDisplayableFactNode(node);
    }

    private static int compareFactNodes(MemoryNode a, MemoryNode b) {
        int importance = Integer.compare(b.importance(), a.importance());
        if (importance != 0) {
            return importance;
        }
        int mentions = Integer.compare(b.mentionCount(), a.mentionCount());
        if (mentions != 0) {
            return mentions;
        }
        int recency = Long.compare(b.lastSeenTick(), a.lastSeenTick());
        if (recency != 0) {
            return recency;
        }
        return safeString(a.id()).compareTo(safeString(b.id()));
    }

    private static String memoryFactText(MemoryNode node) {
        String content = cleanMemoryLine(node.content(), MEMORY_FACT_MAX_CHARS);
        if (!content.isBlank()) {
            return content;
        }
        return cleanMemoryLine(node.canonicalName(), MEMORY_FACT_MAX_CHARS);
    }

    private static void addUniqueFact(List<String> facts, String fact) {
        String clean = cleanMemoryLine(fact, MEMORY_FACT_MAX_CHARS);
        if (clean.isBlank()) {
            return;
        }
        LinkedHashSet<String> lower = new LinkedHashSet<>();
        for (String existing : facts) {
            lower.add(existing.toLowerCase(Locale.ROOT));
        }
        if (!lower.contains(clean.toLowerCase(Locale.ROOT))) {
            facts.add(clean);
        }
    }

    private static String joinMemoryFacts(List<String> facts) {
        StringBuilder joined = new StringBuilder();
        for (String fact : facts) {
            if (fact == null || fact.isBlank()) {
                continue;
            }
            if (joined.length() > 0) {
                if (joined.length() + 1 + fact.length() > MEMORY_FACTS_FIELD_MAX_CHARS) {
                    break;
                }
                joined.append('\n');
            } else if (fact.length() > MEMORY_FACTS_FIELD_MAX_CHARS) {
                return cleanMemoryLine(fact, MEMORY_FACTS_FIELD_MAX_CHARS);
            }
            joined.append(fact);
        }
        return joined.toString();
    }

    private static String currentTaskChainStatus(AutomatoneEntity companion) {
        PlayerEngineController controller = companion.controller;
        if (controller == null || controller.getEntity() == null) {
            return "";
        }
        Optional<AgenticRunSnapshot> agentic = AgenticRunRegistry.snapshot(controller.getEntity().getUUID());
        if (agentic.isPresent()) {
            return clampTaskStatus(describeAgenticRun(agentic.get()));
        }
        Optional<StepExecution> tracked = controller.getActiveTrackedStep();
        return tracked.map(Player2NpcGuiStateService::describeTrackedStep)
                .map(Player2NpcGuiStateService::clampTaskStatus)
                .orElse("");
    }

    private static String describeAgenticRun(AgenticRunSnapshot run) {
        StringBuilder status = new StringBuilder();
        status.append("Agentic: ").append(cleanTaskStatusLine(run.goalSummary(), 160));
        if (run.activeStepKind() != null && !run.activeStepKind().isBlank()) {
            status.append("\nStep ").append(run.activeStepIndex() + 1)
                    .append(": ").append(cleanTaskStatusLine(run.activeStepKind(), 80))
                    .append(" [").append(cleanTaskStatusLine(run.state(), 40)).append("]");
        } else if (run.state() != null && !run.state().isBlank()) {
            status.append("\nState: ").append(cleanTaskStatusLine(run.state(), 40));
        }
        if (run.lastMessage() != null && !run.lastMessage().isBlank()) {
            status.append("\n").append(cleanTaskStatusLine(run.lastMessage(), 260));
        }
        if (run.storageTargetSummary() != null && !run.storageTargetSummary().isBlank()) {
            status.append("\nTarget: ").append(cleanTaskStatusLine(run.storageTargetSummary(), 120));
        }
        return status.toString();
    }

    private static String describeTrackedStep(StepExecution exec) {
        StringBuilder status = new StringBuilder();
        status.append("Tracked step: ").append(cleanTaskStatusLine(exec.getStepKind(), 80))
                .append(" [").append(exec.getState()).append("]");
        List<String> log = exec.getLog();
        int first = Math.max(0, log.size() - 4);
        for (int i = first; i < log.size(); i++) {
            status.append("\n").append(cleanTaskStatusLine(log.get(i), 160));
        }
        return status.toString();
    }

    private static String cleanTaskStatusLine(String raw, int maxLength) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() <= maxLength ? cleaned : cleaned.substring(0, Math.max(0, maxLength - 3)) + "...";
    }

    private static String cleanMemoryLine(String raw, int maxLength) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() <= maxLength ? cleaned : cleaned.substring(0, Math.max(0, maxLength - 3)) + "...";
    }

    private static String safeString(String raw) {
        return raw == null ? "" : raw;
    }

    private static String clampTaskStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.length() <= 900 ? raw : raw.substring(0, 897) + "...";
    }

    private record CompanionStats(AutomatoneEntity companion, int health, int maxHealth, int foodLevel, String taskChainStatus) {
    }

    private static GuiActionResult updateCompanion(
            MinecraftServer server, ServerPlayer player, String action, CompanionActionRegistry.Request request) {
        if ("additional_prompt".equals(action)) {
            return updateAdditionalPrompt(server, player, request.text());
        }
        if (CompanionChunkLoadingGui.ACTION.equals(action)) {
            return updateChunkLoading(server, player.getUUID(), request.text());
        }
        if (CompanionAutonomyGui.ACTION.equals(action)) {
            return updateAutonomy(server, player.getUUID(), request.text());
        }
        CompanionActionRegistry.Handler handler = CompanionActionRegistry.find(action);
        if (handler != null) {
            return handler.apply(server, player, request);
        }
        return GuiActionResult.rejected("unsupported_action");
    }

    private static GuiActionResult updateAutonomy(MinecraftServer server, UUID ownerUuid, String text) {
        String result = CompanionAutonomyGui.change(text, new CompanionAutonomyGui.Store() {
            @Override
            public boolean stored(String characterId) {
                return CharacterStorageOperations.listStoredCharacters(server, ownerUuid).stream()
                        .anyMatch(row -> row.exactDisplayIdentity() && characterId.equals(row.characterId()));
            }

            @Override
            public AutonomyService.UpdateResult write(String characterId, boolean value) {
                return AutonomyService.setOwn(server, ownerUuid, characterId, value);
            }
        });
        // The client tells its switch's answer apart from other answers by this field.
        return new GuiActionResult(CompanionAutonomyGui.OK.equals(result), result,
                Map.of(CompanionAutonomyGui.ANSWER_FIELD, CompanionAutonomyGui.answerText(text)));
    }

    private static GuiActionResult updateChunkLoading(MinecraftServer server, UUID ownerUuid, String text) {
        boolean dedicated = server.isDedicatedServer();
        String result = CompanionChunkLoadingGui.change(
                text,
                own -> ChunkLoadingGlobals.resolve(dedicated, own),
                chunkSettingsStore(server, ownerUuid));
        return CompanionChunkLoadingGui.OK.equals(result)
                ? GuiActionResult.ok() : GuiActionResult.rejected(result);
    }

    private static Optional<String> chunkLoadingAnswer(MinecraftServer server, UUID ownerUuid, String characterId) {
        boolean dedicated = server.isDedicatedServer();
        return CompanionChunkLoadingGui.answer(
                characterId,
                own -> ChunkLoadingGlobals.resolve(dedicated, own),
                chunkSettingsStore(server, ownerUuid));
    }

    private static CompanionChunkLoadingGui.Store chunkSettingsStore(MinecraftServer server, UUID ownerUuid) {
        return new CompanionChunkLoadingGui.Store() {
            @Override
            public CompanionChunkSettings read(String characterId) {
                return CompanionChunkSettingsStore.read(server, ownerUuid, characterId);
            }

            @Override
            public CompanionChunkSettingsStore.UpdateResult write(
                    String characterId, CompanionChunkSettings settings) {
                return CompanionChunkSettingsStore.update(server, ownerUuid, characterId, settings);
            }
        };
    }

    private static GuiActionResult updateAdditionalPrompt(MinecraftServer server, ServerPlayer player, String text) {
        String payload = text == null ? "" : text;
        int split = payload.indexOf('\n');
        if (split < 0) {
            return GuiActionResult.rejected("missing_character");
        }
        Optional<CompanionCharacterId> parsedCharacterId =
                CompanionCharacterId.tryParse(payload.substring(0, split));
        if (parsedCharacterId.isEmpty()) {
            return GuiActionResult.rejected("bad_character");
        }
        String characterId = parsedCharacterId.get().value();
        String prompt = AIPersistantData.cleanAdditionalPrompt(payload.substring(split + 1));
        try {
            AIPersistantData.saveAdditionalPrompt(server, player.getUUID(), characterId, prompt);
            updateLiveAdditionalPrompt(player, characterId, prompt);
            return GuiActionResult.ok();
        } catch (IOException e) {
            return GuiActionResult.rejected("save_failed");
        }
    }

    private static void updateLiveAdditionalPrompt(ServerPlayer player, String characterId, String prompt) {
        for (AutomatoneEntity companion : CompanionManager.get(player).getActiveCompanions()) {
            Character character = companion.getCharacter();
            if (character == null || !characterId.equals(character.id())) {
                continue;
            }
            PlayerEngineController controller = companion.controller;
            if (controller != null && controller.getAIPersistantData() != null) {
                controller.getAIPersistantData().updateAdditionalPrompt(prompt);
            }
        }
    }

    private static void behaviorSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields) {
        OwnerUserSettingsStorage.Snapshot snapshot = OwnerUserSettingsStorage.load(server, player.getUUID());
        boolean usesServer = BotLifecycleSettingsResolver.usesServerConfig(server);
        BotLifecycleSettings effective = BotLifecycleSettingsResolver.resolve(
                server, player.getUUID(), snapshot.autoRespawn(), snapshot.botPermadeath());
        fields.put("userListMode", snapshot.userListMode().toJson());
        fields.put("botListMode", snapshot.botListMode().toJson());
        fields.put("autoEquip", String.valueOf(snapshot.autoEquipArmor()));
        fields.put("autoRespawn", String.valueOf(effective.autoRespawn()));
        fields.put("botPermadeath", String.valueOf(effective.botPermadeath()));
        fields.put("source", usesServer ? "server" : "player");
        fields.put("serverOverride", String.valueOf(Player2ServerConfigHolder.get().isServerOverridesPlayerConfig()));
        fields.put("canEditServerLifecycle", String.valueOf(
                !usesServer || Player2NpcConfigService.canManageServerConfig(server, player)));
    }

    private static void budgetSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields) {
        String key = player.getUUID().toString();
        boolean serverFile = BudgetThresholdsResolver.usesServerBudgetStore(server);
        BudgetThresholds cfg = serverFile
                ? Player2ServerConfigHolder.get()
                : PlayerBudgetConfigHolder.load(server, player.getUUID());
        fields.put("source", serverFile ? "server_player2.json" : "player-budget.json");
        fields.put("canManage", String.valueOf(
                !serverFile || Player2NpcConfigService.canManageServerConfig(server, player)));
        fields.put("softCalls", String.valueOf(cfg.getSoftBudgetCallsPerWindow()));
        fields.put("hardCalls", String.valueOf(cfg.getHardBudgetCallsPerWindow()));
        fields.put("windowMinutes", String.valueOf(cfg.getBudgetWindowMinutes()));
        fields.put("softJoules", String.valueOf(cfg.getSoftJoulesThreshold()));
        fields.put("hardJoules", String.valueOf(cfg.getHardJoulesThreshold()));
        fields.put("joulesRefreshSeconds", String.valueOf(cfg.getJoulesRefreshIntervalSeconds()));
        BudgetTracker.WindowSnapshot window = BudgetTracker.statusSnapshot(cfg).get(key);
        if (window != null) {
            fields.put("callsThisWindow", String.valueOf(window.callCount()));
            long remaining = Math.max(0, window.windowEndMs() - System.currentTimeMillis()) / 1000L;
            fields.put("windowRemainingSeconds", String.valueOf(remaining));
        } else {
            fields.put("callsThisWindow", "0");
            fields.put("windowRemainingSeconds", "");
        }
        Optional<JoulesCache.JoulesSnapshot> joules = JoulesCache.get(key);
        fields.put("joules", joules.map(s -> String.valueOf(s.joulesDisplay())).orElse(""));
        fields.put("patronTier", joules.map(s -> s.patronTier).orElse(""));
    }

    private static void aiMemorySnapshot(ServerPlayer player, Map<String, String> fields) {
        Player2ServerRuntimeConfig cfg = Player2ServerConfigHolder.get();
        fields.put("state", "ready");
        fields.put("canManageDeepsearch", String.valueOf(
                Player2NpcConfigService.canManageServerConfig(player.getServer(), player)));
        fields.put("deepsearchRetry", String.valueOf(cfg.isEnableDeepCheckRephrase()));
        fields.put("dedicatedClientProxy", String.valueOf(cfg.isDedicatedClientProxy()));
        fields.put("aliasLearning", String.valueOf(cfg.isEnableAliasLearning()));
        fields.put("deepsearchChatNotice", String.valueOf(cfg.isEnableDeepCheckMessage()));
        fields.put("toolRetrievalTopK", String.valueOf(cfg.getRagTopKClamped()));
        fields.put("graphMemory", String.valueOf(cfg.isEnableGraphRagMemory()));
        fields.put("companionMood", String.valueOf(cfg.isEnableCompanionMood()));
        fields.put("memoryCallsPerWindow", String.valueOf(clamp(cfg.getMemoryCallsPerWindowClamped(), 0, AI_MEMORY_CALLS_MAX)));
    }

    private static GuiActionResult updateAiMemory(ServerPlayer player, String action, int value) {
        if (!Player2NpcConfigService.canManageGlobal(player.getServer(), player)) {
            return GuiActionResult.rejected("op_required");
        }
        Player2ServerConfigHolder.FreshLoadResult fresh = Player2ServerConfigHolder.freshLoadResult();
        if (fresh.loadFailed()) {
            return GuiActionResult.rejected("load_failed");
        }
        Player2ServerRuntimeConfig cfg = fresh.config();
        if (cfg == null) {
            return GuiActionResult.rejected("save_failed");
        }
        switch (action) {
            case "toggle_deepsearch_retry" -> cfg.setEnableDeepCheckRephrase(!cfg.isEnableDeepCheckRephrase());
            case "toggle_alias_learning" -> cfg.setEnableAliasLearning(!cfg.isEnableAliasLearning());
            case "toggle_deepsearch_notice" -> cfg.setEnableDeepCheckMessage(!cfg.isEnableDeepCheckMessage());
            case "tool_retrieval_top_k" -> cfg.setRagTopK(clamp(value, 1, 50));
            case "toggle_graph_memory" -> cfg.setEnableGraphRagMemory(!cfg.isEnableGraphRagMemory());
            case "toggle_companion_mood" -> cfg.setEnableCompanionMood(!cfg.isEnableCompanionMood());
            case "memory_calls_per_window" -> cfg.setMemoryCallsPerWindow(clamp(value, 0, AI_MEMORY_CALLS_MAX));
            default -> {
                return GuiActionResult.rejected("unsupported_action");
            }
        }
        return Player2ServerConfigHolder.setAndSaveChecked(cfg)
                ? GuiActionResult.ok()
                : GuiActionResult.rejected("save_failed");
    }

    private static GuiActionResult updateBehavior(MinecraftServer server, ServerPlayer player, String action) {
        OwnerUserSettingsStorage.Snapshot cur = OwnerUserSettingsStorage.load(server, player.getUUID());
        try {
            switch (action) {
                case "auto_equip" -> OwnerUserSettingsStorage.saveSnapshot(server, player.getUUID(), new OwnerUserSettingsStorage.Snapshot(
                        cur.userListMode(), cur.botListMode(), !cur.autoEquipArmor(), cur.autoRespawn(), cur.botPermadeath(),
                        cur.commandLanguage()));
                case "user_list_mode", "bot_list_mode" -> {
                    return updateListMode(server, player, action);
                }
                case "auto_respawn" -> updateAutoRespawn(server, player, cur);
                case "bot_permadeath" -> updateBotPermadeath(server, player, cur);
                case "reset_budget_usage" -> {
                    BudgetTracker.reset(player.getUUID().toString());
                    JoulesCache.invalidate(player.getUUID().toString());
                }
                default -> {
                    return GuiActionResult.rejected("unsupported_action");
                }
            }
            return GuiActionResult.ok();
        } catch (IOException e) {
            return GuiActionResult.rejected(switch (String.valueOf(e.getMessage())) {
                case "op_required" -> "op_required";
                case "load_failed" -> "load_failed";
                default -> "save_failed";
            });
        }
    }

    private static GuiActionResult updateListMode(MinecraftServer server, ServerPlayer player, String action) {
        OwnerUserSettingsStorage.Snapshot cur = OwnerUserSettingsStorage.load(server, player.getUUID());
        try {
            switch (action) {
                case "user_list_mode" -> OwnerUserSettingsStorage.saveSnapshot(server, player.getUUID(), new OwnerUserSettingsStorage.Snapshot(
                        toggle(cur.userListMode()), cur.botListMode(), cur.autoEquipArmor(), cur.autoRespawn(), cur.botPermadeath(),
                        cur.commandLanguage()));
                case "bot_list_mode" -> OwnerUserSettingsStorage.saveSnapshot(server, player.getUUID(), new OwnerUserSettingsStorage.Snapshot(
                        cur.userListMode(), toggle(cur.botListMode()), cur.autoEquipArmor(), cur.autoRespawn(), cur.botPermadeath(),
                        cur.commandLanguage()));
                default -> {
                    return GuiActionResult.rejected("unsupported_action");
                }
            }
            return GuiActionResult.ok();
        } catch (IOException e) {
            return GuiActionResult.rejected("save_failed");
        }
    }

    private static void updateAutoRespawn(MinecraftServer server, ServerPlayer player, OwnerUserSettingsStorage.Snapshot cur) throws IOException {
        BotLifecycleSettings effective = BotLifecycleSettingsResolver.resolve(server, player.getUUID(), cur.autoRespawn(), cur.botPermadeath());
        boolean next = !effective.autoRespawn();
        if (BotLifecycleSettingsResolver.usesServerConfig(server)) {
            requireLifecyclePermission(server, player);
            Player2ServerConfigHolder.FreshLoadResult fresh = Player2ServerConfigHolder.freshLoadResult();
            if (fresh.loadFailed()) {
                throw new IOException("load_failed");
            }
            Player2ServerRuntimeConfig cfg = fresh.config();
            if (cfg == null) {
                throw new IOException("save_failed");
            }
            cfg.setServerAutoRespawn(next);
            if (!Player2ServerConfigHolder.setAndSaveChecked(cfg)) {
                throw new IOException("save_failed");
            }
            return;
        }
        OwnerUserSettingsStorage.saveSnapshot(server, player.getUUID(), new OwnerUserSettingsStorage.Snapshot(
                cur.userListMode(), cur.botListMode(), cur.autoEquipArmor(), next, cur.botPermadeath(),
                cur.commandLanguage()));
    }

    private static void updateBotPermadeath(MinecraftServer server, ServerPlayer player, OwnerUserSettingsStorage.Snapshot cur) throws IOException {
        BotLifecycleSettings effective = BotLifecycleSettingsResolver.resolve(server, player.getUUID(), cur.autoRespawn(), cur.botPermadeath());
        boolean next = !effective.botPermadeath();
        if (BotLifecycleSettingsResolver.usesServerConfig(server)) {
            requireLifecyclePermission(server, player);
            Player2ServerConfigHolder.FreshLoadResult fresh = Player2ServerConfigHolder.freshLoadResult();
            if (fresh.loadFailed()) {
                throw new IOException("load_failed");
            }
            Player2ServerRuntimeConfig cfg = fresh.config();
            if (cfg == null) {
                throw new IOException("save_failed");
            }
            cfg.setServerBotPermadeath(next);
            if (!Player2ServerConfigHolder.setAndSaveChecked(cfg)) {
                throw new IOException("save_failed");
            }
            return;
        }
        OwnerUserSettingsStorage.saveSnapshot(server, player.getUUID(), new OwnerUserSettingsStorage.Snapshot(
                cur.userListMode(), cur.botListMode(), cur.autoEquipArmor(), cur.autoRespawn(), next,
                cur.commandLanguage()));
    }

    private static void requireLifecyclePermission(MinecraftServer server, ServerPlayer player) throws IOException {
        if (!Player2NpcConfigService.canManageGlobal(server, player)) {
            throw new IOException("op_required");
        }
    }

    private static OwnerUserSettingsStorage.ListMode toggle(OwnerUserSettingsStorage.ListMode mode) {
        return mode == OwnerUserSettingsStorage.ListMode.WHITELIST
                ? OwnerUserSettingsStorage.ListMode.BLACKLIST
                : OwnerUserSettingsStorage.ListMode.WHITELIST;
    }

    private static GuiActionResult updateBudget(MinecraftServer server, ServerPlayer player, String action, int value) {
        String owner = player.getUUID().toString();
        if ("resetUsage".equals(action)) {
            BudgetTracker.reset(owner);
            JoulesCache.invalidate(owner);
            return GuiActionResult.ok();
        }
        boolean serverFile = BudgetThresholdsResolver.usesServerBudgetStore(server);
        try {
            if (serverFile) {
                if (!Player2NpcConfigService.canManageGlobal(server, player)) {
                    return GuiActionResult.rejected("op_required");
                }
                Player2ServerConfigHolder.FreshLoadResult fresh = Player2ServerConfigHolder.freshLoadResult();
                if (fresh.loadFailed()) {
                    return GuiActionResult.rejected("load_failed");
                }
                Player2ServerRuntimeConfig cfg = fresh.config();
                if (cfg == null) {
                    return GuiActionResult.rejected("save_failed");
                }
                PlayerBudgetConfig before = copyBudgetConfig(cfg);
                applyBudgetValue(cfg, action, value);
                BudgetLimitChange.Result refused = BudgetLimitChange.madeWrong(before, cfg);
                if (refused != BudgetLimitChange.Result.SAVED) {
                    return GuiActionResult.rejected(refused.code());
                }
                if (!Player2ServerConfigHolder.setAndSaveChecked(cfg)) {
                    return GuiActionResult.rejected("save_failed");
                }
            } else {
                BudgetLimitChange.Result result = BudgetLimitChange.own(server, player.getUUID(),
                        cfg -> applyBudgetValue(cfg, action, value));
                if (result != BudgetLimitChange.Result.SAVED) {
                    return GuiActionResult.rejected(result.code());
                }
            }
        } catch (IllegalArgumentException e) {
            return GuiActionResult.rejected("unsupported_action");
        }
        if ("windowMinutes".equals(action) || "resetUsage".equals(action)) {
            BudgetTracker.reset(owner);
        }
        return GuiActionResult.ok();
    }

    private static void modIntelligenceSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields) {
        ModIntelligenceAdminService.SettingsSnapshot settings = ModIntelligenceAdminService.settings(server);
        ModIntelligenceStatus status = ModIntelligenceService.cachedStatus();
        fields.put("state", "ready");
        fields.put("canManage", String.valueOf(Player2NpcConfigService.canManageGlobal(server, player)));
        fields.put("canManageSettings", String.valueOf(
                Player2NpcConfigService.canManageServerConfig(server, player)));
        fields.put("enabled", String.valueOf(settings.enabled()));
        fields.put("enrichmentEnabled", String.valueOf(settings.enrichmentEnabled()));
        fields.put("maxEnrichmentCalls", String.valueOf(settings.maxEnrichmentCalls()));
        fields.put("bypassBudgetGate", String.valueOf(settings.bypassLargeQueueBudgetGate()));
        fields.put("bypassSupported", String.valueOf(settings.bypassSupported()));
        fields.put("inspecting", String.valueOf(status.isInspecting()));
        fields.put("enriching", String.valueOf(status.isEnriching()));
        fields.put("processedEntries", String.valueOf(status.getTotalEntries()));
        fields.put("readyEntries", String.valueOf(status.getReadyEntries()));
        fields.put("partialEntries", String.valueOf(status.getPartialEntries()));
        fields.put("unknownEntries", String.valueOf(status.getUnknownEntries()));
        fields.put("failedEntries", String.valueOf(status.getFailedEntries()));
        fields.put("queuedEntries", String.valueOf(status.getQueuedEnrichments()));
        fields.put("enrichedEntries", String.valueOf(status.getEnrichedEntries()));
        fields.put("enrichmentFailures", String.valueOf(status.getEnrichmentFailures()));
        fields.put("lastBatchValidated", String.valueOf(status.getLastBatchValidated()));
        fields.put("lastBatchFailures", String.valueOf(status.getLastBatchFailures()));
        fields.put("lastBatchRemaining", String.valueOf(status.getLastBatchRemaining()));
        fields.put("lastOperationCode", status.getLastOperationCode());
    }

    private static GuiActionResult updateModIntelligence(MinecraftServer server, ServerPlayer player,
                                                          String action, int value, String text) {
        if (!Player2NpcConfigService.canManageGlobal(server, player)) {
            return GuiActionResult.rejected("op_required");
        }
        ModIntelligenceAdminService.SettingsSnapshot settings = ModIntelligenceAdminService.settings(server);
        return switch (action) {
            case "toggle_enabled" -> updateModIntelligenceSettingIfWritable(server,
                    ModIntelligenceAdminService.Setting.ENABLED, settings.enabled() ? 0 : 1);
            case "toggle_enrichment" -> updateModIntelligenceSettingIfWritable(server,
                    ModIntelligenceAdminService.Setting.ENRICHMENT_ENABLED,
                    settings.enrichmentEnabled() ? 0 : 1);
            case "max_enrichment_calls" -> updateModIntelligenceSettingIfWritable(server,
                    ModIntelligenceAdminService.Setting.MAX_ENRICHMENT_CALLS, value);
            case "toggle_budget_bypass" -> updateModIntelligenceSettingIfWritable(server,
                    ModIntelligenceAdminService.Setting.BYPASS_LARGE_QUEUE_BUDGET_GATE,
                    settings.bypassLargeQueueBudgetGate() ? 0 : 1);
            case "enrich_now" -> requestModIntelligenceEnrichment(server);
            case "rebuild_scan" -> requestModIntelligenceRebuild(server);
            case "query" -> queryModIntelligence(text);
            default -> GuiActionResult.rejected("unsupported_action");
        };
    }

    private static GuiActionResult updateModIntelligenceSettingIfWritable(
            MinecraftServer server,
            ModIntelligenceAdminService.Setting setting,
            int value) {
        if (Player2NpcConfigService.serverConfigLoadFailed()) {
            return GuiActionResult.rejected("load_failed");
        }
        return updateModIntelligenceSetting(server, setting, value);
    }

    private static GuiActionResult updateModIntelligenceSetting(MinecraftServer server,
                                                                 ModIntelligenceAdminService.Setting setting,
                                                                 int value) {
        return switch (ModIntelligenceAdminService.updateSetting(server, setting, value)) {
            case UPDATED -> GuiActionResult.ok();
            case INVALID_VALUE -> GuiActionResult.rejected("invalid_value");
            case SINGLEPLAYER_ONLY -> GuiActionResult.rejected("singleplayer_only");
            case LOAD_FAILED -> GuiActionResult.rejected("load_failed");
            case SAVE_FAILED -> GuiActionResult.rejected("save_failed");
        };
    }

    private static GuiActionResult requestModIntelligenceEnrichment(MinecraftServer server) {
        return switch (ModIntelligenceAdminService.requestEnrichment(server)) {
            case STARTED -> GuiActionResult.ok("enrichment_started");
            case QUEUED_AFTER_CURRENT -> GuiActionResult.ok("enrichment_queued");
            case NOTHING_QUEUED -> GuiActionResult.rejected("enrichment_queue_empty");
            case QUEUE_UNAVAILABLE -> GuiActionResult.rejected("enrichment_queue_unavailable");
            case DISABLED -> GuiActionResult.rejected("mod_intelligence_disabled");
            case BILLING_UNAVAILABLE -> GuiActionResult.rejected("billing_unavailable");
            case EXECUTOR_UNAVAILABLE -> GuiActionResult.rejected("executor_unavailable");
            case HARD_BUDGET_LIMIT -> GuiActionResult.rejected("hard_budget_limit");
            case MODEL_BLACKLIST_INVALID -> GuiActionResult.rejected("model_blacklist_invalid");
            case LARGE_QUEUE_BUDGET_REQUIRED -> GuiActionResult.rejected("budget_required");
        };
    }

    private static GuiActionResult requestModIntelligenceRebuild(MinecraftServer server) {
        return switch (ModIntelligenceAdminService.requestRebuild(server)) {
            case STARTED -> GuiActionResult.ok("rebuild_started");
            case ALREADY_RUNNING -> GuiActionResult.rejected("rebuild_running");
            case DISABLED -> GuiActionResult.rejected("mod_intelligence_disabled");
            case EXECUTOR_UNAVAILABLE -> GuiActionResult.rejected("executor_unavailable");
        };
    }

    private static GuiActionResult queryModIntelligence(String rawQuery) {
        try {
            String query = ModIntelligenceAdminService.normalizeQuery(rawQuery);
            if (query.isBlank()) {
                return GuiActionResult.rejected("invalid_query");
            }
            List<CapabilityHit> hits = ModIntelligenceAdminService.query(
                    query, Player2ServerConfigHolder.get().getModIntelligenceQueryTopKClamped());
            LinkedHashMap<String, String> response = new LinkedHashMap<>();
            response.put("queryText", query);
            response.put("queryResultCount", String.valueOf(hits.size()));
            for (int i = 0; i < hits.size(); i++) {
                CapabilityHit hit = hits.get(i);
                response.put("querySubject." + i, clampModIntelligenceResult(hit.getSubjectId()));
                response.put("queryKind." + i, hit.getSubjectKind().name().toLowerCase(Locale.ROOT));
                response.put("queryStatus." + i, hit.getStatus().name().toLowerCase(Locale.ROOT));
                response.put("queryCapabilities." + i, clampModIntelligenceResult(
                        String.join(", ", hit.getMatchedCapabilities().stream().limit(4).toList())));
            }
            return GuiActionResult.ok("query_ready", response);
        } catch (IllegalArgumentException e) {
            return GuiActionResult.rejected("invalid_query");
        } catch (RuntimeException e) {
            return GuiActionResult.rejected("query_failed");
        }
    }

    private static String clampModIntelligenceResult(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= MOD_INTELLIGENCE_RESULT_TEXT_LIMIT
                ? value
                : value.substring(0, MOD_INTELLIGENCE_RESULT_TEXT_LIMIT);
    }

    private static void applyBudgetValue(Player2ServerRuntimeConfig cfg, String action, int value) {
        switch (action) {
            case "softCalls" -> cfg.setSoftBudgetCallsPerWindow(clamp(value, 0, BUDGET_CALLS_MAX));
            case "hardCalls" -> cfg.setHardBudgetCallsPerWindow(clamp(value, 0, BUDGET_CALLS_MAX));
            case "windowMinutes" -> cfg.setBudgetWindowMinutes(clamp(value, 1, BUDGET_WINDOW_MINUTES_MAX));
            case "softJoules" -> cfg.setSoftJoulesThreshold(clamp(value, 0, BUDGET_JOULES_MAX));
            case "hardJoules" -> cfg.setHardJoulesThreshold(clamp(value, 0, BUDGET_JOULES_MAX));
            case "joulesRefreshSeconds" -> cfg.setJoulesRefreshIntervalSeconds(
                    clamp(value, BUDGET_REFRESH_SECONDS_MIN, BUDGET_REFRESH_SECONDS_MAX));
            case "resetUsage" -> {
            }
            default -> throw new IllegalArgumentException("unsupported budget action");
        }
    }

    private static void applyBudgetValue(PlayerBudgetConfig cfg, String action, int value) {
        switch (action) {
            case "softCalls" -> cfg.setSoftBudgetCallsPerWindow(clamp(value, 0, BUDGET_CALLS_MAX));
            case "hardCalls" -> cfg.setHardBudgetCallsPerWindow(clamp(value, 0, BUDGET_CALLS_MAX));
            case "windowMinutes" -> cfg.setBudgetWindowMinutes(clamp(value, 1, BUDGET_WINDOW_MINUTES_MAX));
            case "softJoules" -> cfg.setSoftJoulesThreshold(clamp(value, 0, BUDGET_JOULES_MAX));
            case "hardJoules" -> cfg.setHardJoulesThreshold(clamp(value, 0, BUDGET_JOULES_MAX));
            case "joulesRefreshSeconds" -> cfg.setJoulesRefreshIntervalSeconds(
                    clamp(value, BUDGET_REFRESH_SECONDS_MIN, BUDGET_REFRESH_SECONDS_MAX));
            case "resetUsage" -> {
            }
            default -> throw new IllegalArgumentException("unsupported budget action");
        }
    }

    private static PlayerBudgetConfig copyBudgetConfig(BudgetThresholds source) {
        PlayerBudgetConfig copy = new PlayerBudgetConfig();
        if (source == null) {
            return copy;
        }
        copy.setSoftBudgetCallsPerWindow(source.getSoftBudgetCallsPerWindow());
        copy.setHardBudgetCallsPerWindow(source.getHardBudgetCallsPerWindow());
        copy.setBudgetWindowMinutes(source.getBudgetWindowMinutes());
        copy.setSoftJoulesThreshold(source.getSoftJoulesThreshold());
        copy.setHardJoulesThreshold(source.getHardJoulesThreshold());
        copy.setJoulesRefreshIntervalSeconds(source.getJoulesRefreshIntervalSeconds());
        return copy;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void accessListSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields) {
        OwnerUserSettingsStorage.Snapshot snapshot = OwnerUserSettingsStorage.load(server, player.getUUID());
        List<UserWhitelistStorage.Entry> userWhitelist = UserWhitelistStorage.load(server, player.getUUID());
        List<UserBlacklistStorage.Entry> userBlacklist = UserBlacklistStorage.load(server, player.getUUID());
        List<BotWhitelistStorage.Entry> botWhitelist = BotWhitelistStorage.load(server, player.getUUID());
        List<BotBlacklistStorage.Entry> botBlacklist = BotBlacklistStorage.load(server, player.getUUID());
        fields.put("userListMode", snapshot.userListMode().toJson());
        fields.put("botListMode", snapshot.botListMode().toJson());
        fields.put("userWhitelistCount", String.valueOf(userWhitelist.size()));
        fields.put("userBlacklistCount", String.valueOf(userBlacklist.size()));
        fields.put("botWhitelistCount", String.valueOf(botWhitelist.size()));
        fields.put("botBlacklistCount", String.valueOf(botBlacklist.size()));
        fields.put("userWhitelist", formatUserWhitelistEntries(userWhitelist));
        fields.put("userBlacklist", formatUserBlacklistEntries(userBlacklist));
        fields.put("botWhitelist", formatBotWhitelistEntries(botWhitelist));
        fields.put("botBlacklist", formatBotBlacklistEntries(botBlacklist));
    }

    private static GuiActionResult updateAccessLists(MinecraftServer server, ServerPlayer player, String action, String text) {
        if ("user_list_mode".equals(action) || "bot_list_mode".equals(action)) {
            return updateListMode(server, player, action);
        }
        if (!"save_access_lists".equals(action)) {
            return GuiActionResult.rejected("unsupported_action");
        }
        String[] parts = (text == null ? "" : text).split("\n", -1);
        if (parts.length != 4) {
            return GuiActionResult.rejected("invalid_list");
        }
        try {
            List<UserWhitelistStorage.Entry> userWhitelist = parseUserWhitelist(server, parts[0]);
            List<UserBlacklistStorage.Entry> userBlacklist = parseUserBlacklist(server, parts[1]);
            List<BotWhitelistStorage.Entry> botWhitelist = parseBotWhitelist(server, parts[2]);
            List<BotBlacklistStorage.Entry> botBlacklist = parseBotBlacklist(server, parts[3]);
            UserWhitelistStorage.save(server, player.getUUID(), userWhitelist);
            UserBlacklistStorage.save(server, player.getUUID(), userBlacklist);
            BotWhitelistStorage.save(server, player.getUUID(), botWhitelist);
            BotBlacklistStorage.save(server, player.getUUID(), botBlacklist);
            return GuiActionResult.ok();
        } catch (IllegalArgumentException e) {
            return GuiActionResult.rejected("invalid_list");
        } catch (IOException e) {
            return GuiActionResult.rejected("save_failed");
        }
    }

    private static List<UserWhitelistStorage.Entry> parseUserWhitelist(MinecraftServer server, String raw) {
        List<UserWhitelistStorage.Entry> out = new ArrayList<>();
        for (String token : parseCommaEntries(raw)) {
            String username = parseMinecraftUsername(token);
            Optional<UUID> targetUuid = BotBlacklistStorage.resolveTargetUuid(server, username);
            out.add(new UserWhitelistStorage.Entry(username, targetUuid.map(UUID::toString).orElse(null)));
        }
        return out;
    }

    private static List<UserBlacklistStorage.Entry> parseUserBlacklist(MinecraftServer server, String raw) {
        List<UserBlacklistStorage.Entry> out = new ArrayList<>();
        for (String token : parseCommaEntries(raw)) {
            String username = parseMinecraftUsername(token);
            Optional<UUID> targetUuid = BotBlacklistStorage.resolveTargetUuid(server, username);
            out.add(new UserBlacklistStorage.Entry(username, targetUuid.map(UUID::toString).orElse(null)));
        }
        return out;
    }

    private static List<BotWhitelistStorage.Entry> parseBotWhitelist(MinecraftServer server, String raw) {
        List<BotWhitelistStorage.Entry> out = new ArrayList<>();
        for (String token : parseCommaEntries(raw)) {
            ParsedBotAccessToken parsed = parseBotAccessToken(server, token);
            out.add(new BotWhitelistStorage.Entry(parsed.username(), parsed.targetUuid(), parsed.allBots(), parsed.characterId(), parsed.characterName()));
        }
        return out;
    }

    private static List<BotBlacklistStorage.Entry> parseBotBlacklist(MinecraftServer server, String raw) {
        List<BotBlacklistStorage.Entry> out = new ArrayList<>();
        for (String token : parseCommaEntries(raw)) {
            ParsedBotAccessToken parsed = parseBotAccessToken(server, token);
            out.add(new BotBlacklistStorage.Entry(parsed.username(), parsed.targetUuid(), parsed.allBots(), parsed.characterId(), parsed.characterName()));
        }
        return out;
    }

    private static List<String> parseCommaEntries(String raw) {
        String normalized = raw == null ? "" : raw.trim();
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        normalized = normalized.replace('\r', ',').replace('\n', ',');
        String[] parts = normalized.split(",", -1);
        List<String> entries = new ArrayList<>();
        for (String part : parts) {
            String token = stripListToken(part);
            if (token.isBlank()) {
                continue;
            }
            if (token.length() > ACCESS_LIST_MAX_TOKEN_LENGTH || hasUnsupportedListCharacter(token)) {
                throw new IllegalArgumentException("invalid list token");
            }
            entries.add(token);
            if (entries.size() > ACCESS_LIST_MAX_ENTRIES) {
                throw new IllegalArgumentException("too many list entries");
            }
        }
        return entries;
    }

    private static String stripListToken(String raw) {
        String token = raw == null ? "" : raw.trim();
        if (token.length() >= 2) {
            char first = token.charAt(0);
            char last = token.charAt(token.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                token = token.substring(1, token.length() - 1).trim();
            }
        }
        return token;
    }

    private static boolean hasUnsupportedListCharacter(String token) {
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (java.lang.Character.isISOControl(c) || c == '[' || c == ']' || c == '{' || c == '}' || c == ';') {
                return true;
            }
        }
        return false;
    }

    private static String parseMinecraftUsername(String token) {
        if (!isMinecraftUsername(token)) {
            throw new IllegalArgumentException("invalid minecraft username");
        }
        return token;
    }

    private static boolean isMinecraftUsername(String value) {
        if (value == null || value.isBlank() || value.length() > 16) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c == '_' || c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z')) {
                return false;
            }
        }
        return true;
    }

    private static ParsedBotAccessToken parseBotAccessToken(MinecraftServer server, String token) {
        int colon = token.indexOf(':');
        if (colon < 0) {
            String username = parseMinecraftUsername(token);
            Optional<UUID> targetUuid = BotBlacklistStorage.resolveTargetUuid(server, username);
            return new ParsedBotAccessToken(username, targetUuid.map(UUID::toString).orElse(null), true, null, null);
        }
        if (colon == 0 || colon == token.length() - 1 || token.indexOf(':', colon + 1) >= 0) {
            throw new IllegalArgumentException("invalid bot list scope");
        }
        String username = parseMinecraftUsername(token.substring(0, colon).trim());
        String character = token.substring(colon + 1).trim();
        if (!isSafeCharacterSelector(character)) {
            throw new IllegalArgumentException("invalid character selector");
        }
        Optional<UUID> targetOwnerUuid = BotBlacklistStorage.resolveTargetUuid(server, username);
        if (targetOwnerUuid.isEmpty()) {
            throw new IllegalArgumentException("unknown bot owner");
        }
        Optional<UUID> characterUuid = CharacterStorageOperations.parseUuidLenient(character);
        if (characterUuid.isPresent()) {
            return new ParsedBotAccessToken(username, targetOwnerUuid.map(UUID::toString).orElse(null), false, characterUuid.get().toString(), null);
        }
        List<String> matches = new ArrayList<>();
        matches.addAll(CharacterStorageOperations.findCharacterIdsByFullName(server, targetOwnerUuid.get(), character, false));
        for (String match : CharacterStorageOperations.findCharacterIdsByShortName(server, targetOwnerUuid.get(), character, false)) {
            if (!matches.contains(match)) {
                matches.add(match);
            }
        }
        if (matches.size() != 1) {
            throw new IllegalArgumentException("unresolved character selector");
        }
        return new ParsedBotAccessToken(username, targetOwnerUuid.map(UUID::toString).orElse(null), false, matches.get(0), character);
    }

    private static boolean isSafeCharacterSelector(String value) {
        if (value == null || value.isBlank() || value.length() > ACCESS_LIST_MAX_CHARACTER_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (java.lang.Character.isISOControl(c) || c == ',' || c == ':' || c == '[' || c == ']' || c == '{' || c == '}' || c == ';') {
                return false;
            }
        }
        return true;
    }

    private static String formatUserWhitelistEntries(List<UserWhitelistStorage.Entry> entries) {
        List<String> out = new ArrayList<>();
        for (UserWhitelistStorage.Entry entry : entries) {
            if (entry.targetUsername() != null && !entry.targetUsername().isBlank()) {
                out.add(entry.targetUsername().trim());
            }
        }
        return String.join(", ", out);
    }

    private static String formatUserBlacklistEntries(List<UserBlacklistStorage.Entry> entries) {
        List<String> out = new ArrayList<>();
        for (UserBlacklistStorage.Entry entry : entries) {
            if (entry.targetUsername() != null && !entry.targetUsername().isBlank()) {
                out.add(entry.targetUsername().trim());
            }
        }
        return String.join(", ", out);
    }

    private static String formatBotWhitelistEntries(List<BotWhitelistStorage.Entry> entries) {
        List<String> out = new ArrayList<>();
        for (BotWhitelistStorage.Entry entry : entries) {
            String formatted = formatBotEntry(entry.targetUsername(), entry.allBots(), entry.characterId(), entry.characterName());
            if (!formatted.isBlank()) {
                out.add(formatted);
            }
        }
        return String.join(", ", out);
    }

    private static String formatBotBlacklistEntries(List<BotBlacklistStorage.Entry> entries) {
        List<String> out = new ArrayList<>();
        for (BotBlacklistStorage.Entry entry : entries) {
            String formatted = formatBotEntry(entry.targetUsername(), entry.allBots(), entry.characterId(), entry.characterName());
            if (!formatted.isBlank()) {
                out.add(formatted);
            }
        }
        return String.join(", ", out);
    }

    private static String formatBotEntry(String username, boolean allBots, String characterId, String characterName) {
        if (username == null || username.isBlank()) {
            return "";
        }
        String cleanUsername = username.trim();
        if (allBots) {
            return cleanUsername;
        }
        String character = characterName != null && !characterName.isBlank() ? characterName.trim() : characterId;
        return character == null || character.isBlank() ? cleanUsername : cleanUsername + ":" + character;
    }

    private record ParsedBotAccessToken(String username, String targetUuid, boolean allBots, String characterId, String characterName) {
    }

    private static void aiModelsSnapshot(MinecraftServer server, ServerPlayer player, Map<String, String> fields,
                                         SuggestionSnapshot suggestions) {
        Player2ServerRuntimeConfig config = Player2ServerConfigHolder.get();
        OwnerUserSettingsStorage.RoutingSettings ownerSettings = OwnerUserSettingsStorage.loadRoutingSettings(
                OwnerUserSettingsStorage.fileFor(server, player.getUUID()));
        String serverDefault = config.getDefaultSuggestionPreset();
        String requested = ownerSettings.suggestionPreset();
        boolean missing = !OwnerUserSettingsStorage.DEFAULT_SUGGESTION_PRESET.equals(requested)
                && !suggestions.presetIds().contains(requested);
        String effective = OwnerUserSettingsStorage.DEFAULT_SUGGESTION_PRESET.equals(requested) || missing
                ? serverDefault : requested;
        if (!suggestions.presetIds().contains(effective)) {
            effective = suggestions.presetIds().contains(ModelSuggestionStore.FALLBACK_PRESET_ID)
                    ? ModelSuggestionStore.FALLBACK_PRESET_ID : "";
        }
        String activeName = effective;
        for (PresetMenuEntry entry : suggestions.menuEntries()) {
            if (entry.id().equals(effective)) {
                activeName = entry.nameKey() != null ? entry.nameKey() : entry.name();
                break;
            }
        }
        fields.put("state", "ready");
        fields.put("activePreset", effective);
        fields.put("activePresetName", activeName);
        fields.put("activePresetNameKey", String.valueOf(findPresetNameKey(suggestions, effective)));
        fields.put("requestedPreset", requested);
        fields.put("presetSource", OwnerUserSettingsStorage.DEFAULT_SUGGESTION_PRESET.equals(requested) || missing
                ? "server_default" : "your_choice");
        fields.put("presetMissing", String.valueOf(missing));
        fields.put("surgeRouting", String.valueOf(ownerSettings.surgeRouting()));
        fields.put("modelRouting", String.valueOf(ownerSettings.modelRouting()));
        fields.put("payerExplanation", config.getPayerMode() == Player2PayerMode.OWNER_PAYS_ALL
                ? "owner_pays" : "viewer_pays");
        fields.put("builtinDataUnavailable", String.valueOf(suggestions.state() == State.UNAVAILABLE));
        boolean canManage = Player2NpcConfigService.canManageServerConfig(server, player);
        fields.put("canManage", String.valueOf(canManage));
        if (canManage) {
            fields.put("presetListIdentity", suggestions.listIdentity());
            fields.put("skippedPresetFiles", Integer.toString(suggestions.skippedFiles().size()));
            fields.put("loadedPresets", String.join(", ", suggestions.presetIds()));
            fields.put("surgeScheduleSource", suggestions.surgeFileStatus().name().toLowerCase(Locale.ROOT));
            fields.put("defaultSuggestionPreset", serverDefault);
            String defaultName = serverDefault;
            for (PresetMenuEntry entry : suggestions.menuEntries()) {
                if (entry.id().equals(serverDefault)) {
                    defaultName = entry.nameKey() != null ? entry.nameKey() : entry.name();
                    break;
                }
            }
            fields.put("defaultSuggestionPresetName", defaultName);
            fields.put("defaultSuggestionPresetNameKey",
                    String.valueOf(findPresetNameKey(suggestions, serverDefault)));
        }
    }

    private static boolean findPresetNameKey(SuggestionSnapshot snapshot, String presetId) {
        for (PresetMenuEntry entry : snapshot.menuEntries()) {
            if (entry.id().equals(presetId)) return entry.nameKey() != null;
        }
        return false;
    }

    private static void unavailable(Map<String, String> fields, String feature) {
        fields.put("state", "unavailable");
        fields.put("feature", feature);
    }
}
