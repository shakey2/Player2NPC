package com.goodbird.player2npc.companion;

import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardPort;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardRequest;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardResult;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;

/**
 * Player2NPC's narrow implementation of the neutral PlayerEngine reward port.
 *
 * <p>The port is bound to one exact live body.  The service, not PlayerEngine, derives and validates
 * the canonical owner/character key before it can mutate the shared XP state.</p>
 */
public final class CompanionExperienceRewardPortImpl implements CompanionExperienceRewardPort {
    private final BoundRewardEndpoint endpoint;

    public CompanionExperienceRewardPortImpl(AutomatoneEntity entity) {
        Objects.requireNonNull(entity, "entity");
        this.endpoint = request -> awardBoundEntity(entity, request);
    }

    /** Package-private exact adapter seam used by the registered port self-test. */
    CompanionExperienceRewardPortImpl(BoundRewardEndpoint endpoint) {
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
    }

    @Override
    public CompanionExperienceRewardResult award(CompanionExperienceRewardRequest request) {
        CompanionExperienceRewardResult result = endpoint.award(request);
        return result == null
                ? CompanionExperienceRewardResult.AMBIGUOUS_AFTER_POSSIBLE_MUTATION
                : result;
    }

    private static CompanionExperienceRewardResult awardBoundEntity(
            AutomatoneEntity entity,
            CompanionExperienceRewardRequest request
    ) {
        MinecraftServer server = entity.level() == null ? null : entity.level().getServer();
        if (server == null || server.isStopped() || !server.isSameThread()) {
            return CompanionExperienceRewardResult.REJECTED_NO_MUTATION;
        }
        CompanionExperienceService service = CompanionExperienceRegistry.service(server);
        return service == null
                ? CompanionExperienceRewardResult.REJECTED_NO_MUTATION
                : service.awardExperience(entity, request);
    }

    @FunctionalInterface
    interface BoundRewardEndpoint {
        CompanionExperienceRewardResult award(CompanionExperienceRewardRequest request);
    }
}
