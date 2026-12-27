//
// Source code recreated from a .class file by IntelliJ IDEA
// (powered by FernFlower decompiler)
//

package com.goodbird.player2npc.companion;

import com.player2.playerengine.player2api.Character;
import com.goodbird.player2npc.Player2NPC;
import com.goodbird.player2npc.network.AutomatonEquipmentSyncPacket;
import com.goodbird.player2npc.network.AutomatonSpawnPacket;
import com.player2.playerengine.FollowMode;
import com.player2.playerengine.automaton.api.entity.IAutomatone;
import com.player2.playerengine.automaton.api.entity.IHungerManagerProvider;
import com.player2.playerengine.automaton.api.entity.IInteractionManagerProvider;
import com.player2.playerengine.automaton.api.entity.IInventoryProvider;
import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingPortProvider;
import com.player2.playerengine.automaton.api.enchanting.CompanionEnchantingStatePort;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardPort;
import com.player2.playerengine.automaton.api.experience.CompanionExperienceRewardProvider;
import com.player2.playerengine.automaton.api.entity.LivingEntityHungerManager;
import com.player2.playerengine.automaton.api.entity.LivingEntityInteractionManager;
import com.player2.playerengine.automaton.api.entity.LivingEntityInventory;
import com.player2.playerengine.multiversion.equip.EquipVer;
import com.player2.playerengine.multiversion.equip.WeaponVer;
import com.player2.playerengine.player2api.BotLifecycleSettings;
import com.player2.playerengine.player2api.BotLifecycleSettingsResolver;
import com.player2.playerengine.player2api.KeepInventoryResolver;
import com.player2.playerengine.player2api.manager.ConversationManager;
import com.player2.playerengine.player2api.utils.CharacterUtils;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Entity.RemovalReason;

