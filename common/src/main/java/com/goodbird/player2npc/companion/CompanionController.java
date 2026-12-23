package com.goodbird.player2npc.companion;

import com.player2.playerengine.PlayerEngineController;
import com.player2.playerengine.automaton.api.IBaritone;
import java.util.UUID;
import net.minecraft.world.entity.player.Player;

/**
 * The controller of a companion's body. It hears when {@link CompanionManager} accepts that body: the manager
 * authorizes the default-state binding only after it kept, moved, adopted or created a body successfully.
 */
public class CompanionController extends PlayerEngineController {
    CompanionController(AutomatoneEntity body, Player owner) {
        super(IBaritone.KEY.get(body), body.character, AutomatoneEntity.PLAYER2_GAME_ID, owner);
    }

    /** The call is the signal, whatever its result: a binding can also fail for reasons of its own. */
    @Override
    public boolean authorizeCompanionDefaultStateBinding(UUID ownerUuid, String ownerName) {
        if (getEntity() instanceof AutomatoneEntity body) {
            CompanionChunkAccess.accepted(body, ownerUuid);
        }
        return super.authorizeCompanionDefaultStateBinding(ownerUuid, ownerName);
    }
}
