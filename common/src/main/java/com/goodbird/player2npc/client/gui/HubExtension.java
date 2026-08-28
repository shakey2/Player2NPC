package com.goodbird.player2npc.client.gui;

import com.player2.playerengine.player2api.Character;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.Map;

/**
 * Optional additions to {@link Player2NpcHubScreen}: extra nav items with their own content routes, overlay controls,
 * and an extra companion-card action. The hub creates one extension per screen through the installed {@link Factory};
 * the default adds nothing, and every method below is then a no-op, so the hub behaves as if this interface did not
 * exist.
 */
interface HubExtension {
    HubExtension NONE = new HubExtension() {
    };

    /** Creates the extension of one hub screen. */
    @FunctionalInterface
    interface Factory {
        HubExtension create(Player2NpcHubScreen hub);
    }

    // ------------------------------------------------------------------ screen lifecycle

    /** {@code init()}, which also runs on resize. */
    default void onInit() {
    }

    /** {@code removed()}: the screen closes or another screen replaces it. */
    default void onRemoved() {
    }

    default void tick() {
    }

    // ------------------------------------------------------------------ navigation and routes

    /** Nav items added after the ordinary tabs (counted in the nav scroll range). */
    default int extraNavItemCount() {
        return 0;
    }

    /** Adds the extra nav items; the first one sits at {@code firstY}, each further one {@code step} lower. */
    default void addNavItems(int x, int firstY, int width, int height, int step, UiLayoutRect clip) {
    }

    /** True while one of the extension's own content routes replaces the selected tab's content. */
    default boolean routeActive() {
        return false;
    }

    /** The user picked an ordinary tab: leave the extension's route. */
    default void leaveRoute() {
    }

    /** Widget rebuild started: forget widget references from the previous build. */
    default void clearWidgetReferences() {
    }

    /** Adds controls shown on every route and tab (the hub frame is given). */
    default void addOverlayWidgets(UiLayoutRect frame) {
    }

    /** Adds the widgets of the active extension route; returns false when no extension route is active. */
    default boolean addRouteWidgets() {
        return false;
    }

    /** Building the extension route's widgets failed: return to the ordinary route. */
    default void failClosedConstruction() {
    }

    /** After a rebuild that restored no other focus. */
    default void restoreFocus() {
    }

    /** Renders the active extension route's content; returns false when no extension route is active. */
    default boolean renderRouteContent(GuiGraphics graphics) {
        return false;
    }

    /** Renders on top of the hub after its widgets (the hub frame is given). */
    default void renderOverlay(GuiGraphics graphics, UiLayoutRect frame) {
    }

    // ------------------------------------------------------------------ snapshots and results

    /** True while an extension control is being dragged or edited, so a snapshot must not rebuild the widgets. */
    default boolean holdsInteraction() {
        return false;
    }

    /**
     * A companions snapshot arrived. Returns true when the extension consumed its {@code actionResult}, so the hub
     * does not show it as ordinary feedback.
     */
    default boolean onCompanionSnapshot(Map<String, String> fields) {
        return false;
    }

    /** Message for a result token the hub does not know, or null for the hub's generic failure text. */
    default Component resultMessage(String token) {
        return null;
    }

    /** True when a result token the hub does not know means success. */
    default boolean resultPositive(String token) {
        return false;
    }

    // ------------------------------------------------------------------ companion cards

    /** True when companion cards reserve their extra action slot. */
    default boolean cardExtraActionEnabled() {
        return false;
    }

    /** Adds the extra action of one companion card in its reserved slot. */
    default void addCardExtraAction(UiLayoutRect clip, UiLayoutRect bounds, Character character) {
    }

    // ------------------------------------------------------------------ input

    /** True when the extension handles this key itself, before the hub's widgets see it. */
    default boolean interceptsKey(int keyCode) {
        return false;
    }

    default boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return false;
    }

    /** After a key or click reached the hub's widgets (and did not rebuild them). */
    default void afterWidgetInput() {
    }

    /** Before the hub handles a mouse click (never consumes it). */
    default void beforeMouseClick(double mouseX, double mouseY, int button) {
    }

    /** After the hub's widgets saw a mouse release. */
    default void afterMouseRelease(int button) {
    }

    /** Scrolls the extension route's content; returns true when it consumed the scroll. */
    default boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        return false;
    }
}
