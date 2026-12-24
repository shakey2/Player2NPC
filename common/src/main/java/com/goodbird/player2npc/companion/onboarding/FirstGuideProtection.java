package com.goodbird.player2npc.companion.onboarding;

import com.goodbird.player2npc.companion.onboarding.FirstGuideProtectionState.End;
import com.goodbird.player2npc.companion.onboarding.FirstGuideProtectionState.Entry;
import dev.architectury.event.CompoundEventResult;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.common.BlockEvent;
import dev.architectury.event.events.common.EntityEvent;
import dev.architectury.event.events.common.InteractionEvent;
import dev.architectury.event.events.common.PlayerEvent;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.warden.Warden;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Keeps a player safe while they read their first guide in a world, because the guide doesn't pause the game: no
 * damage taken or dealt, no hunger, no mobs. The mixins {@code GuideProtection*} ask here. It exists only in this
 * class's memory, and changes nothing on the player that another mod could also use.
 */
public final class FirstGuideProtection {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final FirstGuideProtectionState STATE = new FirstGuideProtectionState(FirstGuideProtection::ended);

    private FirstGuideProtection() {
    }

    private static void ended(UUID player, End reason) {
        if (reason == End.LEFT_OVER) {
            LOGGER.warn("Setup guide: removed a left-over protection entry of {} as they joined", player);
        } else {
            LOGGER.info("Setup guide: the protection of {} ended ({})", player, reason);
        }
    }

    /** False for every entity as long as nobody is protected, and always on the client. */
    public static boolean isProtected(Entity entity) {
        return !STATE.isEmpty() && entity instanceof ServerPlayer player
                && STATE.isProtected(player.getUUID(), player);
    }

    public static boolean blocksDamageTo(ServerPlayer target, DamageSource source) {
        return isProtected(target) && FirstGuideProtectionState.blocksDamage(true, false, bypasses(source));
    }

    /** Damage by a protected player, also from something they set off before, such as an arrow in flight. */
    public static boolean blocksDamageFrom(Entity target, DamageSource source) {
        Entity attacker = source.getEntity();
        return attacker != target && isProtected(attacker)
                && FirstGuideProtectionState.blocksDamage(false, true, bypasses(source));
    }

    /** True when the warden's roar is meant for a protected player. */
    public static boolean isRoaredAt(Warden warden) {
        return !STATE.isEmpty() && warden.getBrain().getMemory(MemoryModuleType.ROAR_TARGET)
                .filter(FirstGuideProtection::isProtected).isPresent();
    }

    private static boolean bypasses(DamageSource source) {
        return source.is(DamageTypeTags.BYPASSES_INVULNERABILITY);
    }

    /** Only {@link OnboardingService} may call this, after the protection mark is on disk. */
    static void start(ServerPlayer player) {
        STATE.start(player.getUUID(), player, dimension(player), player.getX(), player.getY(), player.getZ());
        LOGGER.info("Setup guide: {} is protected while their first guide is open", player.getUUID());
    }

    /** The first line of the quit listener calls this too. */
    public static void end(ServerPlayer player, End reason) {
        end(player.getUUID(), reason);
    }

    static void end(UUID player, End reason) {
        STATE.end(player, reason);
    }

    /** First line of the join listener. A new player object is never protected, so this only tidies up. */
    public static void removeLeftover(ServerPlayer player) {
        STATE.removeLeftover(player.getUUID());
    }

    /** First line of the server's stopping listener. */
    public static void clearAll() {
        STATE.clearAll();
    }

    /** An action no event reports: {@code GuideProtectionArmorStand}. */
    public static void acted(Entity player) {
        endIfProtected(player, End.ACTION);
    }

    private static boolean endIfProtected(Entity entity, End reason) {
        if (!isProtected(entity)) {
            return false;
        }
        end(entity.getUUID(), reason);
        return true;
    }

    /** The events that end protection. All but the attack go on as usual. The client fires some of them too. */
    public static void register() {
        EntityEvent.LIVING_DEATH.register((entity, source) -> {
            endIfProtected(entity, End.DEATH);
            return EventResult.pass();
        });
        PlayerEvent.CHANGE_DIMENSION.register((player, from, to) -> endIfProtected(player, End.DIMENSION));
        PlayerEvent.ATTACK_ENTITY.register((player, level, target, hand, hit) ->
                endIfProtected(player, End.ACTION) ? EventResult.interruptFalse() : EventResult.pass());
        InteractionEvent.RIGHT_CLICK_ITEM.register((player, hand) -> {
            acted(player);
            return CompoundEventResult.pass();
        });
        InteractionEvent.RIGHT_CLICK_BLOCK.register((player, hand, pos, face) -> passAfter(player));
        InteractionEvent.LEFT_CLICK_BLOCK.register((player, hand, pos, face) -> passAfter(player));
        InteractionEvent.INTERACT_ENTITY.register((player, target, hand) -> passAfter(player));
        BlockEvent.PLACE.register((level, pos, state, placer) -> passAfter(placer));
        BlockEvent.BREAK.register((level, pos, state, player, experience) -> passAfter(player));
        PlayerEvent.OPEN_MENU.register((player, menu) -> acted(player));
        PlayerEvent.DROP_ITEM.register((player, item) -> passAfter(player));
    }

    private static EventResult passAfter(Entity player) {
        acted(player);
        return EventResult.pass();
    }

    /** Ends protection for a player object that is gone, and puts a player who was moved away back. */
    public static void serverPost(MinecraftServer server) {
        for (Entry entry : STATE.entries()) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.player);
            if (player == null || player != entry.identity || player.isRemoved()) {
                end(entry.player, End.DISCONNECT);
            } else if (!player.isAlive()) {
                end(player, End.DEATH);
            } else if (!dimension(player).equals(entry.dimension)) {
                end(player, End.DIMENSION);
            } else if (FirstGuideProtectionState.putBackNow(entry, player.getX(), player.getY(), player.getZ())) {
                if (player.isPassenger()) {
                    // A moving mount would carry the player away again.
                    player.stopRiding();
                }
                player.connection.teleport(entry.x, entry.y, entry.z, player.getYRot(), player.getXRot());
            }
        }
    }

    private static String dimension(ServerPlayer player) {
        return player.level().dimension().location().toString();
    }
}
