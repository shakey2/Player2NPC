package com.goodbird.player2npc.client.gui.settings;

import com.goodbird.player2npc.client.gui.ChunkLoadingRowLocks;
import com.goodbird.player2npc.companion.OwnerUserSettingsStorage;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingDefinition;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingSource;
import java.util.Map;
import java.util.Optional;

/**
 * Whether the player may change a setting, and why not. Pure: it reads only the definition and the values of the
 * snapshot on screen. The server checks every change again; this only decides what a control looks like.
 */
public final class SettingAccess {
    public static final String ROUTING_OFF_REASON = "screen.player2npc.ui.onboarding.routing.preset_disabled";
    public static final String HOST_OR_OPERATOR_REASON =
            "command.player2npc.user_settings.server_lifecycle_host_or_op_required";
    public static final String LOAD_FAILED_REASON = "screen.player2npc.ui.settings.status.load_failed";
    public static final String READ_ONLY_REASON = "screen.player2npc.ui.settings.read_only";

    private static final String MODEL_ROUTING_FIELD =
            "setting." + GuiSettingSource.OWNER_USER.prefix() + "." + OwnerUserSettingsStorage.KEY_MODEL_ROUTING;

    private SettingAccess() {
    }

    public static boolean canEdit(GuiSettingDefinition definition, Map<String, String> snapshot) {
        if (ChunkLoadingRowLocks.lockKey(definition, snapshot).isPresent()
                || routingOffReason(definition, snapshot).isPresent()) {
            return false;
        }
        return switch (definition.source()) {
            // An owner must be able to replace a corrupt file with an explicit valid value.
            case OWNER_USER -> flag(snapshot, "canManageOwner");
            case PLAYER_ENGINE, PLAYER2_SERVER ->
                    flag(snapshot, "canManageGlobal") && !sharedFileFailed(definition, snapshot);
        };
    }

    /**
     * The key of the line that says why the control is disabled. Empty for a control the player can use, and for an
     * empty snapshot: then nothing is known yet and the caller says so.
     */
    public static Optional<String> lockReason(GuiSettingDefinition definition, Map<String, String> snapshot) {
        Optional<String> chunkLock = ChunkLoadingRowLocks.lockKey(definition, snapshot);
        if (chunkLock.isPresent()) {
            return chunkLock;
        }
        if (snapshot.isEmpty()) {
            return Optional.empty();
        }
        if (definition.source() == GuiSettingSource.OWNER_USER) {
            return flag(snapshot, "canManageOwner")
                    ? routingOffReason(definition, snapshot) : Optional.of(READ_ONLY_REASON);
        }
        if (sharedFileFailed(definition, snapshot)) {
            return Optional.of(LOAD_FAILED_REASON);
        }
        return flag(snapshot, "canManageGlobal") ? Optional.empty() : Optional.of(HOST_OR_OPERATOR_REASON);
    }

    /** The reason under the preset and surge rows while the player's own routing is off; empty otherwise. */
    public static Optional<String> routingOffReason(GuiSettingDefinition definition, Map<String, String> snapshot) {
        boolean suggestionRow = definition.source() == GuiSettingSource.OWNER_USER
                && (OwnerUserSettingsStorage.KEY_SUGGESTION_PRESET.equals(definition.configKey())
                || OwnerUserSettingsStorage.KEY_SURGE_ROUTING.equals(definition.configKey()));
        return suggestionRow && "false".equals(snapshot.get(MODEL_ROUTING_FIELD))
                ? Optional.of(ROUTING_OFF_REASON) : Optional.empty();
    }

    /** Whether the shared settings file behind the row couldn't be loaded. The player's own file locks nothing. */
    private static boolean sharedFileFailed(GuiSettingDefinition definition, Map<String, String> snapshot) {
        return switch (definition.source()) {
            case OWNER_USER -> false;
            case PLAYER_ENGINE -> Boolean.parseBoolean(snapshot.getOrDefault(
                    "settingsLoadFailed.pe", snapshot.getOrDefault("settingsLoadFailed", "false")));
            case PLAYER2_SERVER -> flag(snapshot, "settingsLoadFailed.server");
        };
    }

    private static boolean flag(Map<String, String> snapshot, String field) {
        return Boolean.parseBoolean(snapshot.getOrDefault(field, "false"));
    }
}
