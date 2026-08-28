package com.goodbird.player2npc.companion.gui.settings;

import com.goodbird.player2npc.client.gui.Player2NpcHubScreen;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import com.goodbird.player2npc.client.gui.search.GuiSearchCatalog;
import com.goodbird.player2npc.client.gui.search.GuiSearchEntry;
import com.goodbird.player2npc.client.gui.settings.Player2NpcSettingsPanel;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.player2.playerengine.PlayerEnginePaths;
import com.player2.playerengine.player2api.config.Player2ServerConfigAdminService;
import com.player2.playerengine.player2api.config.Player2ServerConfigHolder;
import com.player2.playerengine.player2api.config.Player2ServerRuntimeConfig;
import com.player2.playerengine.util.helpers.ConfigHelper;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.server.Bootstrap;

/** Executable contract gate for the settings-only, searchable Building tab. */
public final class BuildingSettingsUiSelfTest {
    private static final String TAB_KEY = "screen.player2npc.ui.tab.building";
    private static final String SECTION_KEY = "screen.player2npc.ui.settings.section.building_policy";
    private static final String FREE_TITLE =
            "screen.player2npc.ui.settings.server.freeBuilding.title";
    private static final String FREE_DESCRIPTION =
            "screen.player2npc.ui.settings.server.freeBuilding.description";
    private static final String REACH_TITLE =
            "screen.player2npc.ui.settings.server.ignoreBuildReach.title";
    private static final String REACH_DESCRIPTION =
            "screen.player2npc.ui.settings.server.ignoreBuildReach.description";
    private static final List<String> BUILDING_KEYS = List.of("freeBuilding", "ignoreBuildReach");

    private BuildingSettingsUiSelfTest() {
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        safeDefaultsAndDefinitions();
        withIsolatedPlayerEngineRoot(BuildingSettingsUiSelfTest::productionAdminSnapshotAndAuthorization);
        searchAndHubNavigation();
        searchAndLocaleContract();
        System.out.println("BuildingSettingsUiSelfTest: all checks passed");
    }

