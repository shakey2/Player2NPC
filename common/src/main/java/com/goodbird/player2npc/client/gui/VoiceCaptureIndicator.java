package com.goodbird.player2npc.client.gui;

import com.player2.playerengine.player2api.utils.STTUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** The red dot and label at the top of the screen for as long as the Player2 app may be using the microphone. */
public final class VoiceCaptureIndicator {
    private static final int DOT = 6;
    private static final int PAD = 5;

    private VoiceCaptureIndicator() {
    }

    public static void render(GuiGraphics graphics) {
        if (!STTUtils.isMicrophoneInUse()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Component label = Component.translatable("hud.player2npc.microphone_on");
        int width = PAD + DOT + PAD + minecraft.font.width(label) + PAD;
        int height = minecraft.font.lineHeight + PAD * 2;
        int x = (graphics.guiWidth() - width) / 2;
        int y = 24; // below one boss bar
        graphics.fill(x, y, x + width, y + height, 0xC0000000);
        int dotY = y + (height - DOT) / 2;
        graphics.fill(x + PAD, dotY, x + PAD + DOT, dotY + DOT, 0xFFFF3030);
        graphics.drawString(minecraft.font, label, x + PAD + DOT + PAD, y + PAD + 1, 0xFFFFFFFF, false);
    }
}
