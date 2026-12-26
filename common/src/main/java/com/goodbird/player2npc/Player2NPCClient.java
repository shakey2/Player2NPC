package com.goodbird.player2npc;

import com.goodbird.player2npc.client.gui.GuiSnapshotRouter;
import com.goodbird.player2npc.client.gui.onboarding.OnboardingClient;
import com.goodbird.player2npc.client.gui.Player2NpcHubScreen;
import com.goodbird.player2npc.client.gui.SttConsentScreen;
import com.goodbird.player2npc.client.gui.VoiceCaptureIndicator;
import com.goodbird.player2npc.client.util.ClientPersistence;
import com.goodbird.player2npc.client.render.RenderAutomaton;
import com.goodbird.player2npc.extension.StagingExtensions;
import com.goodbird.player2npc.network.AutomatonEquipmentSyncPacket;
import com.goodbird.player2npc.network.AutomatonSpawnPacket;
import com.goodbird.player2npc.network.GuiSnapshotPacket;
import com.mojang.blaze3d.platform.InputConstants.Type;
import com.player2.playerengine.PlayerEngineClient;
import com.player2.playerengine.player2api.ChatclefConfigPersistantState;
import dev.architectury.event.events.client.ClientGuiEvent;
import dev.architectury.event.events.client.ClientPlayerEvent;
import dev.architectury.event.events.client.ClientTickEvent;
import dev.architectury.networking.NetworkManager;
import dev.architectury.registry.client.keymappings.KeyMappingRegistry;
import dev.architectury.registry.client.level.entity.EntityRendererRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import com.goodbird.player2npc.companion.AutomatoneEntity;
import com.player2.playerengine.player2api.utils.STTUtils;

public class Player2NPCClient {
    private static KeyMapping openCharacterScreenKeybind;
    private static long lastHeartbeatTime = System.nanoTime();
    private static KeyMapping ttsEnableKeybind;
    private static KeyMapping sttKeybind;
    private static boolean sttWasDown = false;

    public Player2NPCClient() {
    }

    public static void onInitializeClient() {
        OnboardingClient.register();
        EntityRendererRegistry.register(Player2NPC.AUTOMATONE, RenderAutomaton::new);
        // https://www.glfw.org/docs/3.3/group__keys.html
        // 72 => H
        openCharacterScreenKeybind = new KeyMapping("key.player2npc.open_character_screen", Type.KEYSYM, 72,
                "category.player2npc.keys");
        // 79 => O
        ttsEnableKeybind = new KeyMapping("key.player2npc.tts_toggle", Type.KEYSYM, 79,
                "category.player2npc.keys");
        // 86 => V
        sttKeybind = new KeyMapping("key.player2npc.stt_toggle", Type.KEYSYM, 86, "category.player2npc.keys");

        KeyMappingRegistry.register(openCharacterScreenKeybind);
        KeyMappingRegistry.register(ttsEnableKeybind);
        KeyMappingRegistry.register(sttKeybind);

        ClientPersistence.preloadTTSStatus();
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, Player2NPC.SPAWN_PACKET_ID, (buf, context) -> {
            AutomatonSpawnPacket packet = new AutomatonSpawnPacket(buf);
            context.queue(() -> {
                net.minecraft.client.multiplayer.ClientLevel world = (net.minecraft.client.multiplayer.ClientLevel) context.getPlayer().level();
                AutomatoneEntity entity = new AutomatoneEntity(Player2NPC.AUTOMATONE.get(), world);
                entity.setId(packet.getId());
                entity.setUUID(packet.getUuid());
                entity.syncPacketPositionCodec(packet.getPos().x, packet.getPos().y, packet.getPos().z);
                entity.moveTo(packet.getPos().x, packet.getPos().y, packet.getPos().z);
                entity.setDeltaMovement(packet.getVelocity());
                entity.setXRot(packet.getPitch());
                entity.setYRot(packet.getYaw());
                entity.setCharacter(packet.getCharacter());
                packet.getInventory().player = entity;
                entity.inventory = packet.getInventory();
                world.putNonPlayerEntity(packet.getId(), entity);
            });
        });
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, Player2NPC.EQUIP_SYNC_PACKET_ID, (buf, context) -> {
            AutomatonEquipmentSyncPacket packet = new AutomatonEquipmentSyncPacket(buf);
            context.queue(() -> {
                if (!(context.getPlayer().level() instanceof net.minecraft.client.multiplayer.ClientLevel world)) {
                    return;
                }
                if (world.getEntity(packet.getEntityId()) instanceof AutomatoneEntity entity) {
                    packet.applyToClientEntity(entity);
                }
            });
        });
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, Player2NPC.GUI_SNAPSHOT_PACKET_ID, (buf, context) -> {
            GuiSnapshotPacket packet = new GuiSnapshotPacket(buf);
            context.queue(() -> GuiSnapshotRouter.receive(packet));
        });
        // Staging builds only: their client receivers, HUD and hub additions register here.
        StagingExtensions.initializeClient();
        ClientGuiEvent.RENDER_HUD.register((graphics, tick) -> VoiceCaptureIndicator.render(graphics));
        ClientPlayerEvent.CLIENT_PLAYER_JOIN.register((player) -> {
            if (!ClientPersistence.getTTStatus()) {
                player.sendSystemMessage(Component.translatable("message.player2npc.welcome.greeting"));
                player.sendSystemMessage(Component.translatable("message.player2npc.welcome.spawn_hint"));
                player.sendSystemMessage(Component.translatable("message.player2npc.welcome.tts_hint",
                        Component.keybind("key.player2npc.tts_toggle")));
                player.sendSystemMessage(Component.translatable("screen.player2npc.stt_consent.welcome_hint",
                        Component.keybind("key.player2npc.stt_toggle")));
                ClientPersistence.saveTTSStatus(true);
            }
            PlayerEngineClient.syncTtsPreferenceToServer();
        });
        ClientTickEvent.CLIENT_POST.register((client) -> {
            if (openCharacterScreenKeybind.consumeClick() && client.level != null) {
                client.setScreen(new Player2NpcHubScreen());
            }
            if (ttsEnableKeybind.consumeClick()) {
                PlayerEngineClient.setTtsEnabled(!PlayerEngineClient.isTtsEnabled());
                client.player.sendSystemMessage(
                        PlayerEngineClient.isTtsEnabled() ? Component.translatable("message.player2npc.tts.enabled") : Component.translatable("message.player2npc.tts.disabled"));
            }

            boolean sttIsDown = sttKeybind.isDown();
            if (ChatclefConfigPersistantState.canUseStt()) {
                if (sttIsDown && !sttWasDown) {
                    STTUtils.setIsListening(true, AutomatoneEntity.PLAYER2_GAME_ID);
                } else if (!sttIsDown && sttWasDown) {
                    STTUtils.setIsListening(false, AutomatoneEntity.PLAYER2_GAME_ID);
                }
            } else {
                if (sttIsDown && !sttWasDown && client.screen == null) {
                    client.setScreen(new SttConsentScreen(null));
                }
                if (!sttIsDown && sttWasDown) {
                    STTUtils.setIsListening(false, AutomatoneEntity.PLAYER2_GAME_ID);
                }
            }
            sttWasDown = sttIsDown;
        });

        ClientTickEvent.CLIENT_PRE.register((client) -> {
            STTUtils.update();
        });
    }
}