    private static void safeDefaultsAndDefinitions() {
        Player2ServerRuntimeConfig defaults = new Player2ServerRuntimeConfig();
        check(!defaults.isFreeBuilding(), "free building defaults off");
        check(!defaults.isIgnoreBuildReach(), "ignore build reach defaults off");
        check(Player2NpcTab.BUILDING.id() == 10, "Building owns stable tab id 10");
        check(Player2NpcTab.BUILDING.isServerBacked(), "Building is server-backed");

        List<GuiSettingDefinition> definitions = GuiSettingsCatalog.forTab("building");
        check(definitions.size() == 2, "Building has exactly two settings");
        for (String key : BUILDING_KEYS) {
            GuiSettingDefinition definition = definitions.stream()
                    .filter(candidate -> key.equals(candidate.configKey()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("missing Building setting " + key));
            check(definition.id().equals("server." + key), key + " stable id");
            check(definition.snapshotField().equals("setting.server." + key), key + " snapshot field");
            check(definition.action().equals("set.server." + key), key + " action");
            check(definition.source() == GuiSettingSource.PLAYER2_SERVER, key + " is server-owned");
            check(definition.type() == GuiSettingType.BOOLEAN, key + " is boolean");
            check("building".equals(definition.tabWireName()), key + " targets Building");
            check(GuiSettingSections.BUILDING_POLICY.equals(definition.section()),
                    key + " uses Building Policy");
            check(definition.effect() == GuiSettingEffect.LIVE, key + " applies live to future starts");
            check(definition.minimum() == 0 && definition.maximum() == 1 && definition.step() == 1,
                    key + " has boolean bounds");
        }
    }

    /** Uses the production config path and admin route inside a disposable self-test root. */
    private static void productionAdminSnapshotAndAuthorization() {
        Path configPath = PlayerEnginePaths.userFile("server_player2.json");
        Path configRoot = configPath.getParent();
        boolean configRootExisted = Files.exists(configRoot);
        boolean configExisted = Files.exists(configPath);
        byte[] previousDisk = readBytes(configPath, "read the existing server config");
        Player2ServerRuntimeConfig previousLive = Player2ServerConfigHolder.copyCurrent();

        try {
            check(previousLive != null, "holder copyCurrent returns the live baseline");
            Player2ServerRuntimeConfig seed = ConfigHelper.copyConfig(
                    previousLive, Player2ServerRuntimeConfig.class);
            check(seed != null, "temporary config seed is an independent copy");
            seed.setFreeBuilding(false);
            seed.setIgnoreBuildReach(false);
            writeBytes(configPath, new Gson().toJson(seed).getBytes(StandardCharsets.UTF_8));
            Player2ServerConfigHolder.load();

            check(updateServerConfigForSelfTest("freeBuilding", "true")
                            == Player2ServerConfigAdminService.UpdateResult.OK,
                    "authorized Building update uses admin save/publish route");
            check(updateServerConfigForSelfTest("ignoreBuildReach", "true")
                            == Player2ServerConfigAdminService.UpdateResult.OK,
                    "authorized reach update uses admin save/publish route");

            Map<String, String> fields = new LinkedHashMap<>();
            Player2NpcConfigService.appendSnapshot(null, null, Player2NpcTab.BUILDING, fields);
            check("true".equals(fields.get("setting.server.freeBuilding"))
                            && "true".equals(fields.get("setting.server.ignoreBuildReach")),
                    "UI snapshot observes both persisted Building policies");
            check("false".equals(fields.get("settingsLoadFailed.server")),
                    "UI snapshot observes a successful server-config reload");
            Player2ServerConfigHolder.load();
            check(Player2ServerConfigHolder.copyCurrent().isFreeBuilding()
                            && Player2ServerConfigHolder.copyCurrent().isIgnoreBuildReach(),
                    "persisted reload preserves both Building policies");

            byte[] beforeUnauthorized = readBytes(configPath, "read the authorized baseline");
            GuiActionResult unauthorized = Player2NpcConfigService.applyUpdate(
                    null, null, Player2NpcTab.BUILDING,
                    "set.server.freeBuilding", "false");
            check(!unauthorized.success() && "op_required".equals(unauthorized.reasonCode()),
                    "unauthorized Building update is rejected by the UI route");
            check(Player2ServerConfigHolder.copyCurrent().isFreeBuilding()
                            && Player2ServerConfigHolder.copyCurrent().isIgnoreBuildReach()
                            && Arrays.equals(beforeUnauthorized, readBytes(configPath, "read unchanged config")),
                    "unauthorized UI update leaves holder and disk unchanged");
        } finally {
            restoreHolder(previousLive, configPath, configRoot, configRootExisted, configExisted, previousDisk);
        }
    }

    /** Invokes the real search-result route and verifies the hub/panel geometry after navigation. */
    private static void searchAndHubNavigation() {
        for (String key : BUILDING_KEYS) {
            GuiSearchEntry entry = GuiSearchCatalog.filter(
                            key.equals("freeBuilding") ? "free building" : "ignore build reach",
                            Function.identity()).stream()
                    .filter(candidate -> candidate.id().equals("settings.server." + key))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("search did not return Building result " + key));

            Player2NpcSettingsPanel panel = new Player2NpcSettingsPanel(
                    inert(Font.class), (action, value) -> { }, () -> { });
            panel.updateContext("building", new UiLayoutRect(0, 0, 320, 180));

            Player2NpcHubScreen hub = new Player2NpcHubScreen();
            hub.width = 900;
            hub.height = 300;
            setField(hub, "settingsPanel", panel);
            assertBuildingNavStartsOffscreen(hub, key);
            invoke(hub, "openSearchResult", new Class<?>[] {GuiSearchEntry.class}, entry);
            check(readField(hub, "selectedTab", Player2NpcTab.class) == Player2NpcTab.BUILDING,
                    key + " search result navigates to Building");

            invoke(hub, "applyPendingSearchTarget", new Class<?>[] {boolean.class}, true);
            check(readField(hub, "pendingSearchTarget", GuiSearchEntry.class) == null,
                    key + " search target is consumed after the destination snapshot pass");
            check(readField(hub, "settingsSubviewTabs", java.util.Set.class).contains(Player2NpcTab.BUILDING),
                    key + " opens the Building settings view");

            assertPanelReveal(panel, entry.targetId(), key);
            assertSelectedNavButtonVisible(hub, key);
        }
    }

    private static void assertBuildingNavStartsOffscreen(Player2NpcHubScreen hub, String key) {
        UiLayoutRect frame = (UiLayoutRect) invoke(hub, "frame", new Class<?>[] { }, new Object[0]);
        UiLayoutRect nav = (UiLayoutRect) invoke(hub, "navPane", new Class<?>[] {UiLayoutRect.class}, frame);
        UiLayoutRect viewport = (UiLayoutRect) invoke(hub, "navViewport", new Class<?>[] {UiLayoutRect.class}, nav);
        int index = Arrays.asList(Player2NpcTab.visibleTabs()).indexOf(Player2NpcTab.BUILDING);
        int navScroll = readField(hub, "navScroll", Integer.class);
        int y = (Integer) invoke(hub, "navButtonY", new Class<?>[] {UiLayoutRect.class, int.class}, viewport, index)
                - navScroll;
        check(navScroll == 0 && y + 20 > viewport.bottom(),
                key + " Building navigation button starts below the short-window viewport");
    }

