package com.goodbird.player2npc.companion;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.player2.playerengine.help.HelpEntry;
import com.player2.playerengine.help.HelpRegistry;
import com.player2.playerengine.player2api.AiChatPermission;
import com.player2.playerengine.player2api.manager.ConversationManager;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

/** {@code /player2npc aichat}: every player's own answer to whether companions' AI gets what they say. Self only. */
public final class AiChatCommands {
    private AiChatCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> branch() {
        registerHelpEntries();
        return Commands.literal("aichat")
                .executes(AiChatCommands::status)
                .then(Commands.literal("named").executes(context -> choose(context, AiChatPermission.Choice.NAMED)))
                .then(Commands.literal("all").executes(context -> choose(context, AiChatPermission.Choice.ALL)))
                .then(Commands.literal("off").executes(context -> choose(context, AiChatPermission.Choice.OFF)));
    }

    private static int status(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ConversationManager.showAiChatChoice(context.getSource().getPlayerOrException());
        return 1;
    }

    private static int choose(CommandContext<CommandSourceStack> context, AiChatPermission.Choice choice)
            throws CommandSyntaxException {
        ConversationManager.chooseAiChat(context.getSource().getPlayerOrException(), choice);
        return 1;
    }

    private static void registerHelpEntries() {
        HelpRegistry.register(new HelpEntry("player2npc", "aichat",
                "/player2npc aichat", "help.player2npc.aichat.short", "help.player2npc.aichat.long",
                List.of(), 0, null, "aichat"));
        HelpRegistry.register(new HelpEntry("player2npc", "aichat named",
                "/player2npc aichat named", "help.player2npc.aichat-named.short", null,
                List.of(), 0, null, "aichat"));
        HelpRegistry.register(new HelpEntry("player2npc", "aichat all",
                "/player2npc aichat all", "help.player2npc.aichat-all.short", null,
                List.of(), 0, null, "aichat"));
        HelpRegistry.register(new HelpEntry("player2npc", "aichat off",
                "/player2npc aichat off", "help.player2npc.aichat-off.short", null,
                List.of(), 0, null, "aichat"));
    }
}
