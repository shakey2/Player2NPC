package com.goodbird.player2npc.network;

import com.goodbird.player2npc.Player2NPC;
import com.goodbird.player2npc.client.gui.CompanionChunkLoadingGui;
import com.goodbird.player2npc.client.gui.Player2NpcTab;
import com.goodbird.player2npc.companion.gui.GuiActionResult;
import com.goodbird.player2npc.companion.gui.GuiProtocol;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiSnapshot;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiStateService;
import com.player2.playerengine.state.CompanionCharacterId;
import com.player2.playerengine.state.CompanionDefaultState;
import dev.architectury.networking.NetworkManager;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public class GuiUpdatePacket {
    private final int version;
    private final Player2NpcTab tab;
    private final String action;
    private final int value;
    private final String text;
    private final UUID actionId;
    private final String characterId;
    private final String desiredState;
    private final long expectedBehaviorRevision;

    public GuiUpdatePacket(FriendlyByteBuf buf) {
        this.version = buf.readVarInt();
        this.tab = Player2NpcTab.fromId(buf.readVarInt());
        this.action = buf.readUtf(GuiProtocol.MAX_KEY_LENGTH);
        this.value = buf.readVarInt();
        this.text = buf.readableBytes() > 0 ? buf.readUtf(GuiProtocol.MAX_VALUE_LENGTH) : "";
        boolean hasStateAction = version >= 5 && buf.readableBytes() > 0 && buf.readBoolean();
        if (hasStateAction) {
            this.actionId = buf.readUUID();
            this.characterId = buf.readUtf(GuiProtocol.MAX_CHARACTER_ID_LENGTH);
            this.desiredState = buf.readUtf(GuiProtocol.MAX_ENUM_TOKEN_LENGTH);
            this.expectedBehaviorRevision = buf.readVarLong();
        } else {
            this.actionId = null;
            this.characterId = "";
            this.desiredState = "";
            this.expectedBehaviorRevision = -1L;
        }
    }

    private GuiUpdatePacket(Player2NpcTab tab, String action, int value) {
        this(tab, action, value, "");
    }

    private GuiUpdatePacket(Player2NpcTab tab, String action, int value, String text) {
        this(tab, action, value, text, null, "", "", -1L);
    }

    GuiUpdatePacket(
            Player2NpcTab tab,
            String action,
            int value,
            String text,
            UUID actionId,
            String characterId,
            String desiredState,
            long expectedBehaviorRevision) {
        this.version = GuiProtocol.GUI_PROTOCOL_VERSION;
        this.tab = tab;
        this.action = action;
        this.value = value;
        this.text = text == null ? "" : text;
        this.actionId = actionId;
        this.characterId = characterId == null ? "" : characterId;
        this.desiredState = desiredState == null ? "" : desiredState;
        this.expectedBehaviorRevision = expectedBehaviorRevision;
    }

    public static RegistryFriendlyByteBuf create(RegistryAccess access, Player2NpcTab tab, String action, int value) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), access);
        new GuiUpdatePacket(tab, action, value).write(buf);
        return buf;
    }

    public static RegistryFriendlyByteBuf createText(RegistryAccess access, Player2NpcTab tab, String action, String text) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), access);
        new GuiUpdatePacket(tab, action, 0, text).write(buf);
        return buf;
    }

    public static RegistryFriendlyByteBuf createDefaultState(
            RegistryAccess access,
            UUID actionId,
            CompanionCharacterId characterId,
            CompanionDefaultState desiredState,
            long expectedBehaviorRevision) {
        if (characterId == null) {
            throw new IllegalArgumentException("characterId is required");
        }
        return createDefaultState(
                access,
                actionId,
                characterId.value(),
                desiredState,
                expectedBehaviorRevision);
    }

    public static RegistryFriendlyByteBuf createDefaultState(
            RegistryAccess access,
            UUID actionId,
            String characterId,
            CompanionDefaultState desiredState,
            long expectedBehaviorRevision) {
        if (desiredState == null) {
            throw new IllegalArgumentException("desiredState is required");
        }
        return createDefaultState(
                access,
                actionId,
                characterId,
                desiredState.name(),
                expectedBehaviorRevision);
    }

    public static RegistryFriendlyByteBuf createDefaultState(
            RegistryAccess access,
            UUID actionId,
            String characterId,
            String desiredState,
            long expectedBehaviorRevision) {
        if (actionId == null) {
            throw new IllegalArgumentException("actionId is required");
        }
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), access);
        new GuiUpdatePacket(
                Player2NpcTab.COMPANIONS,
                GuiProtocol.SET_DEFAULT_STATE,
                0,
                "",
                actionId,
                characterId,
                GuiProtocol.enumToken(desiredState, "UNKNOWN"),
                expectedBehaviorRevision).write(buf);
        return buf;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(version);
        buf.writeVarInt(tab.id());
        buf.writeUtf(action == null ? "" : action, GuiProtocol.MAX_KEY_LENGTH);
        buf.writeVarInt(value);
        buf.writeUtf(text == null ? "" : text, GuiProtocol.MAX_VALUE_LENGTH);
        buf.writeBoolean(actionId != null);
        if (actionId != null) {
            buf.writeUUID(actionId);
            buf.writeUtf(characterId, GuiProtocol.MAX_CHARACTER_ID_LENGTH);
            buf.writeUtf(desiredState, GuiProtocol.MAX_ENUM_TOKEN_LENGTH);
            buf.writeVarLong(expectedBehaviorRevision);
        }
    }

    public static void handle(FriendlyByteBuf buf, NetworkManager.PacketContext context) {
        GuiUpdatePacket packet = new GuiUpdatePacket(buf);
        context.queue(() -> {
            if (!(context.getPlayer() instanceof ServerPlayer player)) {
                return;
            }
            Player2NpcGuiSnapshot snapshot;
            if (packet.version != GuiProtocol.GUI_PROTOCOL_VERSION || packet.tab == Player2NpcTab.UNKNOWN) {
                snapshot = new Player2NpcGuiSnapshot(Player2NpcTab.UNKNOWN, Map.of("state", "version_mismatch"));
            } else if (GuiProtocol.SET_DEFAULT_STATE.equals(packet.action)
                    && packet.tab == Player2NpcTab.COMPANIONS) {
                snapshot = Player2NpcGuiStateService.setDefaultState(
                        player,
                        packet.actionId,
                        packet.characterId,
                        packet.desiredState,
                        packet.expectedBehaviorRevision);
            } else {
                GuiActionResult result = Player2NpcGuiStateService.applyUpdate(player, packet.tab, packet.action,
                        packet.value, packet.text, packet.actionId, packet.characterId);
                LinkedHashMap<String, String> answer = new LinkedHashMap<>(result.responseFields());
                answer.put("actionResult", result.reasonCode());
                // The snapshot takes these first: added afterwards to a full snapshot, they would be dropped.
                String chunkCharacterId = packet.tab == Player2NpcTab.COMPANIONS
                        && CompanionChunkLoadingGui.ACTION.equals(packet.action)
                        ? CompanionChunkLoadingGui.requestedCharacter(packet.text) : "";
                snapshot = Player2NpcGuiStateService.snapshot(player, packet.tab, chunkCharacterId, answer);
            }
            NetworkManager.sendToPlayer(player, Player2NPC.GUI_SNAPSHOT_PACKET_ID, GuiSnapshotPacket.create(player.level().registryAccess(), snapshot));
        });
    }

    UUID actionId() {
        return actionId;
    }

    String characterId() {
        return characterId;
    }

    String desiredState() {
        return desiredState;
    }

    long expectedBehaviorRevision() {
        return expectedBehaviorRevision;
    }

    int version() {
        return version;
    }

    Player2NpcTab tab() {
        return tab;
    }

    String action() {
        return action;
    }

    int value() {
        return value;
    }

    String text() {
        return text;
    }
}
