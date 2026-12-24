package com.goodbird.player2npc.client.gui;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;

/** The web addresses the menus open, and the one way to open them. */
public final class ExternalLinks {
    public static final String PLAYER2_WEBSITE_URL = "https://player2.game";
    public static final String PLAYER2_DISCORD_URL = "https://discord.gg/D5RykZHJUG";

    private ExternalLinks() {
    }

    /** Opens the address in the player's browser, off the game thread. A failure is ignored. */
    public static void openUrl(String url) {
        CompletableFuture.runAsync(() -> {
            try {
                Util.getPlatform().openUri(url);
            } catch (RuntimeException ignored) {
            }
        });
    }

    /**
     * Checks an address a server sent before the player is offered it: it must parse, use {@code https} and name a
     * host. Empty for anything else. This opens nothing and asks nobody; the caller shows the game's link prompt.
     */
    public static Optional<String> checkedServerLink(String link) {
        if (link == null) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(link);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme()) && host != null && !host.isEmpty()
                    ? Optional.of(link) : Optional.empty();
        } catch (URISyntaxException broken) {
            return Optional.empty();
        }
    }
}
