package com.goodbird.player2npc.client.gui.onboarding;

import com.goodbird.player2npc.client.gui.Player2NpcUiTheme;
import com.goodbird.player2npc.client.gui.UiLayoutRect;
import java.util.function.Consumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * A field that takes any text and hands it on. It does not drop wrong characters as the mod menu's number field does:
 * "1.5" would silently become 15. The page says what is wrong instead. Nothing is saved when it loses the focus.
 */
final class OnboardingNumberField extends EditBox {
    private Consumer<String> typed = text -> { };
    private Runnable save = () -> { };
    private UiLayoutRect clip;
    /** The text before the last change. */
    private String last = "";

    OnboardingNumberField(Font font, int width, Component title) {
        super(font, 0, 0, width, 20, title);
        setMaxLength(16);
        setTextColor(Player2NpcUiTheme.TEXT);
        // The game also reports a click or a cursor key, with the text as it was.
        setResponder(text -> {
            if (text.equals(last)) return;
            last = text;
            typed.accept(text);
        });
    }

    /** One object lives through every rebuild of its page, so the cursor and the selection stay while typing. */
    void show(Component title, String text, Component empty, Consumer<String> typed, Runnable save) {
        setMessage(title);
        setHint(empty);
        this.typed = typed;
        this.save = save;
        if (getValue().equals(text)) return;
        last = text;
        setValue(text);
    }
    void withClip(UiLayoutRect clip) { this.clip = clip; }

    @Override public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        if (clip != null) graphics.enableScissor(clip.x(), clip.y(), clip.right(), clip.bottom());
        // Vanilla draws a hint that is wider than the field past its edge.
        graphics.enableScissor(getX(), getY(), getX() + getWidth(), getY() + getHeight());
        super.renderWidget(graphics, mouseX, mouseY, delta);
        graphics.disableScissor();
        if (clip != null) graphics.disableScissor();
    }
    @Override public boolean mouseClicked(double x, double y, int button) {
        return (clip == null || x >= clip.x() && x < clip.right() && y >= clip.y() && y < clip.bottom())
                && super.mouseClicked(x, y, button);
    }
    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (isFocused() && (key == 257 || key == 335)) { save.run(); return true; }
        return super.keyPressed(key, scanCode, modifiers);
    }
}
