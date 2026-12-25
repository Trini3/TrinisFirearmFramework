package io.github.trini3.tff.fabric.gametest;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.GunState.Rounds;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.GunLogic.FireResult;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffEntities;
import io.github.trini3.tff.registry.TffRegistries;
import io.github.trini3.tff.testgun.TestMosin;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Guns that take more than one ammo type: choosing the type, loading a mix (the last round in is
 * the first out), falling back to another type, and tracers. Mostly on the quick
 * {@code tff_test:test_mixed}: 4 rounds of {@code test_ball} (iron nuggets) or {@code test_tracer}
 * (glowstone dust), 1 tick between shots, 4 ticks to load the first round and 2 per further round.
 * Then the Mosin's tracer round.
 */
public final class AmmoTypeGameTests {
	private static final ResourceKey<AmmoDefinition> BALL = ammoKey("tff_test", "test_ball");
	private static final ResourceKey<AmmoDefinition> TRACER = ammoKey("tff_test", "test_tracer");
	private static final ResourceKey<AmmoDefinition> SHELL = ammoKey("tff_test", "test_shell");
	private static final ResourceKey<AmmoDefinition> MOSIN_BALL = ammoKey("tff_ammo", "762x54r");
	private static final ResourceKey<AmmoDefinition> MOSIN_TRACER = ammoKey("tff_ammo", "762x54r_tracer");

