package com.goodbird.player2npc.client.gui.telemetry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * The shipped release flag of the Telemetry UI ({@code assets/player2npc/telemetry/feature.json},
 * {@code {"ui_enabled":false}}). While it is false the Telemetry tab and its search entries are hidden, so a consent
 * path without reviewed translations can never ship; {@code check-telemetry-consent-locales.ps1} fails the build when
 * the flag is true and a language file lacks a telemetry key (plan 14.4). A missing or unreadable file means false.
 */
public final class TelemetryFeature {
    static final String RESOURCE = "assets/player2npc/telemetry/feature.json";

    private static volatile Boolean uiEnabled;

    private TelemetryFeature() {
    }

    public static boolean uiEnabled() {
        Boolean cached = uiEnabled;
        if (cached == null) {
            cached = read();
            uiEnabled = cached;
        }
        return cached;
    }

    private static boolean read() {
        try (InputStream stream = TelemetryFeature.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                return false;
            }
            JsonElement parsed = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return false;
            }
            JsonObject object = parsed.getAsJsonObject();
            JsonElement flag = object.get("ui_enabled");
            return flag != null && flag.isJsonPrimitive() && flag.getAsJsonPrimitive().isBoolean() && flag.getAsBoolean();
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }
}
