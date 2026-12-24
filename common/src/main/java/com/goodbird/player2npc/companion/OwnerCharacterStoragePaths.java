package com.goodbird.player2npc.companion;

import com.player2.playerengine.player2api.Character;
import com.player2.playerengine.state.CompanionCharacterId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Canonical on-disk layout: {@code player2npc/persistentdata/owners/<ownerPlayerUuid>/<characterId>/}.
 */
public final class OwnerCharacterStoragePaths {
    private static final Logger LOGGER = LogManager.getLogger();

    private OwnerCharacterStoragePaths() {
    }

    public static Path persistentDataRoot(Path worldRoot) {
        return worldRoot.resolve("player2npc").resolve("persistentdata");
    }

    public static Path ownersRoot(Path worldRoot) {
        return persistentDataRoot(worldRoot).resolve("owners");
    }

    public static final String BOT_BLACKLIST_FILE_NAME = "botblacklist.json";

    public static final String USER_BLACKLIST_FILE_NAME = "userblacklist.json";

    public static final String BOT_WHITELIST_FILE_NAME = "botwhitelist.json";

    public static final String USER_WHITELIST_FILE_NAME = "userwhitelist.json";

    /** Owner preferences (list modes, future keys). */
    public static final String USER_SETTINGS_FILE_NAME = "user-settings.json";

    /** Per-owner permadeath ban list (banned characterIds for this owner on this world). */
    public static final String PERMADEATH_BANS_FILE_NAME = "permadeath_bans.json";

    /** Per-owner place in the setup guide. */
    public static final String ONBOARDING_FILE_NAME = "onboarding.json";

    /** Per-owner/character absolute companion experience state. */
    public static final String EXPERIENCE_FILE_NAME = "experience.dat";

    /** Per-owner/character enchanting write-ahead transaction journal. */
    public static final String ENCHANT_TRANSACTION_FILE_NAME = "enchant-transaction.dat";

    /** Server-wide username index; not under {@code owners/}. */
    public static final String SERVER_USERNAME_UUID_CACHE_FILE_NAME = "server_username_uuid_cache.json";

    public static Path botBlacklistFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(BOT_BLACKLIST_FILE_NAME);
    }

    public static Path userBlacklistFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(USER_BLACKLIST_FILE_NAME);
    }

    public static Path botWhitelistFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(BOT_WHITELIST_FILE_NAME);
    }

    public static Path userWhitelistFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(USER_WHITELIST_FILE_NAME);
    }

    public static Path userSettingsFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(USER_SETTINGS_FILE_NAME);
    }

    public static Path permadeathBansFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(PERMADEATH_BANS_FILE_NAME);
    }

    public static Path onboardingFile(Path worldRoot, UUID ownerUuid) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString()).resolve(ONBOARDING_FILE_NAME);
    }

    public static Path serverUsernameUuidCacheFile(Path worldRoot) {
        return persistentDataRoot(worldRoot).resolve(SERVER_USERNAME_UUID_CACHE_FILE_NAME);
    }

    public static Path ownerCharacterDir(Path worldRoot, UUID ownerUuid, String characterId) {
        return ownersRoot(worldRoot).resolve(ownerUuid.toString())
                .resolve(CompanionCharacterId.of(characterId).value());
    }

    /** Validates every existing directory from the trusted world root through this owner. */
    public static Path ownerDirectory(Path worldRoot, UUID ownerUuid) throws IOException {
        Path ownerDirectory = ownersRoot(worldRoot).resolve(ownerUuid.toString());
        return CompanionCharacterId.requireContainedDirectory(worldRoot, ownerDirectory);
    }

    /** Checked state/purge path; callers must validate containment before any per-character disk access. */
    public static Path ownerCharacterDir(
            Path worldRoot, UUID ownerUuid, CompanionCharacterId characterId) throws IOException {
        Path ownerDirectory = ownerDirectory(worldRoot, ownerUuid);
        return characterId.resolveContainedChild(worldRoot, ownerDirectory);
    }

    public static Path inventoryFile(Path worldRoot, UUID ownerUuid, String characterId) {
        return ownerCharacterDir(worldRoot, ownerUuid, characterId).resolve("inventory.dat");
    }

    public static Path experienceFile(Path worldRoot, UUID ownerUuid, String characterId) {
        return ownerCharacterDir(worldRoot, ownerUuid, characterId).resolve(EXPERIENCE_FILE_NAME);
    }

    public static Path experienceFile(
            Path worldRoot, UUID ownerUuid, CompanionCharacterId characterId) throws IOException {
        return ownerCharacterDir(worldRoot, ownerUuid, characterId).resolve(EXPERIENCE_FILE_NAME);
    }

    public static Path enchantTransactionFile(Path worldRoot, UUID ownerUuid, String characterId) {
        return ownerCharacterDir(worldRoot, ownerUuid, characterId).resolve(ENCHANT_TRANSACTION_FILE_NAME);
    }

    public static Path enchantTransactionFile(
            Path worldRoot, UUID ownerUuid, CompanionCharacterId characterId) throws IOException {
        return ownerCharacterDir(worldRoot, ownerUuid, characterId).resolve(ENCHANT_TRANSACTION_FILE_NAME);
    }

    /** Entity-scoped path used before owner-based layout. */
    public static Path legacyEntityInventoryFile(Path worldRoot, UUID entityUuid, String characterId) {
        return persistentDataRoot(worldRoot).resolve(entityUuid.toString())
                .resolve(CompanionCharacterId.of(characterId).value())
                .resolve("inventory.dat");
    }

    public static Path legacyCharacterOnlyInventoryFile(Path worldRoot, String characterId) {
        return persistentDataRoot(worldRoot)
                .resolve(CompanionCharacterId.of(characterId).value())
                .resolve("inventory.dat");
    }

    public static UUID ownerUuidOrNull(AutomatoneEntity entity) {
        Player owner = entity.controller == null ? null : entity.controller.getOwner();
        UUID attachedOwnerUuid = owner == null ? null : owner.getUUID();
        return CompanionIdentityReconciliationPolicy.ownerUuidForStorage(
                attachedOwnerUuid, entity.getOwnerUuid());
    }

    public static Path worldRootFromEntity(AutomatoneEntity entity) {
        return entity.level().getServer().getWorldPath(LevelResource.ROOT);
    }

    public static void writeDisplayJson(Path characterDir, Character character) {
        if (character == null || characterDir == null) {
            return;
        }
        try {
            Files.createDirectories(characterDir);
            String id = character.id() == null ? "" : escapeJson(character.id());
            String name = character.name() == null ? "" : escapeJson(character.name());
            String shortName = character.shortName() == null ? "" : escapeJson(character.shortName());
            String json = "{\"characterId\":\"" + id + "\",\"fullName\":\"" + name + "\",\"shortName\":\"" + shortName + "\"}";
            Files.writeString(characterDir.resolve("display.json"), json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("Could not write display.json under {}", characterDir, e);
        }
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
