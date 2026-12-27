package com.goodbird.player2npc.companion;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

/**
 * Immutable, bounded schema-1 enchanting transaction and the schema-v2 XP image carried by it.
 *
 * <p>This class deliberately has no entity, inventory, PlayerEngine, or model dependency.  A
 * transaction is an absolute before/after receipt: once PREPARED has been promoted, recovery uses
 * these bytes and never reruns a hook, random draw, or resource mutation.
 */
public final class CompanionEnchantTransaction {
    public static final int SCHEMA_VERSION = 1;
    public static final int EXPERIENCE_SCHEMA_VERSION = 2;
    public static final int SHA256_LENGTH = 32;
    /** Hard upper bound for one encoded NBT image.  Inventory integration may impose a lower bound. */
    public static final int MAX_IMAGE_BYTES = 1_048_576;
    public static final int MAX_DIMENSION_ASCII_CHARS = 128;
    public static final int MAX_TARGET_SLOT = 4095;
    public static final int MAX_DISPLAYED_COST = Integer.MAX_VALUE;

    /** The phase is a receipt optimisation; before/after image comparison remains authority. */
    public enum Phase {
        PREPARED("PREPARED"),
        XP_PROMOTED("XP_PROMOTED"),
        INVENTORY_PROMOTED("INVENTORY_PROMOTED"),
        LIVE_APPLIED("LIVE_APPLIED"),
        COMMITTED("COMMITTED");

        private final String token;

        Phase(String token) {
            this.token = token;
        }

        public String token() {
            return token;
        }

        public static Phase parse(String token) {
            if (token == null) {
                throw new IllegalArgumentException("unknown transaction phase");
            }
            for (Phase phase : values()) {
                if (phase.token.equals(token)) {
                    return phase;
                }
            }
            throw new IllegalArgumentException("unknown transaction phase");
        }

        public boolean atLeast(Phase other) {
            return ordinal() >= other.ordinal();
        }
    }

    /** Exact durable identity.  Entity UUIDs and names are intentionally absent. */
    public record Identity(UUID ownerUuid, String characterId, UUID stateGeneration,
            UUID transactionId) {
        public Identity {
            ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid");
            stateGeneration = Objects.requireNonNull(stateGeneration, "stateGeneration");
            transactionId = Objects.requireNonNull(transactionId, "transactionId");
            CompanionExperienceKey canonical = new CompanionExperienceKey(ownerUuid, characterId);
            characterId = canonical.characterId();
        }

        public CompanionExperienceKey key() {
            return new CompanionExperienceKey(ownerUuid, characterId);
        }
    }

    /** Frozen offer binding retained only in the local WAL, never sent to the model. */
    public record OfferProof(byte[] tokenDigest, String dimension, int tableX, int tableY, int tableZ,
            int targetSlot, int expectedSeed, int row, int rowCharge, int displayedCost,
            long reloadGeneration) {
        public OfferProof {
            tokenDigest = checkedDigest(tokenDigest, "tokenDigest");
            dimension = boundedAscii(dimension, MAX_DIMENSION_ASCII_CHARS, "dimension");
            if (targetSlot < 0 || targetSlot > MAX_TARGET_SLOT) {
                throw new IllegalArgumentException("target slot out of bounds");
            }
            if (row < 0 || row > 2 || rowCharge != row + 1) {
                throw new IllegalArgumentException("invalid row charge");
            }
            if (displayedCost < 0 || displayedCost > MAX_DISPLAYED_COST) {
                throw new IllegalArgumentException("invalid displayed cost");
            }
            if (reloadGeneration <= 0L) {
                throw new IllegalArgumentException("reload generation must be positive");
            }
        }

        @Override
        public byte[] tokenDigest() {
            return tokenDigest.clone();
        }
    }

