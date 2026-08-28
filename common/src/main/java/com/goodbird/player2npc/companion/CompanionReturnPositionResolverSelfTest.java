package com.goodbird.player2npc.companion;

import java.util.List;
import net.minecraft.core.BlockPos;

/** Pure candidate-order and bounds checks; collision checks belong to runtime acceptance tests. */
public final class CompanionReturnPositionResolverSelfTest {
    private CompanionReturnPositionResolverSelfTest() {
    }

    public static void run() {
        List<CompanionReturnPositionResolver.Candidate> candidates =
                CompanionReturnPositionResolver.candidateOrder(10.25D, 64.75D, -3.25D);
        require(!candidates.isEmpty() && candidates.get(0).exact(), "exact candidate first");
        require(candidates.get(0).x() == 10.25D && candidates.get(0).y() == 64.75D
                        && candidates.get(0).z() == -3.25D,
                "exact doubles preserved");
        require(CompanionReturnPositionResolver.candidateOrder(Double.NaN, 0, 0).isEmpty(),
                "non-finite coordinates rejected");
        require(CompanionReturnPositionResolver.entityAdmissionReady(true, true),
                "saved-target admission requires both readiness receipts");
        require(!CompanionReturnPositionResolver.entityAdmissionReady(false, true)
                        && !CompanionReturnPositionResolver.entityAdmissionReady(true, false)
                        && !CompanionReturnPositionResolver.entityAdmissionReady(false, false),
                "saved-target admission rejects inaccessible or entity-unloaded chunks");
        BlockPos integerBodySpace = CompanionReturnPositionResolver.floorReferencePosition(
                new CompanionReturnPositionResolver.Candidate(10.25D, 64.0D, -3.25D, true));
        require(integerBodySpace.getY() == 64,
                "floor reference uses body-space Y at integer candidate heights");
        BlockPos integerSupportFoot = BlockPos.containing(10.25D, 64.0D - 0.01D, -3.25D);
        require(integerSupportFoot.getY() == 63,
                "support scan keeps the block below an integer body-space Y");
        BlockPos fractionalBodySpace = CompanionReturnPositionResolver.floorReferencePosition(
                new CompanionReturnPositionResolver.Candidate(10.25D, 64.75D, -3.25D, true));
        require(fractionalBodySpace.getY() == 64,
                "floor reference matches vanilla body-space containing semantics");
        BlockPos fractionalSupportFoot = BlockPos.containing(10.25D, 64.75D - 0.01D, -3.25D);
        require(fractionalSupportFoot.getY() == fractionalBodySpace.getY(),
                "fractional body/support positions retain the same block");
        for (CompanionReturnPositionResolver.Candidate candidate : candidates) {
            if (!candidate.exact()) {
                int dx = (int) Math.floor(candidate.x()) - (int) Math.floor(10.25D);
                int dz = (int) Math.floor(candidate.z()) - (int) Math.floor(-3.25D);
                require(Math.max(Math.abs(dx), Math.abs(dz))
                                <= CompanionReturnPositionResolver.MAX_HORIZONTAL_RADIUS,
                        "horizontal search bound");
                int dy = (int) Math.floor(candidate.y()) - (int) Math.floor(64.75D);
                require(Math.abs(dy) <= 4, "vertical search bound");
            }
        }
    }

    public static void main(String[] args) {
        run();
    }

    private static void require(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
