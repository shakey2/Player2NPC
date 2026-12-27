package com.goodbird.player2npc.client.gui;

import com.goodbird.player2npc.companion.gui.settings.GuiSettingDefinition;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingSource;
import com.player2.playerengine.chunkloading.ChunkLoadingPolicy;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Which of the hub's chunk loading rows can't be used on this kind of server, and why. Pure: it reads only the
 * row and the values of the snapshot on screen. Rows of other settings are never touched.
 */
public final class ChunkLoadingRowLocks {
    /** Snapshot field of the Behavior tab: {@code true} on a dedicated server. */
    public static final String DEDICATED_SERVER_FIELD = "dedicatedServer";

    private static final String PREFIX = "screen.player2npc.ui.settings.chunk_loading.";
    public static final String SERVER_DECIDES = PREFIX + "server_decides";
    public static final String SERVER_LIMIT = PREFIX + "server_limit";
    public static final String SINGLEPLAYER_ONLY = PREFIX + "singleplayer_only";
    public static final String SERVERS_ONLY = PREFIX + "servers_only";

    private static final String SERVER_OVERRIDES_FIELD = "setting.server.serverOverridesChunkLoading";
    private static final String SERVER_SWITCH_FIELD = "setting.server.serverChunkLoadingEnabled";
    private static final String SERVER_MAX_RANGE_FIELD = "setting.server.serverChunkLoadingMaxRange";

    private ChunkLoadingRowLocks() {
    }

    /** The key of the reason a row is locked; empty for a usable row and for every row of another setting. */
    public static Optional<String> lockKey(GuiSettingDefinition definition, Map<String, String> values) {
        String dedicatedValue = values.get(DEDICATED_SERVER_FIELD);
        if (definition == null || dedicatedValue == null) {
            return Optional.empty();
        }
        boolean dedicated = "true".equals(dedicatedValue);
        if (definition.source() == GuiSettingSource.PLAYER_ENGINE) {
            return switch (definition.configKey()) {
                case "chunkLoadingEnabled" -> dedicated && serverOverrides(values)
                        ? Optional.of(SERVER_DECIDES) : Optional.empty();
                case "chunkLoadingGlobalOverride" -> dedicated
                        ? Optional.of(SINGLEPLAYER_ONLY) : Optional.empty();
                // The global range is the starting value everywhere, so it is never locked.
                default -> Optional.empty();
            };
        }
        if (definition.source() == GuiSettingSource.PLAYER2_SERVER) {
            return switch (definition.configKey()) {
                case "serverOverridesChunkLoading", "serverChunkLoadingEnabled", "serverChunkLoadingMaxRange" ->
                        dedicated ? Optional.empty() : Optional.of(SERVERS_ONLY);
                default -> Optional.empty();
            };
        }
        return Optional.empty();
    }

    /** The server's limit, on the global range row of a dedicated server that caps below the slider's maximum. */
    public static OptionalInt serverLimit(GuiSettingDefinition definition, Map<String, String> values) {
        if (definition == null
                || definition.source() != GuiSettingSource.PLAYER_ENGINE
                || !"chunkLoadingRange".equals(definition.configKey())
                || !"true".equals(values.get(DEDICATED_SERVER_FIELD))
                || !serverOverrides(values)) {
            return OptionalInt.empty();
        }
        try {
            int limit = ChunkLoadingPolicy.clampRange(Integer.parseInt(values.get(SERVER_MAX_RANGE_FIELD)));
            return limit < ChunkLoadingPolicy.MAX_RANGE ? OptionalInt.of(limit) : OptionalInt.empty();
        } catch (NumberFormatException missing) {
            return OptionalInt.empty();
        }
    }

    /** The value a row shows. A global switch the server has overruled shows the server switch. */
    public static String shownValue(GuiSettingDefinition definition, Map<String, String> values) {
        if (lockKey(definition, values).filter(SERVER_DECIDES::equals).isPresent()) {
            return values.getOrDefault(SERVER_SWITCH_FIELD, "false");
        }
        return values.getOrDefault(definition.snapshotField(), "");
    }

    private static boolean serverOverrides(Map<String, String> values) {
        return !"false".equals(values.get(SERVER_OVERRIDES_FIELD));
    }
}