    /** Ordered proof digests for target/table/candidate/hidden-result recomputation. */
    public record DeterministicProof(byte[] targetStackDigest, byte[] tablePowerFingerprintDigest,
            byte[] candidateDigest, byte[] hiddenResultDigest) {
        public DeterministicProof {
            targetStackDigest = checkedDigest(targetStackDigest, "targetStackDigest");
            tablePowerFingerprintDigest = checkedDigest(tablePowerFingerprintDigest,
                    "tablePowerFingerprintDigest");
            candidateDigest = checkedDigest(candidateDigest, "candidateDigest");
            hiddenResultDigest = checkedDigest(hiddenResultDigest, "hiddenResultDigest");
        }

        @Override
        public byte[] targetStackDigest() {
            return targetStackDigest.clone();
        }

        @Override
        public byte[] tablePowerFingerprintDigest() {
            return tablePowerFingerprintDigest.clone();
        }

        @Override
        public byte[] candidateDigest() {
            return candidateDigest.clone();
        }

        @Override
        public byte[] hiddenResultDigest() {
            return hiddenResultDigest.clone();
        }
    }

    /**
     * A detached canonical NBT image.  The digest is SHA-256 over a four-byte length prefix plus
     * the exact NBT bytes, so equal images have an unambiguous comparison even when concatenated in
     * a fault fixture.  Both the bytes and digest are copied at every boundary.
     */
    public static final class Image {
        private final byte[] bytes;
        private final byte[] digest;

        private Image(byte[] bytes, byte[] digest) {
            this.bytes = bytes.clone();
            this.digest = digest.clone();
        }

        public static Image fromTag(CompoundTag tag) {
            Objects.requireNonNull(tag, "tag");
            byte[] bytes = encodeTag(tag);
            return new Image(bytes, CompanionEnchantTransaction.digest(bytes));
        }

        public static Image fromBytes(byte[] bytes) {
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
                throw new IllegalArgumentException("image bytes out of bounds");
            }
            byte[] copy = bytes.clone();
            // Decode now, rather than allowing malformed bytes to become durable authority.
            decodeTag(copy);
            return new Image(copy, CompanionEnchantTransaction.digest(copy));
        }

        static Image fromBytesAndDigest(byte[] bytes, byte[] expectedDigest) {
            Image image = fromBytes(bytes);
            if (!MessageDigest.isEqual(image.digest, checkedDigest(expectedDigest, "digest"))) {
                throw new IllegalArgumentException("image digest mismatch");
            }
            return image;
        }

        public byte[] bytes() {
            return bytes.clone();
        }

        public byte[] digest() {
            return digest.clone();
        }

        public CompoundTag tag() {
            return decodeTag(bytes);
        }

