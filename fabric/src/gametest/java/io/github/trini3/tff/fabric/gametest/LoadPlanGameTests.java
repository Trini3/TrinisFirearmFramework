package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.ammoKey;
import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.fire;
import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.shooter;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.GunState.Rounds;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.RoundNames;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffCreativeTab;
import io.github.trini3.tff.registry.TffRegistries;
import io.github.trini3.tff.testgun.TestMosin;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.GameType;

/**
 * Coloured tracer rounds and load plans: rounds keep their colour from the item to the gun to the
 * bullet, reloads follow the plan place by place (a tracer every N rounds, any custom order), fill
 * places from other kinds when the player runs out, and the switch-ammo key goes through colours
 * and ready-made loads. Mostly on {@code tff_test:test_mixed_magazine}: 6 rounds of
 * {@code test_ball} (iron nuggets) or {@code test_tracer} (glowstone dust, green, with blue
 * offered), loaded all at once in 4 ticks, with two ready-made loads.
 */
public final class LoadPlanGameTests {
	private static final ResourceKey<AmmoDefinition> BALL = ammoKey("tff_test", "test_ball");
	private static final ResourceKey<AmmoDefinition> TRACER = ammoKey("tff_test", "test_tracer");
	private static final ResourceKey<AmmoDefinition> SHELL = ammoKey("tff_test", "test_shell");
	private static final ResourceKey<AmmoDefinition> MOSIN_BALL = ammoKey("mosin", "762x54r");
	private static final ResourceKey<AmmoDefinition> MOSIN_TRACER = ammoKey("mosin", "762x54r_tracer");
	/** The test tracer's own colour, and the colour its ammo file offers. */
	private static final int OWN = 0x40FF40;
	private static final int BLUE = 0x4060FF;
	private static final int PINK = 0xFF40FF;
	private static final Round B = new Round(BALL);
	private static final Round T = new Round(TRACER);
	private static final Round T_BLUE = new Round(TRACER, Optional.of(BLUE));
	private static final Round T_PINK = new Round(TRACER, Optional.of(PINK));
	private static final int CAPACITY = 6;

