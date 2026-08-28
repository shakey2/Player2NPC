package com.goodbird.player2npc.companion.gui;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Extra companion actions on the hub's {@code gui_update} path, added by an optional build part at start-up. The
 * built-in companion actions are handled by {@link Player2NpcGuiStateService} first; with nothing registered here,
 * any other companion action answers {@code unsupported_action}.
 */
public final class CompanionActionRegistry {
    private static final Map<String, Handler> HANDLERS = new ConcurrentHashMap<>();

    private CompanionActionRegistry() {
    }

    /**
     * One companion action request as it arrived. {@code correlationId} and {@code correlationCharacterId} are the
     * packet's optional request correlation (null and empty when the client sent none).
     */
    public record Request(int value, String text, UUID correlationId, String correlationCharacterId) {
        public Request {
            text = text == null ? "" : text;
            correlationCharacterId = correlationCharacterId == null ? "" : correlationCharacterId;
        }
    }

    @FunctionalInterface
    public interface Handler {
        GuiActionResult apply(MinecraftServer server, ServerPlayer player, Request request);
    }

    /** Registers the handler of one action token; a token can be registered once. */
    public static void register(String action, Handler handler) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(handler, "handler");
        if (HANDLERS.putIfAbsent(action, handler) != null) {
            throw new IllegalStateException("Companion action already registered: " + action);
        }
    }

    /** The handler of this action token, or null when none is registered. */
    public static Handler find(String action) {
        return action == null ? null : HANDLERS.get(action);
    }
}
