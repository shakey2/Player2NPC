package com.goodbird.player2npc.companion.onboarding;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * One player's place in the setup guide, as kept in {@code onboarding.json}.
 *
 * @param page the page to open at, always {@link OnboardingPage#FIRST}..{@link OnboardingPage#LAST}
 * @param finished true only after Finish on the last page; the guide then never opens again
 * @param protectionUsed true once the first guide has opened. It goes only from false to true
 */
record OnboardingRecord(int page, boolean finished, boolean protectionUsed) {
    static final int FIRST_PAGE = OnboardingPage.FIRST;
    static final int LAST_PAGE = OnboardingPage.LAST;
    /** Still 1 with the page name added: a mod version from before it ignores the name, and a finished guide stays so. */
    private static final int SCHEMA_VERSION = 1;
    private static final Gson GSON = new Gson();

    OnboardingRecord {
        if (page < FIRST_PAGE || page > LAST_PAGE) {
            page = FIRST_PAGE;
        }
    }

    /** A player without a file: new players, new worlds and worlds from before the guide. */
    static OnboardingRecord missing() {
        return new OnboardingRecord(FIRST_PAGE, false, false);
    }

    /** A file that can't be used. Whether the first guide was already shown is unknown, so its mark counts as set. */
    static OnboardingRecord unreadable() {
        return missing().withProtectionUsed();
    }

    OnboardingRecord withPage(int newPage) {
        return new OnboardingRecord(newPage, finished, protectionUsed);
    }

    /** The only way to change the mark; nothing sets it back. */
    OnboardingRecord withProtectionUsed() {
        return new OnboardingRecord(page, finished, true);
    }

    OnboardingRecord withFinished() {
        return new OnboardingRecord(page, true, protectionUsed);
    }

    byte[] toBytes() {
        JsonObject json = new JsonObject();
        json.addProperty("schemaVersion", SCHEMA_VERSION);
        json.addProperty("page", page);
        json.addProperty("pageName", OnboardingPage.of(page).recordName());
        json.addProperty("finished", finished);
        json.addProperty("protectionUsed", protectionUsed);
        return GSON.toJson(json).getBytes(StandardCharsets.UTF_8);
    }

    /** @throws IOException when the bytes are no JSON object, or come from a newer version of the file */
    static OnboardingRecord parse(byte[] bytes) throws IOException {
        JsonObject json = parseObject(bytes);
        if (json.has("schemaVersion") && isNewerSchema(json.get("schemaVersion"))) {
            throw new IOException("unsupported schemaVersion");
        }
        return new OnboardingRecord(
                page(json.get("page"), json.get("pageName")),
                isBoolean(json.get("finished"), true),
                json.has("protectionUsed") && !isBoolean(json.get("protectionUsed"), false));
    }

    private static JsonObject parseObject(byte[] bytes) throws IOException {
        try (JsonReader reader = new JsonReader(
                new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
            JsonElement root = GSON.getAdapter(JsonElement.class).read(reader);
            if (!root.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("not one JSON object");
            }
            return root.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException | NumberFormatException broken) {
            throw new IOException("not JSON", broken);
        }
    }

    /** A version that is no number can't be judged, so it counts as newer. */
    private static boolean isNewerSchema(JsonElement version) {
        if (!version.isJsonPrimitive() || !version.getAsJsonPrimitive().isNumber()) {
            return true;
        }
        try {
            return version.getAsBigDecimal().compareTo(BigDecimal.valueOf(SCHEMA_VERSION)) > 0;
        } catch (NumberFormatException tooLarge) {
            return true;
        }
    }

    /** The name decides. A record without one was written by the guide with five pages, so its number counts there. */
    private static int page(JsonElement value, JsonElement name) {
        boolean named = name != null && name.isJsonPrimitive() && name.getAsJsonPrimitive().isString();
        OnboardingPage page = named ? OnboardingPage.named(name.getAsString()) : null;
        if (page != null) {
            return page.number();
        }
        int number = value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? parsePage(value.getAsString()) : 0;
        if (!named) {
            page = OnboardingPage.ofFive(number);
            return page == null ? FIRST_PAGE : page.number();
        }
        // A page only a newer version has: the nearest is the one with its number.
        return number;
    }

    private static boolean isBoolean(JsonElement value, boolean expected) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean() == expected;
    }

    /** The page number in {@code text}, or 0 when it isn't exactly one of the guide's page numbers. */
    static int parsePage(String text) {
        if (text == null || text.length() != 1) {
            return 0;
        }
        int page = text.charAt(0) - '0';
        return page >= FIRST_PAGE && page <= LAST_PAGE ? page : 0;
    }
}
