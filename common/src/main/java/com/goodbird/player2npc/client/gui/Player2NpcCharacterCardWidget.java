package com.goodbird.player2npc.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.goodbird.player2npc.client.util.SkinManager;
import com.player2.playerengine.player2api.Character;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

public class Player2NpcCharacterCardWidget extends AbstractWidget {
    private static final ResourceLocation HEART_CONTAINER_SPRITE = ResourceLocation.withDefaultNamespace("hud/heart/container");
    private static final ResourceLocation HEART_FULL_SPRITE = ResourceLocation.withDefaultNamespace("hud/heart/full");
    private static final ResourceLocation HEART_HALF_SPRITE = ResourceLocation.withDefaultNamespace("hud/heart/half");
    private static final ResourceLocation FOOD_EMPTY_SPRITE = ResourceLocation.withDefaultNamespace("hud/food_empty");
    private static final ResourceLocation FOOD_FULL_SPRITE = ResourceLocation.withDefaultNamespace("hud/food_full");
    private static final ResourceLocation FOOD_HALF_SPRITE = ResourceLocation.withDefaultNamespace("hud/food_half");

    private final Character character;
    private final boolean connected;
    private final boolean extraActionEnabled;
    private final Player2NpcHubScreen.CompanionVitals vitals;
    private final Component defaultStateStatus;
    private final Component actionResult;
    private UiLayoutRect clip;
    private boolean autonomyRow;
    private boolean autonomySwitchEnabled;
    private int visibleWidth;

    public Player2NpcCharacterCardWidget(int x, int y, int width, int height, Character character, boolean connected,
                                         Player2NpcHubScreen.CompanionVitals vitals) {
        this(x, y, width, height, character, connected, vitals, Component.empty(), Component.empty(), false);
    }

    public Player2NpcCharacterCardWidget(
            int x,
            int y,
            int width,
            int height,
            Character character,
            boolean connected,
            Player2NpcHubScreen.CompanionVitals vitals,
            Component defaultStateStatus,
            Component actionResult) {
        this(x, y, width, height, character, connected, vitals, defaultStateStatus, actionResult, false);
    }

    public Player2NpcCharacterCardWidget(
            int x,
            int y,
            int width,
            int height,
            Character character,
            boolean connected,
            Player2NpcHubScreen.CompanionVitals vitals,
            Component defaultStateStatus,
            Component actionResult,
            boolean extraActionEnabled) {
        super(x, y, width, height, Component.nullToEmpty(character.shortName()));
        this.character = character;
        this.connected = connected;
        this.extraActionEnabled = extraActionEnabled;
        this.vitals = vitals;
        this.defaultStateStatus = defaultStateStatus == null ? Component.empty() : defaultStateStatus;
        this.actionResult = actionResult == null ? Component.empty() : actionResult;
        this.active = false;
    }

    public Player2NpcCharacterCardWidget withClip(UiLayoutRect clip) {
        this.clip = clip;
        return this;
    }

