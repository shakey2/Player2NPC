package com.goodbird.player2npc.companion;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonParser;
import com.player2.playerengine.player2api.Player2NpcOwnerSettingsReader;
import java.io.Writer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Per-owner {@code user-settings.json}: list modes and reserved keys for future settings.
 */
public final class OwnerUserSettingsStorage {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    public static final String KEY_USER_LIST_MODE = "userListMode";
    public static final String KEY_BOT_LIST_MODE = "botListMode";
    public static final String KEY_AUTO_EQUIP_ARMOR = "autoEquipArmor";
    public static final String KEY_AUTO_RESPAWN = "autoRespawn";
    public static final String KEY_BOT_PERMADEATH = "botPermadeath";
    public static final String KEY_COMMAND_LANGUAGE = "commandLanguage";
    public static final String KEY_SUGGESTION_PRESET = "suggestionPreset";
    public static final String KEY_SURGE_ROUTING = "surgeRouting";
    public static final String KEY_MODEL_ROUTING = "modelRouting";
    public static final String KEY_COMMAND_DECISIONS = "commandDecisions";
    public static final String KEY_AUTONOMOUS_MODE_OVERRIDE =
            Player2NpcOwnerSettingsReader.KEY_AUTONOMOUS_MODE_OVERRIDE;
    public static final String KEY_AUTONOMOUS_MODE_FLIP_ID =
            Player2NpcOwnerSettingsReader.KEY_AUTONOMOUS_MODE_FLIP_ID;
    public static final String DEFAULT_COMMAND_DECISIONS = "follow_server";
    public static final String DEFAULT_SUGGESTION_PRESET = "server_default";
    public static final String DEFAULT_COMMAND_LANGUAGE = "follow_minecraft";
    private static final Set<String> SUPPORTED_COMMAND_LANGUAGES = Set.of(
            DEFAULT_COMMAND_LANGUAGE, "en_us", "fr_fr", "es_es", "de_de", "ru_ru", "zh_cn", "ar_sa");

    public enum ListMode {
        BLACKLIST,
        WHITELIST;

        public String toJson() {
            return this == WHITELIST ? "whitelist" : "blacklist";
        }

        public static ListMode fromJson(String raw) {
            if (raw != null && raw.trim().equalsIgnoreCase("whitelist")) {
                return WHITELIST;
            }
            return BLACKLIST;
        }
    }

    public record Snapshot(ListMode userListMode, ListMode botListMode, boolean autoEquipArmor,
                           boolean autoRespawn, Boolean botPermadeath /* tri-state: null = unset */,
                           String commandLanguage) {
        public Snapshot(ListMode userListMode, ListMode botListMode, boolean autoEquipArmor,
                        boolean autoRespawn, Boolean botPermadeath) {
            this(userListMode, botListMode, autoEquipArmor, autoRespawn, botPermadeath,
                    DEFAULT_COMMAND_LANGUAGE);
        }

        public Snapshot {
            commandLanguage = commandLanguage == null ? DEFAULT_COMMAND_LANGUAGE : commandLanguage;
        }

        public static Snapshot defaults() {
            return new Snapshot(ListMode.BLACKLIST, ListMode.BLACKLIST, true, true,
                    /*botPermadeath*/ null, DEFAULT_COMMAND_LANGUAGE);
        }
    }

    /** Bounded load outcome used by the owner GUI to distinguish malformed input from a valid default. */
    public record LoadResult(Snapshot snapshot, boolean loadFailed) {
    }

    public record RoutingSettings(String suggestionPreset, boolean surgeRouting, boolean unreadable,
                                  boolean modelRouting) {
    }

    private OwnerUserSettingsStorage() {
    }

    public static Path fileFor(MinecraftServer server, UUID ownerUuid) {
        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        return OwnerCharacterStoragePaths.userSettingsFile(worldRoot, ownerUuid);
    }

    public static Snapshot load(MinecraftServer server, UUID ownerUuid) {
        return loadResult(server, ownerUuid).snapshot();
    }

    public static LoadResult loadResult(MinecraftServer server, UUID ownerUuid) {
        return loadResult(fileFor(server, ownerUuid));
    }

