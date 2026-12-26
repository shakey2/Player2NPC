package com.goodbird.player2npc.companion;

import com.goodbird.player2npc.Player2NPC;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Where a companion is put when she comes to her owner: a free, safe spot next to them, never inside another companion. */
final class CompanionSpawnSpot {
    static final int MAX_RADIUS = 3;
    /** Spots at the owner's own height come first. */
    private static final int[] VERTICAL_OFFSETS = {0, 1, -1, 2, -2};

    private CompanionSpawnSpot() {
    }

    /** @param self the companion that is moved, or null for one that is about to be created */
    static Vec3 nextTo(ServerPlayer owner, AutomatoneEntity self) {
        ServerLevel level = owner.serverLevel();
        return choose(owner.position(), owner.getRandom(),
                block -> freeSpot(level, owner, self, block), spot -> fits(level, self, spot));
    }

    /**
     * The first block around the owner that has a free spot. Without one (tight tunnel, flying, water, boat) a random
     * block of the 3x3 around the owner, one up, where she fits. Without that (a sealed shelter) the owner's own
     * position: she fits where the owner does, and two companions there are pushed apart.
     *
     * @param freeSpot where she can stand in a block, or null
     */
    static Vec3 choose(Vec3 owner, RandomSource random, Function<BlockPos, Vec3> freeSpot, Predicate<Vec3> fits) {
        BlockPos ownerBlock = BlockPos.containing(owner);
        for (BlockPos block : blocksAround(ownerBlock, random)) {
            Vec3 spot = freeSpot.apply(block);
            if (spot != null) {
                return spot;
            }
        }
        List<BlockPos> oneUp = ring(ownerBlock.above(), 1);
        shuffle(oneUp, random);
        oneUp.add(ownerBlock.above());
        return oneUp.stream().map(Vec3::atBottomCenterOf).filter(fits).findFirst().orElse(owner);
    }

    /** Nearest ring first and each ring in a random order; the owner's own column is not in it. */
    static List<BlockPos> blocksAround(BlockPos owner, RandomSource random) {
        List<BlockPos> result = new ArrayList<>();
        for (int offset : VERTICAL_OFFSETS) {
            for (int radius = 1; radius <= MAX_RADIUS; radius++) {
                List<BlockPos> ring = ring(owner.above(offset), radius);
                shuffle(ring, random);
                result.addAll(ring);
            }
        }
        return result;
    }

    private static List<BlockPos> ring(BlockPos center, int radius) {
        List<BlockPos> ring = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) == radius) {
                    ring.add(center.offset(dx, 0, dz));
                }
            }
        }
        return ring;
    }

    private static void shuffle(List<BlockPos> blocks, RandomSource random) {
        Collections.shuffle(blocks, new Random(random.nextLong()));
    }

    private static Vec3 freeSpot(ServerLevel level, ServerPlayer owner, AutomatoneEntity self, BlockPos block) {
        if (!chunksLoaded(level, owner.blockPosition(), block)) {
            return null;
        }
        Vec3 spot = CompanionReturnPositionResolver.safeSpotIn(level, block);
        if (spot == null || companionIn(level, bodyAt(spot), other -> other != self)
                || !level.getEntitiesOfClass(Player.class, bodyAt(spot), player -> !player.isSpectator()).isEmpty()) {
            return null;
        }
        // The owner must see her there: not behind the wall of the house or in the cave next door.
        return level.clip(new ClipContext(owner.getEyePosition(), spot.add(0.0D, 1.0D, 0.0D),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner)).getType() == HitResult.Type.MISS
                ? spot : null;
    }

    /** Room for her body, no other companion in it, and nothing dangerous there or where she lands. */
    private static boolean fits(ServerLevel level, AutomatoneEntity self, Vec3 spot) {
        BlockPos block = BlockPos.containing(spot);
        AABB body = bodyAt(spot);
        return chunksLoaded(level, block, block) && level.noCollision(null, body)
                && !companionIn(level, body, other -> other != self)
                && level.getBlockStates(body).noneMatch(CompanionSpawnSpot::dangerous)
                && landsSafely(level, block);
    }

    /** What is first under this block is solid or water, not lava, fire, a cactus or the void. */
    private static boolean landsSafely(ServerLevel level, BlockPos block) {
        for (BlockPos pos = block.below(); pos.getY() >= level.getMinBuildHeight(); pos = pos.below()) {
            BlockState state = level.getBlockState(pos);
            if (dangerous(state)) {
                return false;
            }
            if (!state.getFluidState().isEmpty() || !state.getCollisionShape(level, pos).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean dangerous(BlockState state) {
        return Player2NPC.AUTOMATONE.get().isBlockDangerous(state);
    }

    static boolean companionIn(ServerLevel level, AABB body, Predicate<AutomatoneEntity> other) {
        return !level.getEntitiesOfClass(AutomatoneEntity.class, body, other).isEmpty();
    }

    static AABB bodyAt(Vec3 spot) {
        return Player2NPC.AUTOMATONE.get().getDimensions().makeBoundingBox(spot);
    }

    /** The chunks from one block to the other, with one block around them, as the checks read it. Never loads a chunk. */
    static boolean chunksLoaded(ServerLevel level, BlockPos from, BlockPos to) {
        for (int x = Math.min(from.getX(), to.getX()) - 1 >> 4; x <= Math.max(from.getX(), to.getX()) + 1 >> 4; x++) {
            for (int z = Math.min(from.getZ(), to.getZ()) - 1 >> 4; z <= Math.max(from.getZ(), to.getZ()) + 1 >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }
}