    /** Draws the autonomy label; the switch beside it is its own widget. */
    public Player2NpcCharacterCardWidget withAutonomyRow(int visibleWidth, boolean switchEnabled) {
        this.autonomyRow = true;
        this.visibleWidth = visibleWidth;
        this.autonomySwitchEnabled = switchEnabled;
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        if (clip != null) {
            graphics.enableScissor(clip.x(), clip.y(), clip.right(), clip.bottom());
        }
        UiRenderCompat.fillPanel(graphics, getX(), getY(), getWidth(), getHeight(), 0xAA22313D);
        CompanionCardActionLayout.Layout layout = CompanionCardActionLayout.compute(
                getX(), getY(), getWidth(), autonomyRow ? visibleWidth : getWidth(), extraActionEnabled);
        ResourceLocation skinId = SkinManager.getSkinIdentifier(character.skinURL());
        SkinManager.renderSkinHead(graphics, layout.headBounds().x(), layout.headBounds().y(),
                layout.headBounds().width(), skinId);
        Minecraft client = Minecraft.getInstance();
        UiLayoutRect text = layout.textBounds();
        drawClamped(graphics, client.font, Component.nullToEmpty(character.shortName()),
                text.x(), text.y(), text.width(), Player2NpcUiTheme.TEXT);
        drawClamped(graphics, client.font, Component.nullToEmpty(character.name()),
                text.x(), text.y() + 12, text.width(), Player2NpcUiTheme.TEXT_MUTED);
        drawClamped(graphics, client.font, Player2NpcHubScreen.companionStatus(connected),
                text.x(), text.y() + 24, text.width(),
                connected ? Player2NpcUiTheme.GOOD : Player2NpcUiTheme.BAD);
        if (!defaultStateStatus.getString().isBlank()) {
            drawClamped(graphics, client.font, defaultStateStatus,
                    text.x(), text.y() + 36, text.width(), Player2NpcUiTheme.ACCENT);
        }
        if (!actionResult.getString().isBlank() && layout.resultBounds().width() > 0) {
            drawClamped(graphics, client.font, actionResult,
                    layout.resultBounds().x(), layout.resultBounds().y(), layout.resultBounds().width(),
                    Player2NpcUiTheme.WARN);
        }
        if (autonomyRow) {
            drawClamped(graphics, client.font, Component.translatable("screen.player2npc.ui.autonomy.label"),
                    layout.autonomyLabelBounds().x(), layout.autonomyLabelBounds().y(),
                    layout.autonomyLabelBounds().width(),
                    autonomySwitchEnabled ? Player2NpcUiTheme.TEXT : Player2NpcUiTheme.TEXT_DIM);
        }
        if (connected) {
            renderVitals(graphics, layout.vitalsBounds().right(), layout.vitalsBounds().bottom(), vitals);
        }
        if (clip != null) {
            graphics.disableScissor();
        }
    }

    static void renderVitals(GuiGraphics graphics, int right, int bottom, Player2NpcHubScreen.CompanionVitals vitals) {
        if (vitals == null || vitals.maxHealth() <= 0) {
            return;
        }
        int hearts = Math.max(1, Math.min(10, (vitals.maxHealth() + 1) / 2));
        int heartStartX = right - (hearts * 8 + 1);
        int health = Math.max(0, Math.min(vitals.health(), vitals.maxHealth()));
        int food = Math.max(0, Math.min(vitals.foodLevel(), 20));
        RenderSystem.enableBlend();
        for (int i = 0; i < hearts; i++) {
            int x = heartStartX + i * 8;
            int y = bottom - 20;
            graphics.blitSprite(HEART_CONTAINER_SPRITE, x, y, 9, 9);
            if (i * 2 + 1 < health) {
                graphics.blitSprite(HEART_FULL_SPRITE, x, y, 9, 9);
            } else if (i * 2 + 1 == health) {
                graphics.blitSprite(HEART_HALF_SPRITE, x, y, 9, 9);
            }
        }
        for (int i = 0; i < 10; i++) {
            int x = right - i * 8 - 9;
            int y = bottom - 10;
            graphics.blitSprite(FOOD_EMPTY_SPRITE, x, y, 9, 9);
            if (i * 2 + 1 < food) {
                graphics.blitSprite(FOOD_FULL_SPRITE, x, y, 9, 9);
            } else if (i * 2 + 1 == food) {
                graphics.blitSprite(FOOD_HALF_SPRITE, x, y, 9, 9);
            }
        }
        RenderSystem.disableBlend();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput builder) {
    }

    private static void drawClamped(
            GuiGraphics graphics,
            Font font,
            Component value,
            int x,
            int y,
            int width,
            int color) {
        if (width <= 0) {
            return;
        }
        FormattedCharSequence visual;
        if (font.width(value) <= width) {
            visual = value.getVisualOrderText();
        } else {
            int bodyWidth = Math.max(1, width - font.width(CommonComponents.ELLIPSIS));
            FormattedText body = font.substrByWidth(value, bodyWidth);
            visual = Language.getInstance().getVisualOrder(
                    FormattedText.composite(body, CommonComponents.ELLIPSIS));
        }
        graphics.drawString(font, visual, x, y, color, false);
    }
}
