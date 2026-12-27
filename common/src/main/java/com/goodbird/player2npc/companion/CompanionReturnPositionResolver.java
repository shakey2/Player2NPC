package com.goodbird.player2npc.companion;

import com.goodbird.player2npc.Player2NPC;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Deterministic, dimension-aware safe-target resolver for eligible return receipts. */
public final class CompanionReturnPositionResolver {
    public static final int MAX_HORIZONTAL_RADIUS = 4;
    public static final int[] VERTICAL_OFFSETS = {0, 1, -1, 2, -2, 3, -3, 4, -4};

    public enum ResultKind {
        VALID_TARGET,
        RETRYABLE_UNRESOLVED,
        FALLBACK_NEAR_OWNER,
        INVALID_RECEIPT
    }

    public record Candidate(double x, double y, double z, boolean exact) {
    }

    public record Result(
            ResultKind kind,
            CompanionRestoreContext.SpawnTarget target,
            String reason) {
        public boolean valid() {
            return kind == ResultKind.VALID_TARGET && target != null;
        }
    }

    private CompanionReturnPositionResolver() {
    }

    /** Exact coordinates first, followed by deterministic square rings and vertical offsets. */
    public static List<Candidate> candidateOrder(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return List.of();
        }
        List<Candidate> result = new ArrayList<>();
        result.add(new Candidate(x, y, z, true));
        Set<String> seen = new LinkedHashSet<>();
        seen.add(key(x, y, z));
        int baseX = (int) Math.floor(x);
        int baseY = (int) Math.floor(y);
        int baseZ = (int) Math.floor(z);
        for (int radius = 0; radius <= MAX_HORIZONTAL_RADIUS; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    double cx = baseX + dx + 0.5D;
                    double cz = baseZ + dz + 0.5D;
                    for (int offset : VERTICAL_OFFSETS) {
                        double cy = baseY + offset;
                        String key = key(cx, cy, cz);
                        if (seen.add(key)) {
                            result.add(new Candidate(cx, cy, cz, false));
                        }
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    public static Result resolve(ServerLevel level, DisconnectReturnReceipt receipt) {
        if (level == null || receipt == null || !Double.isFinite(receipt.x())
                || !Double.isFinite(receipt.y()) || !Double.isFinite(receipt.z())) {
            return new Result(ResultKind.INVALID_RECEIPT, null, "invalid_receipt");
        }
        List<Candidate> candidates = candidateOrder(receipt.x(), receipt.y(), receipt.z());
        if (candidates.isEmpty()) {
            return new Result(ResultKind.INVALID_RECEIPT, null, "invalid_coordinates");
        }
        // The first safe spot where another companion already stands. Used only when there is no free one.
        Result taken = null;
        for (Candidate candidate : candidates) {
            BlockPos block = floorReferencePosition(candidate);
            if (taken != null && !CompanionSpawnSpot.chunksLoaded(level, block, block)) {
                continue; // no chunk is loaded only for a second choice
            }
            int chunkX = BlockPos.containing(candidate.x(), candidate.y(), candidate.z()).getX() >> 4;
            int chunkZ = BlockPos.containing(candidate.x(), candidate.y(), candidate.z()).getZ() >> 4;
            ChunkAccess acquiredChunk;
            try {
                acquiredChunk = level.getChunk(chunkX, chunkZ, ChunkStatus.FULL, true);
            } catch (RuntimeException chunkFailure) {
                return new Result(ResultKind.RETRYABLE_UNRESOLVED, null, "chunk_unresolved");
            }
            boolean accessibleFull = acquiredChunk instanceof LevelChunk levelChunk
                    && levelChunk.getFullStatus().isOrAfter(FullChunkStatus.FULL);
            if (!entityAdmissionReady(
                    accessibleFull, level.areEntitiesLoaded(ChunkPos.asLong(chunkX, chunkZ)))) {
                return taken != null ? taken : new Result(ResultKind.RETRYABLE_UNRESOLVED, null, "chunk_unresolved");
            }
            if (isSafe(level, candidate)) {
                float yaw = receipt.yaw() == null ? 0.0F : receipt.yaw();
                float pitch = receipt.pitch() == null ? 0.0F : receipt.pitch();
                Vec3 position = new Vec3(candidate.x(), candidate.y(), candidate.z());
                Result safe = new Result(
                        ResultKind.VALID_TARGET,
                        new CompanionRestoreContext.SpawnTarget(level, position, yaw, pitch),
                        candidate.exact() ? "exact" : "nearby");
                if (!takenByAnother(level, position, receipt)) {
                    return safe;
                }
                if (taken == null) {
                    taken = safe;
                }
            }
        }
        return taken != null
                ? taken : new Result(ResultKind.FALLBACK_NEAR_OWNER, null, "no_safe_saved_candidate");
    }

    /** Bodies that only touch don't count, and neither does her own body when it is still in the world. */
    private static boolean takenByAnother(ServerLevel level, Vec3 position, DisconnectReturnReceipt receipt) {
        return CompanionSpawnSpot.companionIn(level, CompanionSpawnSpot.bodyAt(position).deflate(0.1D),
                other -> !receipt.ownerUuid().equals(other.getOwnerUuid()) || other.getCharacter() == null
                        || !receipt.stableCharacterId().equals(other.getCharacter().id()));
    }

    /** Where she stands in this block (a slab, a path or a carpet has its own height), or null when that isn't safe. */
    static Vec3 safeSpotIn(ServerLevel level, BlockPos block) {
        double floorHeight = floorHeight(level, block);
        if (!DismountHelper.isBlockFloorValid(floorHeight)) {
            return null;
        }
        Vec3 spot = Vec3.upFromBottomCenterOf(block, floorHeight);
        return isSafe(level, new Candidate(spot.x(), spot.y(), spot.z(), false)) ? spot : null;
    }

    private static double floorHeight(ServerLevel level, BlockPos spacePos) {
        return level.getBlockFloorHeight(
                DismountHelper.nonClimbableShape(level, spacePos),
                () -> DismountHelper.nonClimbableShape(level, spacePos.below()));
    }

    static boolean entityAdmissionReady(boolean accessibleFull, boolean entitiesLoaded) {
        return accessibleFull && entitiesLoaded;
    }

    private static boolean isSafe(ServerLevel level, Candidate candidate) {
        EntityDimensions dimensions;
        try {
            dimensions = Player2NPC.AUTOMATONE.get().getDimensions();
        } catch (RuntimeException unavailableRegistry) {
            return false;
        }
        AABB body = dimensions.makeBoundingBox(new Vec3(candidate.x(), candidate.y(), candidate.z()));
        if (body.minY < level.getMinBuildHeight() || body.maxY > level.getMaxBuildHeight()) {
            return false;
        }
        BlockPos minCorner = BlockPos.containing(body.minX, body.minY, body.minZ);
        BlockPos maxCorner = BlockPos.containing(
                Math.nextDown(body.maxX), Math.nextDown(body.maxY), Math.nextDown(body.maxZ));
        if (!level.isInWorldBounds(minCorner) || !level.isInWorldBounds(maxCorner)) {
            return false;
        }
        if (body.minX < level.getWorldBorder().getMinX() || body.maxX > level.getWorldBorder().getMaxX()
                || body.minZ < level.getWorldBorder().getMinZ() || body.maxZ > level.getWorldBorder().getMaxZ()) {
            return false;
        }
        if (!level.noCollision(null, body)) {
            return false;
        }
        BlockPos spacePos = floorReferencePosition(candidate);
        BlockPos supportFootPos = BlockPos.containing(
                candidate.x(), candidate.y() - 0.01D, candidate.z());
        double floorHeight = floorHeight(level, spacePos);
        if (!DismountHelper.isBlockFloorValid(floorHeight)
                || Math.abs((spacePos.getY() + floorHeight) - candidate.y()) > 1.0E-4D) {
            return false;
        }
        for (int x = minCorner.getX(); x <= maxCorner.getX(); x++) {
            for (int y = minCorner.getY(); y <= maxCorner.getY(); y++) {
                for (int z = minCorner.getZ(); z <= maxCorner.getZ(); z++) {
                    BlockState bodyState = level.getBlockState(new BlockPos(x, y, z));
                    if (Player2NPC.AUTOMATONE.get().isBlockDangerous(bodyState)
                            || !bodyState.getFluidState().isEmpty()) {
                        return false;
                    }
                }
            }
        }
        for (int x = supportFootPos.getX() - 1; x <= supportFootPos.getX() + 1; x++) {
            for (int y = supportFootPos.getY(); y <= supportFootPos.getY() + 1; y++) {
                for (int z = supportFootPos.getZ() - 1; z <= supportFootPos.getZ() + 1; z++) {
                    BlockState supportState = level.getBlockState(new BlockPos(x, y, z));
                    if (Player2NPC.AUTOMATONE.get().isBlockDangerous(supportState)
                            || !supportState.getFluidState().isEmpty()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Uses the body-space block exactly as vanilla {@code DismountHelper} does. A support-block
     * position derived by subtracting epsilon makes a full block report height 1.0 and rejects a
     * valid body standing at an integer Y.
     */
    static BlockPos floorReferencePosition(Candidate candidate) {
        return BlockPos.containing(candidate.x(), candidate.y(), candidate.z());
    }

    private static String key(double x, double y, double z) {
        return Double.doubleToLongBits(x) + ":" + Double.doubleToLongBits(y) + ":"
                + Double.doubleToLongBits(z);
    }
}
