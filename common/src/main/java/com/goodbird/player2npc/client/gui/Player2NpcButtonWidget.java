package com.goodbird.player2npc.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.navigation.CommonInputs;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

public class Player2NpcButtonWidget extends AbstractWidget {
    private final Runnable onPress;
    private final boolean primary;
    private final ResourceLocation icon;
    private UiLayoutRect clip;
    private boolean selected;
    private boolean pending;
    private boolean dimWhenInactive;

    public Player2NpcButtonWidget(int x, int y, int width, int height, Component message, boolean primary, Runnable onPress) {
        this(x, y, width, height, message, primary, null, onPress);
    }

    public Player2NpcButtonWidget(int x, int y, int width, int height, Component message, boolean primary,
                                  ResourceLocation icon, Runnable onPress) {
        super(x, y, width, height, message);
        this.primary = primary;
        this.icon = icon;
        this.onPress = onPress;
    }

    public Player2NpcButtonWidget withClip(UiLayoutRect clip) {
        this.clip = clip;
        return this;
    }

    public Player2NpcButtonWidget withSelected(boolean selected) {
        this.selected = selected;
        return this;
    }

    public Player2NpcButtonWidget withPending(boolean pending) {
        this.pending = pending;
        return this;
    }

    public void setHeight(int height) {
        this.height = height;
    }

    /** Greys an icon button out while it is not active; an icon alone looks the same either way. */
    public Player2NpcButtonWidget withDimWhenInactive() {
        this.dimWhenInactive = true;
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        if (clip != null) {
            graphics.enableScissor(clip.x(), clip.y(), clip.right(), clip.bottom());
        }
        boolean enabled = active && !pending;
        UiRenderCompat.drawButton(graphics, getX(), getY(), getWidth(), getHeight(), enabled, isHoveredOrFocused(), primary);
        if (icon == null) {
            int color = enabled ? Player2NpcUiTheme.TEXT : Player2NpcUiTheme.TEXT_DIM;
            var gameFont = Minecraft.getInstance().font;
            Component visualMessage = getMessage();
            int maxTextWidth = Math.max(1, getWidth() - 8);
            if (gameFont.width(visualMessage) > maxTextWidth) {
                String ellipsis = "...";
                int bodyWidth = Math.max(0, maxTextWidth - gameFont.width(ellipsis));
                visualMessage = Component.literal(
                        gameFont.plainSubstrByWidth(visualMessage.getString(), bodyWidth) + ellipsis);
            }
            graphics.drawCenteredString(gameFont, visualMessage, getX() + getWidth() / 2,
                    getY() + (getHeight() - 8) / 2, color);
        } else {
            int iconSize = Math.max(8, Math.min(16, Math.min(getWidth(), getHeight()) - 2));
            UiRenderCompat.drawIcon(graphics, icon, getX() + (getWidth() - iconSize) / 2, getY() + (getHeight() - iconSize) / 2, iconSize);
        }
        if (dimWhenInactive && !active) {
            graphics.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1,
                    Player2NpcUiTheme.OVERLAY);
        }
        if (pending) {
            graphics.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, 0x7712172A);
            graphics.fill(getX() + getWidth() - 5, getY() + 2, getX() + getWidth() - 2, getY() + 5,
                    Player2NpcUiTheme.WARN);
        }
        if (selected) {
            graphics.renderOutline(getX(), getY(), getWidth(), getHeight(), Player2NpcUiTheme.ACCENT);
            graphics.fill(getX() + 2, getY() + getHeight() - 3, getX() + getWidth() - 2,
                    getY() + getHeight() - 1, Player2NpcUiTheme.ACCENT);
        }
        if (clip != null) {
            graphics.disableScissor();
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!isInsideClip(mouseX, mouseY)) {
            return false;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (active && !pending && visible && isInsideClip(mouseX, mouseY)) {
            onPress.run();
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!active || pending || !visible || !CommonInputs.selected(keyCode)) {
            return false;
        }
        playDownSound(Minecraft.getInstance().getSoundManager());
        onPress.run();
        return true;
    }

    private boolean isInsideClip(double mouseX, double mouseY) {
        return clip == null || mouseX >= clip.x() && mouseX < clip.right() && mouseY >= clip.y() && mouseY < clip.bottom();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput builder) {
        defaultButtonNarrationText(builder);
    }
}