        public boolean matches(Image other) {
            return other != null && MessageDigest.isEqual(digest, other.digest)
                    && Arrays.equals(bytes, other.bytes);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Image image && matches(image);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(digest);
        }
    }

    /**
     * The complete schema-v2 absolute XP image.  It is also used by the XP foundation integration
     * during serial handoff; no independent store or mutator is created here.
     */
    public static final class ExperienceStateV2 {
        private static final Set<String> REQUIRED_KEYS = Set.of(
                "ExperienceSchemaVersion", "OwnerUUID", "CharacterId", "ExperienceLevel",
                "ExperienceProgressBits", "TotalExperience", "EnchantmentSeed", "StateGeneration",
                "Revision");
        private static final String KEY_LAST_TX = "LastCommittedEnchantTransaction";

        private final UUID ownerUuid;
        private final String characterId;
        private final int experienceLevel;
        private final int experienceProgressBits;
        private final int totalExperience;
        private final int enchantmentSeed;
        private final UUID stateGeneration;
        private final long revision;
        private final UUID lastCommittedEnchantTransaction;

        public ExperienceStateV2(UUID ownerUuid, String characterId, int experienceLevel,
                int experienceProgressBits, int totalExperience, int enchantmentSeed,
                UUID stateGeneration, long revision, UUID lastCommittedEnchantTransaction) {
            ownerUuid = Objects.requireNonNull(ownerUuid, "ownerUuid");
            CompanionExperienceKey canonical = new CompanionExperienceKey(ownerUuid, characterId);
            this.ownerUuid = ownerUuid;
            this.characterId = canonical.characterId();
            if (experienceLevel < 0 || totalExperience < 0 || revision < 0) {
                throw new IllegalArgumentException("negative XP state field");
            }
            validateProgressBits(experienceProgressBits);
            this.experienceLevel = experienceLevel;
            this.experienceProgressBits = experienceProgressBits;
            this.totalExperience = totalExperience;
            this.enchantmentSeed = enchantmentSeed;
            this.stateGeneration = Objects.requireNonNull(stateGeneration, "stateGeneration");
            this.revision = revision;
            this.lastCommittedEnchantTransaction = lastCommittedEnchantTransaction;
        }

        public static ExperienceStateV2 zero(CompanionExperienceKey key, UUID stateGeneration,
                int seed) {
            Objects.requireNonNull(key, "key");
            return new ExperienceStateV2(key.ownerUuid(), key.characterId(), 0, 0, 0, seed,
                    stateGeneration, 0L, null);
        }

        /** Exact schema-1 migration; the caller supplies the one private-stream seed and generation. */
        public static ExperienceStateV2 migrateV1(CompoundTag v1, CompanionExperienceKey key,
                UUID stateGeneration, int seed) {
            Objects.requireNonNull(v1, "v1");
            Objects.requireNonNull(key, "key");
            if (!exactKeys(v1, Set.of("ExperienceSchemaVersion", "OwnerUUID", "CharacterId",
                    "TotalExperience"))
                    || v1.getInt("ExperienceSchemaVersion") != 1
                    || !v1.hasUUID("OwnerUUID")
                    || !key.ownerUuid().equals(v1.getUUID("OwnerUUID"))
                    || !v1.contains("CharacterId", 8)
                    || !key.characterId().equals(v1.getString("CharacterId"))
                    || !v1.contains("TotalExperience", 3)) {
                throw new IllegalArgumentException("invalid schema-1 XP image");
            }
            int total = v1.getInt("TotalExperience");
            if (total < 0) {
                throw new IllegalArgumentException("negative schema-1 XP");
            }
            int level = CompanionExperienceMath.levelForTotalExperience(total);
            long threshold = CompanionExperienceMath.cumulativeThresholdForLevel(level);
            int nextCost = CompanionExperienceMath.nextLevelCost(level);
            int remainder = (int) Math.max(0L, (long) total - threshold);
            float progress = (float) remainder / (float) nextCost;
            int bits = Float.floatToRawIntBits(progress);
            validateProgressBits(bits);
            return new ExperienceStateV2(key.ownerUuid(), key.characterId(), level, bits, total,
                    seed, stateGeneration, 0L, null);
        }

        /** Exact migration seam used by serial integration: one private-stream draw only. */
        public static ExperienceStateV2 migrateV1(CompoundTag v1, CompanionExperienceKey key,
                UUID stateGeneration, CompanionEnchantingSeedEntropy entropy) {
            Objects.requireNonNull(entropy, "entropy");
            return migrateV1(v1, key, stateGeneration,
                    entropy.nextSeedForPreparedTransaction(key));
        }

        public static ExperienceStateV2 fromTag(CompoundTag tag, CompanionExperienceKey key) {
            Objects.requireNonNull(tag, "tag");
            Objects.requireNonNull(key, "key");
            Set<String> allowed = new HashSet<>(REQUIRED_KEYS);
            allowed.add(KEY_LAST_TX);
            if (!allowed.containsAll(tag.getAllKeys())
                    || !tag.getAllKeys().containsAll(REQUIRED_KEYS)
                    || !tag.contains("ExperienceSchemaVersion", 3)
                    || tag.getInt("ExperienceSchemaVersion") != EXPERIENCE_SCHEMA_VERSION
                    || !tag.hasUUID("OwnerUUID")
                    || !key.ownerUuid().equals(tag.getUUID("OwnerUUID"))
                    || !tag.contains("CharacterId", 8)
                    || !key.characterId().equals(tag.getString("CharacterId"))
                    || !tag.contains("ExperienceLevel", 3)
                    || !tag.contains("ExperienceProgressBits", 3)
                    || !tag.contains("TotalExperience", 3)
                    || !tag.contains("EnchantmentSeed", 3)
                    || !tag.hasUUID("StateGeneration")
                    || !tag.contains("Revision", 4)) {
                throw new IllegalArgumentException("invalid schema-2 XP image");
            }
            UUID last = null;
            if (tag.contains(KEY_LAST_TX)) {
                if (!tag.hasUUID(KEY_LAST_TX)) {
                    throw new IllegalArgumentException("invalid last transaction marker");
                }
                last = tag.getUUID(KEY_LAST_TX);
            }
            return new ExperienceStateV2(key.ownerUuid(), key.characterId(),
                    tag.getInt("ExperienceLevel"), tag.getInt("ExperienceProgressBits"),
                    tag.getInt("TotalExperience"), tag.getInt("EnchantmentSeed"),
                    tag.getUUID("StateGeneration"), tag.getLong("Revision"), last);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("ExperienceSchemaVersion", EXPERIENCE_SCHEMA_VERSION);
            tag.putUUID("OwnerUUID", ownerUuid);
            tag.putString("CharacterId", characterId);
            tag.putInt("ExperienceLevel", experienceLevel);
            tag.putInt("ExperienceProgressBits", experienceProgressBits);
            tag.putInt("TotalExperience", totalExperience);
            tag.putInt("EnchantmentSeed", enchantmentSeed);
            tag.putUUID("StateGeneration", stateGeneration);
            tag.putLong("Revision", revision);
            if (lastCommittedEnchantTransaction != null) {
                tag.putUUID(KEY_LAST_TX, lastCommittedEnchantTransaction);
            }
            return tag;
        }

        /** Applies one positive reward using the exact vanilla float operation order. */
        public ExperienceStateV2 reward(long delta) {
            if (delta <= 0L || delta > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("reward must be positive and bounded");
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("XP revision exhausted");
            }
            float progress = Float.intBitsToFloat(experienceProgressBits);
            int level = experienceLevel;
            int points = (int) delta;
            progress = progress + (float) points / (float) CompanionExperienceMath.nextLevelCost(level);
            while (progress >= 1.0F) {
                progress = (progress - 1.0F) * CompanionExperienceMath.nextLevelCost(level);
                level = Math.addExact(level, 1);
                progress = progress / CompanionExperienceMath.nextLevelCost(level);
            }
            return new ExperienceStateV2(ownerUuid, characterId, level,
                    Float.floatToRawIntBits(progress), CompanionExperienceMath.saturatingAdd(
                            totalExperience, delta), enchantmentSeed, stateGeneration, revision + 1L,
                    lastCommittedEnchantTransaction);
        }

        /** Spends exactly row+1 whole levels and rotates to the already selected next seed. */
        public ExperienceStateV2 spend(int rowCharge, int nextSeed, UUID transactionId) {
            if (rowCharge < 1 || rowCharge > 3 || experienceLevel < rowCharge) {
                throw new IllegalArgumentException("insufficient level for spend");
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("XP revision exhausted");
            }
            return new ExperienceStateV2(ownerUuid, characterId, experienceLevel - rowCharge,
                    experienceProgressBits, totalExperience, nextSeed, stateGeneration, revision + 1L,
                    Objects.requireNonNull(transactionId, "transactionId"));
        }

        public UUID ownerUuid() {
            return ownerUuid;
        }

        public String characterId() {
            return characterId;
        }

        public int experienceLevel() {
            return experienceLevel;
        }

        public int experienceProgressBits() {
            return experienceProgressBits;
        }

        public float experienceProgress() {
            return Float.intBitsToFloat(experienceProgressBits);
        }

        public int totalExperience() {
            return totalExperience;
        }

        public int enchantmentSeed() {
            return enchantmentSeed;
        }

        public UUID stateGeneration() {
            return stateGeneration;
        }

        public long revision() {
            return revision;
        }

        public UUID lastCommittedEnchantTransaction() {
            return lastCommittedEnchantTransaction;
        }

        public Projection projection() {
            double tenthPercent = Math.floor((double) experienceProgress() * 1000.0D) / 10.0D;
            return new Projection(Integer.toString(experienceLevel),
                    String.format(Locale.ROOT, "%.1f%%", tenthPercent),
                    Integer.toString(totalExperience), "ready");
        }

        public record Projection(String level, String progress, String lifetimeExperience,
                String availability) {
            public Projection {
                level = boundedDecimal(level, "level");
                progress = boundedAscii(progress, 16, "progress");
                lifetimeExperience = boundedDecimal(lifetimeExperience, "lifetimeExperience");
                availability = "ready".equals(availability) ? availability : "unavailable";
            }
        }
    }

    private final Identity identity;
    private final Phase phase;
    private final long createdServerTick;
    private final OfferProof offerProof;
    private final DeterministicProof deterministicProof;
    private final Image experienceBefore;
    private final Image experienceAfter;
    private final Image inventoryBefore;
    private final Image inventoryAfter;

    private CompanionEnchantTransaction(Identity identity, Phase phase, long createdServerTick,
            OfferProof offerProof, DeterministicProof deterministicProof, Image experienceBefore,
            Image experienceAfter, Image inventoryBefore, Image inventoryAfter) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.phase = Objects.requireNonNull(phase, "phase");
        if (createdServerTick < 0L) {
            throw new IllegalArgumentException("created tick must be nonnegative");
        }
        this.createdServerTick = createdServerTick;
        this.offerProof = Objects.requireNonNull(offerProof, "offerProof");
        this.deterministicProof = Objects.requireNonNull(deterministicProof, "deterministicProof");
        this.experienceBefore = Objects.requireNonNull(experienceBefore, "experienceBefore");
        this.experienceAfter = Objects.requireNonNull(experienceAfter, "experienceAfter");
        this.inventoryBefore = Objects.requireNonNull(inventoryBefore, "inventoryBefore");
        this.inventoryAfter = Objects.requireNonNull(inventoryAfter, "inventoryAfter");
        ExperienceStateV2 before = ExperienceStateV2.fromTag(experienceBefore.tag(), identity.key());
        ExperienceStateV2 after = ExperienceStateV2.fromTag(experienceAfter.tag(), identity.key());
        if (!before.stateGeneration().equals(identity.stateGeneration())
                || !after.stateGeneration().equals(identity.stateGeneration())
                || !identity.transactionId().equals(after.lastCommittedEnchantTransaction())) {
            throw new IllegalArgumentException("XP images do not bind transaction identity");
        }
        if (before.revision() == Long.MAX_VALUE
                || after.revision() != before.revision() + 1L
                || after.totalExperience() != before.totalExperience()
                || after.experienceProgressBits() != before.experienceProgressBits()
                || after.experienceLevel() != before.experienceLevel() - offerProof.rowCharge()) {
            throw new IllegalArgumentException("XP images are not an exact enchant spend");
        }
        // Inventory images must be valid complete compounds; their schema/identity is owned by the
        // existing canonical inventory authority and is intentionally not duplicated here.
        inventoryBefore.tag();
        inventoryAfter.tag();
    }

    public static CompanionEnchantTransaction prepared(Identity identity, long createdServerTick,
            OfferProof offerProof, DeterministicProof deterministicProof, Image experienceBefore,
            Image experienceAfter, Image inventoryBefore, Image inventoryAfter) {
        return new CompanionEnchantTransaction(identity, Phase.PREPARED, createdServerTick,
                offerProof, deterministicProof, experienceBefore, experienceAfter, inventoryBefore,
                inventoryAfter);
    }

    public CompanionEnchantTransaction withPhase(Phase newPhase) {
        Objects.requireNonNull(newPhase, "newPhase");
        if (newPhase.ordinal() < phase.ordinal()) {
            throw new IllegalArgumentException("transaction phase cannot move backwards");
        }
        return new CompanionEnchantTransaction(identity, newPhase, createdServerTick, offerProof,
                deterministicProof, experienceBefore, experienceAfter, inventoryBefore, inventoryAfter);
    }

    public Identity identity() {
        return identity;
    }

    public Phase phase() {
        return phase;
    }

    public long createdServerTick() {
        return createdServerTick;
    }

    public OfferProof offerProof() {
        return offerProof;
    }

    public DeterministicProof deterministicProof() {
        return deterministicProof;
    }

    public Image experienceBefore() {
        return experienceBefore;
    }

    public Image experienceAfter() {
        return experienceAfter;
    }

    public Image inventoryBefore() {
        return inventoryBefore;
    }

    public Image inventoryAfter() {
        return inventoryAfter;
    }

    /** Stable binary digest helper for ordered proof fields. */
    public static byte[] digest(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("digest input too large");
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update((byte) (bytes.length >>> 24));
            sha.update((byte) (bytes.length >>> 16));
            sha.update((byte) (bytes.length >>> 8));
            sha.update((byte) bytes.length);
            sha.update(bytes);
            return sha.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Length-prefixes a SHA-256 digest as required by the WAL binary field contract. */
    public static byte[] lengthPrefixedDigest(byte[] digest) {
        byte[] checked = checkedDigest(digest, "digest");
        byte[] result = new byte[Integer.BYTES + checked.length];
        result[0] = 0;
        result[1] = 0;
        result[2] = 0;
        result[3] = (byte) checked.length;
        System.arraycopy(checked, 0, result, Integer.BYTES, checked.length);
        return result;
    }

    static byte[] checkedDigest(byte[] digest, String name) {
        if (digest == null || digest.length != SHA256_LENGTH) {
            throw new IllegalArgumentException(name + " must be SHA-256");
        }
        return digest.clone();
    }

    private static String boundedAscii(String value, int max, String name) {
        Objects.requireNonNull(value, name);
        if (value.isEmpty() || value.length() > max) {
            throw new IllegalArgumentException(name + " out of bounds");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                throw new IllegalArgumentException(name + " must be bounded ASCII");
            }
        }
        return value;
    }

    private static String boundedDecimal(String value, String name) {
        boundedAscii(value, 32, name);
        if (!value.matches("[0-9]+")) {
            throw new IllegalArgumentException(name + " must be decimal");
        }
        return value;
    }

    private static void validateProgressBits(int bits) {
        if (bits == 0x80000000) {
            throw new IllegalArgumentException("negative zero progress");
        }
        float value = Float.intBitsToFloat(bits);
        if (!Float.isFinite(value) || value < 0.0F || value >= 1.0F) {
            throw new IllegalArgumentException("progress out of bounds");
        }
    }

    private static boolean exactKeys(CompoundTag tag, Set<String> allowed) {
        return tag != null && allowed.containsAll(tag.getAllKeys())
                && tag.getAllKeys().size() == allowed.size();
    }

    static byte[] encodeTag(CompoundTag tag) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                NbtIo.write(tag.copy(), output);
            }
            byte[] encoded = bytes.toByteArray();
            if (encoded.length == 0 || encoded.length > MAX_IMAGE_BYTES) {
                throw new IllegalArgumentException("encoded NBT image out of bounds");
            }
            return encoded;
        } catch (IOException failure) {
            throw new IllegalArgumentException("could not encode NBT image", failure);
        }
    }

    static CompoundTag decodeTag(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("encoded NBT image out of bounds");
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            CompoundTag tag = NbtIo.read(input);
            if (input.available() != 0) {
                throw new IllegalArgumentException("trailing NBT bytes");
            }
            return tag;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("malformed NBT image", failure);
        }
    }

    /** Compact helper used by storage to encode a tag field with an explicit length prefix. */
    static byte[] lengthPrefixedBytes(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("image length out of bounds");
        }
        byte[] packed = new byte[Integer.BYTES + bytes.length];
        packed[0] = (byte) (bytes.length >>> 24);
        packed[1] = (byte) (bytes.length >>> 16);
        packed[2] = (byte) (bytes.length >>> 8);
        packed[3] = (byte) bytes.length;
        System.arraycopy(bytes, 0, packed, Integer.BYTES, bytes.length);
        return packed;
    }

    static byte[] unpackLengthPrefixedBytes(byte[] packed) {
        if (packed == null || packed.length < Integer.BYTES) {
            throw new IllegalArgumentException("missing length prefix");
        }
        int length = ((packed[0] & 0xFF) << 24) | ((packed[1] & 0xFF) << 16)
                | ((packed[2] & 0xFF) << 8) | (packed[3] & 0xFF);
        if (length < 0 || length > MAX_IMAGE_BYTES || length != packed.length - Integer.BYTES) {
            throw new IllegalArgumentException("invalid length prefix");
        }
        return Arrays.copyOfRange(packed, Integer.BYTES, packed.length);
    }
}