    public static LoadResult loadResult(Path path) {
        if (!Files.isRegularFile(path)) {
            return new LoadResult(Snapshot.defaults(), false);
        }
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            ListMode user = root.has(KEY_USER_LIST_MODE)
                    ? ListMode.fromJson(root.get(KEY_USER_LIST_MODE).getAsString())
                    : ListMode.BLACKLIST;
            ListMode bot = root.has(KEY_BOT_LIST_MODE)
                    ? ListMode.fromJson(root.get(KEY_BOT_LIST_MODE).getAsString())
                    : ListMode.BLACKLIST;
            boolean autoEquip = !root.has(KEY_AUTO_EQUIP_ARMOR) || root.get(KEY_AUTO_EQUIP_ARMOR).getAsBoolean();
            boolean autoRespawn = !root.has(KEY_AUTO_RESPAWN) || root.get(KEY_AUTO_RESPAWN).getAsBoolean();
            // Tri-state: an absent key MUST stay null (unset) so the resolver's hardcore default applies.
            // Never coerce absent -> false (Non-negotiable #6).
            Boolean botPermadeath = root.has(KEY_BOT_PERMADEATH)
                    ? root.get(KEY_BOT_PERMADEATH).getAsBoolean()
                    : null;
            String commandLanguage = root.has(KEY_COMMAND_LANGUAGE)
                    ? root.get(KEY_COMMAND_LANGUAGE).getAsString()
                    : DEFAULT_COMMAND_LANGUAGE;
            return new LoadResult(new Snapshot(user, bot, autoEquip, autoRespawn, botPermadeath, commandLanguage), false);
        } catch (Exception e) {
            LOGGER.warn("Failed to load user settings at {}", path, e);
            return new LoadResult(Snapshot.defaults(), true);
        }
    }

    /**
     * The player's routing keys. A missing key leaves routing on. A file that isn't a readable JSON object can't say
     * whether the player had routing off, so routing reads as off.
     */
    public static RoutingSettings loadRoutingSettings(Path path) {
        if (!Files.isRegularFile(path)) {
            return new RoutingSettings(DEFAULT_SUGGESTION_PRESET, true, false, true);
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            String suggestionPreset = root.has(KEY_SUGGESTION_PRESET)
                    && root.get(KEY_SUGGESTION_PRESET).isJsonPrimitive()
                    && root.getAsJsonPrimitive(KEY_SUGGESTION_PRESET).isString()
                    ? root.get(KEY_SUGGESTION_PRESET).getAsString() : DEFAULT_SUGGESTION_PRESET;
            boolean surgeRouting = root.has(KEY_SURGE_ROUTING)
                    && root.get(KEY_SURGE_ROUTING).isJsonPrimitive()
                    && root.getAsJsonPrimitive(KEY_SURGE_ROUTING).isBoolean()
                    ? root.get(KEY_SURGE_ROUTING).getAsBoolean() : true;
            boolean modelRouting = root.has(KEY_MODEL_ROUTING)
                    && root.get(KEY_MODEL_ROUTING).isJsonPrimitive()
                    && root.getAsJsonPrimitive(KEY_MODEL_ROUTING).isBoolean()
                    ? root.get(KEY_MODEL_ROUTING).getAsBoolean() : true;
            return new RoutingSettings(suggestionPreset, surgeRouting, false, modelRouting);
        } catch (Exception ignored) {
            return new RoutingSettings(DEFAULT_SUGGESTION_PRESET, true, true, false);
        }
    }

    /** Per-player command-decision preference. Unknown or missing values safely follow the server. */
    public static String loadCommandDecisions(Path path) {
        if (!Files.exists(path)) return DEFAULT_COMMAND_DECISIONS;
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            LOGGER.warn("owner_settings_command_decisions_unreadable");
            return "off";
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has(KEY_COMMAND_DECISIONS)) return DEFAULT_COMMAND_DECISIONS;
            if (root.get(KEY_COMMAND_DECISIONS).isJsonPrimitive()
                    && root.getAsJsonPrimitive(KEY_COMMAND_DECISIONS).isString()) {
                String preference = root.get(KEY_COMMAND_DECISIONS).getAsString();
                if (DEFAULT_COMMAND_DECISIONS.equals(preference) || "off".equals(preference)) return preference;
            }
            LOGGER.warn("owner_settings_command_decisions_invalid");
            return "off";
        } catch (Exception ignored) {
            LOGGER.warn("owner_settings_command_decisions_malformed");
            return "off";
        }
    }

    /**
     * Reads existing JSON (if any), updates known keys, preserves unknown keys, writes atomically via replace.
     */
    public static void saveSnapshot(MinecraftServer server, UUID ownerUuid, Snapshot snapshot) throws IOException {
        saveSnapshot(fileFor(server, ownerUuid), snapshot);
    }

    public static void saveSnapshot(Path path, Snapshot snapshot) throws IOException {
        if (snapshot == null) {
            throw new IOException("invalid_value");
        }
        updateJson(path, root -> {
            if (!isSupportedCommandLanguage(snapshot.commandLanguage())) {
                // An unrelated update may preserve an already-saved stale locale, but cannot introduce one.
                if (!root.has(KEY_COMMAND_LANGUAGE) || !root.get(KEY_COMMAND_LANGUAGE).isJsonPrimitive()
                        || !root.getAsJsonPrimitive(KEY_COMMAND_LANGUAGE).isString()
                        || !snapshot.commandLanguage().equals(root.get(KEY_COMMAND_LANGUAGE).getAsString())) {
                    throw new InvalidSettingValueException();
                }
            }
            root.addProperty(KEY_USER_LIST_MODE, snapshot.userListMode().toJson());
            root.addProperty(KEY_BOT_LIST_MODE, snapshot.botListMode().toJson());
            root.addProperty(KEY_AUTO_EQUIP_ARMOR, snapshot.autoEquipArmor());
            root.addProperty(KEY_AUTO_RESPAWN, snapshot.autoRespawn());
            if (snapshot.botPermadeath() != null) {
                root.addProperty(KEY_BOT_PERMADEATH, snapshot.botPermadeath());
            }
            root.addProperty(KEY_COMMAND_LANGUAGE, snapshot.commandLanguage());
        });
    }

    public static void savePlainKey(Path path, String key, JsonPrimitive value) throws IOException {
        if (KEY_AUTONOMOUS_MODE_OVERRIDE.equals(key)) {
            // Never saved without a new flip id.
            if (value == null || !value.isBoolean()) {
                throw new IOException("invalid_value");
            }
            flipAutonomy(path, value.getAsBoolean());
            return;
        }
        if ((!KEY_SUGGESTION_PRESET.equals(key) && !KEY_SURGE_ROUTING.equals(key)
                && !KEY_MODEL_ROUTING.equals(key) && !KEY_COMMAND_DECISIONS.equals(key)) || value == null) {
            throw new IOException("invalid_value");
        }
        if (KEY_SUGGESTION_PRESET.equals(key) && !value.isString()
                || KEY_SURGE_ROUTING.equals(key) && !value.isBoolean()
                || KEY_MODEL_ROUTING.equals(key) && !value.isBoolean()
                || KEY_COMMAND_DECISIONS.equals(key) && (!value.isString()
                || !DEFAULT_COMMAND_DECISIONS.equals(value.getAsString()) && !"off".equals(value.getAsString()))) {
            throw new IOException("invalid_value");
        }
        updateJson(path, root -> root.add(key, value));
    }

    /**
     * Saves the autonomous-mode override together with a new flip id, so that every companion's own value and order
     * stops counting in the same write. No companion file is touched. Always writes: whether the value already
     * applies is the caller's question.
     */
    public static void flipAutonomy(Path path, boolean value) throws IOException {
        updateJson(path, root -> putAutonomy(root, value));
    }

    private static void putAutonomy(JsonObject root, boolean override) {
        root.addProperty(KEY_AUTONOMOUS_MODE_OVERRIDE, override);
        root.addProperty(KEY_AUTONOMOUS_MODE_FLIP_ID, UUID.randomUUID().toString());
    }

    private static void updateJson(Path path, JsonObjectMutation mutation) throws IOException {
        Path parent = path.getParent();
        Files.createDirectories(parent);
        JsonObject root = new JsonObject();
        if (Files.isRegularFile(path)) {
            try {
                root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                Path corrupt = path.resolveSibling(path.getFileName() + ".corrupt");
                Files.copy(path, corrupt, StandardCopyOption.REPLACE_EXISTING);
                LOGGER.warn("Replacing malformed user settings at {}; preserved {}", path, corrupt, e);
                root = new JsonObject();
                // The lost file may have had routing off, so its replacement keeps it off. A save of this key
                // overwrites the value below.
                root.addProperty(KEY_MODEL_ROUTING, false);
                // A damaged file meant off: the new one keeps it off, and older own values don't come back.
                putAutonomy(root, false);
            }
        }
        try {
            mutation.apply(root);
        } catch (InvalidSettingValueException invalid) {
            throw new IOException("invalid_value");
        }
        Path temporary = Files.createTempFile(parent, path.getFileName().toString() + ".", ".tmp");
        boolean moved = false;
        try {
            try (FileChannel channel = FileChannel.open(temporary,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
                 Writer writer = Channels.newWriter(channel, StandardCharsets.UTF_8.newEncoder(), -1)) {
                writer.write(GSON.toJson(root));
                writer.flush();
                try { channel.force(true); } catch (UnsupportedOperationException ignored) { }
            }
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) Files.deleteIfExists(temporary);
        }
    }

    @FunctionalInterface private interface JsonObjectMutation { void apply(JsonObject root) throws IOException; }
    private static final class InvalidSettingValueException extends RuntimeException { }

    public static boolean isSupportedCommandLanguage(String token) {
        return token != null && SUPPORTED_COMMAND_LANGUAGES.contains(token);
    }

    public static Set<String> supportedCommandLanguages() {
        return SUPPORTED_COMMAND_LANGUAGES;
    }
}
