package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.ammoKey;
import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.shooter;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.MagazineDefinition;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.AmmoStrip;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.MagazineItem;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.GameType;

/**
 * The ammo display's contents ({@link AmmoStrip}) for real guns and magazines in a player's hands:
 * rounds in firing order, what the next reload or fill puts in empty places, the chamber of a gun
 * fed by magazines, what the player has to reload with, and the short tooltips that replaced the
 * list of rounds.
 */
public final class AmmoDisplayGameTests {
	private static final ResourceKey<AmmoDefinition> BALL = ammoKey("tff_test", "test_ball");
	private static final ResourceKey<AmmoDefinition> TRACER = ammoKey("tff_test", "test_tracer");
	private static final ResourceKey<MagazineDefinition> MAGAZINE = ResourceKey.create(TffRegistries.MAGAZINE,
		Identifier.fromNamespaceAndPath("tff_test", "test_magazine"));
	private static final int BLUE = 0x4060FF;
	private static final Round B = new Round(BALL);
	private static final Round T = new Round(TRACER);
	private static final Round T_BLUE = new Round(TRACER, Optional.of(BLUE));

	private static GunDefinition gun(GameTestHelper helper, String path) {
		return TffRegistries.gun(helper.getLevel().registryAccess(), ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("tff_test", path)))
			.orElseThrow(() -> helper.assertionException(path + " definition missing"));
	}

	private static ItemStack nuggets(int count) {
		return new ItemStack(Items.IRON_NUGGET, count);
	}

	private static ItemStack dust(int count, Optional<Integer> color) {
		ItemStack stack = new ItemStack(Items.GLOWSTONE_DUST, count);
		color.ifPresent(rgb -> stack.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb)));
		return stack;
	}

	private static ItemStack magazine(List<Round> rounds) {
		ItemStack stack = new ItemStack(TffTestContent.TEST_MAGAZINE.get());
		MagazineItem.setContents(stack, MagazineContents.EMPTY.with(rounds));
		return stack;
	}

	private static List<Optional<Round>> loaded(AmmoStrip strip) {
		return strip.places().stream().map(AmmoStrip.Place::round).toList();
	}

	private static List<Optional<Round>> planned(AmmoStrip strip) {
		return strip.places().stream().map(AmmoStrip.Place::planned).toList();
	}

	private static List<String> tooltipKeys(GameTestHelper helper, ItemStack stack, Player player) {
		List<String> keys = new ArrayList<>();
		for (Component line : stack.getTooltipLines(Item.TooltipContext.of(helper.getLevel()), player, TooltipFlag.NORMAL)) {
			collectKeys(line, keys);
		}
		return keys;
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

	/**
	 * A gun loaded from the inventory: its rounds in firing order on the right, the empty places on
	 * the left showing the plan's rounds, and the rounds carried as the kind the next reload loads.
	 */
	@GameTest
	public void gunShowsRoundsInFiringOrderAndThePlan(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = shooter(helper, GameType.SURVIVAL, gun, 6, List.of());
		GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(B, 2).withRoundsLoaded(T_BLUE, 1).withPlan(LoadPlan.every(3, T_BLUE, B)));
		player.getInventory().add(nuggets(10));
		HolderLookup.Provider registries = helper.getLevel().registryAccess();
		AmmoStrip strip = AmmoStrip.forGun(player, gun(helper, "test_mixed_magazine"), GunItem.state(gun), registries);
		helper.assertValueEqual(loaded(strip), List.of(Optional.<Round>empty(), Optional.<Round>empty(), Optional.<Round>empty(),
			Optional.of(T_BLUE), Optional.of(B), Optional.of(B)), "loaded places, the next to fire leftmost");
		// The plan fires ball, ball, blue: the three places on top get just that.
		helper.assertValueEqual(planned(strip).subList(0, 3), List.of(Optional.of(B), Optional.of(B), Optional.of(T_BLUE)), "planned rounds");
		helper.assertValueEqual(strip.next(), OptionalInt.of(3), "next round");
		helper.assertTrue(strip.chamber().isEmpty(), "no chamber shown for a gun loaded from the inventory");
		AmmoStrip.Reserve reserve = strip.reserve().orElseThrow(() -> helper.assertionException("no reserve"));
		// No blue tracers carried: the next reload falls back to ball.
		helper.assertTrue(reserve.icon().is(Items.IRON_NUGGET), "reserve shows what loads first: " + reserve.icon());
		helper.assertValueEqual(reserve.count(), 10, "rounds carried");
		helper.succeed();
	}

	/** With the default plan, empty places show the kind of round the next reload would load. */
	@GameTest
	public void defaultPlanShowsWhatLoadsNext(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = shooter(helper, GameType.SURVIVAL, gun, 6, List.of());
		GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(B, 4));
		player.getInventory().add(dust(5, Optional.of(BLUE)));
		AmmoStrip strip = AmmoStrip.forGun(player, gun(helper, "test_mixed_magazine"), GunItem.state(gun), helper.getLevel().registryAccess());
		helper.assertValueEqual(planned(strip).subList(0, 2), List.of(Optional.of(T_BLUE), Optional.of(T_BLUE)), "the blue tracers carried");
		AmmoStrip.Reserve reserve = strip.reserve().orElseThrow(() -> helper.assertionException("no reserve"));
		helper.assertValueEqual(reserve.icon().get(DataComponents.DYED_COLOR), new DyedItemColor(BLUE), "the icon is a blue round");
		helper.assertValueEqual(reserve.count(), 5, "rounds carried");

		player.getInventory().clearContent();
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		AmmoStrip none = AmmoStrip.forGun(player, gun(helper, "test_mixed_magazine"), GunItem.state(gun), helper.getLevel().registryAccess());
		helper.assertTrue(none.places().stream().noneMatch(place -> place.planned().isPresent()), "nothing planned without ammo");
		helper.assertTrue(none.reserve().isEmpty(), "no reserve without ammo");
		helper.succeed();
	}

	/**
	 * A gun fed by magazines shows its chambered round apart, then the magazine's places; the
	 * reserve is the magazines it can swap in.
	 */
	@GameTest
	public void magazineGunShowsTheChamberApart(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		GunItem.setState(gun, GunState.EMPTY.withMagazineFed(true).withMagazine(Optional.of(MAGAZINE)).withCapacity(6).withRoundsLoaded(List.of(B, B, T, B)));
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		player.getInventory().add(magazine(List.of(B, B, B)));
		player.getInventory().add(magazine(List.of()));
		AmmoStrip strip = AmmoStrip.forGun(player, gun(helper, "test_mag_rifle"), GunItem.state(gun), helper.getLevel().registryAccess());
		helper.assertValueEqual(strip.chamber().flatMap(AmmoStrip.Place::round), Optional.of(B), "the top round is chambered");
		helper.assertValueEqual(loaded(strip), List.of(Optional.<Round>empty(), Optional.<Round>empty(), Optional.of(T), Optional.of(B), Optional.of(B)),
			"the 5-round magazine holds the other three");
		helper.assertValueEqual(strip.next(), OptionalInt.of(-1), "the chambered round fires next");
		helper.assertTrue(planned(strip).stream().allMatch(Optional::isEmpty), "the next magazine isn't known until it goes in");
		AmmoStrip.Reserve reserve = strip.reserve().orElseThrow(() -> helper.assertionException("no reserve"));
		helper.assertValueEqual(reserve.count(), 1, "one magazine with rounds (the empty one doesn't count)");
		helper.assertValueEqual(MagazineItem.contents(reserve.icon()).rounds(), 3, "the icon is that magazine");

		GunItem.setState(gun, GunItem.state(gun).withMagazine(Optional.empty()).withLoadedRounds(List.of()));
		AmmoStrip empty = AmmoStrip.forGun(player, gun(helper, "test_mag_rifle"), GunItem.state(gun), helper.getLevel().registryAccess());
		helper.assertTrue(empty.places().isEmpty() && empty.chamber().isPresent() && !empty.chamber().get().loaded(), "no magazine: an empty chamber only");
		helper.succeed();
	}

	/** A held magazine shows its rounds, and in its empty places what filling it by hand pushes in, by the carried gun's plan. */
	@GameTest
	public void heldMagazineShowsTheFill(GameTestHelper helper) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack held = magazine(List.of(B, B));
		player.setItemInHand(InteractionHand.MAIN_HAND, held);
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		GunItem.setState(gun, GunState.EMPTY.withMagazineFed(true).withPlan(LoadPlan.every(2, T, B)));
		player.getInventory().add(gun);
		player.getInventory().add(nuggets(10));
		player.getInventory().add(dust(4, Optional.empty()));
		AmmoStrip strip = AmmoStrip.forMagazine(player, InteractionHand.MAIN_HAND, held, helper.getLevel().registryAccess())
			.orElseThrow(() -> helper.assertionException("no strip for a magazine"));
		helper.assertValueEqual(loaded(strip).subList(3, 5), List.of(Optional.of(B), Optional.of(B)), "its two rounds");
		// A full magazine fires ball, tracer, ball, tracer, ball by the plan: the top three places get ball, tracer, ball.
		helper.assertValueEqual(planned(strip).subList(0, 3), List.of(Optional.of(B), Optional.of(T), Optional.of(B)), "planned rounds");
		helper.assertValueEqual(strip.reserve().map(AmmoStrip.Reserve::count), Optional.of(14), "rounds it takes, carried");
		helper.succeed();
	}

	/** The tooltips say how many rounds there are and the plan; the display shows which. */
	@GameTest
	public void tooltipsShowTheCountOnly(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MIXED_MAGAZINE.get());
		Player player = shooter(helper, GameType.SURVIVAL, gun, 6, List.of());
		GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(B, 2).withRoundsLoaded(T_BLUE, 1).withPlan(LoadPlan.every(3, T_BLUE, B)));
		List<String> keys = tooltipKeys(helper, gun, player);
		helper.assertTrue(keys.contains("tooltip.tff.rounds"), "the count: " + keys);
		helper.assertTrue(keys.contains("tooltip.tff.load_plan") && keys.contains("plan.tff.every"), "the plan: " + keys);
		helper.assertTrue(!keys.contains("tooltip.tff.rounds_next") && !keys.contains("tooltip.tff.rounds_then"), "no list of rounds: " + keys);
		helper.assertValueEqual(gun.getTooltipLines(Item.TooltipContext.of(helper.getLevel()), player, TooltipFlag.NORMAL).size(), 3,
			"the name, the count and the plan");

		ItemStack magazine = magazine(List.of(B, T, B));
		List<String> magazineKeys = tooltipKeys(helper, magazine, player).stream().filter(key -> key.startsWith("tooltip.")).toList();
		helper.assertValueEqual(magazineKeys, List.of("tooltip.tff.magazine_rounds"), "the magazine's tooltip lines");

		ItemStack rifle = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		GunItem.setState(rifle, GunState.EMPTY.withMagazineFed(true).withCapacity(1));
		helper.assertTrue(tooltipKeys(helper, rifle, player).contains("tooltip.tff.no_magazine"), "a magazine gun without one says so");
		helper.succeed();
	}
}