	static ResourceKey<AmmoDefinition> ammoKey(String namespace, String path) {
		return ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath(namespace, path));
	}

	/** A player in the test area facing +Z, holding {@code gun} with {@code loaded} in it. The gun ticks like a held item. */
	static Player shooter(GameTestHelper helper, GameType mode, ItemStack gun, int capacity, List<Rounds> loaded) {
		Player player = helper.makeMockServerPlayer(mode);
		Vec3 pos = helper.absoluteVec(new Vec3(1.5, 1, 1.5));
		player.snapTo(pos.x, pos.y, pos.z, 0f, 0f);
		GunState state = GunState.EMPTY.withCapacity(capacity);
		for (Rounds rounds : loaded) {
			state = state.withRoundsLoaded(rounds.round(), rounds.count());
		}
		GunItem.setState(gun, state);
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		// Mock players aren't ticked by the level, so tick the held gun as a real player's inventory would.
		helper.onEachTick(() -> GunLogic.inventoryTick(player, gun, helper.getLevel(), true));
		return player;
	}

	/** Sets the main-hand gun to load only {@code ammo}, as the switch-ammo key would. */
	private static boolean select(Player player, ResourceKey<AmmoDefinition> ammo) {
		return GunLogic.setLoadPlan(player, LoadPlan.of(new Round(ammo)), false);
	}

	private static Player mixedShooter(GameTestHelper helper, ItemStack gun, List<Rounds> loaded) {
		return shooter(helper, GameType.SURVIVAL, gun, 4, loaded);
	}

	private static GunDefinition mixedGun(GameTestHelper helper) {
		return TffRegistries.gun(helper.getLevel().registryAccess(), ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("tff_test", "test_mixed")))
			.orElseThrow(() -> helper.assertionException("test_mixed definition missing"));
	}

	static List<BulletEntity> bulletsFrom(GameTestHelper helper, Player player) {
		AABB box = new AABB(player.blockPosition()).inflate(64);
		return helper.getLevel().getEntitiesOfClass(BulletEntity.class, box, b -> b.getOwner() == player);
	}

	/** Fires once and returns the one bullet the shot made. */
	static BulletEntity fire(GameTestHelper helper, Player player, String what) {
		Set<BulletEntity> before = new HashSet<>(bulletsFrom(helper, player));
		helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f), FireResult.FIRED, what);
		List<BulletEntity> fired = bulletsFrom(helper, player).stream().filter(b -> !before.contains(b)).toList();
		helper.assertValueEqual(fired.size(), 1, "bullets from " + what);
		return fired.getFirst();
	}

	private static void assertFired(GameTestHelper helper, BulletEntity bullet, ResourceKey<AmmoDefinition> ammo, String what) {
		helper.assertValueEqual(bullet.ammo(), Optional.of(ammo), what + " ammo");
		boolean tracer = ammo.equals(TRACER) || ammo.equals(MOSIN_TRACER);
		helper.assertValueEqual(bullet.getType(), tracer ? TffEntities.TRACER.get() : TffEntities.BULLET.get(), what + " entity type");
		helper.assertValueEqual(bullet.tracer().isPresent(), tracer, what + " is a tracer");
	}

	// ---------------------------------------------------------------- choosing the type

	@GameTest
	public void selectingOnlyTakesAmmoTheGunTakes(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of());
		helper.assertFalse(select(player, SHELL), "the gun doesn't take shells");
		helper.assertTrue(GunItem.state(gun).plan().isDefault(), "nothing selected");
		helper.assertTrue(select(player, TRACER), "the gun takes tracers");
		helper.assertValueEqual(GunItem.state(gun).plan(), LoadPlan.of(new Round(TRACER)), "tracers selected");
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
		helper.assertFalse(select(player, BALL), "no gun in hand");
		helper.succeed();
	}

	/** The switch key goes through the types the player has rounds of, or every type if they have none. */
	@GameTest
	public void switchingGoesThroughTheTypesAtHand(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of());
		GunDefinition def = mixedGun(helper);
		var registries = helper.getLevel().registryAccess();
		GunState none = GunItem.state(gun);
		LoadPlan onlyBall = LoadPlan.of(new Round(BALL));
		LoadPlan onlyTracer = LoadPlan.of(new Round(TRACER));
		GunState ball = none.withPlan(onlyBall);
		GunState tracer = none.withPlan(onlyTracer);

		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 4));
		player.getInventory().add(new ItemStack(Items.GLOWSTONE_DUST, 4));
		helper.assertValueEqual(GunLogic.nextPlan(player, def, none, registries), onlyTracer, "nothing selected loads ball, so next is tracer");
		helper.assertValueEqual(GunLogic.nextPlan(player, def, tracer, registries), onlyBall, "back round to ball");

		player.getInventory().clearContent();
		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 4));
		helper.assertValueEqual(GunLogic.nextPlan(player, def, ball, registries), onlyBall, "no tracers to switch to");
		helper.assertValueEqual(GunLogic.nextPlan(player, def, tracer, registries), onlyBall, "off a type the player has none of");

		player.getInventory().clearContent();
		helper.assertValueEqual(GunLogic.nextPlan(player, def, ball, registries), onlyTracer, "with no rounds at all, every type");

		Player creative = helper.makeMockServerPlayer(GameType.CREATIVE);
		creative.getInventory().add(new ItemStack(Items.IRON_NUGGET, 4));
		helper.assertValueEqual(GunLogic.nextPlan(creative, def, ball, registries), onlyTracer, "creative players load any type");
		helper.succeed();
	}

	// ---------------------------------------------------------------- loading

	@GameTest(maxTicks = 30)
	public void reloadLoadsTheSelectedType(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of());
		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 8));
		player.getInventory().add(new ItemStack(Items.GLOWSTONE_DUST, 8));
		GunDefinition def = mixedGun(helper);
		var registries = helper.getLevel().registryAccess();
		helper.assertValueEqual(GunLogic.findAmmo(player, def, GunItem.state(gun), registries).map(GunLogic.AmmoMatch::key), Optional.of(BALL),
			"with nothing selected, the first type in the gun's list");
		select(player, TRACER);
		helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload start");
		helper.startSequence()
			// 4 ticks for the first round, 2 for each of the other 3.
			.thenExecuteAfter(11, () -> {
				GunState state = GunItem.state(gun);
				helper.assertFalse(state.reloading(), "done");
				helper.assertValueEqual(state.loaded(), List.of(new Rounds(TRACER, 4)), "loaded");
				helper.assertValueEqual(player.getInventory().countItem(Items.GLOWSTONE_DUST), 4, "tracers used");
				helper.assertValueEqual(player.getInventory().countItem(Items.IRON_NUGGET), 8, "ball rounds left alone");
				helper.assertValueEqual(state.plan(), LoadPlan.of(new Round(TRACER)), "still selected");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 30)
	public void runningOutOfTheSelectedTypeLoadsAnother(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of());
		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 4));
		player.getInventory().add(new ItemStack(Items.GLOWSTONE_DUST, 1));
		select(player, TRACER);
		GunLogic.startReload(player);
		helper.startSequence()
			.thenExecuteAfter(11, () -> {
				GunState state = GunItem.state(gun);
				helper.assertFalse(state.reloading(), "done");
				helper.assertValueEqual(state.loaded(), List.of(new Rounds(TRACER, 1), new Rounds(BALL, 3)), "loaded, bottom first");
				helper.assertValueEqual(player.getInventory().countItem(Items.IRON_NUGGET), 1, "ball rounds used");
				helper.assertValueEqual(state.plan(), LoadPlan.of(new Round(TRACER)), "tracers stay selected for the next reload");
			})
			.thenSucceed();
	}

	/** Switching while rounds go in one by one switches the rounds still to come. */
	@GameTest(maxTicks = 30)
	public void switchingMidReloadSwitchesTheRest(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of());
		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 4));
		player.getInventory().add(new ItemStack(Items.GLOWSTONE_DUST, 4));
		GunLogic.startReload(player);
		helper.startSequence()
			.thenExecuteAfter(5, () -> {
				helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(BALL, 1)), "first round");
				helper.assertTrue(select(player, TRACER), "switch");
				helper.assertTrue(GunItem.state(gun).reloading(), "the reload carries on");
			})
			.thenExecuteAfter(6, () -> {
				GunState state = GunItem.state(gun);
				helper.assertFalse(state.reloading(), "done");
				helper.assertValueEqual(state.loaded(), List.of(new Rounds(BALL, 1), new Rounds(TRACER, 3)), "loaded, bottom first");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 30)
	public void creativeLoadsTheSelectedTypeForFree(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = shooter(helper, GameType.CREATIVE, gun, 4, List.of());
		select(player, TRACER);
		helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload with an empty inventory");
		helper.startSequence()
			.thenExecuteAfter(11, () -> helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(TRACER, 4)), "loaded"))
			.thenSucceed();
	}

	// ---------------------------------------------------------------- firing a mix

	/** Rounds go in on top of what is loaded, and the top round fires first, like a real magazine. */
	@GameTest(maxTicks = 40)
	public void mixedLoadFiresTheLastRoundInFirst(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of(new Rounds(BALL, 2)));
		player.getInventory().add(new ItemStack(Items.GLOWSTONE_DUST, 2));
		select(player, TRACER);
		helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "topping up");
		helper.startSequence()
			.thenExecuteAfter(7, () -> {
				helper.assertFalse(GunItem.state(gun).reloading(), "full");
				helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(BALL, 2), new Rounds(TRACER, 2)), "loaded, bottom first");
				assertFired(helper, fire(helper, player, "first shot"), TRACER, "first shot");
			})
			.thenExecuteAfter(2, () -> assertFired(helper, fire(helper, player, "second shot"), TRACER, "second shot"))
			.thenExecuteAfter(2, () -> assertFired(helper, fire(helper, player, "third shot"), BALL, "third shot"))
			.thenExecuteAfter(2, () -> {
				assertFired(helper, fire(helper, player, "fourth shot"), BALL, "fourth shot");
				helper.assertValueEqual(GunItem.state(gun).rounds(), 0, "empty");
			})
			.thenExecuteAfter(2, () -> helper.assertValueEqual(GunLogic.tryFire(player, 0f, 0f), FireResult.EMPTY, "fifth click"))
			.thenSucceed();
	}

	// ---------------------------------------------------------------- tracers

	@GameTest
	public void tracerBulletsCarryTheirLook(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = mixedShooter(helper, gun, List.of(new Rounds(TRACER, 1)));
		BulletEntity bullet = fire(helper, player, "tracer shot");
		assertFired(helper, bullet, TRACER, "tracer shot");
		AmmoDefinition.Tracer tracer = bullet.tracer().orElseThrow();
		helper.assertValueEqual(tracer.color() & 0xFFFFFF, 0x40FF40, "colour");
		helper.assertValueEqual(tracer.light(), 12, "light");
		helper.assertValueEqual(tracer.burnTicks(), 10, "burn time");
		helper.assertTrue(bullet.tracerBurning(0f), "burning when fired");
		helper.assertTrue(bullet.origin().distanceTo(player.getEyePosition()) < 1e-4, "remembers where it was fired from");
		helper.succeed();
	}

	@GameTest
	public void mosinTakesBallAndTracerRounds(GameTestHelper helper) {
		var registries = helper.getLevel().registryAccess();
		GunDefinition mosin = TffRegistries.gun(registries, ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("mosin", "mosin_nagant")))
			.orElseThrow(() -> helper.assertionException("mosin_nagant definition missing"));
		helper.assertValueEqual(mosin.ammo(), List.of(MOSIN_BALL, MOSIN_TRACER), "ammo types, ball first");
		AmmoDefinition ball = TffRegistries.ammo(registries, MOSIN_BALL).orElseThrow(() -> helper.assertionException("7.62x54R missing"));
		AmmoDefinition tracer = TffRegistries.ammo(registries, MOSIN_TRACER).orElseThrow(() -> helper.assertionException("7.62x54R tracer missing"));
		helper.assertTrue(tracer.matches(new ItemStack(TffTestContent.mosinTracerRound())), "takes the tracer round item");
		helper.assertFalse(tracer.matches(new ItemStack(TffTestContent.mosinRound())), "and not the ball round");
		helper.assertTrue(ball.tracer().isEmpty(), "ball rounds don't glow");
		AmmoDefinition.Tracer look = tracer.tracer().orElseThrow(() -> helper.assertionException("the tracer round has no tracer"));
		helper.assertValueEqual(look.color() & 0xFFFFFF, 0xFF4A1C, "red-orange, like real tracers");
		helper.assertValueEqual(look.light(), 9, "light");
		// A tracer only shows where the ball rounds go if it flies like them.
		helper.assertValueEqual(tracer.damage(), ball.damage(), "damage");
		helper.assertValueEqual(tracer.minDamage(), ball.minDamage(), "min damage");
		helper.assertValueEqual(tracer.speed(), ball.speed(), "speed");
		helper.assertValueEqual(tracer.gravity(), ball.gravity(), "gravity");
		helper.assertValueEqual(tracer.drag(), ball.drag(), "drag");
		helper.assertValueEqual(tracer.lifetime(), ball.lifetime(), "lifetime");
		helper.succeed();
	}

	@GameTest
	public void mosinFiresTracers(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TestMosin.MOSIN_NAGANT.get());
		Player player = shooter(helper, GameType.SURVIVAL, gun, 5, List.of(new Rounds(MOSIN_BALL, 1), new Rounds(MOSIN_TRACER, 1)));
		BulletEntity bullet = fire(helper, player, "Mosin tracer shot");
		assertFired(helper, bullet, MOSIN_TRACER, "Mosin tracer shot");
		helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(MOSIN_BALL, 1)), "the ball round is left");
		helper.succeed();
	}

	@GameTest
	public void tracerRoundRecipe(GameTestHelper helper) {
		ResourceKey<Recipe<?>> id = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("tff_ammo", "762x54r_tracer_round"));
		Recipe<?> recipe = helper.getLevel().recipeAccess().byKey(id).orElseThrow(() -> helper.assertionException("tracer round recipe missing")).value();
		if (!(recipe instanceof CraftingRecipe crafting)) {
			throw helper.assertionException("not a crafting recipe: " + recipe);
		}
		ItemStack round = new ItemStack(TffTestContent.mosinRound());
		CraftingInput input = CraftingInput.of(3, 2, List.of(round.copy(), round.copy(), new ItemStack(Items.GLOWSTONE_DUST),
			round.copy(), round.copy(), ItemStack.EMPTY));
		helper.assertTrue(crafting.matches(input, helper.getLevel()), "4 rounds and glowstone dust");
		ItemStack result = crafting.assemble(input);
		helper.assertTrue(result.is(TffTestContent.mosinTracerRound()), "makes tracer rounds, not " + result);
		helper.assertValueEqual(result.getCount(), 4, "one tracer per round");
		helper.succeed();
	}
}
