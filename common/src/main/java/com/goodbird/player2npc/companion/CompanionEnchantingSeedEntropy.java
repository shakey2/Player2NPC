package com.goodbird.player2npc.companion;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.Supplier;
import net.minecraft.util.RandomSource;

/**
 * Private per-canonical-key entropy for initial and prepared enchanting seeds.
 *
 * <p>The stream is created once when a key is first materialized and is never seeded from a UUID,
 * transaction/token/offer, persisted old seed, table RNG, or model data.  The transaction record
 * retains the selected draw; recovery therefore never calls this service.
 */
public final class CompanionEnchantingSeedEntropy {
    private final Supplier<? extends RandomSource> streamFactory;
    private final Map<CompanionExperienceKey, RandomSource> streams = new HashMap<>();

    public CompanionEnchantingSeedEntropy() {
        this(RandomSource::create);
    }

    /** Package-visible deterministic seam; production callers use the no-arg constructor. */
    CompanionEnchantingSeedEntropy(Supplier<? extends RandomSource> streamFactory) {
        this.streamFactory = Objects.requireNonNull(streamFactory, "streamFactory");
    }

    /** Returns one stream-owned seed for a materialization or prepared transaction. */
    public synchronized int nextSeedForPreparedTransaction(CompanionExperienceKey key) {
        Objects.requireNonNull(key, "key");
        RandomSource stream = streams.computeIfAbsent(key, ignored -> {
            RandomSource created = streamFactory.get();
            if (created == null) {
                throw new IllegalStateException("entropy stream unavailable");
            }
            return created;
        });
        return stream.nextInt();
    }

    /** Nonthrowing boundary used by fail-closed state materialization. */
    public synchronized OptionalInt tryNextSeedForPreparedTransaction(CompanionExperienceKey key) {
        try {
            return OptionalInt.of(nextSeedForPreparedTransaction(key));
        } catch (RuntimeException unavailable) {
            return OptionalInt.empty();
        }
    }

    public synchronized int streamCount() {
        return streams.size();
    }

    /** Evicts only a fully quiescent key (server/lifecycle integration owns that precondition). */
    public synchronized boolean evict(CompanionExperienceKey key) {
        return key != null && streams.remove(key) != null;
    }

    public synchronized void clear() {
        streams.clear();
    }
}
