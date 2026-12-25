package io.github.trini3.tff.fabric.gametest;

import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.GunLogic.Click;
import io.github.trini3.tff.gun.GunLogic.FireResult;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffRegistries;
import io.github.trini3.tff.testgun.TestMosin;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Manual actions (a click works the bolt after every shot) and round-by-round reloads with an end
 * step (the bolt opens, rounds go in one at a time, the bolt closes), on the quick
 * {@code tff_test:test_bolt}: 3 rounds, 2 ticks between shots, 6 ticks to work the bolt, 4 ticks
 * to open and load the first round, 3 per further round and 6 to close. Then the shipped Mosin:
 * its data, and that it kills what it should in one shot.
 */
public final class ManualActionGameTests {
	private static final ResourceKey<AmmoDefinition> SHELL = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_test", "test_shell"));
	private static final ResourceKey<AmmoDefinition> ROUND = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_ammo", "762x54r"));

	/** A survival player in the test area facing +Z (south), holding {@code gun} with {@code rounds} loaded. The gun ticks like a held item. */
	private static Player shooter(GameTestHelper helper, ItemStack gun, int capacity, int rounds, ResourceKey<AmmoDefinition> ammo) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		Vec3 pos = helper.absoluteVec(new Vec3(1.5, 1, 1.5));
		player.snapTo(pos.x, pos.y, pos.z, 0f, 0f);
		GunItem.setState(gun, GunState.EMPTY.withCapacity(capacity).withRounds(rounds, Optional.of(ammo)));
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		// Mock players aren't ticked by the level, so tick the held gun as a real player's inventory would.
		helper.onEachTick(() -> GunLogic.inventoryTick(player, gun, helper.getLevel(), true));
		return player;
	}

	private static Player boltShooter(GameTestHelper helper, ItemStack gun, int rounds) {
		return shooter(helper, gun, 3, rounds, SHELL);
	}

	private static int bulletsFrom(GameTestHelper helper, Player player) {
		AABB box = new AABB(player.blockPosition()).inflate(32);
		return helper.getLevel().getEntitiesOfClass(BulletEntity.class, box, b -> b.getOwner() == player).size();
	}

	@GameTest
	public void boltDefinitionLoads(GameTestHelper helper) {
		GunDefinition gun = TffRegistries.gun(helper.getLevel().registryAccess(), ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("tff_test", "test_bolt")))
			.orElseThrow(() -> helper.assertionException("test_bolt definition missing"));
		helper.assertTrue(gun.manualAction(), "manual action");
		helper.assertValueEqual(gun.action().ticks(), 6, "action ticks");
		helper.assertTrue(gun.reloadEndsWithStep(), "reload has an end step");
		helper.assertValueEqual(gun.reload().endTicks(), 6, "end ticks");
		GunDefinition auto = TffRegistries.gun(helper.getLevel().registryAccess(), ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("tff_test", "test_gun")))
			.orElseThrow(() -> helper.assertionException("test_gun definition missing"));
		helper.assertFalse(auto.manualAction(), "guns work their own action unless told otherwise");
		helper.assertFalse(auto.reloadEndsWithStep(), "no end step unless given");
		helper.succeed();
	}

	/** Shoot, click (works the bolt), click (fires): a click meant as a shot never fires a spent chamber. */
	@GameTest(maxTicks = 40)
	public void manualActionNeedsWorkingAfterEveryShot(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = boltShooter(helper, gun, 3);
		helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f), FireResult.FIRED, "first shot");
		helper.assertTrue(GunItem.state(gun).spent(), "the case stays in");
		helper.startSequence()
			.thenExecuteAfter(3, () -> {
				int bullets = bulletsFrom(helper, player);
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.FIRE), FireResult.SPENT, "a shot before working the bolt");
				helper.assertValueEqual(GunItem.state(gun).rounds(), 2, "nothing fired");
				helper.assertValueEqual(bulletsFrom(helper, player), bullets, "no new bullets");
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.CYCLE), FireResult.CYCLED, "working the bolt");
				helper.assertTrue(GunItem.state(gun).cycling(), "working it");
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f), FireResult.CYCLING, "clicks while working it");
				helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.CYCLING, "no reload while working it");
			})
			.thenExecuteAfter(8, () -> {
				GunState state = GunItem.state(gun);
				helper.assertFalse(state.cycling(), "bolt worked");
				helper.assertFalse(state.spent(), "case thrown out");
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.FIRE), FireResult.FIRED, "second shot");
				helper.assertValueEqual(GunItem.state(gun).rounds(), 1, "rounds after the second shot");
				helper.assertTrue(GunItem.state(gun).spent(), "spent again");
			})
			.thenSucceed();
	}

	/** Clicks the client meant for something the gun isn't ready for do nothing (no surprise shots). */
	@GameTest
	public void mismatchedClicksDoNothing(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = boltShooter(helper, gun, 2);
		helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.CYCLE), FireResult.NOTHING, "working a clear bolt");
		helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.CLOSE), FireResult.NOTHING, "closing without a reload");
		helper.assertValueEqual(GunItem.state(gun).rounds(), 2, "nothing fired");
		helper.assertValueEqual(bulletsFrom(helper, player), 0, "no bullets");
		helper.succeed();
	}

	/** The client finishes working the bolt a moment before the server: a shot in that gap finishes it and fires. */
	@GameTest(maxTicks = 30)
	public void lateShotFinishesWorkingTheBolt(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = boltShooter(helper, gun, 3);
		GunLogic.tryFire(player, 0f, 0f);
		helper.startSequence()
			.thenExecuteAfter(3, () -> helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.CYCLE), FireResult.CYCLED, "working the bolt"))
			.thenExecuteAfter(6 - GunLogic.ACTION_TOLERANCE + 1, () -> {
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.FIRE), FireResult.FIRED, "late shot");
				helper.assertValueEqual(GunItem.state(gun).rounds(), 1, "fired");
			})
			.thenSucceed();
	}

	@GameTest
	public void puttingTheGunAwayMidWayLeavesTheCaseIn(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		GunItem.setState(gun, GunState.EMPTY.withCapacity(3).withRounds(2, Optional.of(SHELL)).withSpent(true).withCycle(helper.getLevel().getGameTime(), helper.getLevel().getGameTime() + 6));
		GunLogic.inventoryTick(player, gun, helper.getLevel(), false);
		helper.assertFalse(GunItem.state(gun).cycling(), "stopped working the bolt");
		helper.assertTrue(GunItem.state(gun).spent(), "the case is still in");
		helper.succeed();
	}

	/** Opening the bolt to load throws the spent case out; rounds go in one by one, then the bolt closes. */
	@GameTest(maxTicks = 40)
	public void boltReloadOpensLoadsAndCloses(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = boltShooter(helper, gun, 0);
		GunItem.setState(gun, GunItem.state(gun).withSpent(true));
		player.getInventory().add(new ItemStack(Items.GOLD_NUGGET, 2));
		helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload start");
		helper.assertFalse(GunItem.state(gun).spent(), "case thrown out");
		helper.startSequence()
			.thenExecuteAfter(5, () -> {
				GunState state = GunItem.state(gun);
				helper.assertValueEqual(state.rounds(), 1, "first round in");
				helper.assertValueEqual(state.reloadStep(), 1, "loading the second");
			})
			.thenExecuteAfter(3, () -> {
				GunState state = GunItem.state(gun);
				helper.assertValueEqual(state.rounds(), 2, "second round in");
				helper.assertTrue(state.inEndStep(), "out of ammo: closing the bolt");
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f), FireResult.RELOADING, "no shot while closing");
			})
			.thenExecuteAfter(6, () -> {
				helper.assertFalse(GunItem.state(gun).reloading(), "bolt closed");
				helper.assertValueEqual(player.getInventory().countItem(Items.GOLD_NUGGET), 0, "both rounds used");
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f), FireResult.FIRED, "ready to fire");
			})
			.thenSucceed();
	}

	/** A full magazine closes the bolt by itself; a click mid-way skips the rounds still to load. */
	@GameTest(maxTicks = 40)
	public void clickDuringBoltReloadClosesTheBolt(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = boltShooter(helper, gun, 0);
		player.getInventory().add(new ItemStack(Items.GOLD_NUGGET, 10));
		GunLogic.startReload(player);
		helper.startSequence()
			.thenExecuteAfter(5, () -> {
				helper.assertValueEqual(GunItem.state(gun).rounds(), 1, "first round in");
				helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f, Click.CLOSE), FireResult.CLOSING, "click closes the bolt");
				GunState state = GunItem.state(gun);
				helper.assertTrue(state.inEndStep(), "closing");
				helper.assertValueEqual(state.rounds(), 1, "the round being loaded is skipped");
			})
			.thenExecuteAfter(7, () -> {
				helper.assertFalse(GunItem.state(gun).reloading(), "bolt closed");
				helper.assertValueEqual(player.getInventory().countItem(Items.GOLD_NUGGET), 9, "one round used");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 40)
	public void fullBoltReloadEndsWithTheEndStep(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_BOLT.get());
		Player player = boltShooter(helper, gun, 1);
		player.getInventory().add(new ItemStack(Items.GOLD_NUGGET, 10));
		GunLogic.startReload(player);
		helper.startSequence()
			// 4 ticks for the first round, 3 for the second (now full), then 6 to close.
			.thenExecuteAfter(8, () -> {
				helper.assertValueEqual(GunItem.state(gun).rounds(), 3, "full");
				helper.assertTrue(GunItem.state(gun).inEndStep(), "closing the bolt");
			})
			.thenExecuteAfter(6, () -> helper.assertFalse(GunItem.state(gun).reloading(), "done"))
			.thenSucceed();
	}

	// ---------------------------------------------------------------- the shipped Mosin-Nagant

	@GameTest
	public void mosinDefinitionLoads(GameTestHelper helper) {
		var registries = helper.getLevel().registryAccess();
		GunDefinition gun = TffRegistries.gun(registries, ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("mosin", "mosin_nagant")))
			.orElseThrow(() -> helper.assertionException("mosin_nagant definition missing"));
		helper.assertValueEqual(gun.capacity(), 5, "capacity");
		helper.assertTrue(gun.manualAction(), "bolt action");
		helper.assertValueEqual(gun.reload().mode(), GunDefinition.ReloadMode.PER_ROUND, "round by round");
		helper.assertTrue(gun.reloadEndsWithStep(), "closes the bolt at the end");
		helper.assertValueEqual(gun.action().sounds().size(), 2, "bolt sounds");
		helper.assertValueEqual(gun.reload().endSounds().size(), 1, "closing sound");
		AmmoDefinition round = TffRegistries.ammo(registries, ROUND).orElseThrow(() -> helper.assertionException("7.62x54R missing"));
		helper.assertTrue(round.matches(new ItemStack(TffTestContent.mosinRound())), "takes the 7.62x54R round item");
		helper.assertValueEqual(round.pellets(), 1, "one bullet");
		helper.succeed();
	}

	/** Shoots the Mosin from 4 blocks north of {@code target} at {@code height} blocks up its front. */
	private static Mob mosinShot(GameTestHelper helper, EntityType<? extends Mob> type, double height) {
		Mob mob = helper.spawn(type, new Vec3(1.5, 1, 5.5));
		mob.setNoAi(true);
		mob.setYRot(180f);
		mob.setYBodyRot(180f);
		mob.setYHeadRot(180f);
		mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 200)); // no sunburn muddling the damage
		ItemStack gun = new ItemStack(TestMosin.MOSIN_NAGANT.get());
		Player player = shooter(helper, gun, 5, 5, ROUND);
		Vec3 d = mob.position().add(0, height, 0).subtract(player.getEyePosition());
		float yRot = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
		float xRot = (float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance()));
		helper.assertValueEqual(GunLogic.tryFire(player, yRot, xRot), FireResult.FIRED, "shot");
		return mob;
	}

	@GameTest(maxTicks = 20)
	public void mosinBodyShotKillsAZombie(GameTestHelper helper) {
		Mob zombie = mosinShot(helper, EntityTypes.ZOMBIE, 1.0);
		helper.succeedWhen(() -> helper.assertTrue(zombie.isDeadOrDying(), "zombie still has " + zombie.getHealth() + " health"));
	}

	@GameTest(maxTicks = 20)
	public void mosinHeadshotKillsAVindicator(GameTestHelper helper) {
		helper.assertTrue(TffConfig.get().headshotMultiplier() >= 24f / 22f, "needs the default headshot multiplier");
		Mob vindicator = mosinShot(helper, EntityTypes.VINDICATOR, 1.75);
		helper.succeedWhen(() -> helper.assertTrue(vindicator.isDeadOrDying(), "vindicator still has " + vindicator.getHealth() + " health"));
	}

	@GameTest(maxTicks = 20)
	public void mosinHeadshotKillsAnEvoker(GameTestHelper helper) {
		Mob evoker = mosinShot(helper, EntityTypes.EVOKER, 1.75);
		helper.succeedWhen(() -> helper.assertTrue(evoker.isDeadOrDying(), "evoker still has " + evoker.getHealth() + " health"));
	}

	/** A body shot leaves a vindicator (24 health, no armor) on 2. */
	@GameTest(maxTicks = 20)
	public void mosinBodyShotWoundsAVindicator(GameTestHelper helper) {
		Mob vindicator = mosinShot(helper, EntityTypes.VINDICATOR, 1.0);
		helper.succeedWhen(() -> helper.assertTrue(Math.abs(vindicator.getHealth() - 2f) < 0.01f, "vindicator has " + vindicator.getHealth() + " health"));
	}
}
