package com.goodbird.player2npc.companion;

import com.goodbird.player2npc.Player2NPC;
import com.player2.playerengine.player2api.Character;
import dev.architectury.registry.registries.RegistrySupplier;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import sun.misc.Unsafe;

/**
 * Companions never get a spot inside each other or inside a player, and two that share one come apart. The spot
 * choice, the safety checks, the companions and vanilla's pushing are real; the level is a fake one made of a few blocks.
 */
public final class CompanionSpawnSpotSelfTest {
    private static final BlockPos OWNER = new BlockPos(8, 64, 8);

    private interface Member {
        void run() throws Exception;
    }

    private CompanionSpawnSpotSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // The mod's own type can't be registered offline. Only its size and attributes are used here.
        @SuppressWarnings("unchecked")
        RegistrySupplier<EntityType<AutomatoneEntity>> type = (RegistrySupplier<EntityType<AutomatoneEntity>>)
                Proxy.newProxyInstance(CompanionSpawnSpotSelfTest.class.getClassLoader(),
                        new Class<?>[] {RegistrySupplier.class}, (proxy, method, arguments) -> EntityType.ZOMBIE);
        Player2NPC.AUTOMATONE = type;
        AssertionError failures = new AssertionError("Companion spawn spot self-test failed");
        run(failures, "choice on open ground", CompanionSpawnSpotSelfTest::choiceOnOpenGround);
        run(failures, "choice without a free spot", CompanionSpawnSpotSelfTest::choiceWithoutFreeSpot);
        run(failures, "many companions on flat ground", CompanionSpawnSpotSelfTest::flatGround);
        run(failures, "path blocks and slabs", CompanionSpawnSpotSelfTest::lowBlocks);
        run(failures, "nothing behind a wall", CompanionSpawnSpotSelfTest::behindWall);
        run(failures, "danger and water", CompanionSpawnSpotSelfTest::danger);
        run(failures, "sealed shelter", CompanionSpawnSpotSelfTest::sealedShelter);
        run(failures, "flying and swimming", CompanionSpawnSpotSelfTest::noGround);
        run(failures, "surrounded by lava", CompanionSpawnSpotSelfTest::lavaAllAround);
        run(failures, "unloaded chunks", CompanionSpawnSpotSelfTest::unloadedChunks);
        run(failures, "return to a taken spot", CompanionSpawnSpotSelfTest::returnToTakenSpot);
        run(failures, "return without another spot", CompanionSpawnSpotSelfTest::returnWithoutAnotherSpot);
        run(failures, "same spot, vanilla only", () -> comeApart(false));
        run(failures, "same spot", () -> comeApart(true));
        run(failures, "next to each other", CompanionSpawnSpotSelfTest::normalPush);
        if (failures.getSuppressed().length > 0) {
            throw failures;
        }
        System.out.println("Companion spawn spot self-test passed");
    }

    private static void run(AssertionError failures, String name, Member member) {
        try {
            member.run();
        } catch (Throwable failure) {
            failures.addSuppressed(new AssertionError(name, failure));
        }
    }

    private static void choiceOnOpenGround() {
        Set<Vec3> firstChoices = new HashSet<>();
        for (int seed = 0; seed < 200; seed++) {
            RandomSource random = RandomSource.create(seed);
            Set<Vec3> taken = new HashSet<>();
            for (int companion = 0; companion < 48; companion++) {
                Vec3 spot = CompanionSpawnSpot.choose(Vec3.atBottomCenterOf(OWNER), random,
                        block -> free(Vec3.atBottomCenterOf(block), taken), other -> !taken.contains(other));
                check(taken.add(spot), "a spot is given out once");
                check(spot.y == 64.0D, "at the owner's height while there is room");
                int distance = (int) Mth.absMax(spot.x - 8.5D, spot.z - 8.5D);
                check(distance == (companion < 8 ? 1 : companion < 24 ? 2 : 3), "nearest ring first, never the owner's block");
                if (companion == 0) {
                    firstChoices.add(spot);
                }
            }
        }
        check(firstChoices.size() == 8, "every side of the owner is chosen now and then");
    }

    private static void choiceWithoutFreeSpot() {
        Vec3 owner = new Vec3(8.4D, 64.0D, 8.7D);
        BlockPos onlyFree = OWNER.offset(0, 0, 1);
        for (int seed = 0; seed < 200; seed++) {
            RandomSource random = RandomSource.create(seed);
            Set<Vec3> taken = new HashSet<>();
            for (int companion = 0; companion < 11; companion++) {
                Vec3 spot = CompanionSpawnSpot.choose(owner, random,
                        block -> block.equals(onlyFree) ? free(Vec3.atBottomCenterOf(block), taken) : null,
                        other -> !taken.contains(other));
                check(taken.add(spot), "no spot twice, companion " + companion);
                double distance = Mth.absMax(spot.x - 8.5D, spot.z - 8.5D);
                check(companion == 0 ? spot.equals(Vec3.atBottomCenterOf(onlyFree))
                        : companion < 9 ? spot.y == 65.0D && distance == 1.0D
                        : companion == 9 ? spot.y == 65.0D && distance == 0.0D : spot.equals(owner),
                        "the free spot, then the blocks beside the owner one up, then the owner's own: " + spot);
            }
            check(CompanionSpawnSpot.choose(owner, random, block -> null, other -> false).equals(owner),
                    "a spawn never fails, not even when nothing fits");
        }
    }

    private static Vec3 free(Vec3 spot, Set<Vec3> taken) {
        return taken.contains(spot) ? null : spot;
    }

    private static void flatGround() throws Exception {
        for (int seed = 0; seed < 20; seed++) {
            Scene scene = new Scene(seed);
            for (int companion = 0; companion < 20; companion++) {
                Vec3 spot = scene.spawn().position();
                check(spot.y == 64.0D, "she stands on the ground");
            }
            scene.checkApart();
            // One that comes back to her owner doesn't count herself, and doesn't land in another one.
            AutomatoneEntity moved = scene.companions().get(3);
            moved.setPos(CompanionSpawnSpot.nextTo(scene.owner, moved));
            scene.checkApart();
        }
    }

    private static void lowBlocks() throws Exception {
        for (BlockState floor : List.of(Blocks.DIRT_PATH.defaultBlockState(), Blocks.STONE_SLAB.defaultBlockState())) {
            Scene scene = new Scene(1);
            scene.world.floor = floor;
            double height = 63.0D + floor.getCollisionShape(scene.world, BlockPos.ZERO).max(Direction.Axis.Y);
            scene.place(new Vec3(8.5D, height, 8.5D));
            for (int companion = 0; companion < 8; companion++) {
                check(scene.spawn().getY() == height, "she stands on " + floor);
            }
            scene.checkApart();
        }
    }

    /** A tunnel along z, one wide and two high, with a cave behind each wall. */
    private static void behindWall() throws Exception {
        Scene scene = new Scene(2);
        for (int x : new int[] {7, 9}) {
            for (int z = 0; z < 16; z++) {
                for (int y = 60; y < 70; y++) {
                    scene.world.blocks.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        for (int companion = 0; companion < 6; companion++) {
            check(scene.spawn().getX() == 8.5D, "in the tunnel with her owner");
        }
        scene.checkApart();
    }

    private static void danger() throws Exception {
        for (BlockState bad : List.of(Blocks.LAVA.defaultBlockState(), Blocks.WATER.defaultBlockState(),
                Blocks.MAGMA_BLOCK.defaultBlockState())) {
            Scene scene = new Scene(3);
            for (int x = 0; x < 8; x++) {
                for (int z = 0; z < 16; z++) {
                    scene.world.blocks.put(new BlockPos(x, 63, z), bad);
                }
            }
            for (int companion = 0; companion < 6; companion++) {
                check(scene.spawn().getX() > 9.0D, "not at or in " + bad);
            }
        }
    }

    /** One block wide and two high, with stone all around: never in the wall or the ceiling. */
    private static void sealedShelter() throws Exception {
        Scene scene = new Scene(9);
        scene.fill(4, 12, 60, 70, Blocks.STONE.defaultBlockState());
        for (BlockPos inside : List.of(OWNER, OWNER.above())) {
            scene.world.blocks.put(inside, Blocks.AIR.defaultBlockState());
        }
        Vec3 owner = new Vec3(8.4D, 64.0D, 8.65D);
        scene.place(owner);
        for (int companion = 0; companion < 3; companion++) {
            check(scene.spawn().position().equals(owner), "where the owner is");
        }
    }

    private static void noGround() throws Exception {
        for (boolean water : new boolean[] {false, true}) {
            Scene scene = new Scene(10);
            double height = water ? 64.0D : 90.0D;
            if (water) {
                scene.fill(0, 15, 60, 64, Blocks.WATER.defaultBlockState());
            }
            scene.place(new Vec3(8.5D, height, 8.5D));
            for (int companion = 0; companion < 8; companion++) {
                Vec3 spot = scene.spawn().position();
                check(spot.y == height + 1.0D && Mth.absMax(spot.x - 8.5D, spot.z - 8.5D) == 1.0D, "beside the owner");
            }
            scene.checkApart();
        }
    }

    /** The owner on a pillar, the lava right beside its top block or further down. */
    private static void lavaAllAround() throws Exception {
        for (int pillar : new int[] {1, 2, 9}) {
            Scene scene = new Scene(11);
            scene.world.floor = Blocks.LAVA.defaultBlockState();
            for (int y = 63; y < 63 + pillar; y++) {
                scene.world.blocks.put(new BlockPos(8, y, 8), Blocks.STONE.defaultBlockState());
            }
            scene.place(new Vec3(8.5D, 63.0D + pillar, 8.5D));
            for (int companion = 0; companion < 3; companion++) {
                AutomatoneEntity body = scene.spawn();
                check(body.getX() == 8.5D && body.getZ() == 8.5D, "on the owner's pillar, the only place without lava");
            }
        }
    }

    private static void unloadedChunks() throws Exception {
        // The owner is at the corner of the only loaded chunk. The fake level fails when another one is read.
        Scene scene = new Scene(4);
        scene.world.onlyChunk = new ChunkPos(0, 0);
        scene.place(new Vec3(1.5D, 64.0D, 1.5D));
        for (int companion = 0; companion < 6; companion++) {
            AutomatoneEntity body = scene.spawn();
            check(body.getX() > 1.0D && body.getZ() > 1.0D && body.getY() == 64.0D, "in the loaded chunk");
        }
        scene.checkApart();
        scene.place(new Vec3(0.0D, 64.0D, 0.0D));
        check(CompanionSpawnSpot.nextTo(scene.owner, null).y >= 64.0D, "at its very corner, without a look outside");
        scene.world.onlyChunk = new ChunkPos(5, 5);
        check(CompanionSpawnSpot.nextTo(scene.owner, null).equals(scene.owner.position()), "nothing loaded: where the owner is");
    }

    private static void returnToTakenSpot() throws Exception {
        Scene scene = new Scene(5);
        Vec3 saved = new Vec3(4.5D, 64.0D, 4.5D);
        DisconnectReturnReceipt receipt = scene.receipt("alpha", saved);
        check(scene.returnSpot(receipt).equals(saved), "a free spot is used exactly");
        AutomatoneEntity herself = scene.companion("alpha", saved);
        check(scene.returnSpot(receipt).equals(saved), "her own body is no obstacle");
        // Both logged out inside each other. The first to return moves away, the second stays.
        AutomatoneEntity other = scene.companion("beta", saved);
        Vec3 moved = scene.returnSpot(receipt);
        check(!moved.equals(saved) && moved.distanceTo(saved) < 3.0D, "a spot nearby");
        herself.setPos(moved);
        check(scene.returnSpot(scene.receipt("beta", saved)).equals(saved), "the second one stays");
        scene.checkApart();
        // At the edge of the only loaded chunk: the second choice loads no other one.
        scene.world.onlyChunk = new ChunkPos(0, 0);
        Vec3 edge = new Vec3(1.5D, 64.0D, 1.5D);
        other.setPos(edge);
        check(!scene.returnSpot(scene.receipt("alpha", edge)).equals(edge), "a free spot in the same chunk");
        other.setPos(saved.add(0.55D, 0.0D, 0.0D));
        herself.setPos(saved);
        check(scene.returnSpot(receipt).equals(saved), "shoulder to shoulder is no obstacle");
    }

    private static void returnWithoutAnotherSpot() throws Exception {
        Scene scene = new Scene(6);
        scene.world.floor = Blocks.LAVA.defaultBlockState();
        Vec3 saved = new Vec3(4.5D, 80.0D, 4.5D);
        for (int x = 3; x <= 5; x++) {
            for (int z = 3; z <= 5; z++) {
                for (int y = 79; y < 90; y++) {
                    if (x != 4 || z != 4 || y == 79) {
                        scene.world.blocks.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                    }
                }
            }
        }
        scene.companion("beta", saved);
        check(scene.returnSpot(scene.receipt("alpha", saved)).equals(saved), "the exact spot, as before");
    }

    /** Vanilla alone leaves two at the very same spot there. With the companion's own push they come apart. */
    private static void comeApart(boolean ownPush) throws Exception {
        for (double apart : new double[] {0.0D, 0.005D}) {
            Scene scene = new Scene(7);
            AutomatoneEntity first = scene.companion("alpha", new Vec3(4.5D, 64.0D, 4.5D));
            AutomatoneEntity second = scene.companion("beta", new Vec3(4.5D + apart, 64.0D, 4.5D));
            for (int tick = 0; tick < 200; tick++) {
                for (AutomatoneEntity body : List.of(first, second)) {
                    AutomatoneEntity other = body == first ? second : first;
                    // The move and ground friction of vanilla's travel, then its pushing.
                    body.setPos(body.position().add(body.getDeltaMovement()));
                    body.setDeltaMovement(body.getDeltaMovement().scale(0.546D));
                    if (body.getBoundingBox().intersects(other.getBoundingBox())) {
                        if (ownPush) {
                            body.doPush(other);
                        } else {
                            other.push(body);
                        }
                    }
                }
            }
            boolean inside = first.getBoundingBox().deflate(0.05D).intersects(second.getBoundingBox());
            check(inside != ownPush, "after 10 seconds " + first.position() + " and " + second.position());
            check(first.position().distanceTo(second.position()) < 2.0D, "a small push");
        }
    }

    private static void normalPush() throws Exception {
        Scene scene = new Scene(8);
        AutomatoneEntity first = scene.companion("alpha", new Vec3(4.5D, 64.0D, 4.5D));
        AutomatoneEntity second = scene.companion("beta", new Vec3(4.7D, 64.0D, 4.6D));
        second.push(first);
        Vec3 vanilla = first.getDeltaMovement();
        first.setDeltaMovement(Vec3.ZERO);
        first.doPush(second);
        check(vanilla.lengthSqr() > 0.0D && first.getDeltaMovement().equals(vanilla), "vanilla's own push, nothing more");
    }

    private static final class Scene {
        final FlatWorld world = stub(FlatWorld.class);
        final TestOwner owner = stub(TestOwner.class);
        final UUID ownerUuid = UUID.randomUUID();
        int spawned;

        Scene(int seed) throws Exception {
            world.blocks = new HashMap<>();
            world.entities = new ArrayList<>();
            world.floor = Blocks.STONE.defaultBlockState();
            world.border = new WorldBorder();
            world.chunks = stub(FlatChunks.class);
            world.chunks.world = world;
            world.chunks.chunk = stub(LevelChunk.class);
            owner.world = world;
            owner.uuid = ownerUuid;
            owner.randomSource = RandomSource.create(seed);
            place(Vec3.atBottomCenterOf(OWNER));
            world.entities.add(owner);
        }

        void place(Vec3 position) throws Exception {
            field(Entity.class, "position").set(owner, position);
            field(Entity.class, "blockPosition").set(owner, BlockPos.containing(position));
            field(Entity.class, "bb").set(owner, AABB.ofSize(position.add(0.0D, 0.9D, 0.0D), 0.6D, 1.8D, 0.6D));
            field(Entity.class, "eyeHeight").setFloat(owner, 1.62F);
        }

        void fill(int from, int to, int bottom, int top, BlockState state) {
            BlockPos.betweenClosed(from, bottom, from, to, top, to)
                    .forEach(pos -> world.blocks.put(pos.immutable(), state));
        }

        AutomatoneEntity companion(String id, Vec3 position) {
            AutomatoneEntity body = new AutomatoneEntity(world,
                    new Character(id, id, id, "", "", "", new String[0]), owner, SpawnReason.RETURNING, null, true, true);
            body.setPos(position);
            world.entities.add(body);
            return body;
        }

        /** As the manager does it: the spot first, then the body. */
        AutomatoneEntity spawn() {
            Vec3 spot = CompanionSpawnSpot.nextTo(owner, null);
            return companion("companion-" + spawned++, spot);
        }

        List<AutomatoneEntity> companions() {
            return world.entities.stream().filter(entity -> entity != owner).map(AutomatoneEntity.class::cast).toList();
        }

        DisconnectReturnReceipt receipt(String characterId, Vec3 position) {
            return new DisconnectReturnReceipt(ownerUuid, characterId, UUID.randomUUID(), UUID.randomUUID(),
                    "minecraft:overworld", position.x(), position.y(), position.z(), 0.0F, 0.0F,
                    DisconnectReturnReceipt.CaptureKind.EXACT_LOADED,
                    DisconnectReturnReceipt.DisconnectCause.OWNER_LOGOUT,
                    DisconnectReturnReceipt.Eligibility.AUTO_JOIN);
        }

        Vec3 returnSpot(DisconnectReturnReceipt receipt) {
            CompanionReturnPositionResolver.Result result = CompanionReturnPositionResolver.resolve(world, receipt);
            check(result.valid(), "a return target: " + result.kind() + " " + result.reason());
            return result.target().position();
        }

        void checkApart() {
            for (Entity one : world.entities) {
                for (Entity two : world.entities) {
                    check(one == two || !one.getBoundingBox().intersects(two.getBoundingBox()),
                            "inside each other: " + one.position() + " and " + two.position());
                }
            }
        }
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /** Skips constructors that need a running server. Only the overridden members are used. */
    private static <T> T stub(Class<T> type) {
        try {
            return type.cast(((Unsafe) field(Unsafe.class, "theUnsafe").get(null)).allocateInstance(type));
        } catch (ReflectiveOperationException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static final class TestOwner extends ServerPlayer {
        FlatWorld world;
        UUID uuid;
        RandomSource randomSource;

        private TestOwner() {
            super(null, null, null, null);
        }

        @Override public UUID getUUID() { return uuid; }
        @Override public ServerLevel level() { return world; }
        @Override public ServerLevel serverLevel() { return world; }
        @Override public RandomSource getRandom() { return randomSource; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isDescending() { return false; }
        @Override public boolean canBeCollidedWith() { return false; }
        @Override public ItemStack getMainHandItem() { return ItemStack.EMPTY; }
    }

    /** One layer of floor on y 63 with air above it, and the blocks that a test adds. */
    private static final class FlatWorld extends ServerLevel {
        Map<BlockPos, BlockState> blocks;
        List<Entity> entities;
        BlockState floor;
        WorldBorder border;
        FlatChunks chunks;
        /** When set, all other chunks are unloaded. */
        ChunkPos onlyChunk;

        private FlatWorld() {
            super(null, null, null, null, null, null, null, false, 0, null, false, null);
        }

        boolean loaded(int chunkX, int chunkZ) {
            return onlyChunk == null || onlyChunk.equals(new ChunkPos(chunkX, chunkZ));
        }

        @Override public BlockState getBlockState(BlockPos pos) {
            check(loaded(pos.getX() >> 4, pos.getZ() >> 4), "a block of an unloaded chunk was read: " + pos);
            return blocks.getOrDefault(pos, pos.getY() == 63 ? floor : Blocks.AIR.defaultBlockState());
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockGetter getChunkForCollisions(int x, int z) { return this; }
        @Override public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
            check(loaded(x, z), "a chunk was loaded");
            return chunks.chunk;
        }
        @Override public boolean areEntitiesLoaded(long chunk) { return true; }
        @Override public ServerChunkCache getChunkSource() { return chunks; }
        @Override public WorldBorder getWorldBorder() { return border; }
        @Override public int getMinBuildHeight() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public RegistryAccess registryAccess() { return RegistryAccess.EMPTY; }
        @Override public List<Entity> getEntities(Entity except, AABB area, Predicate<? super Entity> filter) {
            return entities.stream().filter(entity -> entity != except && entity.getBoundingBox().intersects(area))
                    .filter(filter).toList();
        }
        @Override public <T extends Entity> List<T> getEntities(
                EntityTypeTest<Entity, T> type, AABB area, Predicate<? super T> filter) {
            List<T> found = new ArrayList<>();
            for (Entity entity : getEntities((Entity) null, area, entity -> true)) {
                T match = type.tryCast(entity);
                if (match != null && filter.test(match)) {
                    found.add(match);
                }
            }
            return found;
        }
    }

    private static final class FlatChunks extends ServerChunkCache {
        FlatWorld world;
        LevelChunk chunk;

        private FlatChunks() {
            super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        }

        @Override public LevelChunk getChunkNow(int x, int z) { return world.loaded(x, z) ? chunk : null; }
    }
}
