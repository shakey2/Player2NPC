package com.goodbird.player2npc.client.gui;

import com.player2.playerengine.chunkloading.ChunkLoadingPolicy;
import com.player2.playerengine.chunkloading.CompanionChunkSettings;
import com.player2.playerengine.chunkloading.CompanionChunkSettingsStore;
import com.player2.playerengine.state.CompanionCharacterId;
import java.util.Optional;
import java.util.function.Function;

/**
 * The companion screen's chunk loading request and answer: their text forms, the lock check and the change that
 * is stored. Pure apart from the store it is given. The server always works on the sender's own companions.
 */
public final class CompanionChunkLoadingGui {
    /** Companions-tab action; its text is {@code characterId\nfield\nvalue}. */
    public static final String ACTION = "chunk_loading";
    /** Snapshot field with the answer for one companion. */
    public static final String SNAPSHOT_FIELD = "chunkLoading";

    public static final String OK = "ok";
    public static final String INVALID_VALUE = "invalid_value";
    public static final String LOCKED = "chunk_loading_locked";
    public static final String SAVE_FAILED = "save_failed";

    public enum Field {
        ENABLED("enabled"),
        RANGE("range"),
        RESET("reset");

        private final String wireName;

        Field(String wireName) {
            this.wireName = wireName;
        }
    }

    /** A well-formed request. */
    public record Request(String characterId, Field field, String value) {
    }

    /** One companion's stored settings, for the owner who sent the request. */
    public interface Store {
        CompanionChunkSettings read(String characterId);

        CompanionChunkSettingsStore.UpdateResult write(String characterId, CompanionChunkSettings settings);
    }

    private CompanionChunkLoadingGui() {
    }

    public static String requestText(String characterId, Field field, String value) {
        return characterId + "\n" + field.wireName + "\n" + (value == null ? "" : value);
    }

    public static Optional<Request> parse(String text) {
        String[] parts = text == null ? new String[0] : text.split("\n", -1);
        if (parts.length != 3) {
            return Optional.empty();
        }
        Optional<CompanionCharacterId> characterId = CompanionCharacterId.tryParse(parts[0]);
        if (characterId.isEmpty()) {
            return Optional.empty();
        }
        for (Field field : Field.values()) {
            if (field.wireName.equals(parts[1])) {
                return Optional.of(new Request(characterId.get().value(), field, parts[2]));
            }
        }
        return Optional.empty();
    }

    /** The character a request names, or the empty string. */
    public static String requestedCharacter(String text) {
        return parse(text).map(Request::characterId).orElse("");
    }

    /**
     * Checks a request against the policy and stores it. A locked companion changes nothing.
     *
     * @param policy what applies to a companion with the given own settings
     * @return the result code of the action
     */
    public static String change(
            String text,
            Function<CompanionChunkSettings, ChunkLoadingPolicy.Effective> policy,
            Store store) {
        Optional<Request> parsed = parse(text);
        if (parsed.isEmpty()) {
            return INVALID_VALUE;
        }
        Request request = parsed.get();
        CompanionChunkSettings own = store.read(request.characterId());
        ChunkLoadingPolicy.Effective effective = policy.apply(own);
        if (effective.lock() != ChunkLoadingPolicy.Lock.NONE) {
            return LOCKED;
        }
        CompanionChunkSettings next;
        switch (request.field()) {
            case ENABLED -> {
                if (!"true".equals(request.value()) && !"false".equals(request.value())) {
                    return INVALID_VALUE;
                }
                next = new CompanionChunkSettings(Boolean.valueOf(request.value()), own.range());
            }
            case RANGE -> {
                int range;
                try {
                    range = Integer.parseInt(request.value());
                } catch (NumberFormatException notANumber) {
                    return INVALID_VALUE;
                }
                if (range < ChunkLoadingPolicy.MIN_RANGE || range > effective.maxRange()) {
                    return INVALID_VALUE;
                }
                next = new CompanionChunkSettings(own.enabled(), range);
            }
            default -> next = CompanionChunkSettings.UNSET;
        }
        return switch (store.write(request.characterId(), next)) {
            case OK -> OK;
            case INVALID_VALUE -> INVALID_VALUE;
            case SAVE_FAILED -> SAVE_FAILED;
        };
    }

    /**
     * The snapshot field for one companion: {@code characterId\nlock|ownEnabled|ownRange|enabled|range|maxRange},
     * the own parts empty while unset. Empty for an id that isn't a character id.
     */
    public static Optional<String> answer(
            String characterId,
            Function<CompanionChunkSettings, ChunkLoadingPolicy.Effective> policy,
            Store store) {
        return CompanionCharacterId.tryParse(characterId).map(parsed -> {
            CompanionChunkSettings own = store.read(parsed.value());
            ChunkLoadingPolicy.Effective effective = policy.apply(own);
            return parsed.value() + "\n"
                    + effective.lock().name() + "|"
                    + (own.enabled() == null ? "" : own.enabled().toString()) + "|"
                    + (own.range() == null ? "" : own.range().toString()) + "|"
                    + effective.enabled() + "|"
                    + effective.range() + "|"
                    + effective.maxRange();
        });
    }
}