    private static void assertPanelReveal(Player2NpcSettingsPanel panel, String targetId, String key) {
        panel.updateContext("building", new UiLayoutRect(0, 0, 320, 180));
        check(panel.revealSetting(targetId), key + " revealSetting accepts the actual search anchor");
        check(((String) readField(panel, "pendingRevealId", String.class)).isBlank(),
                key + " reveal request is applied, not left pending");

        @SuppressWarnings("unchecked")
        Map<String, Boolean> collapsed = (Map<String, Boolean>) readField(panel, "collapsedSections", Map.class);
        check(Boolean.FALSE.equals(collapsed.get("building:building_policy")),
                key + " reveal expands the exact Building Policy section");

        @SuppressWarnings("unchecked")
        Map<String, Integer> scrolls = (Map<String, Integer>) readField(panel, "tabScroll", Map.class);
        Integer scroll = scrolls.get("building");
        check(scroll != null && scroll >= 0, key + " reveal establishes the Building scroll anchor");

        UiLayoutRect viewport = (UiLayoutRect) invoke(panel, "mainViewport", new Class<?>[] { }, new Object[0]);
        boolean visible = false;
        for (Object row : (List<?>) invoke(panel, "layoutRows", new Class<?>[] { }, new Object[0])) {
            GuiSettingDefinition definition = (GuiSettingDefinition) invoke(
                    row, "definition", new Class<?>[] { }, new Object[0]);
            if (definition == null || !definition.id().equals(targetId)) {
                continue;
            }
            int y = (Integer) invoke(row, "y", new Class<?>[] { }, new Object[0]);
            int height = (Integer) invoke(row, "height", new Class<?>[] { }, new Object[0]);
            visible = y >= scroll && y + height <= scroll + viewport.height();
        }
        check(visible, key + " exact search anchor is visible after reveal scroll");
    }

    private static void assertSelectedNavButtonVisible(Player2NpcHubScreen hub, String key) {
        UiLayoutRect frame = (UiLayoutRect) invoke(hub, "frame", new Class<?>[] { }, new Object[0]);
        UiLayoutRect nav = (UiLayoutRect) invoke(hub, "navPane", new Class<?>[] {UiLayoutRect.class}, frame);
        UiLayoutRect viewport = (UiLayoutRect) invoke(hub, "navViewport", new Class<?>[] {UiLayoutRect.class}, nav);
        int index = Arrays.asList(Player2NpcTab.visibleTabs()).indexOf(Player2NpcTab.BUILDING);
        int navScroll = readField(hub, "navScroll", Integer.class);
        int maxScroll = (Integer) invoke(hub, "navScrollMax",
                new Class<?>[] {UiLayoutRect.class, int.class}, viewport, Player2NpcTab.visibleTabs().length);
        int y = (Integer) invoke(hub, "navButtonY", new Class<?>[] {UiLayoutRect.class, int.class}, viewport, index)
                - navScroll;
        check(navScroll > 0 && navScroll <= maxScroll,
                key + " search result scrolls the navigation list within its bounds");
        check(y >= viewport.y() && y + 20 <= viewport.bottom(),
                key + " selected Building navigation button remains visible");
    }

    private static void searchAndLocaleContract() {
        for (String key : BUILDING_KEYS) {
            long matchingEntries = GuiSearchCatalog.all().stream()
                    .filter(candidate -> candidate.id().equals("settings.server." + key))
                    .count();
            check(matchingEntries == 1, key + " is indexed exactly once");
            GuiSearchEntry entry = GuiSearchCatalog.find("settings.server." + key)
                    .orElseThrow(() -> new AssertionError("missing Building search row " + key));
            GuiSettingDefinition definition = GuiSettingsCatalog.find(GuiSettingSource.PLAYER2_SERVER, key)
                    .orElseThrow(() -> new AssertionError("missing Building definition " + key));
            check(entry.tabWireName().equals(definition.tabWireName()), key + " search destination");
            check(entry.view() == GuiSearchEntry.View.SETTINGS, key + " opens settings view");
            check(entry.targetId().equals(definition.id()), key + " reveal anchor");
            check(entry.titleKey().equals(definition.titleKey())
                            && entry.descriptionKey().equals(definition.descriptionKey())
                            && entry.sectionKey().equals(definition.section().translationKey()),
                    key + " search metadata is derived from the definition");
            check(entry.keywords().stream().anyMatch(keyword -> keyword.toLowerCase().contains(
                            key.equals("freeBuilding") ? "free building" : "ignore build reach")),
                    key + " search metadata carries the setting terms");
        }

        JsonObject english = loadEnglish();
        require(english, TAB_KEY);
        require(english, SECTION_KEY);
        require(english, FREE_TITLE);
        require(english, FREE_DESCRIPTION);
        require(english, REACH_TITLE);
        require(english, REACH_DESCRIPTION);
    }