	private static ItemStack dust(int count, Optional<Integer> color) {
		ItemStack stack = new ItemStack(Items.GLOWSTONE_DUST, count);
		color.ifPresent(rgb -> stack.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb)));
		return stack;
	}

	private static ItemStack nuggets(int count) {
		return new ItemStack(Items.IRON_NUGGET, count);
	}

	private static Player magazineShooter(GameTestHelper helper, ItemStack gun) {
		return shooter(helper, GameType.SURVIVAL, gun, CAPACITY, List.of());
	}

	private static GunDefinition gun(GameTestHelper helper, String namespace, String path) {
		return TffRegistries.gun(helper.getLevel().registryAccess(), ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath(namespace, path)))
			.orElseThrow(() -> helper.assertionException(namespace + ":" + path + " definition missing"));
	}

	private static GunDefinition magazineGun(GameTestHelper helper) {
		return gun(helper, "tff_test", "test_mixed_magazine");
	}

	private static void assertRound(GameTestHelper helper, BulletEntity bullet, Round expected, String what) {
		helper.assertValueEqual(bullet.ammo(), Optional.of(expected.ammo()), what + " ammo");
		helper.assertValueEqual(bullet.tracerColor(), expected.color(), what + " colour");
		if (expected.ammo().equals(TRACER)) {
			helper.assertValueEqual(bullet.tracer().orElseThrow().color() & 0xFFFFFF, expected.color().orElse(OWN), what + " burns in");
		}
	}

	/** Fires a shot every 2 ticks, checking each bullet is the next of {@code expected}. */
	private static GameTestSequence expectShots(GameTestHelper helper, GameTestSequence sequence, Player player, List<Round> expected, String what) {
		for (int i = 0; i < expected.size(); i++) {
			String shot = what + " shot " + (i + 1);
			Round round = expected.get(i);
			sequence = sequence.thenExecuteAfter(2, () -> assertRound(helper, fire(helper, player, shot), round, shot));
		}
		return sequence;
	}

	// ---------------------------------------------------------------- colours

	/** Dyed rounds load as their own kind and fire in their colour; the last round in fires first. */
	@GameTest(maxTicks = 40)
	public void coloredRoundsLoadAndFireInTheirColor(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED.get());
		Player player = shooter(helper, GameType.SURVIVAL, gun, 4, List.of());
		player.getInventory().add(dust(2, Optional.of(BLUE)));
		player.getInventory().add(dust(2, Optional.empty()));
		helper.assertTrue(GunLogic.setLoadPlan(player, LoadPlan.of(T_BLUE), false), "blue tracers");
		helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload");
		GameTestSequence sequence = helper.startSequence().thenExecuteAfter(11, () -> {
			helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(T_BLUE, 2), new Rounds(T, 2)),
				"two blue, then (out of blue) two in the ammo's own colour, bottom first");
			helper.assertValueEqual(player.getInventory().countItem(Items.GLOWSTONE_DUST), 0, "all used");
		});
		expectShots(helper, sequence, player, List.of(T, T, T_BLUE, T_BLUE), "coloured").thenSucceed();
	}

	/** A dyed stack in the ammo's own colour is the same kind as an undyed one, and only tracers have colours. */
	@GameTest
	public void colorsAreTidied(GameTestHelper helper) {
		HolderLookup.Provider registries = helper.getLevel().registryAccess();
		AmmoDefinition tracer = TffRegistries.ammo(registries, TRACER).orElseThrow();
		AmmoDefinition ball = TffRegistries.ammo(registries, BALL).orElseThrow();
		helper.assertValueEqual(GunLogic.roundOf(TRACER, tracer, dust(1, Optional.of(OWN))), T, "own colour");
		helper.assertValueEqual(GunLogic.roundOf(TRACER, tracer, dust(1, Optional.of(BLUE))), T_BLUE, "blue");
		ItemStack dyedNugget = nuggets(1);
		dyedNugget.set(DataComponents.DYED_COLOR, new DyedItemColor(BLUE));
		helper.assertValueEqual(GunLogic.roundOf(BALL, ball, dyedNugget), B, "ball rounds don't glow, so have no colour");
		helper.assertValueEqual(GunLogic.stackOf(registries, T_BLUE).get(DataComponents.DYED_COLOR), new DyedItemColor(BLUE), "icon stack");
		helper.succeed();
	}

	// ---------------------------------------------------------------- plans

	/** A tracer every third round, from several stacks in one reload, and the order holds when a partly fired gun is topped up. */
	@GameTest(maxTicks = 80)
	public void everyThirdRoundIsATracer(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = magazineShooter(helper, gun);
		Inventory inventory = player.getInventory();
		inventory.setItem(3, nuggets(2));
		inventory.setItem(4, nuggets(2));
		inventory.setItem(5, nuggets(4));
		inventory.setItem(6, dust(4, Optional.empty()));
		LoadPlan every3 = LoadPlan.every(3, T, B);
		helper.assertValueEqual(magazineGun(helper).loads().getFirst().plan(), every3, "the gun's first ready-made load");
		helper.assertTrue(GunLogic.setLoadPlan(player, every3, false), "plan");
		helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload");
		GameTestSequence sequence = helper.startSequence().thenExecuteAfter(6, () -> {
			helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(T, 1), new Rounds(B, 2), new Rounds(T, 1), new Rounds(B, 2)),
				"bottom first, so the 3rd and 6th shots are tracers");
			helper.assertValueEqual(inventory.getItem(3).getCount() + inventory.getItem(4).getCount(), 0, "the first two stacks used up");
			helper.assertValueEqual(inventory.getItem(5).getCount(), 4, "the third stack untouched");
			helper.assertValueEqual(inventory.getItem(6).getCount(), 2, "two tracers used");
		});
		sequence = expectShots(helper, sequence, player, List.of(B, B, T, B), "full");
		sequence = sequence.thenExecuteAfter(2, () -> {
			helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(T, 1), new Rounds(B, 1)), "two left");
			helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "top up");
		}).thenExecuteAfter(6, () -> helper.assertValueEqual(GunItem.state(gun).loaded(),
			List.of(new Rounds(T, 1), new Rounds(B, 2), new Rounds(T, 1), new Rounds(B, 2)), "topped up in the same order"));
		expectShots(helper, sequence, player, List.of(B, B, T, B, B, T), "topped up").thenSucceed();
	}

	/** A custom order: four ball rounds, then a blue tracer and a green one as the last two shots. */
	@GameTest(maxTicks = 40)
	public void customLoadFiresInItsOrder(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = magazineShooter(helper, gun);
		player.getInventory().add(nuggets(8));
		player.getInventory().add(dust(2, Optional.empty()));
		player.getInventory().add(dust(2, Optional.of(BLUE)));
		LoadPlan.Preset lastTwo = magazineGun(helper).loads().get(1);
		helper.assertValueEqual(lastTwo.plan(), new LoadPlan(List.of(B, B, B, B, T_BLUE, T)), "the gun's second ready-made load");
		helper.assertValueEqual(lastTwo.name().map(Component::getString), Optional.of("Last two tracers"), "its name");
		helper.assertTrue(GunLogic.setLoadPlan(player, lastTwo.plan(), false), "plan");
		GunLogic.startReload(player);
		GameTestSequence sequence = helper.startSequence().thenExecuteAfter(6, () ->
			helper.assertValueEqual(GunItem.state(gun).loaded(), List.of(new Rounds(T, 1), new Rounds(T_BLUE, 1), new Rounds(B, 4)), "bottom first"));
		expectShots(helper, sequence, player, List.of(B, B, B, B, T_BLUE, T), "custom").thenSucceed();
	}

	/** Places whose round the player has none of get another kind: the plan's other kinds first, then any colour. */
	@GameTest(maxTicks = 40)
	public void missingKindsAreFilledWithOthers(GameTestHelper helper) {
		ItemStack onlyBall = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player ballShooter = magazineShooter(helper, onlyBall);
		ballShooter.getInventory().add(nuggets(10));
		GunLogic.setLoadPlan(ballShooter, LoadPlan.every(3, T, B), false);
		GunLogic.startReload(ballShooter);

		ItemStack onlyTracers = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player tracerShooter = magazineShooter(helper, onlyTracers);
		tracerShooter.getInventory().add(dust(3, Optional.empty()));
		tracerShooter.getInventory().add(dust(3, Optional.of(BLUE)));
		GunLogic.setLoadPlan(tracerShooter, LoadPlan.every(3, T, B), false);
		GunLogic.startReload(tracerShooter);
		helper.startSequence().thenExecuteAfter(6, () -> {
			helper.assertValueEqual(GunItem.state(onlyBall).loaded(), List.of(new Rounds(B, CAPACITY)), "no tracers: all ball");
			// Places from the bottom: tracer (own colour), ball -> own colour, ball -> own colour, tracer -> blue (out of
			// the own colour), ball -> blue, ball -> blue.
			helper.assertValueEqual(GunItem.state(onlyTracers).loaded(), List.of(new Rounds(T, 3), new Rounds(T_BLUE, 3)), "no ball: tracers");
		}).thenSucceed();
	}

	/** The server only takes plans the gun can use, and tidies them. */
	@GameTest
	public void theServerChecksPlans(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = magazineShooter(helper, gun);
		helper.assertFalse(GunLogic.setLoadPlan(player, LoadPlan.of(new Round(SHELL)), false), "ammo the gun doesn't take");
		helper.assertFalse(GunLogic.setLoadPlan(player, new LoadPlan(List.of(B, B, B, B, B, B, T)), false), "longer than the gun holds");
		helper.assertTrue(GunItem.state(gun).plan().isDefault(), "still the default");
		helper.assertTrue(GunLogic.setLoadPlan(player, LoadPlan.of(new Round(BALL, Optional.of(PINK))), false), "pink ball rounds");
		helper.assertValueEqual(GunItem.state(gun).plan(), LoadPlan.of(B), "ball rounds have no colour");
		helper.assertTrue(GunLogic.setLoadPlan(player, LoadPlan.of(new Round(TRACER, Optional.of(OWN))), false), "tracers in their own colour");
		helper.assertValueEqual(GunItem.state(gun).plan(), LoadPlan.of(T), "the own colour is no colour");
		helper.assertTrue(GunLogic.setLoadPlan(player, new LoadPlan(List.of(B, T_PINK, B, T_PINK, B, T_PINK)), true), "a repeating custom plan");
		helper.assertValueEqual(GunItem.state(gun).plan(), new LoadPlan(List.of(B, T_PINK)), "shortened");
		helper.assertValueEqual(GunItem.state(gun).customPlan(), new LoadPlan(List.of(B, T_PINK)), "kept as the custom plan");
		helper.assertTrue(GunLogic.setLoadPlan(player, LoadPlan.DEFAULT, false), "back to the default");
		helper.assertTrue(GunItem.state(gun).plan().isDefault(), "default");
		helper.assertValueEqual(GunItem.state(gun).customPlan(), new LoadPlan(List.of(B, T_PINK)), "the custom plan stays");
		helper.succeed();
	}

	/** The switch key goes through the kinds at hand (each colour), the ready-made loads, then the custom plan. */
	@GameTest
	public void switchingGoesThroughColorsAndLoads(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = magazineShooter(helper, gun);
		HolderLookup.Provider registries = helper.getLevel().registryAccess();
		GunDefinition def = magazineGun(helper);
		Inventory inventory = player.getInventory();
		inventory.setItem(3, nuggets(4));
		inventory.setItem(4, dust(4, Optional.of(BLUE)));
		inventory.setItem(5, dust(4, Optional.of(PINK)));
		inventory.setItem(6, dust(4, Optional.empty()));
		LoadPlan every3 = def.loads().get(0).plan();
		LoadPlan lastTwo = def.loads().get(1).plan();
		List<LoadPlan> expected = List.of(LoadPlan.of(B), LoadPlan.of(T), LoadPlan.of(T_BLUE), LoadPlan.of(T_PINK), every3, lastTwo);
		helper.assertValueEqual(GunLogic.planOptions(player, def, GunItem.state(gun), registries), expected, "options: own colour before others");
		List<LoadPlan> cycle = new ArrayList<>();
		GunState state = GunItem.state(gun);
		for (int i = 0; i < expected.size(); i++) {
			LoadPlan next = GunLogic.nextPlan(player, def, state, registries);
			cycle.add(next);
			state = state.withPlan(next);
		}
		helper.assertValueEqual(cycle, List.of(LoadPlan.of(T), LoadPlan.of(T_BLUE), LoadPlan.of(T_PINK), every3, lastTwo, LoadPlan.of(B)),
			"from the default (ball loads first) round to ball");

		LoadPlan custom = new LoadPlan(List.of(T_PINK, B));
		helper.assertTrue(GunLogic.setLoadPlan(player, custom, true), "custom plan");
		helper.assertValueEqual(GunLogic.nextPlan(player, def, GunItem.state(gun).withPlan(lastTwo), registries), custom, "the custom plan comes last");
		helper.assertValueEqual(GunLogic.nextPlan(player, def, GunItem.state(gun), registries), LoadPlan.of(B), "and round again");

		inventory.clearContent();
		inventory.add(nuggets(4));
		helper.assertValueEqual(GunLogic.planOptions(player, def, GunItem.state(gun), registries), List.of(LoadPlan.of(B), custom),
			"only ball at hand: loads that need tracers are left out");
		Player creative = shooter(helper, GameType.CREATIVE, new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get()), CAPACITY, List.of());
		helper.assertValueEqual(GunLogic.planOptions(creative, def, GunState.EMPTY, registries),
			List.of(LoadPlan.of(B), LoadPlan.of(T), LoadPlan.of(T_BLUE), every3, lastTwo), "creative: every kind the gun offers, and every load");
		helper.succeed();
	}

	// ---------------------------------------------------------------- Mosin content

	@GameTest
	public void mosinOffersColorsAndLoads(GameTestHelper helper) {
		HolderLookup.Provider registries = helper.getLevel().registryAccess();
		GunDefinition mosin = gun(helper, "mosin", "mosin_nagant");
		Round ball = new Round(MOSIN_BALL);
		Round tracer = new Round(MOSIN_TRACER);
		helper.assertValueEqual(mosin.loads().size(), 2, "ready-made loads");
		helper.assertValueEqual(mosin.loads().get(0).plan(), LoadPlan.every(2, tracer, ball), "a tracer every 2nd round");
		helper.assertValueEqual(mosin.loads().get(1).plan(), new LoadPlan(List.of(ball, ball, ball, ball, tracer)), "last round tracer");
		Component name = mosin.loads().get(1).name().orElseThrow(() -> helper.assertionException("the last-round load has no name"));
		helper.assertTrue(name.getContents() instanceof TranslatableContents t && t.getKey().equals("load.mosin.last_round_tracer"), "named " + name);
		helper.assertValueEqual(RoundNames.planName(registries, mosin, mosin.loads().get(1).plan()), name, "shown by its name");
		Component every2 = RoundNames.planName(registries, mosin, mosin.loads().get(0).plan());
		helper.assertTrue(every2.getContents() instanceof TranslatableContents t && t.getKey().equals("plan.tff.every"), "described: " + every2);
		AmmoDefinition.Tracer look = TffRegistries.ammo(registries, MOSIN_TRACER).orElseThrow().tracer().orElseThrow();
		helper.assertValueEqual(look.colors(), List.of(0x3AFF4A, 0xFFD83A, 0xF4F6FF, 0x3A6AFF), "offered colours");
		helper.succeed();
	}

	@GameTest
	public void dyeRecipesColorTracerRounds(GameTestHelper helper) {
		ItemStack plain = new ItemStack(TestMosin.TRACER_ROUND.get());
		ItemStack blue = plain.copy();
		blue.set(DataComponents.DYED_COLOR, new DyedItemColor(0x3A6AFF));
		// Recipe, dye, colour (0 = none).
		Object[][] cases = {
			{"762x54r_tracer_round_green", Items.DYE.pick(DyeColor.GREEN), 0x3AFF4A},
			{"762x54r_tracer_round_green_from_lime", Items.DYE.pick(DyeColor.LIME), 0x3AFF4A},
			{"762x54r_tracer_round_yellow", Items.DYE.pick(DyeColor.YELLOW), 0xFFD83A},
			{"762x54r_tracer_round_orange", Items.DYE.pick(DyeColor.ORANGE), 0xFF8C1A},
			{"762x54r_tracer_round_white", Items.DYE.pick(DyeColor.WHITE), 0xF4F6FF},
			{"762x54r_tracer_round_blue", Items.DYE.pick(DyeColor.BLUE), 0x3A6AFF},
			{"762x54r_tracer_round_blue_from_light_blue", Items.DYE.pick(DyeColor.LIGHT_BLUE), 0x3A6AFF},
			{"762x54r_tracer_round_cyan", Items.DYE.pick(DyeColor.CYAN), 0x2EF0FF},
			{"762x54r_tracer_round_purple", Items.DYE.pick(DyeColor.PURPLE), 0xA64AFF},
			{"762x54r_tracer_round_pink", Items.DYE.pick(DyeColor.PINK), 0xFF7AB8},
			{"762x54r_tracer_round_pink_from_magenta", Items.DYE.pick(DyeColor.MAGENTA), 0xFF7AB8},
			{"762x54r_tracer_round_red", Items.DYE.pick(DyeColor.RED), 0},
		};
		for (Object[] each : cases) {
			String name = (String) each[0];
			ResourceKey<Recipe<?>> id = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("mosin", name));
			Recipe<?> recipe = helper.getLevel().recipeAccess().byKey(id).orElseThrow(() -> helper.assertionException(name + " missing")).value();
			if (!(recipe instanceof CraftingRecipe crafting)) {
				throw helper.assertionException(name + " is not a crafting recipe");
			}
			List<ItemStack> grid = new ArrayList<>();
			for (int slot = 0; slot < 9; slot++) {
				// Rounds of any colour can be dyed again.
				grid.add(slot == 4 ? new ItemStack((Item) each[1]) : (slot % 2 == 0 ? plain : blue).copy());
			}
			CraftingInput input = CraftingInput.of(3, 3, grid);
			helper.assertTrue(crafting.matches(input, helper.getLevel()), name + " matches 8 rounds around the dye");
			ItemStack result = crafting.assemble(input);
			helper.assertTrue(result.is(TestMosin.TRACER_ROUND.get()), name + " makes tracer rounds");
			helper.assertValueEqual(result.getCount(), 8, name + " count");
			int colour = (Integer) each[2];
			DyedItemColor dyed = result.get(DataComponents.DYED_COLOR);
			helper.assertValueEqual(dyed == null ? 0 : dyed.rgb(), colour, name + " colour");
		}
		helper.succeed();
	}

	/** The creative tab has each tracer round in every colour its ammo offers, right after the plain one. */
	@GameTest
	public void creativeTabHasTheOfferedColors(GameTestHelper helper) {
		List<ItemStack> items = TffCreativeTab.items(helper.getLevel().registryAccess());
		int plain = -1;
		for (int i = 0; i < items.size(); i++) {
			if (items.get(i).is(TestMosin.TRACER_ROUND.get()) && !items.get(i).has(DataComponents.DYED_COLOR)) {
				plain = i;
			}
		}
		helper.assertTrue(plain >= 0, "the plain tracer round is in the tab");
		List<Integer> colours = new ArrayList<>();
		for (int i = plain + 1; i < items.size() && items.get(i).is(TestMosin.TRACER_ROUND.get()); i++) {
			colours.add(items.get(i).getOrDefault(DataComponents.DYED_COLOR, new DyedItemColor(0)).rgb());
		}
		helper.assertValueEqual(colours, List.of(0x3AFF4A, 0xFFD83A, 0xF4F6FF, 0x3A6AFF), "coloured rounds after it");
		helper.succeed();
	}

	/** The gun's tooltip names each run's colour and the load plan. */
	@GameTest
	public void tooltipShowsColorsAndThePlan(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = magazineShooter(helper, gun);
		GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(B, 2).withRoundsLoaded(T_BLUE, 1).withPlan(LoadPlan.every(3, T_BLUE, B)));
		List<Component> lines = gun.getTooltipLines(Item.TooltipContext.of(helper.getLevel()), player, TooltipFlag.NORMAL);
		List<String> keys = new ArrayList<>();
		lines.forEach(line -> collectKeys(line, keys));
		helper.assertTrue(keys.contains("tooltip.tff.rounds_next"), "next run listed: " + keys);
		helper.assertTrue(keys.contains("round.tff.colored"), "its colour named: " + keys);
		helper.assertTrue(keys.contains("color.tff.blue"), "blue: " + keys);
		helper.assertTrue(keys.contains("tooltip.tff.load_plan") && keys.contains("plan.tff.every"), "the plan: " + keys);
		helper.succeed();
	}

	private static void collectKeys(Component component, List<String> keys) {
		if (component.getContents() instanceof TranslatableContents translatable) {
			keys.add(translatable.getKey());
			for (Object arg : translatable.getArgs()) {
				if (arg instanceof Component nested) {
					collectKeys(nested, keys);
				}
			}
		}
		component.getSiblings().forEach(sibling -> collectKeys(sibling, keys));
	}
}