import java.util.UUID;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.EquipmentSlot.Type;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class AutomatoneEntity extends LivingEntity implements IAutomatone, IInventoryProvider,
        IInteractionManagerProvider, IHungerManagerProvider, CompanionEnchantingPortProvider,
        CompanionExperienceRewardProvider {
    private static final Logger LOGGER = LogManager.getLogger();
    public LivingEntityInteractionManager manager;
    public LivingEntityInventory inventory;
    public LivingEntityHungerManager hungerManager;
    public CompanionController controller;
    public Character character;
    private CompanionEnchantingStatePort enchantingStatePort;
    private CompanionExperienceRewardPort experienceRewardPort;
    public ResourceLocation textureLocation;
    protected Vec3 lastVelocity;
    /**
     * Owner UUID mirrored in memory so it is available at {@link #die(DamageSource)} time even when the
     * owner is offline (then {@code controller.getOwner()} returns null). Populated from init/the spawn
     * constructor, from {@code owner_uuid} NBT in {@link #readAdditionalSaveData(CompoundTag)}, and from
     * {@link #reattachOwner(Player)}. It also supplies stable identity reconciliation while the owner
     * is offline, so every save must retain it even when {@code controller.getOwner()} is null.
     */
    private UUID ownerUuid;
    private boolean lifecycleQuiescent;
    private boolean lifecycleQuiescenceLatched;
    /** Cross-level return replacement waits to create/register its controller until the old body retires. */
    private boolean deferControllerInitialization;
    /** True only while the exact online mapped canonical is inside vanilla death-loot handling. */
    private boolean canonicalDeathDropAuthorized;
    /** Runtime-only once fence for a WAL-owned death that intentionally bypasses live reconciliation. */
    private boolean walOwnedDeathFinalized;
    /** Runtime-only reentrancy fence covering the vanilla death event and drop callback. */
    private boolean walOwnedDeathInProgress;
    /** Runtime-only marker for a canceled WAL-owned death whose zero-health tickDeath must finish. */
    private boolean walOwnedDeathPendingRemoval;
    /** Runtime-only reentrancy fence for the terminal KILLED removal of that canceled death. */
    private boolean walOwnedRemovalInProgress;
    /**
     * Persisted follow mode (WS2). Parsed in {@link #readAdditionalSaveData(CompoundTag)} and applied to the
     * controller on whichever path builds it: the read-path construction (cold load) applies it immediately,
     * while the spawn/teleport path applies it at the end of {@link #init(Player, SpawnReason, String)} (the
     * controller does not exist when the NBT is read on that path). Defaults to {@code NORMAL} for fresh
     * spawns and legacy/unknown saves.
     */
    private FollowMode pendingFollowMode = FollowMode.NORMAL;
    /** Owner request 2026-12-25 (round 6): her attack switch until a controller exists; on by default and for old worlds. */
    private boolean pendingAttackHostiles = true;
    public static final String PLAYER2_GAME_ID = "player2-ai-npc-minecraft";

    public AutomatoneEntity(EntityType<? extends AutomatoneEntity> type, Level world) {
        super(type, world);
        this.init();
    }

    public void init() {
        init(null, SpawnReason.RETURNING, null);
    }

    public void init(Player companionOwner) {
        init(companionOwner, SpawnReason.RETURNING, null);
    }

    /**
     * @param companionOwner when non-null, set on the controller before inventory/history load so owner-scoped paths resolve.
     * @param reason         the spawn scenario; drives the single greeting/return/death dispatch below.
     * @param deathCause     vanilla localized death message, only used for {@link SpawnReason#DEATH_RESPAWN}.
     */
    public void init(Player companionOwner, SpawnReason reason, String deathCause) {
        init(companionOwner, reason, deathCause, false);
    }

    private void init(
            Player companionOwner,
            SpawnReason reason,
            String deathCause,
            boolean inventoryStateManagedExternally) {
        // this.setMaxUpStep(0.6F);
        this.setSpeed(0.4F);
        this.manager = new LivingEntityInteractionManager(this);
        this.inventory = new LivingEntityInventory(this);
        this.hungerManager = new LivingEntityHungerManager();
        if (!this.level().isClientSide && this.character != null && !this.deferControllerInitialization) {
            this.controller = new CompanionController(this, companionOwner);
            if (companionOwner != null) {
                this.ownerUuid = companionOwner.getUUID();
            }
            // Single greeting decision point (Q5 option (a)): FIRST_MEETING and RETURNING are handled
            // identically here -- both call sendReturnMessage, which greets internally when the
            // per-world history file does not yet exist (true first meeting), else emits "<owner> has
            // respawned you". (No call site passes FIRST_MEETING today; see SpawnReason javadoc.)
            // DEATH_RESPAWN injects the death cause so the revived bot answers truthfully (DESIGN.md §3).
            if (!inventoryStateManagedExternally) {
                PersistentDataManager.loadInventory(this);
            switch (reason) {
                case FIRST_MEETING:
                case RETURNING:
                    ConversationManager.sendReturnMessage(this.controller, this.character,
                            ownerDisplayName(companionOwner));
                    break;
                case DEATH_RESPAWN:
                    ConversationManager.sendDeathRevival(this.controller, this.character, deathCause);
                    break;
                case DIMENSION_RELOCATE:
                    // Intentionally silent. A cross-dimension relocate (dismiss+respawn because MC
                    // moveTo cannot cross levels) must NOT emit a greeting/return message — otherwise
                    // walking through a portal would spam "<owner> has respawned you" every time.
                    break;
            }
            }
        }

    }

    /**
     * Resolve a model-facing owner display name without ever using {@code controller.getOwnerUsername()},
     * which returns the sentinel "UNKNOWN OWNER" when no owner is attached (Q6/B1). Null owner -> "Your owner".
     */
    private String ownerDisplayName(Player companionOwner) {
        if (companionOwner != null) {
            return companionOwner.getName().getString();
        }
        if (this.controller != null && this.controller.getOwner() instanceof ServerPlayer sp) {
            return sp.getName().getString();
        }
        return "Your owner";
    }

    /** Called by CompanionManager only after synchronous state application and accepted world spawn. */
    void finishManagedSpawnInitialization(
            SpawnReason reason, String deathCause, Player companionOwner) {
        this.initializeManagedController(companionOwner);
        this.dispatchSpawnLifecycleMessage(reason, deathCause, companionOwner);
    }

    /** Creates/registers a deferred replacement controller after the superseded body is retired. */
    void initializeManagedController(Player companionOwner) {
        if (this.level().isClientSide || this.character == null || this.controller != null) {
            return;
        }
        CompanionController candidate = null;
        try {
            candidate = new CompanionController(this, companionOwner);
            if (this.pendingFollowMode != null) {
                candidate.setFollowMode(this.pendingFollowMode);
            }
            candidate.setAttackHostiles(this.pendingAttackHostiles);
            // Publication is the final local commit. The PlayerEngine constructor is also
            // publication-last, so a constructor/configuration failure cannot expose this entity as
            // a half-initialized controller authority.
            this.controller = candidate;
            if (companionOwner != null) {
                this.ownerUuid = companionOwner.getUUID();
            }
            this.deferControllerInitialization = false;
        } catch (RuntimeException initializationFailure) {
            if (candidate != null) {
                try {
                    candidate.stop();
                } catch (RuntimeException ignored) {
                    // Containment below still clears the entity-side authority reference.
                }
                try {
                    // 1d: a rejected controller candidate never writes history.
                    candidate.unregisterFromGlobalRegistryWithoutHistorySave();
                } catch (RuntimeException ignored) {
                    // The PlayerEngine constructor may not have published this candidate yet.
                }
            }
            try {
                ConversationManager.despwnCompanion(this.getUUID());
            } catch (RuntimeException ignored) {
                // Preserve the original construction/configuration failure for the staged retry.
            }
            try {
                CompanionLocationTracker.clear(this.getUUID());
            } catch (RuntimeException ignored) {
                // Preserve the original construction/configuration failure for the staged retry.
            }
            this.controller = null;
            this.deferControllerInitialization = true;
            throw initializationFailure;
        }
    }

    private void dispatchSpawnLifecycleMessage(
            SpawnReason reason, String deathCause, Player companionOwner) {
        if (this.controller == null || this.character == null || reason == null) {
            return;
        }
        switch (reason) {
            case FIRST_MEETING:
            case RETURNING:
                ConversationManager.sendReturnMessage(
                        this.controller, this.character, ownerDisplayName(companionOwner));
                break;
            case DEATH_RESPAWN:
                ConversationManager.sendDeathRevival(
                        this.controller, this.character, deathCause);
                break;
            case DIMENSION_RELOCATE:
                break;
        }
    }

    public AutomatoneEntity(Level world, Character character, Player owner) {
        this(world, character, owner, SpawnReason.RETURNING, null);
    }

    public AutomatoneEntity(Level world, Character character, Player owner, SpawnReason reason, String deathCause) {
        this(world, character, owner, reason, deathCause, false);
    }

    AutomatoneEntity(
            Level world,
            Character character,
            Player owner,
            SpawnReason reason,
            String deathCause,
            boolean inventoryStateManagedExternally) {
        this(world, character, owner, reason, deathCause, inventoryStateManagedExternally, false);
    }

    AutomatoneEntity(
            Level world,
            Character character,
            Player owner,
            SpawnReason reason,
            String deathCause,
            boolean inventoryStateManagedExternally,
            boolean deferControllerInitialization) {
        super(Player2NPC.AUTOMATONE.get(), world);
        this.setCharacter(character);
        this.deferControllerInitialization = deferControllerInitialization;
        if (owner != null) {
            this.ownerUuid = owner.getUUID();
        }
        this.init(owner, reason, deathCause, inventoryStateManagedExternally);
    }

    public LivingEntityInventory getLivingInventory() {
        return this.inventory;
    }

    public LivingEntityInteractionManager getInteractionManager() {
        return this.manager;
    }

    public LivingEntityHungerManager getHungerManager() {
        return this.hungerManager;
    }

    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        this.hungerManager.readNbt(tag);
        if (tag.contains("head_yaw")) {
            this.yHeadRot = tag.getFloat("head_yaw");
        }

        ListTag nbtList = tag.getList("Inventory", 10);
        this.inventory.readNbt(level().registryAccess(), nbtList);
        this.inventory.selectedSlot = tag.getInt("SelectedItemSlot");
        if (this.character == null && tag.contains("character")) {
            CompoundTag compound = tag.getCompound("character");
            this.character = CharacterUtils.readFromNBT(compound);
            if (this.controller == null) {
                this.controller = new CompanionController(this, null);
            }

            // Q2 = SILENT: restart / dimension-change / chunk-reload must emit NOTHING here. This path
            // fires on every owner-far chunk reload and has no owner attached at this point (owner
            // resolution is the block below), so any send would be spurious or a garbage owner name.
            // The genuine "owner respawned you" return message fires only from the owner-online SPAWN
            // call sites (CompanionManager.spawnCompanion -> init RETURNING).
        }

        // Restore controller owner from persisted UUID when possible. Owner may be offline; if so,
        // leave unset and CompanionManager.ensureCompanionExists (teleport branch) reattaches when they rejoin.
        if (!this.level().isClientSide && tag.hasUUID("owner_uuid")) {
            UUID ownerUuid = tag.getUUID("owner_uuid");
            // Mirror in memory unconditionally so die() can write a permadeath ban even if the owner is
            // offline and the controller never gets reattached.
            this.ownerUuid = ownerUuid;
            MinecraftServer srv = this.level().getServer();
            if (this.controller != null && srv != null) {
                ServerPlayer ownerPlayer = srv.getPlayerList().getPlayer(ownerUuid);
                if (ownerPlayer != null) {
                    this.controller.setOwner(ownerPlayer);
                }
            }
        }

        // WS2: restore persisted follow mode. Parse always (the only method handed the CompoundTag),
        // guarding legacy/unknown values to NORMAL. Apply immediately if the controller already exists
        // (cold-load read-path construction above); otherwise pendingFollowMode is applied when init(...)
        // builds the controller on the spawn/teleport path.
        FollowMode restored = FollowMode.NORMAL;
        if (tag.contains("follow_mode")) {
            String raw = tag.getString("follow_mode");
            try {
                restored = FollowMode.valueOf(raw);
            } catch (IllegalArgumentException ignored) {
                // legacy/unknown -> NORMAL
            }
        }
        this.pendingFollowMode = restored;
        if (this.controller != null) {
            this.controller.setFollowMode(this.pendingFollowMode);
        }
        // Owner request 2026-12-25 (round 6): her attack switch; a world saved before has none, so on.
        applyAttackHostiles(PersistentDataManager.attackHostilesFromTag(tag));
    }

    /** Owner request 2026-12-25 (round 6): her attack switch as it is to be saved. */
    boolean attackHostilesToSave() {
        return this.controller != null ? this.controller.isAttackHostilesOn() : this.pendingAttackHostiles;
    }

    /** Owner request 2026-12-25 (round 6): restores her attack switch, now or when the controller is built. */
    void applyAttackHostiles(boolean on) {
        this.pendingAttackHostiles = on;
        if (this.controller != null) {
            this.controller.setAttackHostiles(on);
        }
    }

    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        this.hungerManager.writeNbt(tag);
        tag.putFloat("head_yaw", this.yHeadRot);
        tag.put("Inventory", this.inventory.writeNbt(level().registryAccess(), new ListTag()));
        tag.putInt("SelectedItemSlot", this.inventory.selectedSlot);
        if (this.character != null) {
            CompoundTag compound = new CompoundTag();
            CharacterUtils.writeToNBT(compound, this.character);
            tag.put("character", compound);
            if (this.controller != null) {
                tag.putString("follow_mode", this.controller.getFollowMode().name());
            }
            PersistentDataManager.putAttackHostiles(tag, attackHostilesToSave());
        }

        UUID attachedOwnerUuid = this.controller != null && this.controller.getOwner() != null
                ? this.controller.getOwner().getUUID()
                : null;
        UUID ownerToPersist = ownerUuidForSave(this.ownerUuid, attachedOwnerUuid);
        if (attachedOwnerUuid != null) {
            this.ownerUuid = attachedOwnerUuid;
        }
        if (ownerToPersist != null) {
            tag.putUUID("owner_uuid", ownerToPersist);
        }
    }

    /**
     * Re-binds the controller's owner. Used by CompanionManager when an existing companion
     * is teleported back to a rejoining player, since teleport doesn't go through the spawn
     * constructor that originally sets the owner.
     */
    public void reattachOwner(Player newOwner) {
        if (newOwner != null && this.controller != null) {
            this.controller.setOwner(newOwner);
            this.ownerUuid = newOwner.getUUID();
            if (isEnchantingRecoveryQuarantined()) {
                quiesceForEnchantingRecovery();
            } else {
                releaseEnchantingRecoveryQuiescence();
            }
        }
    }

    /** Called by lifecycle capture; retains identity/world presence while stopping controller work. */
    public void setLifecycleQuiescent(boolean quiescent) {
        this.lifecycleQuiescent = quiescent;
    }

    public boolean isLifecycleQuiescent() {
        return this.lifecycleQuiescent;
    }

    /** Synchronously stops controller/path/input work while a durable enchanting WAL owns the body. */
    public void quiesceForEnchantingRecovery() {
        this.lifecycleQuiescent = true;
        this.lifecycleQuiescenceLatched = true;
        if (this.controller != null) {
            // Frozen neutral PE recovery seam: cancel ordinary path/input/task leases without
            // tearing down the enchanting root operation that owns the WAL.
            this.controller.forceCancelForEnchantingRecovery();
        }
        this.setDeltaMovement(Vec3.ZERO);
        this.hasImpulse = true;
    }

    /** Releases entity-local recovery quiescence after durable/live convergence. */
    public void releaseEnchantingRecoveryQuiescence() {
        this.lifecycleQuiescent = false;
        this.lifecycleQuiescenceLatched = false;
    }

    /**
     * Owner request 2026-12-25 (round 6, item 19): a portal takes her only on her way through it (a job, an order, following
     * her owner); idle in one, or pushed into one, she stays. A relocation to her owner is no portal and is not asked here.
     */
    @Override
    public boolean canUsePortal(boolean allowPassengers) {
        return super.canUsePortal(allowPassengers) && this.controller != null && this.controller.onHerWayThroughPortals();
    }

    public void tick() {
        this.lastVelocity = this.getDeltaMovement();
        boolean recoveryBlocked = isEnchantingRecoveryQuarantined();
        if (recoveryBlocked) {
            quiesceForEnchantingRecovery();
        }
        if (!recoveryBlocked) {
            this.manager.update();
            this.inventory.updateItems();
        }
        ++this.attackStrengthTicker;
        if (!recoveryBlocked && !this.level().isClientSide && this.controller != null && this.isAlive()) {
            boolean gateQuiescent = false;
            MinecraftServer server = this.level().getServer();
            if (server != null && this.ownerUuid != null && this.character != null) {
                gateQuiescent = CompanionActivityGate.isQuiescent(
                        CompanionActivityGate.decide(server, this.ownerUuid, this.character.id()));
            }
            gateQuiescent |= this.lifecycleQuiescent;
            if (gateQuiescent) {
                if (!this.lifecycleQuiescenceLatched) {
                    this.lifecycleQuiescenceLatched = true;
                    this.controller.stop();
                }
            } else {
                this.lifecycleQuiescenceLatched = false;
                this.controller.serverTick();
            }
            // Throttled, in-memory-only last-known location hint (dimension-generic). Lets
            // CompanionManager positively confirm a merely-unloaded companion before spawning a clone.
            if ((this.tickCount % 100) == 0) {
                CompanionLocationTracker.record(this.getUUID(), this.level().dimension(), this.blockPosition());
            }
        }

        super.tick();
        if (!recoveryBlocked) {
            this.updateSwingTime();
        }
        if (!recoveryBlocked && this.controller != null) {
            this.hungerManager.setHungerEnabled(this.controller.getModSettings().isHungerEnabled());
            this.hungerManager.setDeathByHungerMatchesDifficulty(this.controller.getModSettings().isDeathByHungerMatchesDifficulty());
        }
        if (!recoveryBlocked) {
            this.hungerManager.update(this);
        }
    }

    private boolean isEnchantingRecoveryQuarantined() {
        return isEnchantingRecoveryBlocked(CompanionEnchantRecoveryGate.Domain.BODY_LANGUAGE);
    }

    private boolean isEnchantingRecoveryBlocked(CompanionEnchantRecoveryGate.Domain domain) {
        if (this.level().isClientSide || this.level().getServer() == null) {
            return false;
        }
        CompanionExperienceKey key = CompanionManager.experienceKeyForIdentity(this);
        CompanionExperienceService service = CompanionExperienceRegistry.service(this.level().getServer());
        if (key == null || service == null) {
            return true;
        }
        boolean blocked = service.transactionCoordinator().blocked(key, domain);
        if (blocked) {
            service.requestEnchantingRecovery(key);
        }
        return blocked;
    }

    /** Retries the exact owner/character WAL before admitting a damage/death boundary. */
    private boolean retryEnchantingRecovery(CompanionEnchantRecoveryGate.Domain domain) {
        if (this.level().isClientSide || !isEnchantingRecoveryBlocked(domain)) {
            return true;
        }
        quiesceForEnchantingRecovery();
        MinecraftServer server = this.level().getServer();
        CompanionExperienceKey key = CompanionManager.experienceKeyForIdentity(this);
        if (server != null && key != null) {
            CompanionExperienceRegistry.recoverBeforeBodyAdmission(
                    server, key.ownerUuid(), key.characterId());
        }
        boolean blocked = isEnchantingRecoveryBlocked(domain);
        if (!blocked) {
            releaseEnchantingRecoveryQuiescence();
        }
        return !blocked;
    }

    enum EnchantingDeathPolicy {
        NORMAL_RECONCILIATION,
        WAL_OWNED_VANILLA_DEATH,
        IN_PROGRESS,
        ALREADY_FINALIZED
    }

    enum EnchantingRemovalPolicy {
        NORMAL,
        WAL_OWNED_PENDING,
        IN_PROGRESS,
        ALREADY_FINALIZED
    }

    static EnchantingDeathPolicy enchantingDeathPolicy(
            boolean recoveryConverged, boolean alreadyFinalized, boolean inProgress) {
        if (alreadyFinalized) {
            return EnchantingDeathPolicy.ALREADY_FINALIZED;
        }
        if (inProgress) {
            return EnchantingDeathPolicy.IN_PROGRESS;
        }
        return recoveryConverged
                ? EnchantingDeathPolicy.NORMAL_RECONCILIATION
                : EnchantingDeathPolicy.WAL_OWNED_VANILLA_DEATH;
    }

    static boolean terminalRemovalMayPersist(boolean ordinaryPersistenceAllowed,
            boolean recoveryBlocked) {
        return ordinaryPersistenceAllowed && !recoveryBlocked;
    }

    static boolean vanillaDeathAccepted(boolean deadBeforeVanilla, boolean deadAfterVanilla) {
        return !deadBeforeVanilla && deadAfterVanilla;
    }

    static boolean canceledDeathNeedsVanillaRemoval(boolean deathAccepted, float health) {
        return !deathAccepted && health <= 0.0F;
    }

    static EnchantingRemovalPolicy enchantingRemovalPolicy(
            boolean pendingRemoval, boolean alreadyFinalized, boolean inProgress) {
        if (inProgress) {
            return EnchantingRemovalPolicy.IN_PROGRESS;
        }
        if (alreadyFinalized) {
            return EnchantingRemovalPolicy.ALREADY_FINALIZED;
        }
        return pendingRemoval
                ? EnchantingRemovalPolicy.WAL_OWNED_PENDING
                : EnchantingRemovalPolicy.NORMAL;
    }

    public void aiStep() {
        if (this.isEnchantingRecoveryQuarantined()) {
            quiesceForEnchantingRecovery();
            return;
        }
        if (this.isInWater() && this.isShiftKeyDown() && this.isAffectedByFluids()) {
            this.goDownInWater();
        }

        super.aiStep();
        this.yHeadRot = this.getYRot();
        if (!this.isEnchantingRecoveryQuarantined()) {
            this.pickupItems();
        }
    }

    /**
     * Vanilla pushes entities apart, but not when they stand at the very same spot (closer than 0.01 blocks): two companions
     * there would stay inside each other. So she takes a small step in a random direction, and vanilla does the rest.
     * Server side only: a client pushes nobody but its own player.
     */
    @Override
    protected void doPush(Entity entity) {
        super.doPush(entity);
        if (entity instanceof AutomatoneEntity && this.isPushable() && !this.isPassenger()
                && Mth.absMax(entity.getX() - this.getX(), entity.getZ() - this.getZ()) < 0.01F) {
            float angle = this.random.nextFloat() * Mth.TWO_PI;
            this.push(Mth.cos(angle) * 0.05D, 0.0D, Mth.sin(angle) * 0.05D);
        }
    }

    public void pickupItems() {
        if (this.isEnchantingRecoveryQuarantined()) {
            return;
        }
        // NOTE: pickup of the owner's drops must NOT be gated on the mobGriefing gamerule.
        // mobGriefing controls mob block/world modification (creepers, endermen); servers commonly
        // set it false, which previously silently disabled the companion's passive item pickup
        // forever. Keep only the server-side / alive / not-dead guards.
        if (!this.level().isClientSide && this.isAlive() && !this.dead) {
            Vec3i vec3i = new Vec3i(3, 3, 3);

            for(ItemEntity itemEntity : this.level().getEntitiesOfClass(ItemEntity.class, this.getBoundingBox().inflate((double)vec3i.getX(), (double)vec3i.getY(), (double)vec3i.getZ()))) {
                if (!itemEntity.isRemoved() && !itemEntity.getItem().isEmpty() && !itemEntity.hasPickUpDelay()) {
                    ItemStack itemStack = itemEntity.getItem();
                    ItemStack acquired = itemStack.copy();
                    int i = itemStack.getCount();
                    if (this.getLivingInventory().insertStack(itemStack)) {
                        if (this.controller != null) {
                            if (EquipVer.isBodyArmor(acquired)) {
                                this.controller.getPickupArmorEvalQueue().enqueueFromPickup(acquired);
                            } else if (WeaponVer.isMeleeWeapon(acquired)) {
                                this.controller.getPickupWeaponEvalQueue().enqueueFromPickup(acquired);
                            }
                        }
                        this.take(itemEntity, i);
                        if (itemStack.isEmpty()) {
                            itemEntity.discard();
                            itemStack.setCount(i);
                        }
                    }
                }
            }
        }

    }

    @Override
    public void awardKillScore(Entity killed, int scoreValue, DamageSource source) {
        // Vanilla criteria/player kill-credit behavior is authoritative and must always run first.
        super.awardKillScore(killed, scoreValue, source);
        if (this.level().isClientSide || killed instanceof AutomatoneEntity
                || !(killed instanceof Mob victim) || source == null) {
            return;
        }
        CompanionExperienceKey key = CompanionManager.canonicalExperienceKeyFor(this);
        if (key == null) {
            return;
        }
        CompanionExperienceRegistry.enqueue(this, victim, source, key);
    }

    public boolean doHurtTarget(Entity entity) {
        if (this.isEnchantingRecoveryQuarantined()) {
            return false;
        }
        float f = (float) this.getAttributeValue(Attributes.ATTACK_DAMAGE);
        DamageSource damageSource = this.damageSources().mobAttack(this);
        Level l = this.level();
        if (l instanceof ServerLevel serverLevel) {
            f = EnchantmentHelper.modifyDamage(serverLevel, this.getWeaponItem(), entity, damageSource, f);
        }

        boolean bl = entity.hurt(damageSource, f);
        if (bl) {
            float g = this.getKnockback(entity, damageSource);
            if (g > 0.0F && entity instanceof LivingEntity) {
                LivingEntity livingEntity = (LivingEntity) entity;
                livingEntity.knockback((double) (g * 0.5F), (double) Mth.sin(this.getYRot() * ((float) Math.PI / 180F)),
                        (double) (-Mth.cos(this.getYRot() * ((float) Math.PI / 180F))));
                this.setDeltaMovement(this.getDeltaMovement().multiply(0.6, (double) 1.0F, 0.6));
            }

            Level var7 = this.level();
            if (var7 instanceof ServerLevel) {
                ServerLevel serverLevel2 = (ServerLevel) var7;
                EnchantmentHelper.doPostAttackEffects(serverLevel2, entity, damageSource);
            }

            this.setLastHurtMob(entity);
        }

        return bl;
    }

    public void knockback(double strength, double x, double z) {
        if (this.isEnchantingRecoveryQuarantined()) {
            return;
        }
        if (this.hurtMarked) {
            super.knockback(strength, x, z);
        }

    }

    public HumanoidArm getMainArm() {
        return HumanoidArm.RIGHT;
    }

    public Iterable<ItemStack> getArmorSlots() {
        return this.getLivingInventory().armor;
    }

    public ItemStack getItemBySlot(EquipmentSlot slot) {
        if (slot == EquipmentSlot.MAINHAND) {
            return this.inventory.getMainHandStack();
        } else if (slot == EquipmentSlot.OFFHAND) {
            return (ItemStack)this.inventory.offHand.get(0);
        } else {
            return slot.getType() == Type.HUMANOID_ARMOR ? (ItemStack)this.inventory.armor.get(slot.getIndex()) : ItemStack.EMPTY;
        }
    }

    public void setItemSlot(EquipmentSlot slot, ItemStack stack) {
        if (this.isEnchantingRecoveryQuarantined()) {
            return;
        }
        if (slot == EquipmentSlot.MAINHAND) {
            this.inventory.setItem(this.inventory.selectedSlot, stack);
        } else if (slot == EquipmentSlot.OFFHAND) {
            this.inventory.offHand.set(0, stack);
        } else if (slot.getType() == Type.HUMANOID_ARMOR) {
            this.inventory.armor.set(slot.getIndex(), stack);
        }

        AutomatonEquipmentSyncPacket.broadcast(this);
    }

    /**
     * The owner UUID mirrored in memory (see {@link #ownerUuid}). Survives an offline owner (unlike
     * {@code controller.getOwner()}, which is null then). Used by the companion-cleanup command to
     * attribute a loaded entity to a player without depending on an attached controller/owner.
     */
    public UUID getOwnerUuid() {
        return this.ownerUuid;
    }

    public Character getCharacter() {
        return this.character;
    }

    public void setCharacter(Character character) {
        this.character = character;
    }

    @Override
    public CompanionEnchantingStatePort enchantingStatePort() {
        if (enchantingStatePort == null) {
            enchantingStatePort = new CompanionEnchantingStatePortImpl(this);
        }
        return enchantingStatePort;
    }

    @Override
    public CompanionExperienceRewardPort experienceRewardPort() {
        if (experienceRewardPort == null) {
            experienceRewardPort = new CompanionExperienceRewardPortImpl(this);
        }
        return experienceRewardPort;
    }

    public Vec3 lerpVelocity(float delta) {
        return this.lastVelocity.lerp(this.getDeltaMovement(), (double)delta);
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket(ServerEntity serverEntity) {
        return (Packet<ClientGamePacketListener>) AutomatonSpawnPacket.create(level().registryAccess(), this);
    }

    public Component getDisplayName() {
        return (Component)(this.character == null ? super.getDisplayName() : Component.literal(this.character.shortName()));
    }

    @Override
    protected void dropAllDeathLoot(ServerLevel serverLevel, DamageSource damageSource) {
        if (!this.canonicalDeathDropAuthorized) {
            // Offline authority is ambiguous and historical duplicates are never allowed to clone-drop.
            return;
        }
        boolean keep = KeepInventoryResolver.effectiveKeep(
                level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY));
        if (keep) {
            // KEEP: return before super (suppresses super's loot-table + XP drops) AND before
            // inventory.dropAll() (the ONLY thing that drops the bot's items/equipment). Inventory persists intact.
            return;
        }
        super.dropAllDeathLoot(serverLevel, damageSource);
        inventory.dropAll();
    }

    @Override
    public void die(DamageSource damageSource) {
        EnchantingDeathPolicy currentPolicy = enchantingDeathPolicy(
                true, this.walOwnedDeathFinalized, this.walOwnedDeathInProgress);
        if (currentPolicy == EnchantingDeathPolicy.ALREADY_FINALIZED
                || currentPolicy == EnchantingDeathPolicy.IN_PROGRESS) {
            return;
        }
        boolean recoveryConverged = retryEnchantingRecovery(
                CompanionEnchantRecoveryGate.Domain.DEATH);
        if (enchantingDeathPolicy(recoveryConverged, false, false)
                == EnchantingDeathPolicy.WAL_OWNED_VANILLA_DEATH) {
            // Keep the WAL/gate and owner mapping as the sole recovery authority. Vanilla marks this
            // body dead exactly once, but canonical drops and all live-body capture/respawn writes stay
            // suppressed so a later no-body retry can promote both durable after-images safely.
            boolean deadBeforeVanilla = this.dead;
            this.walOwnedDeathInProgress = true;
            this.canonicalDeathDropAuthorized = false;
            quiesceForEnchantingRecovery();
            try {
                super.die(damageSource);
            } finally {
                this.canonicalDeathDropAuthorized = false;
                this.walOwnedDeathInProgress = false;
            }
            if (vanillaDeathAccepted(deadBeforeVanilla, this.dead)) {
                // Only an accepted LivingDeathEvent may consume the once fence and tear down the
                // controller. A canceled event leaves the body quiescent but retryable.
                this.walOwnedDeathFinalized = true;
                this.walOwnedDeathPendingRemoval = false;
                stopDeadController();
            } else {
                // NeoForge may cancel LivingDeathEvent after lethal damage has already reached zero
                // health. Do not resurrect or suppress tickDeath; retain a runtime terminal marker so
                // remove(KILLED) can finish vanilla removal once, with WAL-owned persistence still
                // fenced for the later no-body after-image recovery.
                this.walOwnedDeathPendingRemoval = canceledDeathNeedsVanillaRemoval(
                        false, this.getHealth());
                quiesceForEnchantingRecovery();
            }
            return;
        }
        Player ownerPlayer = this.controller != null ? this.controller.getOwner() : null;
        UUID attachedOwnerUuid = ownerPlayer != null ? ownerPlayer.getUUID() : null;
        UUID resolvedOwnerUuid = ownerUuidForSave(this.ownerUuid, attachedOwnerUuid);
        MinecraftServer server = this.level().getServer();
        ServerPlayer onlineOwner = server == null || resolvedOwnerUuid == null
                ? null : server.getPlayerList().getPlayer(resolvedOwnerUuid);
        if (onlineOwner != null && onlineOwner != ownerPlayer) {
            // Vanilla player respawn replaces the ServerPlayer object without changing the UUID. Resolve
            // the current incarnation before classifying this as an offline death.
            this.reattachOwner(onlineOwner);
        }
        CompanionManager ownerManager = onlineOwner == null
                ? null : CompanionManager.get(onlineOwner);
        boolean interruptedTask = ownerManager != null
                ? ownerManager.hasActiveWorkForLifecycle(this)
                : this.controller != null && this.controller.hasActiveNonIdleUserTask();
        this.canonicalDeathDropAuthorized = ownerManager != null
                && ownerManager.isMappedDeathAuthority(this);
        try {
            super.die(damageSource);
        } finally {
            this.canonicalDeathDropAuthorized = false;
        }
        if (level().isClientSide()) {
            return;
        }

        String deathCause = boundedSingleLine(
                damageSource.getLocalizedDeathMessage(this).getString(), 256);
        if (server == null || resolvedOwnerUuid == null || this.character == null
                || this.character.id() == null || this.character.id().isBlank()) {
            LOGGER.warn("Bot death could not be reconciled (ownerUuid={}, server={}, characterPresent={})",
                    resolvedOwnerUuid, server != null, this.character != null);
            stopDeadController();
            return;
        }

        OwnerUserSettingsStorage.Snapshot perPlayer =
                OwnerUserSettingsStorage.load(server, resolvedOwnerUuid);
        BotLifecycleSettings effective = BotLifecycleSettingsResolver.resolve(
                server, resolvedOwnerUuid, perPlayer.autoRespawn(), perPlayer.botPermadeath());
        boolean lethalDeath = isPermadeathKill(damageSource);
        boolean permadeathKill = lethalDeath && effective.botPermadeath();

        // An offline death cannot safely mutate the owner's persisted companion map. Preserve a
        // per-dying-UUID receipt and let CompanionManager validate it against that map on owner load.
        if (ownerManager == null) {
            PersistentDataManager.InventoryStateReceipt state =
                    PersistentDataManager.captureInventoryStateNow(this);
            if (state.ready() && state.state() != null) {
                String lifecycleNote = deathLifecycleNote(
                        effective.autoRespawn(), permadeathKill, interruptedTask);
                boolean saved = OfflineDeathTombstoneStorage.save(
                        server,
                        new OfflineDeathTombstoneStorage.Tombstone(
                                resolvedOwnerUuid,
                                this.character,
                                this.character.id(),
                                this.character.name(),
                                this.getUUID(),
                                state.state(),
                                effective.autoRespawn(),
                                effective.botPermadeath(),
                                lethalDeath,
                                lifecycleNote,
                                deathCause));
                if (!saved) {
                    LOGGER.warn("Offline death tombstone could not be persisted owner={} characterId={}",
                            resolvedOwnerUuid, this.character.id());
                }
            } else {
                LOGGER.warn("Offline companion death state was unavailable owner={} characterId={}",
                        resolvedOwnerUuid, this.character.id());
            }
            stopDeadController();
            return;
        }

        // Vanilla death has already applied keepInventory/drop semantics. Only the exact UUID still
        // mapped for this stable owner+character identity may spend that post-death receipt.
        CompanionManager.DeathStateReceipt deathState = ownerManager.capturePostDeathState(this);
        if (!deathState.mappedAuthority()) {
            if (interruptedTask) {
                onlineOwner.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.despawned_with_task",
                        this.character.shortName()));
            }
            ownerManager.reconcileTerminalDeath(
                    this,
                    this.character,
                    deathState,
                    false,
                    noncanonicalDeathLifecycleNote(interruptedTask),
                    deathCause);
            stopDeadController();
            return;
        }

        boolean banned = PermadeathBanStorage.isBanned(
                server, resolvedOwnerUuid, this.character.id());
        PermadeathBanStorage.TerminalBanReceipt banReceipt = null;
        if (permadeathKill) {
            banReceipt = PermadeathBanStorage.recordTerminalBan(
                    server, resolvedOwnerUuid, this.character.id());
            banned = banReceipt.terminalDenied();
        }
        boolean manualDismissPending = ownerManager.hasManualDismissIntent(this.character);
        ManualDismissBarrierPolicy.DeathDecision manualDismissDeath =
                ManualDismissBarrierPolicy.afterDeath(manualDismissPending, banned);

        stopDeadController();
        ServerPlayer ownerSp = onlineOwner;
        if (interruptedTask) {
            ownerSp.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.despawned_with_task",
                    this.character.shortName()));
        }
        if (banned) {
            ownerManager.reconcileTerminalDeath(
                    this,
                    this.character,
                    deathState,
                    false,
                    deathLifecycleNote(false, true, interruptedTask),
                    deathCause);
            ownerSp.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.died_permadeath", this.character.shortName()));
            if (banReceipt != null && !banReceipt.persisted()) {
                ownerSp.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.permadeath_persistence_degraded",
                        this.character.shortName()));
            }
        } else if (manualDismissDeath.requireManualRestore()) {
            ownerManager.reconcileTerminalDeath(
                    this,
                    this.character,
                    deathState,
                    true,
                    pendingDismissDeathLifecycleNote(interruptedTask),
                    deathCause);
            ownerSp.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.died_dismiss_pending",
                    this.character.shortName()));
        } else if (!effective.autoRespawn()) {
            ownerManager.reconcileTerminalDeath(
                    this,
                    this.character,
                    deathState,
                    true,
                    deathLifecycleNote(false, false, interruptedTask),
                    deathCause);
            ownerSp.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.died_no_respawn", this.character.shortName()));
        } else {
            ownerSp.sendSystemMessage(Component.translatable(
                    "message.player2npc.companion.died", this.character.shortName()));
            try {
                CompanionManager.DeathRespawnResult result = ownerManager.reconcileAfterDeath(
                        this, this.character, deathCause, deathState, interruptedTask);
                if (result.spawnedReplacement()) {
                    ownerSp.sendSystemMessage(Component.translatable(
                            "message.player2npc.companion.respawned_near"));
                }
            } catch (RuntimeException spawnFailure) {
                ownerSp.sendSystemMessage(Component.translatable(
                        "message.player2npc.companion.relocate_failed", this.character.shortName()));
                LOGGER.warn("Failed to respawn companion after death for owner={} characterId={}",
                        ownerSp.getUUID(), this.character.id(), spawnFailure);
            }
        }
    }

    private void stopDeadController() {
        if (this.controller != null) {
            this.controller.stop();
            this.controller.unregisterFromGlobalRegistry();
        }
        ConversationManager.despwnCompanion(this.getUUID());
    }

    private static String deathLifecycleNote(
            boolean autoRespawn, boolean permadeath, boolean interruptedTask) {
        if (permadeath) {
            return "You died permanently and cannot be summoned again in this world. Do not claim you respawned."
                    + (interruptedTask
                            ? " Your interrupted task was cancelled and did not complete." : "");
        }
        if (!autoRespawn) {
            return "You died while auto-respawn was disabled. You remained despawned until your owner"
                    + " explicitly summoned you."
                    + (interruptedTask
                            ? " Your interrupted task was cancelled and did not complete." : "");
        }
        return "You died while your owner was offline. Your post-death state was preserved for recovery."
                + (interruptedTask
                        ? " Your interrupted task was cancelled and did not complete." : "");
    }

    private static String noncanonicalDeathLifecycleNote(boolean interruptedTask) {
        return interruptedTask
                ? "The alternate body's interrupted task was cancelled and did not complete."
                : "";
    }

    private static String pendingDismissDeathLifecycleNote(boolean interruptedTask) {
        return "You died while your owner's dismissal request was pending. You remained dismissed until"
                + " explicitly summoned."
                + (interruptedTask
                        ? " Your interrupted task was cancelled and did not complete." : "");
    }

    private static String boundedSingleLine(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String singleLine = value.replace('\r', ' ').replace('\n', ' ').trim();
        return singleLine.length() <= maxLength
                ? singleLine : singleLine.substring(0, maxLength);
    }

    /**
     * Whether a death reaching {@link #die(DamageSource)} counts as a permadeath kill. Per the plan
     * (Non-negotiable #2, user-confirmed): ANY lethal damage that reaches {@code die()} is a kill —
     * delete/despawn paths flow through {@code remove(RemovalReason != KILLED)} and never reach here,
     * so the method boundary alone is the kill-vs-delete discriminator. Do NOT narrow to attacker
     * deaths or use {@code DamageTypeTags.IS_PLAYER_ATTACK} (1.21.1-only; would break 1.20.1 parity).
     */
    private boolean isPermadeathKill(DamageSource damageSource) {
        return true;
    }

    @Override
    public void remove(RemovalReason reason) {
        if (!this.level().isClientSide && reason != null && reason.shouldDestroy()
                && (isEnchantingRecoveryBlocked(CompanionEnchantRecoveryGate.Domain.DEATH)
                        || isEnchantingRecoveryBlocked(CompanionEnchantRecoveryGate.Domain.UNLOAD)
                        || isEnchantingRecoveryBlocked(CompanionEnchantRecoveryGate.Domain.DELETE_FINALIZATION))) {
            // Terminal unload/delete paths make one bounded same-thread recovery attempt first. The
            // manager/cache and ordinary-save gates remain authoritative if the body cannot converge.
            CompanionExperienceKey key = CompanionManager.experienceKeyForIdentity(this);
            if (key != null && this.level().getServer() != null) {
                CompanionExperienceRegistry.recoverBeforeBodyAdmission(
                        this.level().getServer(), key.ownerUuid(), key.characterId());
            }
        }
        // Location-hint lifecycle chokepoint: clear the tracker hint ONLY on a terminal removal
        // (reason.shouldDestroy() — KILLED / DISCARDED). A chunk-unload (UNLOADED_TO_CHUNK) or dimension
        // change must PRESERVE the hint — that is precisely the merely-unloaded state the hint exists to
        // rescue. Clearing it here on terminal removal is what makes "hint present == companion alive but
        // possibly unloaded" a reliable signal for classifySummon / dismiss / resolveViaLocationHint.
        if (reason.shouldDestroy()) {
            CompanionLocationTracker.clear(this.getUUID());
        }
        if (reason == RemovalReason.KILLED
                && enchantingRemovalPolicy(
                        this.walOwnedDeathPendingRemoval,
                        this.walOwnedDeathFinalized,
                        this.walOwnedRemovalInProgress)
                        == EnchantingRemovalPolicy.WAL_OWNED_PENDING) {
            // A canceled zero-health death must not be held alive or have its fields rewritten. Let
            // vanilla complete KILLED removal, but finalize the no-transfer controller path exactly
            // once before super.remove so no ordinary save/respawn callback can overwrite WAL-owned
            // canonical state. The WAL/gate and identity mapping remain for no-body recovery.
            this.walOwnedRemovalInProgress = true;
            this.walOwnedDeathFinalized = true;
            this.walOwnedDeathPendingRemoval = false;
            this.canonicalDeathDropAuthorized = false;
            try {
                stopDeadController();
            } finally {
                this.walOwnedRemovalInProgress = false;
            }
        } else if (reason == RemovalReason.KILLED
                && enchantingRemovalPolicy(
                        this.walOwnedDeathPendingRemoval,
                        this.walOwnedDeathFinalized,
                        this.walOwnedRemovalInProgress)
                        == EnchantingRemovalPolicy.IN_PROGRESS) {
            // Reentrant removal from controller/event callbacks is absorbed by the outer terminal
            // path; it must not run a second stop/unregister or persistence transfer.
            return;
        }
        // On death, die() has already run the full cleanup (canonical-gated post-death state receipt +
        // stopWithRespawnNotification + unregisterFromGlobalRegistry + despwnCompanion).
        // MC 1.20.1 LivingEntity.die() does not remove immediately; the entity lingers for
        // deathTime ticks, then tickDeath() calls remove(RemovalReason.KILLED). Re-running
        // the cleanup here would double-save, double-cancel Baritone on a dead entity, and
        // despwn an already-removed UUID. Skip the cleanup block on the death path.
        if (reason == RemovalReason.KILLED) {
            super.remove(reason);
            return;
        }
        if (!this.level().isClientSide) {
            // Every Player2NPC preservation discard (normal dismiss and cross-dimension relocate)
            // saves synchronously before calling discard(). A generic async save here for DISCARDED
            // makes clone cleanup and character-data deletion write an orphan's inventory back over
            // the owner+character canonical file they are intentionally removing. Keep chunk-unload
            // persistence, but never persist a terminal explicit discard implicitly.
            if (CompanionIdentityReconciliationPolicy.shouldPersistCanonicalInventoryForRemoval(
                    reason == RemovalReason.KILLED,
                    reason == RemovalReason.DISCARDED,
                    terminalRemovalMayPersist(
                            CompanionManager.mayPersistCanonicalUnload(this),
                            isEnchantingRecoveryBlocked(
                                    CompanionEnchantRecoveryGate.Domain.ORDINARY_SAVE)))) {
                PersistentDataManager.saveInventory(this);
            }
            if (this.controller != null) {
                // 1d: choose the close by removal reason. DISCARDED and an unload the canonical-persistence policy
                // rejects skip the history save; an eligible unload and every other reason keep the preserving
                // close (save inside PlayerEngine). A history already closed keeps its first result either way.
                boolean preserveHistory = PersistentDataManager.preservesHistoryOnRemoval(
                        reason, CompanionManager.mayPersistCanonicalUnload(this));
                Player ownerPlayer = this.controller.getOwner();
                this.controller.stopWithRespawnNotification(
                        ownerPlayer instanceof ServerPlayer ownerSp ? ownerSp : null);
                if (preserveHistory) {
                    this.controller.unregisterFromGlobalRegistry();
                } else {
                    this.controller.unregisterFromGlobalRegistryWithoutHistorySave();
                }
            }
            ConversationManager.despwnCompanion(this.getUUID());
        }
        super.remove(reason);
    }

    static boolean shouldPersistInventoryForRemoval(RemovalReason reason) {
        return CompanionIdentityReconciliationPolicy.shouldPersistInventoryForRemoval(
                reason == RemovalReason.KILLED,
                reason == RemovalReason.DISCARDED);
    }

    static UUID ownerUuidForSave(UUID cachedOwnerUuid, UUID attachedOwnerUuid) {
        return CompanionIdentityReconciliationPolicy.ownerUuidForStorage(
                attachedOwnerUuid, cachedOwnerUuid);
    }
}
