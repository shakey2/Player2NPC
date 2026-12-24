package com.goodbird.player2npc.companion;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import com.player2.playerengine.autonomy.AutonomyService;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.CompanionDefaultStateServiceRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class CharacterStorageOperations {
    private static final Logger LOGGER = LogManager.getLogger();

    public record StoredCharacterRow(
            String characterId,
            String fullName,
            String shortName,
            long bytesOnDisk,
            boolean exactDisplayIdentity) {
    }

    private CharacterStorageOperations() {
    }

    public static Path ownerDir(MinecraftServer server, UUID ownerUuid) {
        try {
            return OwnerCharacterStoragePaths.ownerDirectory(worldRoot(server), ownerUuid);
        } catch (IOException unsafeOwnerPath) {
            throw new IllegalArgumentException("unsafe owner character storage path", unsafeOwnerPath);
        }
    }

    private static Path worldRoot(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT);
    }

    public static long directorySizeBytes(Path root) {
        if (root == null || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return 0L;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .mapToLong(p -> {
                        try {
                            return Files.size(p);
                        } catch (IOException e) {
                            return 0L;
                        }
                    }).sum();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static long containedDirectorySizeBytes(
            Path trustedWorldRoot, Path candidateDirectory) {
        try {
            return directorySizeBytes(CompanionCharacterId.requireContainedDirectory(
                    trustedWorldRoot, candidateDirectory));
        } catch (IOException unsafeDirectory) {
            return 0L;
        }
    }

    static void deleteContainedDirectoryRecursive(
            Path trustedWorldRoot, Path candidateDirectory) throws IOException {
        Path root = CompanionCharacterId.requireContainedDirectory(
                trustedWorldRoot, candidateDirectory);
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("CHARACTER_DELETE_TARGET_NOT_DIRECTORY");
        }
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            if (paths.stream().anyMatch(Files::isSymbolicLink)) {
                throw new IOException("CHARACTER_DELETE_TREE_CONTAINS_SYMLINK");
            }
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    public static List<StoredCharacterRow> listStoredCharacters(MinecraftServer server, UUID ownerUuid) {
        return listStoredCharacters(worldRoot(server), ownerUuid);
    }

    static List<StoredCharacterRow> listStoredCharacters(Path worldRoot, UUID ownerUuid) {
        List<StoredCharacterRow> rows = new ArrayList<>();
        try {
            Path dir = OwnerCharacterStoragePaths.ownerDirectory(worldRoot, ownerUuid);
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                return rows;
            }
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                        .forEach(charDir ->
                                appendStoredCharacterRow(worldRoot, dir, charDir, rows));
            }
        } catch (IOException e) {
            LOGGER.warn("listStoredCharacters failed for {}", ownerUuid, e);
        }
        return rows;
    }

    private static void appendStoredCharacterRow(
            Path worldRoot,
            Path ownerDirectory,
            Path listedDirectory,
            List<StoredCharacterRow> rows) {
        readStoredCharacterRow(worldRoot, ownerDirectory, listedDirectory).ifPresent(rows::add);
    }

    private static Optional<StoredCharacterRow> readStoredCharacterRow(
            Path worldRoot, Path ownerDirectory, Path listedDirectory) {
        String rawId = listedDirectory.getFileName().toString();
        Optional<CompanionCharacterId> parsed = CompanionCharacterId.tryParse(rawId);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        try {
            Path containedDirectory =
                    parsed.get().resolveContainedChild(worldRoot, ownerDirectory);
            if (!containedDirectory.equals(listedDirectory.toAbsolutePath().normalize())
                    || !Files.isDirectory(containedDirectory, LinkOption.NOFOLLOW_LINKS)) {
                return Optional.empty();
            }
            DisplayFields display = readDisplayJson(containedDirectory.resolve("display.json"));
            String full = display.fullName != null ? display.fullName : "(unknown)";
            String shortName = display.shortName != null ? display.shortName : "(unknown)";
            boolean exactIdentity = rawId.equals(display.characterId);
            return Optional.of(new StoredCharacterRow(
                    rawId,
                    full,
                    shortName,
                    containedDirectorySizeBytes(worldRoot, containedDirectory),
                    exactIdentity));
        } catch (IOException containedPathFailure) {
            LOGGER.warn("Skipping non-contained stored character path for owner directory {}", ownerDirectory);
            return Optional.empty();
        }
    }

    public static Optional<StoredCharacterRow> findStoredCharacter(
            MinecraftServer server, UUID ownerUuid, CompanionCharacterId characterId) {
        Path trustedWorldRoot = worldRoot(server);
        try {
            Path ownerDirectory =
                    OwnerCharacterStoragePaths.ownerDirectory(trustedWorldRoot, ownerUuid);
            Path containedDirectory = characterId.resolveContainedChild(
                    trustedWorldRoot, ownerDirectory);
            return readStoredCharacterRow(
                    trustedWorldRoot, ownerDirectory, containedDirectory)
                    .filter(row -> row.exactDisplayIdentity()
                            && characterId.value().equals(row.characterId()));
        } catch (IOException containedPathFailure) {
            return Optional.empty();
        }
    }

    public static List<String> findCharacterIdsByFullName(MinecraftServer server, UUID ownerUuid, String query, boolean exact) {
        String q = query.trim();
        if (q.isEmpty()) {
            return List.of();
        }
        List<String> matches = new ArrayList<>();
        for (StoredCharacterRow row : listStoredCharacters(server, ownerUuid)) {
            if (row.fullName() == null || "(unknown)".equals(row.fullName())) {
                continue;
            }
            boolean ok = exact ? row.fullName().equals(q) : row.fullName().equalsIgnoreCase(q);
            if (ok) {
                matches.add(row.characterId());
            }
        }
        return matches;
    }

    public static List<String> findCharacterIdsByShortName(MinecraftServer server, UUID ownerUuid, String query, boolean exact) {
        String q = query.trim();
        if (q.isEmpty()) {
            return List.of();
        }
        List<String> matches = new ArrayList<>();
        for (StoredCharacterRow row : listStoredCharacters(server, ownerUuid)) {
            if (row.shortName() == null || "(unknown)".equals(row.shortName())) {
                continue;
            }
            boolean ok = exact ? row.shortName().equals(q) : row.shortName().equalsIgnoreCase(q);
            if (ok) {
                matches.add(row.characterId());
            }
        }
        return matches;
    }

    public static boolean deleteCharacterData(MinecraftServer server, UUID ownerUuid, String characterId) throws IOException {
        Optional<CompanionCharacterId> parsed = CompanionCharacterId.tryParse(characterId);
        if (parsed.isEmpty()) {
            return false;
        }
        String stableCharacterId = parsed.get().value();
        // Install the XP deletion generation before resolving or probing any filesystem path. This
        // fences detached callbacks even when the character directory is already absent.
        CompanionExperienceRegistry.beginCharacterDelete(server, ownerUuid, stableCharacterId);
        if (!CompanionExperienceRegistry.recoverBeforeBodyAdmission(server, ownerUuid, stableCharacterId)) {
            throw new IOException("ENCHANTING_RECOVERY_REQUIRED");
        }
        CompanionExperienceKey deleteKey = CompanionExperienceKey.tryCreate(
                ownerUuid, stableCharacterId).orElse(null);
        boolean noRemainingBody = deleteKey != null
                && CompanionManager.loadedCanonicalBodyCount(server, deleteKey) == 0;
        if (!deleteMayDiscard(deleteKey != null, true, false, true, noRemainingBody)) {
            // The live-dismiss phase is owned by the command boundary. Never delete canonical
            // storage after a failed/partial dismiss or a body that survived terminal removal.
            throw new IOException("LIVE_CANONICAL_BODY_REMAINS");
        }
        Path trustedWorldRoot = null;
        try {
            trustedWorldRoot = worldRoot(server);
            return deleteFencedCharacterData(server, ownerUuid, parsed.get(), trustedWorldRoot);
        } catch (IOException | RuntimeException failure) {
            reconcileFencedDeleteFailure(server, ownerUuid, parsed.get(), trustedWorldRoot);
            throw failure;
        }
    }

    public static void deleteAllCharacterData(MinecraftServer server, UUID ownerUuid) throws IOException {
        Path trustedWorldRoot = worldRoot(server);
        Set<String> diskIds = new LinkedHashSet<>(
                discoverValidCharacterIds(trustedWorldRoot, ownerUuid));
        Set<CompanionExperienceKey> fenced = CompanionExperienceRegistry.beginOwnerDelete(
                server, ownerUuid, diskIds);
        if (fenced == null) {
            throw new IOException("EXPERIENCE_SERVICE_UNAVAILABLE");
        }
        try {
            // Owner-wide deletion is fail-closed before touching any directory: an offline/ownerless
            // canonical body that was not dismissed must not allow a partial storage purge.
            if (hasLoadedCanonicalBodyForOwner(server, ownerUuid)) {
                throw new IOException("LIVE_CANONICAL_BODY_REMAINS");
            }
            // Delete only the already-discovered per-character directories. The owner root and its
            // blacklist/whitelist/settings files remain untouched, and no key is fenced twice.
            for (String characterId : diskIds) {
                if (!CompanionExperienceRegistry.recoverBeforeBodyAdmission(
                        server, ownerUuid, characterId)) {
                    throw new IOException("ENCHANTING_RECOVERY_REQUIRED");
                }
                CompanionExperienceKey deleteKey = CompanionExperienceKey.tryCreate(
                        ownerUuid, characterId).orElse(null);
                boolean noRemainingBody = deleteKey != null
                        && CompanionManager.loadedCanonicalBodyCount(server, deleteKey) == 0;
                if (!deleteMayDiscard(deleteKey != null, true, false, true, noRemainingBody)) {
                    throw new IOException("LIVE_CANONICAL_BODY_REMAINS");
                }
                deleteFencedCharacterData(
                        server,
                        ownerUuid,
                        CompanionCharacterId.of(characterId),
                        trustedWorldRoot);
            }

            // Dirty/pending/settling keys without a durable directory complete as absent deletes.
            for (CompanionExperienceKey key : fenced) {
                if (!diskIds.contains(key.characterId())) {
                    CompanionExperienceRegistry.finishCharacterDelete(
                            server, ownerUuid, key.characterId());
                }
            }
            if (hasLoadedCanonicalBodyForOwner(server, ownerUuid)) {
                throw new IOException("LIVE_CANONICAL_BODY_REMAINS");
            }
            CompanionChunkAccess.allDeleted(server, ownerUuid);
        } catch (IOException | RuntimeException failure) {
            // Keep tombstones for keys already deleted/absent, but release unprocessed/failed keys
            // whose durable directories remain so a later explicit lookup can reload them.
            for (CompanionExperienceKey key : fenced) {
                CompanionCharacterId.tryParse(key.characterId()).ifPresent(characterId ->
                        reconcileFencedDeleteFailure(
                                server, ownerUuid, characterId, trustedWorldRoot));
            }
            throw failure;
        }
    }

    private static List<String> discoverValidCharacterIds(
            Path trustedWorldRoot, UUID ownerUuid) throws IOException {
        Path ownerDirectory = OwnerCharacterStoragePaths.ownerDirectory(trustedWorldRoot, ownerUuid);
        if (!Files.isDirectory(ownerDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(ownerDirectory)) {
            return stream
                    .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString())
                    .filter(CompanionCharacterId::isValid)
                    .sorted()
                    .toList();
        }
    }

    static boolean hasLoadedCanonicalBodyForOwner(
            MinecraftServer server, UUID ownerUuid) {
        if (server == null || ownerUuid == null) {
            return false;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof AutomatoneEntity auto) || auto.isRemoved()) {
                    continue;
                }
                CompanionExperienceKey key = CompanionManager.experienceKeyForIdentity(auto);
                if (key != null && ownerUuid.equals(key.ownerUuid())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Deletes one already-fenced character; it never installs or removes the XP generation fence. */
    private static boolean deleteFencedCharacterData(
            MinecraftServer server,
            UUID ownerUuid,
            CompanionCharacterId characterId,
            Path trustedWorldRoot) throws IOException {
        Path directory = OwnerCharacterStoragePaths.ownerCharacterDir(
                trustedWorldRoot, ownerUuid, characterId);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            CompanionExperienceRegistry.finishCharacterDelete(
                    server, ownerUuid, characterId.value());
            CompanionChunkAccess.deleted(server, ownerUuid, characterId.value());
            AutonomyService.forget(server, ownerUuid, characterId.value());
            return false;
        }
        Path behaviorFile = directory.resolve("behavior.json");
        boolean hadBehaviorFile = Files.isRegularFile(behaviorFile, LinkOption.NOFOLLOW_LINKS);
        boolean behaviorDeleted = CompanionDefaultStateServiceRegistry.forServer(server)
                .delete(ownerUuid, characterId);
        if (hadBehaviorFile && !behaviorDeleted) {
            throw new IOException("BEHAVIOR_DELETE_FAILED");
        }
        deleteContainedDirectoryRecursive(trustedWorldRoot, directory);
        // Before the experience step: the data is gone even if that fails.
        CompanionChunkAccess.deleted(server, ownerUuid, characterId.value());
        AutonomyService.forget(server, ownerUuid, characterId.value());
        CompanionExperienceRegistry.finishCharacterDelete(server, ownerUuid, characterId.value());
        return true;
    }

    /** Keeps a fence for an absent/deleted key; aborts only when a durable leaf remains. */
    private static void reconcileFencedDeleteFailure(
            MinecraftServer server,
            UUID ownerUuid,
            CompanionCharacterId characterId,
            Path trustedWorldRoot) {
        if (trustedWorldRoot == null || characterId == null) {
            return;
        }
        try {
            Path directory = OwnerCharacterStoragePaths.ownerCharacterDir(
                    trustedWorldRoot, ownerUuid, characterId);
            if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
                CompanionExperienceRegistry.abortCharacterDelete(
                        server, ownerUuid, characterId.value());
            } else {
                CompanionExperienceRegistry.finishCharacterDelete(
                        server, ownerUuid, characterId.value());
            }
        } catch (IOException | RuntimeException probeFailure) {
            // Indeterminate durable state keeps the tombstone as the fail-closed outcome.
        }
    }

    public static void dismissLiveByCharacterId(MinecraftServer server, UUID ownerUuid, String characterId) {
        if (server == null || characterId == null) {
            return;
        }
        ServerPlayer ownerOnline = server.getPlayerList().getPlayer(ownerUuid);
        CompanionExperienceKey key = CompanionExperienceKey.tryCreate(ownerUuid, characterId).orElse(null);
        CompanionExperienceService experience = CompanionExperienceRegistry.service(server);
        if (key == null || experience == null) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof AutomatoneEntity auto)) {
                    continue;
                }
                // Selection is persisted-identity based, not controller-owner based: a cold-loaded
                // canonical body can have no controller or owner until admission is complete.
                boolean exactIdentity = CompanionManager.matchesCanonicalIdentity(auto, key);
                if (!exactIdentity) {
                    continue;
                }
                boolean recovered = CompanionExperienceRegistry.recoverBeforeBodyAdmission(
                        server, ownerUuid, characterId);
                boolean finalizationBlocked = experience.transactionCoordinator().blocked(
                        key, CompanionEnchantRecoveryGate.Domain.DELETE_FINALIZATION);
                if (!deleteMayDiscard(exactIdentity, recovered, finalizationBlocked)) {
                    // A prepared enchanting WAL owns this exact body; deletion waits for the next
                    // bounded recovery retry instead of discarding the only live authority.
                    continue;
                }
                String mapKey = auto.character.name();
                if (auto.controller != null) {
                    // 1d: the character is being deleted; skip-save is selected before discard so no later
                    // remove, prune, stop or despawn can write its history or recreate the deleted folder.
                    auto.controller.unregisterFromGlobalRegistryWithoutHistorySave();
                }
                auto.discard();
                if (ownerOnline != null) {
                    CompanionManager.get(ownerOnline).removeCompanionMapping(mapKey);
                }
            }
        }
    }

    public static void dismissAllAutomatonsForOwner(ServerPlayer ownerPlayer) {
        CompanionManager.get(ownerPlayer).dismissAllCompanions();
    }

    static boolean deleteMayDiscard(boolean exactIdentity, boolean recoveryConverged,
            boolean deleteFinalizationBlocked) {
        return deleteMayDiscard(exactIdentity, recoveryConverged, deleteFinalizationBlocked,
                true, true);
    }

    /** Directory deletion also requires successful discard and an empty exact post-discard scan. */
    static boolean deleteMayDiscard(boolean exactIdentity, boolean recoveryConverged,
            boolean deleteFinalizationBlocked, boolean discardSucceeded,
            boolean noRemainingExactBodies) {
        return exactIdentity && recoveryConverged && !deleteFinalizationBlocked
                && discardSucceeded && noRemainingExactBodies;
    }

    public static Optional<UUID> parseUuidLenient(String s) {
        if (s == null || s.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(s.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static final class DisplayFields {
        final String characterId;
        final String fullName;
        final String shortName;

        DisplayFields(String characterId, String fullName, String shortName) {
            this.characterId = characterId;
            this.fullName = fullName;
            this.shortName = shortName;
        }
    }

    private static DisplayFields readDisplayJson(Path path) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return new DisplayFields(null, null, null);
        }
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            return new DisplayFields(
                    extractJsonString(raw, "characterId"),
                    extractJsonString(raw, "fullName"),
                    extractJsonString(raw, "shortName"));
        } catch (IOException e) {
            return new DisplayFields(null, null, null);
        }
    }

    private static String extractJsonString(String json, String key) {
        String needle = "\"" + key + "\":\"";
        int i = json.indexOf(needle);
        if (i < 0) {
            return null;
        }
        int start = i + needle.length();
        StringBuilder sb = new StringBuilder();
        for (int p = start; p < json.length(); p++) {
            char c = json.charAt(p);
            if (c == '\\' && p + 1 < json.length()) {
                sb.append(json.charAt(p + 1));
                p++;
                continue;
            }
            if (c == '"') {
                break;
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
