//
// Source code recreated from a .class file by IntelliJ IDEA
// (powered by FernFlower decompiler)
//

package com.goodbird.player2npc;

import com.goodbird.player2npc.companion.AutomatoneEntity;
import com.goodbird.player2npc.companion.CompanionChunkAccess;
import com.goodbird.player2npc.companion.CompanionManager;
import com.goodbird.player2npc.companion.WorldAutonomyStart;
import com.goodbird.player2npc.companion.CompanionExperienceRegistry;
import com.goodbird.player2npc.companion.gui.Player2NpcGuiStateService;
import com.goodbird.player2npc.companion.onboarding.FirstGuideProtection;
import com.goodbird.player2npc.companion.onboarding.FirstGuideProtectionState;
import com.goodbird.player2npc.companion.onboarding.OnboardingService;
import com.goodbird.player2npc.extension.StagingExtensions;
import com.goodbird.player2npc.network.AutomatoneDespawnRequestPacket;
import com.goodbird.player2npc.network.AutomatoneSpawnRequestPacket;
import com.goodbird.player2npc.network.GuiSnapshotRequestPacket;
import com.goodbird.player2npc.network.GuiUpdatePacket;
import com.player2.playerengine.autonomy.AutonomyService;
import com.player2.playerengine.chunkloading.CompanionChunkHolds;
import com.player2.playerengine.player2api.auth.AuthenticationManager;
import com.goodbird.player2npc.companion.CharacterStorageCommands;
import com.goodbird.player2npc.companion.ServerUsernameUuidCache;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import dev.architectury.registry.level.entity.EntityAttributeRegistry;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.monster.Zombie;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;


