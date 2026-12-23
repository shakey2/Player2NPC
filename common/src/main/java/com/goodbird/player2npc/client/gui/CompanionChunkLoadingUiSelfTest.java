package com.goodbird.player2npc.client.gui;

import com.goodbird.player2npc.companion.CharacterStorageOperations;
import com.goodbird.player2npc.companion.CompanionExperienceService;
import com.goodbird.player2npc.companion.gui.CompanionExperienceSnapshotProjection;
import com.goodbird.player2npc.companion.gui.GuiProtocol;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingDefinition;
import com.goodbird.player2npc.companion.gui.settings.GuiSettingsCatalog;
import com.goodbird.player2npc.network.GuiSnapshotPacket;
import com.goodbird.player2npc.network.GuiSnapshotRequestPacket;
import com.player2.playerengine.chunkloading.ChunkLoadingPolicy;
import com.player2.playerengine.chunkloading.CompanionChunkSettings;
import com.player2.playerengine.chunkloading.CompanionChunkSettingsStore;
import com.player2.playerengine.player2api.Player2NpcPersistencePaths;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Chunk loading in the hub without a game: the row locks, the companion screen's request and answer, the real
 * settings store in a temporary folder, the two packets and the screen's state.
 */
public final class CompanionChunkLoadingUiSelfTest {
    private static final UUID OWNER = UUID.fromString("66666666-6666-6666-6666-666666666666");
    private static final Set<String> SERVER_ROWS = Set.of(
            "server.serverOverridesChunkLoading",
            "server.serverChunkLoadingEnabled",
            "server.serverChunkLoadingMaxRange");

    private CompanionChunkLoadingUiSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        rowLocks();
        requestsAndLocks();
        viewStates();
        storeAndPackets();
        sliderReleaseOutside();
        System.out.println("CompanionChunkLoadingUiSelfTest: all checks passed");
    }

    /** Real hub dispatch and slider commit; only the client and sound sink are unconstructed stand-ins. */
    private static void sliderReleaseOutside() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        java.lang.reflect.Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        java.lang.reflect.Field instance = net.minecraft.client.Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previous = instance.get(null);
        try {
            net.minecraft.client.Minecraft client = (net.minecraft.client.Minecraft)
                    unsafe.allocateInstance(net.minecraft.client.Minecraft.class);
            java.lang.reflect.Field sound = net.minecraft.client.Minecraft.class.getDeclaredField("soundManager");
            sound.setAccessible(true);
            SilentSounds silentSounds = (SilentSounds) unsafe.allocateInstance(SilentSounds.class);
            sound.set(client, silentSounds);
            instance.set(null, client);

            List<Integer> commits = new ArrayList<>();
            Player2NpcSliderWidget slider = new Player2NpcSliderWidget(10, 10, 100, 18,
                    5, 32, 1, 12, net.minecraft.network.chat.Component.empty(),
                    value -> net.minecraft.network.chat.Component.empty(), commits::add);
            Player2NpcHubScreen hub = (Player2NpcHubScreen) unsafe.allocateInstance(Player2NpcHubScreen.class);
            java.lang.reflect.Field tab = Player2NpcHubScreen.class.getDeclaredField("selectedTab");
            tab.setAccessible(true);
            tab.set(hub, Player2NpcTab.COMPANIONS);
            java.lang.reflect.Field extension = Player2NpcHubScreen.class.getDeclaredField("extension");
            extension.setAccessible(true);
            extension.set(hub, new HubExtension() { });
            java.lang.reflect.Field chunkSlider = Player2NpcHubScreen.class.getDeclaredField("chunkRangeSlider");
            chunkSlider.setAccessible(true);
            chunkSlider.set(hub, slider);
            java.lang.reflect.Field focused = net.minecraft.client.gui.components.events.AbstractContainerEventHandler.class
                    .getDeclaredField("focused");
            focused.setAccessible(true);
            focused.set(hub, slider);
            java.lang.reflect.Field children = net.minecraft.client.gui.screens.Screen.class.getDeclaredField("children");
            children.setAccessible(true);
            children.set(hub, new ArrayList<>(List.of(slider)));

            net.minecraft.client.gui.components.events.AbstractContainerEventHandler vanilla =
                    new net.minecraft.client.gui.components.events.AbstractContainerEventHandler() {
                        @Override public List<? extends net.minecraft.client.gui.components.events.GuiEventListener>
                                children() { return List.of(slider); }
                    };
            focused.set(vanilla, slider);
            vanilla.setDragging(true);
            vanilla.mouseDragged(100, 15, 0, 10, 0);
            vanilla.mouseReleased(500, 500, 0);
            check(commits.isEmpty(), "1.20.1 hovered-child dispatch loses the outside release");

            for (int drag = 0; drag < 2; drag++) {
                hub.setDragging(true);
                // Drag to a changed value, then release well outside the widget (and its viewport).
                hub.mouseDragged(drag == 0 ? 100 : 40, 15, 0, 10, 0);
                check(commits.size() == drag, "a drag doesn't commit before release");
                int expected = slider.currentValue();
                check(hub.mouseReleased(500, 500, 0), "focused slider handles an outside release");
                check(!hub.isDragging(), "release clears the container drag");
                check(commits.size() == drag + 1 && commits.get(drag) == expected,
                        "one saved changed value per drag");
                hub.mouseReleased(500, 500, 0);
                slider.mouseReleased(500, 500, 0);
                check(commits.size() == drag + 1, "duplicate releases don't save twice");
            }

            // Settings sliders are ordinary screen children, not the companion range field.
            chunkSlider.set(hub, null);
            tab.set(hub, Player2NpcTab.BEHAVIOR);
            java.lang.reflect.Field subviews = Player2NpcHubScreen.class.getDeclaredField("settingsSubviewTabs");
            subviews.setAccessible(true);
            subviews.set(hub, java.util.EnumSet.of(Player2NpcTab.BEHAVIOR));
            commits.clear();
            slider.setCurrentValue(12);
            hub.setFocused(null);
            for (boolean outside : new boolean[] {true, false}) {
                int before = commits.size();
                check(hub.mouseClicked(50, 15, 0), "settings slider click is dispatched by the hub");
                check(hub.getFocused() == slider && hub.isDragging(),
                        "normal settings click focuses the slider and begins the screen drag");
                hub.mouseDragged(outside ? 100 : 40, 15, 0, 10, 0);
                check(commits.size() == before, "settings drag doesn't save before release");
                int expected = slider.currentValue();
                double releaseX = outside ? 500 : 40;
                double releaseY = outside ? 500 : 15;
                check(hub.mouseReleased(releaseX, releaseY, 0), "settings slider handles release");
                check(!hub.isDragging(), "settings release clears screen dragging");
                check(commits.size() == before + 1 && commits.get(before) == expected,
                        "settings slider commits exactly once for inside and outside release");
                hub.mouseReleased(releaseX, releaseY, 0);
                check(commits.size() == before + 1, "repeat settings release doesn't commit again");
            }

            // Extensions must finish even an unchanged drag, after the slider's own release.
            for (Player2NpcTab releaseTab : List.of(Player2NpcTab.COMPANIONS, Player2NpcTab.BEHAVIOR,
                    Player2NpcTab.SEARCH, Player2NpcTab.TELEMETRY)) {
                for (boolean outside : new boolean[] {false, true}) {
                    for (boolean changed : new boolean[] {false, true}) {
                        List<String> events = new ArrayList<>();
                        List<Integer> saved = new ArrayList<>();
                        // AbstractSliderButton.onRelease plays this sound before commitIfChanged.
                        silentSounds.onPlay = () -> events.add("slider");
                        Player2NpcSliderWidget extensionSlider = new Player2NpcSliderWidget(10, 10, 100, 18,
                                5, 32, 1, 12, net.minecraft.network.chat.Component.empty(),
                                value -> net.minecraft.network.chat.Component.empty(), value -> {
                                    saved.add(value);
                                    events.add("save");
                                });
                        extension.set(hub, new HubExtension() {
                            @Override public void afterMouseRelease(int button) {
                                check(button == 0 && events.equals(changed ? List.of("slider", "save") : List.of("slider")),
                                        "extension runs once after the slider's release");
                                check(saved.size() == (changed ? 1 : 0),
                                        "slider saves before the extension callback");
                                events.add("extension");
                            }
                        });
                        tab.set(hub, releaseTab);
                        children.set(hub, new ArrayList<>(List.of(extensionSlider)));
                        hub.setFocused(extensionSlider);
                        hub.setDragging(true);
                        if (changed) {
                            hub.mouseDragged(100, 15, 0, 10, 0);
                        }
                        check(saved.isEmpty(), "extension slider saves only on release");
                        double x = outside ? 500 : 40;
                        double y = outside ? 500 : 15;
                        check(hub.mouseReleased(x, y, 0), "extension slider handles release");
                        boolean callbackExpected = releaseTab == Player2NpcTab.COMPANIONS;
                        List<String> expectedEvents = new ArrayList<>(List.of("slider"));
                        if (changed) expectedEvents.add("save");
                        if (callbackExpected) expectedEvents.add("extension");
                        check(events.equals(expectedEvents),
                                "release callback scope/order: " + releaseTab + " outside=" + outside
                                        + " changed=" + changed);
                        check(saved.size() == (changed ? 1 : 0), "changed release saves once; unchanged saves none");
                        check(!hub.isDragging(), "extension slider clears dragging");
                    }
                }
            }
        } finally {
            instance.set(null, previous);
        }
    }

    private static final class SilentSounds extends net.minecraft.client.sounds.SoundManager {
        private Runnable onPlay;
        private SilentSounds() { super(null); }
        @Override public void play(net.minecraft.client.resources.sounds.SoundInstance sound) {
            if (onPlay != null) onPlay.run();
        }
    }

    private static void rowLocks() {
        for (boolean dedicated : new boolean[] {false, true}) {
            for (boolean override : new boolean[] {false, true}) {
                Map<String, String> values = rowValues(dedicated, override, 12);
                String state = "dedicated=" + dedicated + " override=" + override + " ";
                for (GuiSettingDefinition definition : GuiSettingsCatalog.all()) {
                    String expected = null;
                    if ("pe.chunkLoadingEnabled".equals(definition.id()) && dedicated && override) {
                        expected = ChunkLoadingRowLocks.SERVER_DECIDES;
                    } else if ("pe.chunkLoadingGlobalOverride".equals(definition.id()) && dedicated) {
                        expected = ChunkLoadingRowLocks.SINGLEPLAYER_ONLY;
                    } else if (SERVER_ROWS.contains(definition.id()) && !dedicated) {
                        expected = ChunkLoadingRowLocks.SERVERS_ONLY;
                    }
                    String actual = ChunkLoadingRowLocks.lockKey(definition, values).orElse(null);
                    check(java.util.Objects.equals(expected, actual), state + "lock of " + definition.id());
                    boolean limited = "pe.chunkLoadingRange".equals(definition.id()) && dedicated && override;
                    check(ChunkLoadingRowLocks.serverLimit(definition, values).isPresent() == limited,
                            state + "limit note of " + definition.id());
                }
                check(ChunkLoadingRowLocks.shownValue(row("pe.chunkLoadingEnabled"), values)
                                .equals(dedicated && override ? "false" : "true"),
                        state + "an overruled global switch shows the server switch");
            }
        }
        check(ChunkLoadingRowLocks.serverLimit(row("pe.chunkLoadingRange"), rowValues(true, true, 12))
                .orElse(0) == 12, "limit value");
        check(ChunkLoadingRowLocks.serverLimit(row("pe.chunkLoadingRange"), rowValues(true, true, 32))
                .isEmpty(), "no note when the limit is the slider's maximum");
        for (GuiSettingDefinition definition : GuiSettingsCatalog.all()) {
            check(ChunkLoadingRowLocks.lockKey(definition, Map.of()).isEmpty(),
                    "no lock before a snapshot: " + definition.id());
        }
    }

    private static Map<String, String> rowValues(boolean dedicated, boolean override, int limit) {
        return Map.of(
                ChunkLoadingRowLocks.DEDICATED_SERVER_FIELD, String.valueOf(dedicated),
                "setting.pe.chunkLoadingEnabled", "true",
                "setting.server.serverOverridesChunkLoading", String.valueOf(override),
                "setting.server.serverChunkLoadingEnabled", "false",
                "setting.server.serverChunkLoadingMaxRange", String.valueOf(limit));
    }

    private static GuiSettingDefinition row(String id) {
        return GuiSettingsCatalog.find(id).orElseThrow(() -> new AssertionError("missing row " + id));
    }

    private static Function<CompanionChunkSettings, ChunkLoadingPolicy.Effective> policy(
            boolean dedicated, ChunkLoadingPolicy.Global global, ChunkLoadingPolicy.Server server) {
        return own -> ChunkLoadingPolicy.resolve(dedicated, global, server, own);
    }

    /** Stores in memory and counts the writes. */
    private static final class MemoryStore implements CompanionChunkLoadingGui.Store {
        private final Map<String, CompanionChunkSettings> values = new LinkedHashMap<>();
        private int writes;
        private CompanionChunkSettingsStore.UpdateResult result = CompanionChunkSettingsStore.UpdateResult.OK;

        @Override
        public CompanionChunkSettings read(String characterId) {
            return values.getOrDefault(characterId, CompanionChunkSettings.UNSET);
        }

        @Override
        public CompanionChunkSettingsStore.UpdateResult write(String characterId, CompanionChunkSettings settings) {
            writes++;
            if (result == CompanionChunkSettingsStore.UpdateResult.OK) {
                values.put(characterId, settings);
            }
            return result;
        }
    }

    private static void requestsAndLocks() {
        String text = CompanionChunkLoadingGui.requestText("alpha", CompanionChunkLoadingGui.Field.RANGE, "20");
        check("alpha\nrange\n20".equals(text), "request text");
        CompanionChunkLoadingGui.Request request = CompanionChunkLoadingGui.parse(text).orElseThrow();
        check("alpha".equals(request.characterId()) && request.field() == CompanionChunkLoadingGui.Field.RANGE
                && "20".equals(request.value()), "parsed request");
        check("alpha".equals(CompanionChunkLoadingGui.requestedCharacter(text)), "requested character");
        for (String bad : new String[] {null, "", "alpha", "alpha\nrange", "alpha\nrange\n20\nmore",
                "../outside\nrange\n20", "alpha\nspeed\n20"}) {
            check(CompanionChunkLoadingGui.parse(bad).isEmpty(), "rejected request: " + bad);
            check(CompanionChunkLoadingGui.requestedCharacter(bad).isEmpty(), "no character: " + bad);
        }

        ChunkLoadingPolicy.Global global = new ChunkLoadingPolicy.Global(null, 12, false);
        ChunkLoadingPolicy.Server server = new ChunkLoadingPolicy.Server(true, true, 16);
        var open = policy(true, global, server);
        MemoryStore store = new MemoryStore();
        check("ok".equals(change("alpha", "range", "16", open, store))
                && Integer.valueOf(16).equals(store.read("alpha").range())
                && store.read("alpha").enabled() == null, "range up to the limit; the switch stays unset");
        check("ok".equals(change("alpha", "enabled", "false", open, store))
                && Boolean.FALSE.equals(store.read("alpha").enabled())
                && Integer.valueOf(16).equals(store.read("alpha").range()), "switch keeps the range");
        int writes = store.writes;
        for (String[] bad : new String[][] {{"range", "17"}, {"range", "4"}, {"range", "x"}, {"range", ""},
                {"enabled", "yes"}}) {
            check("invalid_value".equals(change("alpha", bad[0], bad[1], open, store)),
                    "invalid " + bad[0] + " " + bad[1]);
        }
        check(store.writes == writes, "an invalid value writes nothing");
        check("ok".equals(change("alpha", "reset", "", open, store)) && store.read("alpha").isUnset(),
                "reset unsets both");

        var serverOff = policy(true, global, new ChunkLoadingPolicy.Server(true, false, 16));
        var overridden = policy(false, new ChunkLoadingPolicy.Global(true, 12, true), server);
        writes = store.writes;
        for (var locked : List.of(serverOff, overridden)) {
            for (String[] field : new String[][] {{"enabled", "true"}, {"range", "8"}, {"reset", ""}}) {
                check("chunk_loading_locked".equals(change("alpha", field[0], field[1], locked, store)),
                        "locked " + field[0]);
            }
        }
        check(store.writes == writes, "a locked companion is never written");

        store.result = CompanionChunkSettingsStore.UpdateResult.SAVE_FAILED;
        check("save_failed".equals(change("alpha", "range", "8", open, store)), "save failure");
    }

    private static String change(String characterId, String field, String value,
            Function<CompanionChunkSettings, ChunkLoadingPolicy.Effective> policy,
            CompanionChunkLoadingGui.Store store) {
        return CompanionChunkLoadingGui.change(characterId + "\n" + field + "\n" + value, policy, store);
    }

    private static void viewStates() {
        CompanionChunkView view = new CompanionChunkView();
        check(view.locked() && view.answer() == null
                && view.explanation() == CompanionChunkView.Explanation.NONE, "nothing before a selection");
        String follows = "a\nNONE|||true|12|32";
        check(!view.accept(follows, false) && view.answer() == null, "no selection takes no answer");

        view.select("a");
        check(view.locked(), "locked until the server answers");
        check(!view.accept(null, false), "a snapshot without the field changes nothing");
        check(!view.accept("b\nNONE|||true|12|32", false) && view.answer() == null,
                "another companion's answer is ignored");
        check(!view.accept("a\nNONE|||true", false), "a malformed answer is ignored");
        check(view.accept(follows, false) && !view.locked()
                && view.explanation() == CompanionChunkView.Explanation.FOLLOWS_GLOBAL, "first answer");
        check(!view.accept(null, true) && view.answer().range() == 12, "no field keeps the answer");

        view.sentRange(20);
        check(view.answer().range() == 20 && view.explanation() == CompanionChunkView.Explanation.OWN,
                "a sent change shows at once");
        check(!view.accept(follows, false) && view.answer().range() == 20,
                "a late refresh doesn't move a control with an unanswered change");
        view.sentEnabled(false);
        check(!view.accept("a\nNONE||20|true|20|32", true) && !view.answer().enabled(),
                "the first of two answers doesn't move the control back");
        check(!view.accept("a\nNONE|false|20|false|20|32", true)
                        && !view.answer().enabled() && view.answer().range() == 20,
                "the last answer matches what is shown");
        check(view.accept(follows, false) && view.answer().range() == 12, "later refreshes apply again");

        view.sentReset();
        for (int tick = 1; tick < CompanionChunkView.CHANGE_WAIT_TICKS; tick++) {
            view.tick();
        }
        String changed = "a\nNONE||8|true|8|32";
        check(!view.accept(changed, false), "still held one tick before the limit");
        view.tick();
        check(view.accept(changed, false), "an unanswered change stops holding after the wait");

        view.setDragging(true);
        check(!view.accept(follows, false) && view.answer().range() == 8, "a dragged slider is not moved");
        view.setDragging(false);
        check(view.accept(follows, false), "after the drag the refresh applies");

        check(view.accept("a\nSERVER_OFF||20|false|16|16", false) && view.locked()
                && view.explanation() == CompanionChunkView.Explanation.LOCKED_SERVER, "server off");
        check(view.accept("a\nGLOBAL_OVERRIDE|true||true|12|32", false) && view.locked()
                && view.explanation() == CompanionChunkView.Explanation.LOCKED_GLOBAL, "global override");
        check(view.accept("a\nNONE||24|true|16|16", false) && !view.locked()
                && view.explanation() == CompanionChunkView.Explanation.ABOVE_LIMIT, "above the limit");

        view.select("b");
        check(view.answer() == null && view.locked(), "another companion empties the view");
        check(!view.accept(follows, true) && view.answer() == null, "A's answer never shows on B");
        view.select("a");
        view.clear();
        check(view.answer() == null && view.characterId().isEmpty(), "closing empties the view");
    }

    private static void storeAndPackets() throws Exception {
        Path world = Files.createTempDirectory("chunk-loading-ui");
        try {
            CompanionChunkLoadingGui.Store store = realStore(world);
            ChunkLoadingPolicy.Global global = new ChunkLoadingPolicy.Global(null, 12, false);
            var policy = policy(false, global, new ChunkLoadingPolicy.Server(true, false, 12));
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < 45; i++) {
                ids.add("companion-" + i);
                check("ok".equals(change(ids.get(i), "range", String.valueOf(5 + i % 20), policy, store)),
                        "stored " + i);
            }
            String last = ids.get(44);

            CompanionChunkView view = open(last);
            check(view.accept(roundTrip(store, policy, last, null), false), "answer for the 45th companion");
            check("ok".equals(change(last, "range", "27", policy, store))
                    && "ok".equals(change(last, "enabled", "false", policy, store)), "change the last one");
            view.sentRange(27);
            view.sentEnabled(false);
            view.accept(roundTrip(store, policy, last, "ok"), true);
            view.accept(roundTrip(store, policy, last, "ok"), true);
            CompanionChunkView.Answer before = view.answer();
            view.clear();

            CompanionChunkView reopened = open(last);
            check(reopened.locked(), "locked on reopening until the answer");
            check(reopened.accept(roundTrip(store, policy, last, null), false), "answer after reopening");
            check(before.equals(reopened.answer()), "the same own and effective values come back");
            check(Integer.valueOf(27).equals(reopened.answer().ownRange())
                    && Boolean.FALSE.equals(reopened.answer().ownEnabled())
                    && reopened.answer().range() == 27 && !reopened.answer().enabled(), "stored values");
            check(Integer.valueOf(5).equals(store.read(ids.get(0)).range()), "other companions are untouched");

            requestPacket();
        } finally {
            try (Stream<Path> paths = Files.walk(world)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }

    private static CompanionChunkView open(String characterId) {
        CompanionChunkView view = new CompanionChunkView();
        view.select(characterId);
        return view;
    }

    /**
     * The engine's store on a world folder. Its save for a folder instead of a running server is package
     * private, so it is called reflectively.
     */
    private static CompanionChunkLoadingGui.Store realStore(Path world) throws NoSuchMethodException {
        Method update = CompanionChunkSettingsStore.class.getDeclaredMethod(
                "update", Path.class, UUID.class, String.class, CompanionChunkSettings.class, Consumer.class);
        update.setAccessible(true);
        return new CompanionChunkLoadingGui.Store() {
            @Override
            public CompanionChunkSettings read(String characterId) {
                return CompanionChunkSettingsStore.read(
                        Player2NpcPersistencePaths.chunkLoadingFile(world, OWNER, characterId));
            }

            @Override
            public CompanionChunkSettingsStore.UpdateResult write(
                    String characterId, CompanionChunkSettings settings) {
                Consumer<CompanionChunkSettings> publish = saved -> { };
                try {
                    return (CompanionChunkSettingsStore.UpdateResult) update.invoke(
                            null, world, OWNER, characterId, settings, publish);
                } catch (IllegalAccessException | InvocationTargetException failure) {
                    throw new AssertionError("store update failed", failure);
                }
            }
        };
    }

    /**
     * The fullest companions snapshot with a chunk loading answer, sent through the snapshot packet. 40 stored and
     * 20 active companions, the companion open; {@code actionResult} is null for a refresh.
     */
    private static String roundTrip(
            CompanionChunkLoadingGui.Store store,
            Function<CompanionChunkSettings, ChunkLoadingPolicy.Effective> policy,
            String characterId,
            String actionResult) {
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put(CompanionChunkLoadingGui.SNAPSHOT_FIELD,
                CompanionChunkLoadingGui.answer(characterId, policy, store).orElseThrow());
        if (actionResult != null) {
            fields.put("actionResult", actionResult);
        }
        // What the companions tab and the config service put in before the experience rows.
        for (int i = 0; i < 469; i++) {
            fields.put("required." + i, "x");
        }
        List<CharacterStorageOperations.StoredCharacterRow> stored = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            stored.add(new CharacterStorageOperations.StoredCharacterRow("companion-" + i, "Name", "n", 1L, true));
        }
        CompanionExperienceSnapshotProjection.append(OWNER, stored, null, fields,
                id -> new CompanionExperienceService.ExperienceView("ready", 123, 4));
        check(fields.size() <= GuiProtocol.MAX_FIELDS, "at most " + GuiProtocol.MAX_FIELDS + " fields");

        FriendlyByteBuf buffer = GuiSnapshotPacket.create(new Player2NpcGuiSnapshot(Player2NpcTab.COMPANIONS, fields));
        Map<String, String> received = new GuiSnapshotPacket(buffer).fields();
        check(received.equals(fields), "nothing is cut off");
        check(received.containsKey("experienceCount"), "experience count present");
        return received.get(CompanionChunkLoadingGui.SNAPSHOT_FIELD);
    }

    private static void requestPacket() {
        FriendlyByteBuf with = GuiSnapshotRequestPacket.create(
                RegistryAccess.EMPTY, Player2NpcTab.COMPANIONS, "companion-44");
        GuiSnapshotRequestPacket decoded = new GuiSnapshotRequestPacket(with);
        check(decoded.tab() == Player2NpcTab.COMPANIONS && "companion-44".equals(decoded.characterId())
                && with.readableBytes() == 0, "request with a character id");
        FriendlyByteBuf without = GuiSnapshotRequestPacket.create(RegistryAccess.EMPTY, Player2NpcTab.BEHAVIOR);
        decoded = new GuiSnapshotRequestPacket(without);
        check(decoded.tab() == Player2NpcTab.BEHAVIOR && decoded.characterId().isEmpty()
                && without.readableBytes() == 0, "request without a character id");
        check(GuiProtocol.GUI_PROTOCOL_VERSION == 5, "protocol version unchanged");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Companion chunk loading UI self-test failed: " + message);
        }
    }
}
