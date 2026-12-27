package com.goodbird.player2npc.companion.onboarding;

import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.check;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.equal;
import static com.goodbird.player2npc.companion.onboarding.OnboardingTestSupport.text;

import com.goodbird.player2npc.companion.OwnerCharacterStoragePaths;
import com.goodbird.player2npc.companion.onboarding.FirstGuideProtectionState.End;
import com.goodbird.player2npc.mixins.impl.GuideProtectionArmorStand;
import com.goodbird.player2npc.mixins.impl.GuideProtectionEntity;
import com.goodbird.player2npc.mixins.impl.GuideProtectionFoodData;
import com.goodbird.player2npc.mixins.impl.GuideProtectionHoglinAi;
import com.goodbird.player2npc.mixins.impl.GuideProtectionLivingEntity;
import com.goodbird.player2npc.mixins.impl.GuideProtectionMinecartTNT;
import com.goodbird.player2npc.mixins.impl.GuideProtectionMob;
import com.goodbird.player2npc.mixins.impl.GuideProtectionPlayer;
import com.goodbird.player2npc.mixins.impl.GuideProtectionRoar;
import com.goodbird.player2npc.mixins.impl.GuideProtectionServerPlayer;
import com.goodbird.player2npc.mixins.impl.GuideProtectionShulkerBullet;
import com.goodbird.player2npc.mixins.impl.GuideProtectionWarden;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import dev.architectury.event.CompoundEventResult;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.common.BlockEvent;
import dev.architectury.event.events.common.EntityEvent;
import dev.architectury.event.events.common.InteractionEvent;
import dev.architectury.event.events.common.PlayerEvent;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.SystemReport;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.util.debugchart.SampleLogger;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.StopAttackingIfTargetInvalid;
import net.minecraft.world.entity.ai.behavior.warden.Roar;
import net.minecraft.world.entity.ai.behavior.warden.SetRoarTarget;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.hoglin.HoglinAi;
import net.minecraft.world.entity.monster.warden.AngerManagement;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.warden.WardenAi;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import sun.misc.Unsafe;

/**
 * The protection during a player's first guide: what it blocks, each way it ends, and that nothing is left of it
 * afterwards. The real listeners run behind Architectury's real events. Mixins aren't applied here, so the test
 * entities ask at the place of the hook and then run vanilla's own code, and the mixins are checked against the
 * classes and methods they aim at.
 */
public final class FirstGuideProtectionSelfTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final Path SOURCES = Path.of("src/main/java/com/goodbird/player2npc");
    /** What {@link Scene#effects} says about a protected player. */
    private static final String ALL_BLOCKED = "taken dealt things food target warden roar hoglins";
    private static final String VANILLA = "";
    private static final List<String> LOG = new ArrayList<>();

    private static final OnboardingTestSupport.Cases CASES =
            new OnboardingTestSupport.Cases("firstGuideProtectionSelfTest");

    private interface SceneCase {
        void run(Scene scene) throws Exception;
    }

    private FirstGuideProtectionSelfTest() {
    }

    private static void run(String title, SceneCase body) {
        CASES.run(title, () -> {
            try (Scene scene = new Scene()) {
                body.run(scene);
                equal(List.of(), scene.touched, "calls that another mod could notice");
            }
        });
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        captureLog();
        FirstGuideProtection.register();
        damage();
        things();
        food();
        wardens();
        ends();
        guideEnds();
        serverTick();
        identityAndJoin();
        mixins();
        sources();
        CASES.finish();
    }

    // ---- What it blocks ----

    private static void damage() throws Exception {
        CASES.run("the damage that vanilla lets through for creative players", () ->
                equal(Set.of("minecraft:out_of_world", "minecraft:generic_kill"),
                        types(DamageTypeTags.BYPASSES_INVULNERABILITY), "tag"));
        for (String type : List.of("mob_attack", "player_attack", "arrow", "fall", "in_fire", "on_fire", "lava",
                "drown", "explosion", "player_explosion", "in_wall", "starve", "magic", "out_of_world",
                "generic_kill")) {
            boolean blocked = !type.equals("out_of_world") && !type.equals("generic_kill");
            run("damage by " + type, scene -> {
                equal(false, FirstGuideProtection.blocksDamageTo(scene.a, source(type, scene.b)), "before the start");
                FirstGuideProtection.start(scene.a);
                equal(blocked, FirstGuideProtection.blocksDamageTo(scene.a, source(type, null)), "to A");
                equal(blocked, FirstGuideProtection.blocksDamageTo(scene.a, source(type, scene.b)), "to A by B");
                equal(false, FirstGuideProtection.blocksDamageTo(scene.b, source(type, null)), "to B");
                equal(blocked, FirstGuideProtection.blocksDamageFrom(scene.b, source(type, scene.a)), "by A to B");
                equal(blocked, FirstGuideProtection.blocksDamageFrom(scene.zombie, source(type, scene.a)),
                        "by A to a mob");
                equal(false, FirstGuideProtection.blocksDamageFrom(scene.zombie, source(type, scene.b)),
                        "by B to a mob");
                equal(false, FirstGuideProtection.blocksDamageFrom(scene.zombie, source(type, null)), "by nobody");
                equal(false, FirstGuideProtection.blocksDamageFrom(scene.a, source(type, scene.a)),
                        "isInvulnerableTo leaves A's own damage to the rule for A");
            });
        }
        run("all effects, for the protected player only", scene -> {
            equal(VANILLA, scene.effects(scene.a), "before");
            FirstGuideProtection.start(scene.a);
            equal(ALL_BLOCKED, scene.effects(scene.a), "A");
            equal(VANILLA, scene.effects(scene.b), "B");
            check(!FirstGuideProtection.isProtected(scene.zombie), "a mob");
            check(!FirstGuideProtection.isProtected(null), "no target");
            equal(List.of("INFO started " + A), log(), "log");
        });
    }

    // ---- Things that aren't living ----

    /** Something with a {@code hurt} of its own, and what vanilla did to it. */
    private interface Thing {
        List<String> harm();
    }

    private static void things() {
        for (Class<? extends Entity> type : List.of(TestCrystal.class, TestBoat.class, TestFrame.class,
                TestBullet.class, TestTntCart.class)) {
            run("damage to " + type.getSuperclass().getSimpleName(), scene -> {
                List<String> vanilla = harm(scene, type, "arrow", scene.zombie);
                check(!vanilla.isEmpty(), "vanilla breaks it");
                equal(vanilla, harm(scene, type, "arrow", scene.a), "by A before the start");
                FirstGuideProtection.start(scene.a);
                equal(List.of(), harm(scene, type, "arrow", scene.a), "by A");
                equal(List.of(), harm(scene, type, "player_explosion", scene.a), "by A's explosion");
                equal(vanilla, harm(scene, type, "arrow", scene.b), "by B");
                equal(vanilla, harm(scene, type, "arrow", scene.zombie), "by a mob");
                equal(vanilla, harm(scene, type, "arrow", null), "by nobody");
                equal(vanilla, harm(scene, type, "out_of_world", scene.a), "by A, with a type that bypasses");
                for (End reason : End.values()) {
                    FirstGuideProtection.start(scene.a);
                    FirstGuideProtection.end(scene.a, reason);
                    equal(vanilla, harm(scene, type, "arrow", scene.a), "by A after " + reason);
                }
                // Vanilla's vehicles ask whether the attacker is in creative mode.
                scene.touched.removeIf("getAbilities"::equals);
            });
        }
    }

    /** What vanilla's own {@code hurt} does to a new thing that a burning arrow of the attacker hits. */
    private static List<String> harm(Scene scene, Class<? extends Entity> type, String damage, Entity attacker)
            throws Exception {
        Entity thing = scene.thing(type);
        thing.hurt(source(damage, stub(TestArrow.class), attacker), 5.0F);
        check(!thing.isInvulnerable(), "its own flag stays as it was");
        return ((Thing) thing).harm();
    }

    // ---- Hunger ----

    private static void food() {
        run("food and saturation never go down, but may go up", scene -> {
            FoodData food = scene.a.getFoodData();
            food.setFoodLevel(10);
            food.setSaturation(3.0F);
            food.setExhaustion(3.5F);
            FirstGuideProtection.start(scene.a);
            exhaust(scene.a);
            equal("10 3.0 3.5", values(food), "after hunger, exhaustion and 40 ticks");
            MobEffects.SATURATION.value().applyEffectTick(scene.a, 0);
            equal("11 5.0 3.5", values(food), "the Saturation effect feeds");
            // What Player#aiStep does on Peaceful.
            food.setSaturation(food.getSaturationLevel() + 1.0F);
            food.setFoodLevel(food.getFoodLevel() + 1);
            exhaust(scene.a);
            equal("12 6.0 3.5", values(food), "and what was fed stays");
        });
        run("hunger is vanilla's again after each end", scene -> {
            for (End reason : End.values()) {
                FoodData food = scene.a.getFoodData();
                food.setFoodLevel(10);
                food.setSaturation(3.0F);
                food.setExhaustion(0.0F);
                FirstGuideProtection.start(scene.a);
                FirstGuideProtection.end(scene.a, reason);
                exhaust(scene.a);
                check(food.getSaturationLevel() == 0.0F && food.getFoodLevel() < 10, reason + ": " + values(food));
            }
        });
    }

    /** All that vanilla has to make a player hungry: the Hunger effect, exhaustion, and the food tick. */
    private static void exhaust(TestPlayer player) {
        for (int tick = 0; tick < 40; tick++) {
            MobEffects.HUNGER.value().applyEffectTick(player, 3);
            player.causeFoodExhaustion(1.0F);
            player.getFoodData().tick(player);
        }
    }

    private static String values(FoodData food) {
        return food.getFoodLevel() + " " + food.getSaturationLevel() + " " + food.getExhaustionLevel();
    }

    // ---- Wardens, with vanilla's own choice, anger, roar and attack ----

    private static void wardens() {
        run("a warden without protection: angry, roars, attacks", scene -> {
            TestWarden warden = scene.warden();
            anger(warden, scene.a);
            Roar roar = roar(scene, warden);
            equal("roar at A", warden.targets(scene), "picked");
            roar.tickOrStop(scene.overworld, warden, 1);
            equal("roar at A", warden.targets(scene), "while it roars");
            roar.tickOrStop(scene.overworld, warden, 1_000);
            equal("attack A", warden.targets(scene), "after the roar");
        });
        run("a warden doesn't pick a protected player", scene -> {
            TestWarden warden = scene.warden();
            anger(warden, scene.a);
            FirstGuideProtection.start(scene.a);
            check(!pickRoarTarget(scene, warden), "nobody to roar at");
            equal("", warden.targets(scene), "targets");
            anger(warden, scene.b);
            check(pickRoarTarget(scene, warden), "somebody else");
            equal("roar at B", warden.targets(scene), "targets");
            warden.setAttackTarget(scene.a);
            equal("roar at B", warden.targets(scene), "a refused attack leaves the roar at B alone");
        });
        run("a roar stops when protection begins", scene -> {
            TestWarden warden = scene.warden();
            anger(warden, scene.a);
            Roar roar = roar(scene, warden);
            equal(Pose.ROARING, warden.getPose(), "pose");
            FirstGuideProtection.start(scene.a);
            roar.tickOrStop(scene.overworld, warden, 1);
            equal("", warden.targets(scene), "in the next tick, with no stale target");
            equal(Pose.STANDING, warden.getPose(), "pose");
        });
        run("a roar at somebody else goes on", scene -> {
            TestWarden warden = scene.warden();
            anger(warden, scene.b);
            Roar roar = roar(scene, warden);
            FirstGuideProtection.start(scene.a);
            roar.tickOrStop(scene.overworld, warden, 1);
            equal("roar at B", warden.targets(scene), "while it roars");
            roar.tickOrStop(scene.overworld, warden, 1_000);
            equal("attack B", warden.targets(scene), "after the roar");
        });
        run("a roar that is just over sets no attack target", scene -> {
            TestWarden warden = scene.warden();
            anger(warden, scene.a);
            Roar roar = roar(scene, warden);
            FirstGuideProtection.start(scene.a);
            roar.doStop(scene.overworld, warden, 1_000);
            equal("", warden.targets(scene), "targets");
        });
        run("a warden drops a protected player it attacks", scene -> {
            TestWarden warden = scene.warden();
            warden.setAttackTarget(scene.a);
            BehaviorControl<Warden> check = StopAttackingIfTargetInvalid.create(
                    target -> !warden.canTargetEntity(target), (angry, target) -> { }, false);
            check.tryStart(scene.overworld, warden, 0);
            equal("attack A", warden.targets(scene), "before");
            FirstGuideProtection.start(scene.a);
            check.tryStart(scene.overworld, warden, 1);
            equal("", warden.targets(scene), "at its next check");
        });
        run("a warden is vanilla's again after each end", scene -> {
            for (End reason : End.values()) {
                TestWarden warden = scene.warden();
                FirstGuideProtection.start(scene.a);
                anger(warden, scene.a);
                check(warden.getEntityAngryAt().isEmpty(), "no anger while protected");
                FirstGuideProtection.end(scene.a, reason);
                anger(warden, scene.a);
                roar(scene, warden).tickOrStop(scene.overworld, warden, 1_000);
                equal("attack A", warden.targets(scene), "after " + reason);
            }
        });
    }

    private static void anger(Warden warden, Entity at) {
        warden.increaseAngerAt(at, 100, false);
    }

    private static boolean pickRoarTarget(Scene scene, Warden warden) {
        BehaviorControl<Warden> pick = SetRoarTarget.create(Warden::getEntityAngryAt);
        return pick.tryStart(scene.overworld, warden, 0);
    }

    private static Roar roar(Scene scene, Warden warden) {
        check(pickRoarTarget(scene, warden), "picks somebody to roar at");
        Roar roar = new TestRoar();
        check(roar.tryStart(scene.overworld, warden, 0), "roars");
        return roar;
    }

    // ---- Each way it ends ----

    /** One end, with both players protected: A has nothing left in the same call, and B keeps everything. */
    private static void end(String title, End reason, SceneCase event) {
        run("ends at once: " + title, scene -> {
            FirstGuideProtection.start(scene.a);
            FirstGuideProtection.start(scene.b);
            equal(ALL_BLOCKED, scene.effects(scene.a), "A before");
            LOG.clear();
            event.run(scene);
            equal(VANILLA, scene.effects(scene.a), "A afterwards");
            equal(ALL_BLOCKED, scene.effects(scene.b), "B afterwards");
            equal(List.of("INFO ended " + A + " " + reason), log(), "log");
            FirstGuideProtection.end(scene.a, reason);
            equal(List.of(), log(), "a second end does nothing");
        });
    }

    private interface Action {
        Object by(Scene scene, Player player);
    }

    private static Map<String, Action> passedActions() {
        InteractionHand hand = InteractionHand.MAIN_HAND;
        return Map.of(
                "item use", (s, player) -> InteractionEvent.RIGHT_CLICK_ITEM.invoker().click(player, hand),
                "block use", (s, player) -> InteractionEvent.RIGHT_CLICK_BLOCK.invoker().click(player, hand, null, null),
                "place", (s, player) -> BlockEvent.PLACE.invoker().placeBlock(null, null, null, player),
                "break start", (s, player) ->
                        InteractionEvent.LEFT_CLICK_BLOCK.invoker().click(player, hand, null, null),
                "entity use", (s, player) ->
                        InteractionEvent.INTERACT_ENTITY.invoker().interact(player, s.zombie, hand),
                "container", (s, player) -> {
                    PlayerEvent.OPEN_MENU.invoker().open(player, null);
                    return EventResult.pass();
                },
                "drop", (s, player) -> PlayerEvent.DROP_ITEM.invoker().drop(player, null),
                "armor stand use", (s, player) -> {
                    callback(GuideProtectionArmorStand.class, "player2npc$guideProtectionUse", player, null, hand,
                            new CallbackInfoReturnable<>("interactAt", false));
                    return EventResult.pass();
                });
    }

    private static void ends() {
        end("disconnect", End.DISCONNECT, scene -> FirstGuideProtection.end(scene.a, End.DISCONNECT));
        end("death", End.DEATH, scene -> equal(EventResult.pass(),
                EntityEvent.LIVING_DEATH.invoker().die(scene.a, source("out_of_world", null)), "result"));
        end("dimension change", End.DIMENSION, scene ->
                PlayerEvent.CHANGE_DIMENSION.invoker().change(scene.a, Level.OVERWORLD, Level.NETHER));
        end("attack, and the hit doesn't happen", End.ACTION, scene ->
                equal(EventResult.interruptFalse(), attack(scene, scene.a), "result"));
        end("break", End.ACTION, scene -> equal(EventResult.pass(),
                BlockEvent.BREAK.invoker().breakBlock(null, null, null, scene.a, null), "result"));
        passedActions().forEach((name, action) -> end(name, End.ACTION, scene -> passes(action.by(scene, scene.a))));

        run("ends at once: server stop, for everyone", scene -> {
            FirstGuideProtection.start(scene.a);
            FirstGuideProtection.start(scene.b);
            LOG.clear();
            FirstGuideProtection.clearAll();
            equal(VANILLA, scene.effects(scene.a), "A");
            equal(VANILLA, scene.effects(scene.b), "B");
            equal(Set.of("INFO ended " + A + " SERVER_STOP", "INFO ended " + B + " SERVER_STOP"),
                    new HashSet<>(log()), "log");
        });
        run("actions of others change nothing", scene -> {
            // The same UUID on the client's side of a singleplayer game, which fires some of the events too.
            ClientSidePlayer client = stub(ClientSidePlayer.class);
            client.uuid = A;
            FirstGuideProtection.start(scene.a);
            LOG.clear();
            for (Player other : List.of(client, scene.b)) {
                equal(EventResult.pass(), attack(scene, other), "an attack goes on");
                passedActions().values().forEach(action -> passes(action.by(scene, other)));
                EntityEvent.LIVING_DEATH.invoker().die(other, source("fall", null));
            }
            BlockEvent.PLACE.invoker().placeBlock(null, null, null, null);
            BlockEvent.PLACE.invoker().placeBlock(null, null, null, scene.zombie);
            EntityEvent.LIVING_DEATH.invoker().die(scene.zombie, source("fall", null));
            check(!FirstGuideProtection.isProtected(client), "never on the client");
            equal(ALL_BLOCKED, scene.effects(scene.a), "A");
            equal(List.of(), log(), "log");
        });
    }

    private static EventResult attack(Scene scene, Player player) {
        return PlayerEvent.ATTACK_ENTITY.invoker()
                .attack(player, scene.overworld, scene.zombie, InteractionHand.MAIN_HAND, null);
    }

    private static void passes(Object result) {
        boolean pass = result instanceof CompoundEventResult<?> compound
                ? !compound.isPresent() : EventResult.pass().equals(result);
        check(pass, "the action goes on: " + result);
    }

    /** The real service with real files, so that its two port calls are tested too. */
    private static void guideEnds() {
        run("starts at the first opening, once its mark is saved", scene -> {
            scene.join();
            check(!FirstGuideProtection.isProtected(scene.a), "not by joining");
            equal("ok", scene.send(OnboardingFields.OPENED, "1"), "opened");
            equal(text(1, false, true), Files.readString(scene.file()), "the mark");
            equal(ALL_BLOCKED, scene.effects(scene.a), "A");
            equal(VANILLA, scene.effects(scene.b), "B");
        });
        run("ends at once: the guide is closed, and a reopening doesn't protect", scene -> {
            scene.joinAtPage4();
            scene.send(OnboardingFields.OPENED, "4");
            equal(ALL_BLOCKED, scene.effects(scene.a), "the first opening");
            LOG.clear();
            equal("ok", scene.send(OnboardingFields.CLOSED, "1"), "closed");
            equal(VANILLA, scene.effects(scene.a), "A");
            equal(List.of("INFO ended " + A + " CLOSED"), log(), "log");
            scene.send(OnboardingFields.OPENED, "1");
            equal(VANILLA, scene.effects(scene.a), "opened again");
            OnboardingService.onQuit(scene.a);
            scene.join();
            scene.send(OnboardingFields.OPENED, "1");
            equal(VANILLA, scene.effects(scene.a), "opened after a rejoin");
        });
        run("ends at once: Finish", scene -> {
            scene.join();
            scene.send(OnboardingFields.OPENED, "1");
            for (int page = 2; page <= 6; page++) {
                scene.send(OnboardingFields.PAGE, String.valueOf(page));
            }
            equal(ALL_BLOCKED, scene.effects(scene.a), "turning pages ends nothing");
            LOG.clear();
            equal("ok", scene.send(OnboardingFields.FINISH, "6"), "finish");
            equal(VANILLA, scene.effects(scene.a), "A");
            equal(List.of("INFO ended " + A + " FINISH"), log(), "log");
        });
        run("ends at once: Finish that is refused", scene -> {
            scene.join();
            scene.send(OnboardingFields.OPENED, "1");
            equal("invalid_value", scene.send(OnboardingFields.FINISH, "6"), "finish on page 1");
            equal(VANILLA, scene.effects(scene.a), "A");
        });
        run("ends at once: Finish that can't be saved", scene -> {
            scene.join();
            scene.send(OnboardingFields.OPENED, "1");
            for (int page = 2; page <= 6; page++) {
                scene.send(OnboardingFields.PAGE, String.valueOf(page));
            }
            // A folder with something in it can't be replaced by the file.
            Files.delete(scene.file());
            Files.createDirectories(scene.file().resolve("in the way"));
            equal("save_failed", scene.send(OnboardingFields.FINISH, "6"), "finish");
            equal(VANILLA, scene.effects(scene.a), "A");
        });
        run("ends at once: closed when the player can't be looked up", scene -> {
            scene.joinAtPage4();
            scene.send(OnboardingFields.OPENED, "1");
            scene.server.players.online.remove(A);
            scene.send(OnboardingFields.CLOSED, "1");
            equal(VANILLA, scene.effects(scene.a), "A");
        });
        run("no protection from the 1,200th tick on", scene -> {
            scene.joinAtPage4();
            for (int tick = 0; tick < 1_200; tick++) {
                OnboardingService.serverPost(scene.server);
            }
            check(!com.player2.playerengine.autonomy.AutonomyService.setupHeld(scene.server, A),
                    "the no-show timeout releases the real hold without a platform lookup");
            equal("ok", scene.send(OnboardingFields.OPENED, "1"), "opened");
            equal(VANILLA, scene.effects(scene.a), "A");
            equal(text(4, false, true), Files.readString(scene.file()), "the mark is saved all the same");
        });
        run("no protection when the mark can't be saved", scene -> {
            scene.join();
            Files.createDirectories(scene.file().resolve("in the way"));
            scene.send(OnboardingFields.OPENED, "1");
            equal(VANILLA, scene.effects(scene.a), "A");
        });
    }

    // ---- The check of each server tick ----

    private static void serverTick() {
        run("moved, but not too far", scene -> {
            FirstGuideProtection.start(scene.a);
            for (Vec3 spot : List.of(at(4.0, 0, 0), at(0, 0, -4.0), at(0, 4.0, 0), at(0, -30, 0), at(2.8, -30, 2.8))) {
                position(scene.a, spot);
                scene.tick();
                equal(List.of(), scene.a.teleports, "put back from " + spot);
            }
            equal(ALL_BLOCKED, scene.effects(scene.a), "A");
        });
        for (Vec3 spot : List.of(at(4.01, 0, 0), at(0, 0, -4.01), at(2.9, 0, 2.9), at(0, 4.01, 0), at(4.01, -30, 0))) {
            run("moved too far, to " + spot, scene -> {
                FirstGuideProtection.start(scene.a);
                LOG.clear();
                position(scene.a, spot);
                scene.tick();
                equal(List.of("8.0 64.0 8.0 30.0 10.0"), scene.a.teleports, "back to the start, with the same view");
                equal(ALL_BLOCKED, scene.effects(scene.a), "still protected");
                equal(List.of(), log(), "no log line");
            });
        }
        run("put back at most once a second", scene -> {
            FirstGuideProtection.start(scene.a);
            position(scene.a, at(5, 0, 0));
            scene.tick();
            equal(1, scene.a.teleports.size(), "first");
            for (int tick = 1; tick < 20; tick++) {
                position(scene.a, at(5, 0, 0));
                scene.tick();
                equal(1, scene.a.teleports.size(), "after " + tick + " ticks");
            }
            scene.tick();
            equal(2, scene.a.teleports.size(), "after a second");
        });
        run("put back from a moving mount", scene -> {
            FirstGuideProtection.start(scene.a);
            scene.a.mounted = true;
            scene.tick();
            check(scene.a.mounted, "a mount that stays may stay");
            position(scene.a, at(5, 0, 0));
            scene.tick();
            check(!scene.a.mounted, "dismounted");
            equal(1, scene.a.teleports.size(), "and put back");
        });
        tickEnd("removed", End.DISCONNECT, scene ->
                field(Entity.class, "removalReason").set(scene.a, Entity.RemovalReason.DISCARDED));
        tickEnd("not on the server", End.DISCONNECT, scene -> scene.server.players.online.remove(A));
        tickEnd("replaced", End.DISCONNECT, scene -> scene.addPlayer(A));
        tickEnd("dead", End.DEATH, scene -> scene.a.health = 0.0F);
        tickEnd("in another dimension", End.DIMENSION, scene -> scene.a.world = scene.nether);
    }

    private static void tickEnd(String title, End reason, SceneCase change) {
        end("the player object is " + title, reason, scene -> {
            change.run(scene);
            scene.tick();
            equal(List.of(), scene.a.teleports, "not put back");
        });
    }

    // ---- Identity and the check on join ----

    private static void identityAndJoin() {
        run("a new player object with the same UUID", scene -> {
            FirstGuideProtection.start(scene.a);
            TestPlayer again = scene.addPlayer(A);
            equal(VANILLA, scene.effects(again), "never protected");
            equal(EventResult.pass(), attack(scene, again), "so its attack goes on");
        });
        run("a left-over entry on join", scene -> {
            FirstGuideProtection.start(scene.a);
            FirstGuideProtection.start(scene.b);
            LOG.clear();
            FirstGuideProtection.removeLeftover(scene.addPlayer(A));
            equal(VANILLA, scene.effects(scene.a), "removed");
            equal(ALL_BLOCKED, scene.effects(scene.b), "only that entry");
            equal(List.of("WARN left-over " + A), log(), "log");
        });
        run("nothing left over on join", scene -> {
            FirstGuideProtection.removeLeftover(scene.a);
            equal(List.of(), log(), "log");
        });
    }

    // ---- The hooks ----

    private record Hook(Class<?> mixin, Class<?> target, String method, boolean cancellable) {
    }

    private static final List<Hook> HOOKS = List.of(
            new Hook(GuideProtectionServerPlayer.class, ServerPlayer.class, "hurt", true),
            new Hook(GuideProtectionLivingEntity.class, LivingEntity.class, "hurt", true),
            new Hook(GuideProtectionEntity.class, Entity.class, "isInvulnerableTo", true),
            new Hook(GuideProtectionShulkerBullet.class, ShulkerBullet.class, "hurt", true),
            new Hook(GuideProtectionMinecartTNT.class, MinecartTNT.class, "hurt", true),
            new Hook(GuideProtectionPlayer.class, Player.class, "causeFoodExhaustion", true),
            new Hook(GuideProtectionPlayer.class, Player.class, "canBeSeenAsEnemy", true),
            new Hook(GuideProtectionFoodData.class, FoodData.class, "tick", true),
            new Hook(GuideProtectionMob.class, Mob.class, "setTarget", true),
            new Hook(GuideProtectionWarden.class, Warden.class, "canTargetEntity", true),
            new Hook(GuideProtectionWarden.class, Warden.class, "setAttackTarget", true),
            new Hook(GuideProtectionRoar.class, Roar.class, "canStillUse", true),
            new Hook(GuideProtectionHoglinAi.class, HoglinAi.class, "setAttackTarget", true),
            new Hook(GuideProtectionArmorStand.class, ArmorStand.class, "hurt", true),
            new Hook(GuideProtectionArmorStand.class, ArmorStand.class, "interactAt", false));

    private static void mixins() {
        for (Hook hook : HOOKS) {
            CASES.run("hook " + hook.target.getSimpleName() + "#" + hook.method, () -> {
                List<Method> handlers = Arrays.stream(hook.mixin.getDeclaredMethods())
                        .filter(method -> method.isAnnotationPresent(Inject.class)
                                && method.getAnnotation(Inject.class).method().length == 1
                                && method.getAnnotation(Inject.class).method()[0].split("\\(")[0].equals(hook.method))
                        .toList();
                equal(1, handlers.size(), "handlers");
                Inject inject = handlers.get(0).getAnnotation(Inject.class);
                equal(1, inject.at().length, "injection points");
                equal("HEAD", inject.at()[0].value(), "injection point");
                equal(hook.cancellable, inject.cancellable(), "cancellable");
                List<Method> named = Arrays.stream(hook.target.getDeclaredMethods())
                        .filter(method -> method.getName().equals(hook.method)).toList();
                Class<?>[] taken = handlers.get(0).getParameterTypes();
                List<Method> targets = named.stream().filter(method -> Arrays.equals(method.getParameterTypes(),
                        Arrays.copyOf(taken, taken.length - 1))).toList();
                equal(1, targets.size(), "target methods with these parameters, declared in the class itself");
                Method target = targets.get(0);
                equal(target.getReturnType() == void.class ? CallbackInfo.class : CallbackInfoReturnable.class,
                        taken[taken.length - 1], "last parameter");
                String descriptor = MethodType.methodType(target.getReturnType(), target.getParameterTypes())
                        .toMethodDescriptorString();
                equal(named.size() == 1 ? hook.method : hook.method + descriptor, inject.method()[0],
                        "the name alone, or with the descriptor if the class has more methods of that name");
                equal(Modifier.isStatic(target.getModifiers()), Modifier.isStatic(handlers.get(0).getModifiers()),
                        "static like its target");
            });
        }
        CASES.run("ServerPlayer overrides neither of the Player hooks' targets", () -> {
            for (Method method : ServerPlayer.class.getDeclaredMethods()) {
                check(!Set.of("causeFoodExhaustion", "canBeSeenAsEnemy").contains(method.getName()), method.getName());
            }
        });
        CASES.run("each mixin aims at its class and asks only FirstGuideProtection", () -> {
            for (Hook hook : HOOKS) {
                String source = source("mixins/impl/" + hook.mixin.getSimpleName() + ".java");
                check(source.contains("@Mixin(" + hook.target.getSimpleName() + ".class)"), "target of " + hook.mixin);
                Matcher calls = Pattern.compile("(\\w+)\\.(\\w+)\\(").matcher(
                        source.substring(source.indexOf("public class")));
                while (calls.find()) {
                    check(Set.of("FirstGuideProtection", "cir", "ci").contains(calls.group(1)),
                            hook.mixin.getSimpleName() + " calls " + calls.group());
                }
            }
        });
        CASES.run("every mixin is in the config", () -> {
            List<String> listed = new ArrayList<>();
            try (InputStream in = FirstGuideProtection.class.getResourceAsStream("/player2npc.mixins.json")) {
                JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject()
                        .getAsJsonArray("mixins").forEach(name -> listed.add(name.getAsString()));
            }
            Set<String> missing = new HashSet<>();
            HOOKS.forEach(hook -> missing.add(hook.mixin.getSimpleName()));
            listed.forEach(missing::remove);
            equal(Set.of(), missing, "missing");
        });
    }

    // ---- The source ----

    private static void sources() {
        CASES.run("no protection class names anything another mod uses for the same", () -> {
            Pattern forbidden = Pattern.compile("setInvulnerable|getAbilities|addEffect|removeEffect|removeAllEffects|"
                    + "getAttribute|MobEffects|getPersistentData|CompoundTag");
            List<Path> files = new ArrayList<>();
            for (String folder : List.of("companion/onboarding", "mixins/impl")) {
                try (Stream<Path> all = Files.list(SOURCES.resolve(folder))) {
                    all.filter(file -> folder.startsWith("companion")
                            || file.getFileName().toString().startsWith("GuideProtection")).forEach(files::add);
                }
            }
            for (Hook hook : HOOKS) {
                check(files.stream().anyMatch(file -> file.endsWith(hook.mixin.getSimpleName() + ".java")),
                        "scans " + hook.mixin.getSimpleName());
            }
            for (String name : List.of("FirstGuideProtection.java", "FirstGuideProtectionState.java")) {
                check(files.stream().anyMatch(file -> file.endsWith(name)), "scans " + name);
            }
            for (Path file : files) {
                Matcher match = forbidden.matcher(Files.readString(file));
                check(!match.find(), file + " names a forbidden member");
            }
        });
        CASES.run("the order in Player2NPC", () -> {
            String source = source("Player2NPC.java");
            first(source, "PlayerEvent.PLAYER_JOIN.register((ServerPlayer player) -> {",
                    "FirstGuideProtection.removeLeftover(player);");
            check(source.indexOf("FirstGuideProtection.removeLeftover(") < source.indexOf("OnboardingService.onJoin("),
                    "the join check comes before the guide");
            first(source, "PlayerEvent.PLAYER_QUIT.register((player) -> {",
                    "FirstGuideProtection.end(player, FirstGuideProtectionState.End.DISCONNECT);");
            first(source, "LifecycleEvent.SERVER_STOPPING.register(server -> {", "FirstGuideProtection.clearAll();");
            check(source.contains("TickEvent.SERVER_POST.register(FirstGuideProtection::serverPost);"), "server tick");
            check(source.contains("\n        FirstGuideProtection.register();"), "listeners");
        });
    }

    private static void first(String source, String listener, String line) {
        int start = source.indexOf(listener);
        check(start >= 0, "listener: " + listener);
        check(source.substring(start + listener.length()).stripLeading().startsWith(line), "first line: " + line);
    }

    private static String source(String file) throws IOException {
        return Files.readString(SOURCES.resolve(file)).replace("\r\n", "\n");
    }

    // ---- Fixture ----

    private static final class Scene implements AutoCloseable {
        final Path root = Files.createTempDirectory("first-guide");
        final List<String> touched = new ArrayList<>();
        final TestServer server = stub(TestServer.class);
        final TestWorld overworld = stub(TestWorld.class);
        final TestWorld nether = stub(TestWorld.class);
        final TestPlayer a;
        final TestPlayer b;
        final Zombie zombie = stub(TestZombie.class);
        private int ids;

        Scene() throws Exception {
            server.worldRoot = root;
            server.players = stub(TestPlayers.class);
            server.players.online = new HashMap<>();
            overworld.dimension = Level.OVERWORLD;
            nether.dimension = Level.NETHER;
            a = addPlayer(A);
            b = addPlayer(B);
            LOG.clear();
        }

        TestPlayer addPlayer(UUID uuid) throws Exception {
            TestPlayer player = stub(TestPlayer.class);
            player.profile = new GameProfile(uuid, "Player");
            player.testServer = server;
            player.world = overworld;
            player.health = 20.0F;
            player.touched = touched;
            player.teleports = new ArrayList<>();
            TestConnection connection = stub(TestConnection.class);
            connection.owner = player;
            player.connection = connection;
            position(player, at(0, 0, 0));
            player.setId(++ids);
            field(Entity.class, "bb").set(player, new AABB(8, 64, 8, 9, 66, 9));
            field(Player.class, "abilities").set(player, new Abilities());
            field(Player.class, "foodData").set(player, new TestFood());
            server.players.online.put(uuid, player);
            return player;
        }

        <T extends Entity> T thing(Class<T> type) throws Exception {
            T thing = stub(type);
            field(type, "world").set(thing, overworld);
            field(type, "harm").set(thing, new ArrayList<>());
            position(thing, at(1, 0, 0));
            return thing;
        }

        /** A warden with vanilla's memories and anger, but no senses. */
        TestWarden warden() throws Exception {
            TestWarden warden = stub(TestWarden.class);
            warden.world = overworld;
            warden.pose = Pose.STANDING;
            warden.setId(++ids);
            @SuppressWarnings("unchecked")
            List<MemoryModuleType<?>> memories =
                    (List<MemoryModuleType<?>>) field(WardenAi.class, "MEMORY_TYPES").get(null);
            field(LivingEntity.class, "brain").set(warden,
                    new Brain<Warden>(memories, List.of(), ImmutableList.of(), () -> null));
            field(Warden.class, "angerManagement").set(warden,
                    new AngerManagement(warden::canTargetEntity, Collections.emptyList()));
            return warden;
        }

        void tick() {
            FirstGuideProtection.serverPost(server);
        }

        void join() {
            OnboardingService.onJoin(a, new OnboardingService.ServerPort(server) {
                @Override public boolean autonomousModeOn(UUID id) { return false; }
                @Override public void sendSnapshot(UUID id) { }
            });
        }

        /** Resume on page 4; game-side settings and snapshot transport are isolated by join(). */
        void joinAtPage4() throws IOException {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), text(4, false, false));
            join();
        }

        String send(String action, String text) {
            return OnboardingService.applyUpdate(server, a, action, text).reasonCode();
        }

        Path file() {
            return OwnerCharacterStoragePaths.onboardingFile(root, A);
        }

        /** Which effects a player has right now, as the hooks see it. */
        String effects(ServerPlayer player) throws Exception {
            List<String> effects = new ArrayList<>();
            if (FirstGuideProtection.blocksDamageTo(player, source("mob_attack", zombie))) {
                effects.add("taken");
            }
            if (FirstGuideProtection.blocksDamageFrom(zombie, source("arrow", player))) {
                effects.add("dealt");
            }
            if (harm(this, TestCrystal.class, "arrow", player).isEmpty()) {
                effects.add("things");
            }
            CallbackInfo food = new CallbackInfo("tick", true);
            callback(GuideProtectionFoodData.class, "player2npc$guideProtection", player, food);
            CallbackInfo target = new CallbackInfo("setTarget", true);
            callback(GuideProtectionMob.class, "player2npc$guideProtection", player, target);
            if (food.isCancelled()) {
                effects.add("food");
            }
            if (target.isCancelled()) {
                effects.add("target");
            }
            CallbackInfo attack = new CallbackInfo("setAttackTarget", true);
            callback(GuideProtectionWarden.class, "player2npc$guideProtectionAttack", player, attack);
            equal(attack.isCancelled(), refused(GuideProtectionWarden.class, "player2npc$guideProtectionChoice", player),
                    "a warden's choice and its attack");
            if (attack.isCancelled()) {
                effects.add("warden");
            }
            TestWarden warden = warden();
            warden.getBrain().setMemory(MemoryModuleType.ROAR_TARGET, player);
            if (refused(GuideProtectionRoar.class, "player2npc$guideProtection", overworld, warden, 0L)) {
                effects.add("roar");
            }
            CallbackInfo hoglins = new CallbackInfo("setAttackTarget", true);
            callback(GuideProtectionHoglinAi.class, "player2npc$guideProtection", null, player, hoglins);
            if (hoglins.isCancelled()) {
                effects.add("hoglins");
            }
            // The two hooks in Player ask exactly this; their mixin can't run on its own.
            equal(food.isCancelled(), FirstGuideProtection.isProtected(player), "exhaustion and canBeSeenAsEnemy");
            return String.join(" ", effects);
        }

        @Override
        public void close() throws IOException {
            FirstGuideProtection.clearAll();
            OnboardingService.clearServer(server);
            OnboardingTestSupport.delete(root);
        }
    }

    /** Runs a mixin's handler that doesn't use {@code this}. */
    private static void callback(Class<?> mixin, String name, Object... arguments) {
        try {
            Method handler = Arrays.stream(mixin.getDeclaredMethods())
                    .filter(method -> method.getName().equals(name)).findFirst().orElseThrow();
            handler.setAccessible(true);
            handler.invoke(stub(mixin), arguments);
        } catch (Exception impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Runs such a handler of a method that answers a question. True when it answers no in vanilla's place. */
    private static boolean refused(Class<?> mixin, String name, Object... arguments) {
        CallbackInfoReturnable<Boolean> cir = new CallbackInfoReturnable<>(name, true);
        Object[] all = Arrays.copyOf(arguments, arguments.length + 1);
        all[arguments.length] = cir;
        callback(mixin, name, all);
        check(!cir.isCancelled() || !cir.getReturnValue(), name + " only ever answers no");
        return cir.isCancelled();
    }

    /** The damage types in vanilla's own file of the tag. */
    private static Set<String> types(TagKey<?> tag) {
        String file = "/data/minecraft/tags/damage_type/" + tag.location().getPath() + ".json";
        Set<String> types = new HashSet<>();
        try (InputStream in = DamageType.class.getResourceAsStream(file)) {
            check(in != null, "on the classpath: " + file);
            for (JsonElement type : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("values")) {
                check(!type.getAsString().startsWith("#"), file + " names another tag");
                types.add(type.getAsString());
            }
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return types;
    }

    private static DamageSource source(String type, Entity attacker) {
        return source(type, attacker, attacker);
    }

    /** A damage source of the type, in a tag only if vanilla's file of the tag lists it. */
    private static DamageSource source(String type, Entity direct, Entity attacker) {
        @SuppressWarnings("unchecked")
        Holder<DamageType> holder = (Holder<DamageType>) Proxy.newProxyInstance(
                FirstGuideProtectionSelfTest.class.getClassLoader(), new Class<?>[] {Holder.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("is") && arguments[0] instanceof TagKey<?> tag) {
                        return types(tag).contains("minecraft:" + type);
                    }
                    throw new UnsupportedOperationException(method.toString());
                });
        return new DamageSource(holder, direct, attacker);
    }

    /** Relative to the spot where every player starts. */
    private static Vec3 at(double x, double y, double z) {
        return new Vec3(8 + x, 64 + y, 8 + z);
    }

    private static void position(Entity entity, Vec3 position) {
        try {
            field(Entity.class, "position").set(entity, position);
        } catch (ReflectiveOperationException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** Skips constructors that need a running server. Only the overridden members are used. */
    private static <T> T stub(Class<T> type) throws Exception {
        return type.cast(((Unsafe) field(Unsafe.class, "theUnsafe").get(null)).allocateInstance(type));
    }

    /** The lines of FirstGuideProtection since the last look, shortened. */
    private static List<String> log() {
        List<String> lines = List.copyOf(LOG);
        LOG.clear();
        return lines;
    }

    private static void captureLog() {
        var logger = (org.apache.logging.log4j.core.Logger) LogManager.getLogger(FirstGuideProtection.class);
        logger.setLevel(org.apache.logging.log4j.Level.INFO);
        AbstractAppender appender = new AbstractAppender("first-guide", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                Object[] values = event.getMessage().getParameters();
                String what = event.getMessage().getFormat().contains("left-over") ? "left-over"
                        : values.length == 1 ? "started" : "ended";
                LOG.add(event.getLevel() + " " + what + " "
                        + String.join(" ", Arrays.stream(values).map(String::valueOf).toList()));
            }
        };
        appender.start();
        logger.addAppender(appender);
    }

    private static final class TestPlayer extends ServerPlayer {
        GameProfile profile;
        TestServer testServer;
        TestWorld world;
        float health;
        boolean mounted;
        List<String> touched;
        List<String> teleports;

        private TestPlayer() {
            super(null, null, null, null);
        }

        @Override public GameProfile getGameProfile() { return profile; }
        @Override public UUID getUUID() { return profile.getId(); }
        @Override public Component getName() { return Component.literal(profile.getName()); }
        @Override public MinecraftServer getServer() { return testServer; }
        @Override public ServerLevel level() { return world; }
        @Override public ServerLevel serverLevel() { return world; }
        @Override public float getHealth() { return health; }
        @Override public float getYRot() { return 30.0F; }
        @Override public float getXRot() { return 10.0F; }
        @Override public boolean isPassenger() { return mounted; }
        @Override public void stopRiding() { mounted = false; }
        @Override public boolean hasPermissions(int level) { return false; }
        @Override public boolean isCreative() { return false; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isHurt() { return false; }
        @Override public PlayerTeam getTeam() { return null; }
        @Override public void sendSystemMessage(Component message) { }

        // At the place of GuideProtectionPlayer's two hooks.
        @Override public boolean canBeSeenAsEnemy() { return !FirstGuideProtection.isProtected(this); }
        @Override public void causeFoodExhaustion(float exhaustion) {
            if (!FirstGuideProtection.isProtected(this)) {
                super.causeFoodExhaustion(exhaustion);
            }
        }

        @Override public Abilities getAbilities() {
            touched.add("getAbilities");
            return new Abilities();
        }
        @Override public void setInvulnerable(boolean invulnerable) { touched.add("setInvulnerable"); }
        @Override public boolean addEffect(MobEffectInstance effect, Entity source) { return touched.add("addEffect"); }
        @Override public boolean removeEffect(Holder<MobEffect> effect) { return touched.add("removeEffect"); }
        @Override public boolean removeAllEffects() { return touched.add("removeAllEffects"); }
        @Override public AttributeInstance getAttribute(Holder<Attribute> attribute) {
            touched.add("getAttribute");
            return null;
        }
    }

    /** Stands in for the player object of a client. */
    private static final class ClientSidePlayer extends Player {
        UUID uuid;

        private ClientSidePlayer() {
            super(null, null, 0.0F, null);
        }

        @Override public UUID getUUID() { return uuid; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }

    private static final class TestZombie extends Zombie {
        private TestZombie() {
            super(null);
        }

        @Override public UUID getUUID() { return new UUID(0, 3); }
    }

    private static final class TestFood extends FoodData {
        @Override public void tick(Player player) {
            CallbackInfo ci = new CallbackInfo("tick", true);
            callback(GuideProtectionFoodData.class, "player2npc$guideProtection", player, ci);
            if (!ci.isCancelled()) {
                super.tick(player);
            }
        }
    }

    private static final class TestWarden extends Warden {
        TestWorld world;
        Pose pose;

        private TestWarden() {
            super(null, null);
        }

        @Override public boolean canTargetEntity(Entity target) {
            return !refused(GuideProtectionWarden.class, "player2npc$guideProtectionChoice", target)
                    && super.canTargetEntity(target);
        }
        @Override public void setAttackTarget(LivingEntity target) {
            CallbackInfo ci = new CallbackInfo("setAttackTarget", true);
            callback(GuideProtectionWarden.class, "player2npc$guideProtectionAttack", target, ci);
            if (!ci.isCancelled()) {
                super.setAttackTarget(target);
            }
        }

        String targets(Scene scene) {
            List<String> targets = new ArrayList<>();
            getBrain().getMemory(MemoryModuleType.ROAR_TARGET)
                    .ifPresent(target -> targets.add("roar at " + (target == scene.a ? "A" : "B")));
            getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                    .ifPresent(target -> targets.add("attack " + (target == scene.a ? "A" : "B")));
            return String.join(", ", targets);
        }

        @Override public Level level() { return world; }
        @Override public Pose getPose() { return pose; }
        @Override public void setPose(Pose next) { pose = next; }
        @Override public boolean isNoAi() { return false; }
        @Override public PlayerTeam getTeam() { return null; }
    }

    private static final class TestRoar extends Roar {
        @Override protected boolean canStillUse(ServerLevel level, Warden warden, long gameTime) {
            return !refused(GuideProtectionRoar.class, "player2npc$guideProtection", level, warden, gameTime)
                    && super.canStillUse(level, warden, gameTime);
        }
    }

    /** A burning arrow. */
    private static final class TestArrow extends Arrow {
        private TestArrow() {
            super(null, null);
        }

        @Override public boolean isOnFire() { return true; }
        @Override public Vec3 getDeltaMovement() { return Vec3.ZERO; }
    }

    // The things ask where GuideProtectionEntity does, or GuideProtectionShulkerBullet and GuideProtectionMinecartTNT,
    // and leave the rest to vanilla.

    private static final class TestCrystal extends EndCrystal implements Thing {
        TestWorld world;
        List<String> harm;

        private TestCrystal() {
            super(null, null);
        }

        @Override public boolean isInvulnerableTo(DamageSource source) {
            return FirstGuideProtection.blocksDamageFrom(this, source) || super.isInvulnerableTo(source);
        }
        @Override public List<String> harm() { return harm; }
        @Override public Level level() { return world; }
        @Override public void remove(RemovalReason reason) { harm.add("removed"); }
    }

    private static final class TestBoat extends Boat implements Thing {
        TestWorld world;
        List<String> harm;

        private TestBoat() {
            super(null, null);
        }

        @Override public boolean isInvulnerableTo(DamageSource source) {
            return FirstGuideProtection.blocksDamageFrom(this, source) || super.isInvulnerableTo(source);
        }
        @Override public List<String> harm() { return harm; }
        @Override public Level level() { return world; }
        @Override public void setDamage(float damage) { harm.add("damaged"); }
        @Override public float getDamage() { return harm.contains("damaged") ? 50.0F : 0.0F; }
        @Override public void setHurtTime(int time) { }
        @Override public void setHurtDir(int direction) { }
        @Override public int getHurtDir() { return 1; }
        @Override protected void destroy(DamageSource source) { harm.add("destroyed"); }
    }

    private static final class TestFrame extends ItemFrame implements Thing {
        TestWorld world;
        List<String> harm;

        private TestFrame() {
            super(null, null);
        }

        @Override public boolean isInvulnerableTo(DamageSource source) {
            return FirstGuideProtection.blocksDamageFrom(this, source) || super.isInvulnerableTo(source);
        }
        @Override public List<String> harm() { return harm; }
        @Override public Level level() { return world; }
        @Override public ItemStack getItem() { return ItemStack.EMPTY; }
        @Override public void kill() { harm.add("killed"); }
        @Override public void dropItem(Entity breaker) { }
    }

    private static final class TestBullet extends ShulkerBullet implements Thing {
        TestWorld world;
        List<String> harm;

        private TestBullet() {
            super(null, null);
        }

        @Override public boolean hurt(DamageSource source, float amount) {
            return !FirstGuideProtection.blocksDamageFrom(this, source) && super.hurt(source, amount);
        }
        @Override public List<String> harm() { return harm; }
        @Override public Level level() { return world; }
        @Override public void playSound(SoundEvent sound, float volume, float pitch) { }
        @Override public void remove(RemovalReason reason) { harm.add("removed"); }
    }

    private static final class TestTntCart extends MinecartTNT implements Thing {
        TestWorld world;
        List<String> harm;

        private TestTntCart() {
            super(null, null);
        }

        @Override public boolean hurt(DamageSource source, float amount) {
            return !FirstGuideProtection.blocksDamageFrom(this, source) && super.hurt(source, amount);
        }
        @Override protected void explode(DamageSource source, double radius) { harm.add("exploded"); }
        @Override public List<String> harm() { return harm; }
        @Override public Level level() { return world; }
        @Override public void setDamage(float damage) { harm.add("damaged"); }
        @Override public float getDamage() { return 0.0F; }
        @Override public void setHurtTime(int time) { }
        @Override public void setHurtDir(int direction) { }
        @Override public int getHurtDir() { return 1; }
    }

    private static final class TestDamageSources extends DamageSources {
        private TestDamageSources() {
            super(null);
        }

        @Override public DamageSource explosion(Entity direct, Entity attacker) {
            return source("player_explosion", direct, attacker);
        }
    }

    private static final class TestConnection extends ServerGamePacketListenerImpl {
        TestPlayer owner;

        private TestConnection() {
            super(null, null, null, null);
        }

        @Override public void teleport(double x, double y, double z, float yaw, float pitch) {
            check(!owner.mounted, "dismounted first");
            owner.teleports.add(x + " " + y + " " + z + " " + yaw + " " + pitch);
            position(owner, new Vec3(x, y, z));
        }
    }

    private static final class TestPlayers extends PlayerList {
        Map<UUID, ServerPlayer> online;

        private TestPlayers() {
            super(null, null, null, 2);
        }

        @Override public ServerPlayer getPlayer(UUID uuid) { return online.get(uuid); }
        @Override public List<ServerPlayer> getPlayers() { return List.copyOf(online.values()); }
    }

    private static final class TestWorld extends ServerLevel {
        ResourceKey<Level> dimension;

        private TestWorld() {
            super(null, null, null, null, null, null, null, false, 0, null, false, null);
        }

        @Override public ResourceKey<Level> dimension() { return dimension; }
        @Override public Difficulty getDifficulty() { return Difficulty.NORMAL; }
        @Override public GameRules getGameRules() { return new GameRules(); }
        @Override public RandomSource getRandom() { return RandomSource.create(1); }
        @Override public WorldBorder getWorldBorder() { return new WorldBorder(); }
        @Override public DamageSources damageSources() {
            try {
                return stub(TestDamageSources.class);
            } catch (Exception impossible) {
                throw new AssertionError(impossible);
            }
        }
        @Override public Explosion explode(Entity by, DamageSource source, ExplosionDamageCalculator rules, double x,
                                           double y, double z, float radius, boolean fire, ExplosionInteraction kind) {
            ((Thing) by).harm().add("exploded");
            return null;
        }
        @Override public void gameEvent(Holder<GameEvent> event, Vec3 position, GameEvent.Context context) { }
        @Override public <T extends ParticleOptions> int sendParticles(
                T particle, double x, double y, double z, int count, double dx, double dy, double dz, double speed) {
            return 0;
        }
        /** The service asks for it to send the join message. There is no network here. */
        @Override public RegistryAccess registryAccess() { throw new IllegalStateException("no network"); }
    }

    private static final class TestServer extends MinecraftServer {
        Path worldRoot;
        TestPlayers players;

        private TestServer() {
            super(null, null, null, null, null, null, null, null);
        }

        @Override public Path getWorldPath(LevelResource resource) { return worldRoot; }
        @Override public PlayerList getPlayerList() { return players; }
        @Override public boolean isDedicatedServer() { return false; }
        @Override protected boolean initServer() { throw new AssertionError("No live server"); }
        @Override public int getOperatorUserPermissionLevel() { return 4; }
        @Override public int getFunctionCompilationLevel() { return 2; }
        @Override public boolean shouldRconBroadcast() { return false; }
        @Override protected SampleLogger getTickTimeLogger() { return null; }
        @Override public boolean isTickTimeLoggingEnabled() { return false; }
        @Override public SystemReport fillServerSystemReport(SystemReport report) { return report; }
        @Override public int getRateLimitPacketsPerSecond() { return 0; }
        @Override public boolean isEpollEnabled() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public boolean isPublished() { return false; }
        @Override public boolean shouldInformAdmins() { return false; }
        @Override public boolean isSingleplayerOwner(GameProfile profile) { return false; }
    }
}