public class Player2NPC {
    private static final Logger LOGGER = LogManager.getLogger();
    public static final String MOD_ID = "player2npc";
    public static final ResourceLocation SPAWN_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "spawn_automatone");
    public static final ResourceLocation SPAWN_REQUEST_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "request_spawn_automatone");
    public static final ResourceLocation DESPAWN_REQUEST_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "request_despawn_automatone");
    public static final ResourceLocation EQUIP_SYNC_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "sync_automatone_equipment");
    public static final ResourceLocation GUI_SNAPSHOT_REQUEST_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "gui_snapshot_request");
    public static final ResourceLocation GUI_SNAPSHOT_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "gui_snapshot");
    public static final ResourceLocation GUI_UPDATE_PACKET_ID = ResourceLocation.fromNamespaceAndPath("player2npc", "gui_update");

    public Player2NPC() {
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("player2npc", path);
    }

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(MOD_ID, Registries.ENTITY_TYPE);
    public static RegistrySupplier<EntityType<AutomatoneEntity>> AUTOMATONE = ENTITY_TYPES.register(id("aicompanion"), () -> {
        LOGGER.info("REGISTER");
        EntityType<AutomatoneEntity> AUTOMATONE = EntityType.Builder.<AutomatoneEntity>of(AutomatoneEntity::new, MobCategory.CREATURE).sized(EntityType.PLAYER.getWidth(), EntityType.PLAYER.getHeight()).clientTrackingRange(64).updateInterval(1).build(id("aicompanion").toString());
        LOGGER.info("CREATE");
        return AUTOMATONE;
    });

    public static void onInitialize() {
        LOGGER.info("INIT");
        ENTITY_TYPES.register();
        EntityAttributeRegistry.register(AUTOMATONE, Zombie::createAttributes);
        if (Platform.getEnvironment() == Env.SERVER) {
            NetworkManager.registerS2CPayloadType(SPAWN_PACKET_ID);
            NetworkManager.registerS2CPayloadType(EQUIP_SYNC_PACKET_ID);
            NetworkManager.registerS2CPayloadType(GUI_SNAPSHOT_PACKET_ID);
        }
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, SPAWN_REQUEST_PACKET_ID, AutomatoneSpawnRequestPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, DESPAWN_REQUEST_PACKET_ID, AutomatoneDespawnRequestPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, GUI_SNAPSHOT_REQUEST_PACKET_ID, GuiSnapshotRequestPacket::handle);
        NetworkManager.registerReceiver(NetworkManager.Side.C2S, GUI_UPDATE_PACKET_ID, GuiUpdatePacket::handle);
        registerChunkHost();
        // Staging builds only: their extra packets and listeners register here, before this class's own listeners.
        StagingExtensions.initialize();

        CommandRegistrationEvent.EVENT.register((dispatcher, registry, environment) -> {
            CharacterStorageCommands.register(dispatcher);
        });

        // Before any player joins: the world's starting value of autonomous mode.
        LifecycleEvent.SERVER_STARTING.register(WorldAutonomyStart::serverStarting);

        PlayerEvent.PLAYER_JOIN.register((ServerPlayer player) -> {
            FirstGuideProtection.removeLeftover(player);
            if (player.getServer() != null) {
                ServerUsernameUuidCache.recordConnectedPlayer(player.getServer(), player);
                CompanionExperienceRegistry.ownerJoin(player);
            }
            // Before the summon: a player who still has to see the setup guide starts with autonomy messages held.
            OnboardingService.onJoin(player);
            CompanionManager manager = CompanionManager.get(player);
            manager.summonAllCompanionsAsync();
            AuthenticationManager.getInstance()
                    .checkAuthAsync(player, AutomatoneEntity.PLAYER2_GAME_ID)
                    .exceptionally(error -> {
                        LOGGER.warn("Player2NPC join auth refresh failed for {}", player.getName().getString(), error);
                        return null;
                    });
        });

        PlayerEvent.PLAYER_CLONE.register(CompanionManager::copyOwnerDataForClone);
        PlayerEvent.PLAYER_RESPAWN.register((player, conqueredEnd, removalReason) ->
                CompanionManager.onPlayerRespawn(player));

        PlayerEvent.PLAYER_QUIT.register((player) -> {
            FirstGuideProtection.end(player, FirstGuideProtectionState.End.DISCONNECT);
            // Close this owner's intake, recover any durable enchanting WAL against its exact loaded
            // body, then capture/detach and flush. A blocked unload keeps the manager cached.
            CompanionExperienceRegistry.beginOwnerQuit(player);
            CompanionExperienceRegistry.recoverPendingTransactions(player.getServer(), player.getUUID());
            CompanionManager.dismissAndRemove(player);
            AutonomyService.ownerLeft(player.getServer(), player.getUUID());
            CompanionExperienceRegistry.ownerQuit(player);
            Player2NpcGuiStateService.clearOwnerSession(player);
            OnboardingService.onQuit(player);
        });

        LifecycleEvent.SERVER_STOPPING.register(server -> {
            FirstGuideProtection.clearAll();
            // Architectury invokes SERVER_STOPPING on the server thread. Close intake, retry all WALs,
            // then capture/detach bodies and flush XP; no futures can outlive shutdown.
            CompanionExperienceRegistry.beginServerStopping(server);
            CompanionExperienceRegistry.recoverPendingTransactions(server, null);
            CompanionManager.captureAllCompanionsForServerStop(server);
            CompanionExperienceRegistry.serverStopping(server);
            Player2NpcGuiStateService.clearServerSessions(server);
            OnboardingService.clearServer(server);
            // All pulses, stops and setup holds end with the server.
            AutonomyService.serverStopped(server);
        });

        LifecycleEvent.SERVER_STOPPED.register(CompanionExperienceRegistry::serverStopped);
        LifecycleEvent.SERVER_STOPPED.register(server -> {
            WorldAutonomyStart.serverStopped(server);
            // Again, for anything asked while the bodies were unloading.
            AutonomyService.serverStopped(server);
        });

        TickEvent.SERVER_POST.register(CompanionExperienceRegistry::serverPost);
        TickEvent.SERVER_POST.register(OnboardingService::serverPost);
        TickEvent.SERVER_POST.register(FirstGuideProtection::serverPost);
        FirstGuideProtection.register();

        TickEvent.PLAYER_POST.register((player) -> {
            if (player instanceof ServerPlayer serverPlayer)
                CompanionManager.get(serverPlayer).serverTick();
        });
    }

    /** Tells the engine which companions may hold or wake chunks. */
    public static void registerChunkHost() {
        CompanionChunkHolds.registerHost(CompanionChunkAccess::mayHold);
    }
}