    private static JsonObject loadEnglish() {
        String resource = "assets/player2npc/lang/en_us.json";
        InputStream stream = BuildingSettingsUiSelfTest.class.getClassLoader().getResourceAsStream(resource);
        if (stream == null) {
            throw new AssertionError("missing locale resource " + resource);
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (java.io.IOException error) {
            throw new AssertionError("failed reading " + resource, error);
        }
    }

    private static void require(JsonObject locale, String key) {
        check(locale.has(key) && locale.get(key).isJsonPrimitive()
                        && !locale.get(key).getAsString().isBlank(),
                "missing English key " + key);
    }

    private static <T> T inert(Class<T> type) {
        try {
            Field unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            Object unsafe = unsafeField.get(null);
            return type.cast(unsafe.getClass().getMethod("allocateInstance", Class.class)
                    .invoke(unsafe, type));
        } catch (ReflectiveOperationException | RuntimeException error) {
            throw new AssertionError("unable to allocate the UI test fixture token", error);
        }
    }

    private static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object... arguments) {
        try {
            Method method = target.getClass().getDeclaredMethod(name, parameterTypes);
            method.setAccessible(true);
            return method.invoke(target, arguments);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("failed to invoke production UI path " + name, error);
        }
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("failed to set production UI fixture field " + name, error);
        }
    }

    private static <T> T readField(Object target, String name, Class<T> type) {
        try {
            Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(target));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("failed to read production UI fixture field " + name, error);
        }
    }

    private static byte[] readBytes(Path path, String action) {
        try {
            return Files.exists(path) ? Files.readAllBytes(path) : null;
        } catch (IOException error) {
            throw new AssertionError("failed to " + action, error);
        }
    }

    private static void writeBytes(Path path, byte[] bytes) {
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, bytes);
        } catch (IOException error) {
            throw new AssertionError("failed to write the temporary server config", error);
        }
    }

    private static void restoreDisk(
            Path path,
            Path root,
            boolean rootExisted,
            boolean existed,
            byte[] previous) {
        try {
            if (existed) {
                Files.createDirectories(path.getParent());
                Files.write(path, previous);
            } else {
                Files.deleteIfExists(path);
                if (!rootExisted) {
                    Files.deleteIfExists(root);
                }
            }
        } catch (IOException error) {
            throw new AssertionError("failed to restore the server config fixture", error);
        }
    }

    private static void restoreHolder(
            Player2ServerRuntimeConfig previous,
            Path path,
            Path root,
            boolean rootExisted,
            boolean existed,
            byte[] disk) {
        try {
            if (previous == null || !Player2ServerConfigHolder.setAndSaveChecked(previous)) {
                throw new AssertionError("failed to restore the Player2 server holder");
            }
        } finally {
            restoreDisk(path, root, rootExisted, existed, disk);
        }
    }

    private static void withIsolatedPlayerEngineRoot(Runnable action) {
        Path fixtureBase;
        try {
            fixtureBase = Files.createTempDirectory("player2npc-building-settings-selftest-");
        } catch (IOException error) {
            throw new AssertionError("failed to create the isolated Building settings fixture", error);
        }
        String enabledProperty = "playerengine.selftest.paths";
        String rootProperty = "playerengine.selftest.root";
        String previousEnabled = System.getProperty(enabledProperty);
        String previousRoot = System.getProperty(rootProperty);
        System.setProperty(enabledProperty, "true");
        System.setProperty(rootProperty, fixtureBase.resolve("playerengine").toString());
        try {
            action.run();
        } finally {
            restoreProperty(rootProperty, previousRoot);
            restoreProperty(enabledProperty, previousEnabled);
            deleteTree(fixtureBase);
        }
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException error) {
            throw new AssertionError("failed to remove the isolated Building settings fixture", error);
        }
    }

    private static Player2ServerConfigAdminService.UpdateResult updateServerConfigForSelfTest(
            String key,
            String value
    ) {
        try {
            Method method = Player2ServerConfigAdminService.class.getDeclaredMethod(
                    "updateForSelfTest", String.class, String.class);
            method.setAccessible(true);
            return (Player2ServerConfigAdminService.UpdateResult) method.invoke(null, key, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("failed to invoke the headless server-config admin route", error);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Building settings UI self-test failed: " + message);
        }
    }
}
