package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.ammoKey;
import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.fire;

import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.GunState.Rounds;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.MagazineDefinition;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.MagazineItem;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Guns fed by detachable magazines: reloads swap in the fullest magazine the player carries, keep a
 * chambered round (tactical reload) or chamber one from the new magazine (empty reload, with its own
 * timing), and hand back the old magazine with the rounds it still holds. Magazines keep per-round
 * kinds, fill by hand along the gun's load plan or bundle-style by clicks, and the {@code magazines}
 * config option turns them off so the same guns load from the inventory.
 * <p>
 * {@code tff_test:test_mag_rifle} takes the 5-round {@code test_magazine} (balls and tracers) or the
 * 10-round {@code test_drum} (balls only), has a chamber, reloads in 6 ticks, or 10 when empty.
 * {@code tff_test:test_mag_open_bolt} has no chamber and drops its old magazines on the ground.
 */
public final class MagazineGameTests {
	private static final ResourceKey<AmmoDefinition> BALL = ammoKey("tff_test", "test_ball");
	private static final ResourceKey<AmmoDefinition> TRACER = ammoKey("tff_test", "test_tracer");
	private static final ResourceKey<MagazineDefinition> MAGAZINE = magazineKey("test_magazine");
	private static final ResourceKey<MagazineDefinition> DRUM = magazineKey("test_drum");
	private static final Round B = new Round(BALL);
	private static final Round T = new Round(TRACER);
	private static final int BLUE = 0x4060FF;
	private static final Round T_BLUE = new Round(TRACER, Optional.of(BLUE));

	private static ResourceKey<MagazineDefinition> magazineKey(String path) {
		return ResourceKey.create(TffRegistries.MAGAZINE, Identifier.fromNamespaceAndPath("tff_test", path));
	}

	private static GunDefinition rifleDefinition(GameTestHelper helper) {
		return TffRegistries.gun(helper.getLevel().registryAccess(),
				ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath("tff_test", "test_mag_rifle")))
			.orElseThrow(() -> helper.assertionException("test_mag_rifle definition missing"));
	}

	/** A magazine item holding {@code rounds}, bottom first. */
	private static ItemStack magazine(List<Round> rounds) {
		ItemStack stack = new ItemStack(TffTestContent.TEST_MAGAZINE.get());
		MagazineItem.setContents(stack, MagazineContents.EMPTY.with(rounds));
		return stack;
	}

	private static List<Round> rounds(Round round, int count) {
		List<Round> list = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			list.add(round);
		}
		return list;
	}

	/** The rounds in {@code loaded}, one by one, bottom first. */
	private static List<Round> flatten(List<Rounds> loaded) {
		List<Round> list = new ArrayList<>();
		for (Rounds run : loaded) {
			list.addAll(rounds(run.round(), run.count()));
		}
		return list;
	}

	/**
	 * A survival player holding {@code gun} with {@code magazine} in it (or none) and {@code loaded}
	 * rounds, its top round chambered. The gun is ticked like a real player's held item.
	 */
	private static Player shooter(GameTestHelper helper, ItemStack gun, Optional<ResourceKey<MagazineDefinition>> magazine, List<Round> loaded,
								  int capacity) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		Vec3 pos = helper.absoluteVec(new Vec3(1.5, 1, 1.5));
		player.snapTo(pos.x, pos.y, pos.z, 0f, 0f);
		GunItem.setState(gun, GunState.EMPTY.withMagazineFed(true).withMagazine(magazine).withCapacity(capacity).withRoundsLoaded(loaded));
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		helper.onEachTick(() -> GunLogic.inventoryTick(player, gun, helper.getLevel(), true));
		return player;
	}

	private static List<ItemStack> magazinesIn(Inventory inventory) {
		List<ItemStack> found = new ArrayList<>();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			if (inventory.getItem(slot).getItem() instanceof MagazineItem) {
				found.add(inventory.getItem(slot));
			}
		}
		return found;
	}

	@GameTest
	public void definitionsLoad(GameTestHelper helper) {
		GunDefinition gun = rifleDefinition(helper);
		helper.assertValueEqual(gun.feed().type(), GunDefinition.FeedType.MAGAZINE, "feed");
		helper.assertValueEqual(gun.feed().magazines(), List.of(MAGAZINE, DRUM), "magazines");
		helper.assertTrue(gun.feed().chamber(), "chamber defaults to true");
		helper.assertValueEqual(gun.reload().ticksFor(true), 10, "empty reload ticks");
		helper.assertValueEqual(gun.reload().ticksFor(false), 6, "reload ticks");
		MagazineDefinition magazine = TffRegistries.magazine(helper.getLevel().registryAccess(), MAGAZINE)
			.orElseThrow(() -> helper.assertionException("test_magazine missing"));
		helper.assertValueEqual(magazine.capacity(), 5, "magazine capacity");
		helper.assertTrue(TffRegistries.magazineFor(helper.getLevel().registryAccess(), new ItemStack(TffTestContent.TEST_MAGAZINE.get())).isPresent(),
			"magazine item finds its definition");
		helper.succeed();
	}

	/** An empty gun takes the fullest magazine, chambers its top round, and takes the empty-reload time. */
	@GameTest(maxTicks = 40)
	public void emptyReloadSwapsInFullestMagazineAndChambers(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		Player player = shooter(helper, gun, Optional.empty(), List.of(), 1);
		player.getInventory().add(magazine(rounds(B, 3)));
		player.getInventory().add(magazine(List.of(B, B, B, T, T)));
		helper.startSequence()
			.thenExecuteAfter(1, () -> {
				helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload");
				GunState state = GunItem.state(gun);
				helper.assertTrue(state.reloadEmpty(), "empty reload");
				helper.assertValueEqual(state.reloadEnd() - state.reloadStart(), 10L, "empty reload length");
			})
			.thenExecuteAfter(11, () -> {
				GunState state = GunItem.state(gun);
				GunDefinition def = rifleDefinition(helper);
				helper.assertFalse(state.reloading(), "reload over");
				helper.assertValueEqual(state.magazine(), Optional.of(MAGAZINE), "magazine in");
				helper.assertValueEqual(state.rounds(), 5, "rounds (the chambered one came from the magazine)");
				helper.assertValueEqual(GunLogic.magazineRounds(def, state), 4, "rounds left in the magazine");
				helper.assertValueEqual(state.capacity(), 6, "capacity: magazine + chamber");
				helper.assertValueEqual(state.round(), Optional.of(T), "chambered round: the magazine's top");
				List<ItemStack> left = magazinesIn(player.getInventory());
				helper.assertValueEqual(left.size(), 1, "magazines left in the inventory");
				helper.assertValueEqual(MagazineItem.contents(left.getFirst()).rounds(), 3, "the fuller magazine went in");
			})
			.thenSucceed();
	}

	/**
	 * With a round chambered, the reload keeps it on top of the new magazine (6 of 6), and the old
	 * magazine comes back with its two rounds, in their order.
	 */
	@GameTest(maxTicks = 40)
	public void tacticalReloadKeepsChamberedRoundAndReturnsPartialMagazine(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		Player player = shooter(helper, gun, Optional.of(MAGAZINE), List.of(B, T, T), 6);
		player.getInventory().add(magazine(rounds(B, 5)));
		helper.startSequence()
			.thenExecuteAfter(1, () -> {
				helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload");
				GunState state = GunItem.state(gun);
				helper.assertFalse(state.reloadEmpty(), "a round is chambered");
				helper.assertValueEqual(state.reloadEnd() - state.reloadStart(), 6L, "reload length");
			})
			.thenExecuteAfter(7, () -> {
				GunState state = GunItem.state(gun);
				helper.assertValueEqual(state.rounds(), 6, "rounds: 5 + the chambered one");
				helper.assertValueEqual(flatten(state.loaded()), List.of(B, B, B, B, B, T), "the chambered tracer stays on top");
				List<ItemStack> back = magazinesIn(player.getInventory());
				helper.assertValueEqual(back.size(), 1, "old magazine back in the inventory");
				helper.assertValueEqual(flatten(MagazineItem.contents(back.getFirst()).loaded()), List.of(B, T), "it keeps its rounds in order");
				helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.FULL, "the gun is full again");
			})
			.thenSucceed();
	}

	/** A magazine loaded by hand fires in its order, top first, after the round that was chambered. */
	@GameTest(maxTicks = 60)
	public void roundsFireInMagazineOrder(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		Player player = shooter(helper, gun, Optional.empty(), List.of(), 1);
		player.getInventory().add(magazine(List.of(B, T, B, T, T)));
		helper.startSequence()
			.thenExecuteAfter(1, () -> helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload"))
			.thenExecuteAfter(11, () -> helper.assertValueEqual(GunItem.state(gun).rounds(), 5, "loaded"))
			.thenExecuteAfter(2, () -> helper.assertValueEqual(fire(helper, player, "shot 1").ammo(), Optional.of(TRACER), "shot 1"))
			.thenExecuteAfter(2, () -> helper.assertValueEqual(fire(helper, player, "shot 2").ammo(), Optional.of(TRACER), "shot 2"))
			.thenExecuteAfter(2, () -> helper.assertValueEqual(fire(helper, player, "shot 3").ammo(), Optional.of(BALL), "shot 3"))
			.thenExecuteAfter(2, () -> helper.assertValueEqual(fire(helper, player, "shot 4").ammo(), Optional.of(TRACER), "shot 4"))
			.thenExecuteAfter(2, () -> helper.assertValueEqual(fire(helper, player, "shot 5").ammo(), Optional.of(BALL), "shot 5"))
			.thenExecuteAfter(2, () -> {
				GunState state = GunItem.state(gun);
				helper.assertValueEqual(state.rounds(), 0, "empty");
				helper.assertValueEqual(state.magazine(), Optional.of(MAGAZINE), "the empty magazine stays in");
			})
			.thenSucceed();
	}

	/** A full gun is FULL; with no magazine that holds more than the one in the gun, there is nothing to load. */
	@GameTest(maxTicks = 20)
	public void reloadNeedsAFullerMagazine(GameTestHelper helper) {
		ItemStack full = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		Player fullShooter = shooter(helper, full, Optional.of(MAGAZINE), rounds(B, 6), 6);
		fullShooter.getInventory().add(magazine(rounds(B, 5)));
		ItemStack empty = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		Player emptyShooter = shooter(helper, empty, Optional.empty(), List.of(), 1);
		emptyShooter.getInventory().add(magazine(List.of()));
		emptyShooter.getInventory().add(new ItemStack(Items.IRON_NUGGET, 32));
		helper.startSequence()
			.thenExecuteAfter(1, () -> {
				helper.assertValueEqual(GunLogic.startReload(fullShooter), GunLogic.ReloadResult.FULL, "full gun");
				helper.assertValueEqual(GunLogic.startReload(emptyShooter), GunLogic.ReloadResult.NO_AMMO,
					"loose rounds and an empty magazine don't reload a magazine gun");
			})
			.thenSucceed();
	}

	/** Without a chamber, every round is in the magazine: it all comes out, and the old magazine is dropped. */
	@GameTest(maxTicks = 40)
	public void openBoltDropsTheOldMagazine(GameTestHelper helper) {
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_OPEN_BOLT.get());
		Player player = shooter(helper, gun, Optional.of(MAGAZINE), rounds(B, 2), 5);
		player.getInventory().add(magazine(rounds(B, 5)));
		helper.startSequence()
			.thenExecuteAfter(1, () -> helper.assertValueEqual(GunLogic.startReload(player), GunLogic.ReloadResult.STARTED, "reload"))
			.thenExecuteAfter(7, () -> {
				GunState state = GunItem.state(gun);
				helper.assertValueEqual(state.rounds(), 5, "rounds: just the new magazine");
				helper.assertValueEqual(state.capacity(), 5, "capacity: no chamber");
				helper.assertTrue(magazinesIn(player.getInventory()).isEmpty(), "the old magazine isn't in the inventory");
				List<ItemEntity> dropped = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(player.blockPosition()).inflate(4),
					e -> e.getItem().getItem() instanceof MagazineItem);
				helper.assertValueEqual(dropped.size(), 1, "dropped magazines");
				helper.assertValueEqual(MagazineItem.contents(dropped.getFirst().getItem()).rounds(), 2, "it keeps its two rounds");
			})
			.thenSucceed();
	}

	/** Filling by hand follows the load plan of the gun in the other hand: a tracer every second round. */
	@GameTest(maxTicks = 20)
	public void handFillingFollowsTheGunsPlan(GameTestHelper helper) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		GunItem.setState(gun, GunState.EMPTY.withPlan(LoadPlan.every(2, T, B)));
		ItemStack mag = new ItemStack(TffTestContent.TEST_MAGAZINE.get());
		player.setItemInHand(InteractionHand.MAIN_HAND, mag);
		player.setItemInHand(InteractionHand.OFF_HAND, gun);
		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 10));
		player.getInventory().add(new ItemStack(Items.GLOWSTONE_DUST, 10));
		MagazineItem item = (MagazineItem) mag.getItem();
		int duration = item.getUseDuration(mag, player);
		for (int i = 1; i <= 6; i++) {
			// fill_ticks is 2: every second tick of use pushes one round in.
			item.onUseTick(helper.getLevel(), player, mag, duration - 2 * i);
		}
		// Places count from the top of a full magazine: it fires ball, tracer, ball, tracer, ball.
		helper.assertValueEqual(flatten(MagazineItem.contents(mag).loaded()), List.of(B, T, B, T, B), "contents, bottom first");
		helper.assertValueEqual(player.getInventory().countItem(Items.IRON_NUGGET), 7, "balls used");
		helper.assertValueEqual(player.getInventory().countItem(Items.GLOWSTONE_DUST), 8, "tracers used");
		helper.succeed();
	}

	/** Bundle-style clicks: ammo clicked onto a magazine goes in on top; right click takes the top run out. */
	@GameTest(maxTicks = 20)
	public void bundleClicksLoadAndUnload(GameTestHelper helper) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack mag = new ItemStack(TffTestContent.TEST_MAGAZINE.get());
		MagazineItem item = (MagazineItem) mag.getItem();
		SimpleContainer container = new SimpleContainer(1);
		Slot slot = new Slot(container, 0, 0, 0);
		container.setItem(0, new ItemStack(Items.IRON_NUGGET, 3));
		helper.assertTrue(item.overrideStackedOnOther(mag, slot, ClickAction.PRIMARY, player), "magazine clicked onto nuggets");
		helper.assertValueEqual(MagazineItem.contents(mag).rounds(), 3, "three balls in");
		helper.assertTrue(container.getItem(0).isEmpty(), "nuggets used");

		ItemStack[] cursor = {new ItemStack(Items.GLOWSTONE_DUST, 5)};
		SlotAccess carried = new SlotAccess() {
			@Override
			public ItemStack get() {
				return cursor[0];
			}

			@Override
			public boolean set(ItemStack stack) {
				cursor[0] = stack;
				return true;
			}
		};
		container.setItem(0, mag);
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, cursor[0], slot, ClickAction.PRIMARY, player, carried), "dust clicked onto the magazine");
		helper.assertValueEqual(flatten(MagazineItem.contents(mag).loaded()), List.of(B, B, B, T, T), "two tracers fit on top");
		helper.assertValueEqual(cursor[0].getCount(), 3, "the rest stays on the cursor");

		cursor[0] = ItemStack.EMPTY;
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, ItemStack.EMPTY, slot, ClickAction.SECONDARY, player, carried), "right click to unload");
		helper.assertTrue(cursor[0].is(Items.GLOWSTONE_DUST) && cursor[0].getCount() == 2, "the two tracers come out");
		helper.assertValueEqual(MagazineItem.contents(mag).rounds(), 3, "balls stay");
		helper.succeed();
	}

	/**
	 * Hand-loading round by round: a right click pushes in one round, from rounds on the cursor or
	 * with the magazine on the cursor, keeping tracer colours, so any mix can be loaded by hand.
	 */
	@GameTest(maxTicks = 20)
	public void rightClicksLoadOneRound(GameTestHelper helper) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack mag = new ItemStack(TffTestContent.TEST_MAGAZINE.get());
		MagazineItem item = (MagazineItem) mag.getItem();
		SimpleContainer container = new SimpleContainer(1);
		Slot slot = new Slot(container, 0, 0, 0);
		// The magazine on the cursor, right clicked onto three ball rounds: one goes in.
		container.setItem(0, new ItemStack(Items.IRON_NUGGET, 3));
		helper.assertTrue(item.overrideStackedOnOther(mag, slot, ClickAction.SECONDARY, player), "magazine right clicked onto nuggets");
		helper.assertValueEqual(MagazineItem.contents(mag).rounds(), 1, "rounds after one right click");
		helper.assertValueEqual(container.getItem(0).getCount(), 2, "nuggets left in the slot");

		// Rounds on the cursor, right clicked onto the magazine: blue tracer, ball, blue tracer.
		ItemStack blue = new ItemStack(Items.GLOWSTONE_DUST, 4);
		blue.set(DataComponents.DYED_COLOR, new DyedItemColor(BLUE));
		ItemStack balls = new ItemStack(Items.IRON_NUGGET, 2);
		ItemStack[] cursor = {ItemStack.EMPTY};
		SlotAccess carried = new SlotAccess() {
			@Override
			public ItemStack get() {
				return cursor[0];
			}

			@Override
			public boolean set(ItemStack stack) {
				cursor[0] = stack;
				return true;
			}
		};
		container.setItem(0, mag);
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, blue, slot, ClickAction.SECONDARY, player, carried), "blue tracer right clicked onto the magazine");
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, balls, slot, ClickAction.SECONDARY, player, carried), "ball right clicked onto the magazine");
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, blue, slot, ClickAction.SECONDARY, player, carried), "blue tracer right clicked again");
		helper.assertValueEqual(flatten(MagazineItem.contents(mag).loaded()), List.of(B, T_BLUE, B, T_BLUE), "contents, bottom first");
		helper.assertValueEqual(blue.getCount(), 2, "blue tracers left on the cursor");
		helper.assertValueEqual(balls.getCount(), 1, "balls left on the cursor");

		// The last place takes one more; then a full magazine takes the click but nothing goes in.
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, balls, slot, ClickAction.SECONDARY, player, carried), "the last place");
		helper.assertTrue(balls.isEmpty(), "the last ball went in");
		helper.assertTrue(item.overrideOtherStackedOnMe(mag, blue, slot, ClickAction.SECONDARY, player, carried), "a full magazine still takes the click");
		helper.assertValueEqual(blue.getCount(), 2, "blue tracers after clicking a full magazine");
		helper.assertValueEqual(MagazineItem.contents(mag).rounds(), 5, "rounds in the full magazine");
		// What isn't its ammo is left to vanilla (it swaps, as with any item).
		helper.assertFalse(item.overrideOtherStackedOnMe(mag, new ItemStack(Items.STONE), slot, ClickAction.SECONDARY, player, carried), "stone handled as ammo");
		container.setItem(0, new ItemStack(Items.STONE));
		helper.assertFalse(item.overrideStackedOnOther(mag, slot, ClickAction.SECONDARY, player), "magazine right clicked onto stone handled as ammo");
		helper.succeed();
	}

	/**
	 * With {@code magazines} off in the config, a magazine gun loads like any other: the empty
	 * magazine comes back, the rounds stay, and the definition's capacity counts. Turned back on,
	 * the loose rounds that no magazine holds come back as ammo. (Runs in one tick, so the setting
	 * never leaks into other tests.)
	 */
	@GameTest(maxTicks = 20)
	public void configCanTurnMagazinesOff(GameTestHelper helper) {
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack gun = new ItemStack(TffTestContent.TEST_MAG_RIFLE.get());
		GunItem.setState(gun, GunState.EMPTY.withMagazineFed(true).withMagazine(Optional.of(MAGAZINE)).withCapacity(6).withRoundsLoaded(rounds(B, 3)));
		player.setItemInHand(InteractionHand.MAIN_HAND, gun);
		player.getInventory().add(new ItemStack(Items.IRON_NUGGET, 10));
		GunDefinition def = rifleDefinition(helper);
		TffConfig before = TffConfig.get();
		try {
			TffConfig.set(before.withMagazines(false));
			GunLogic.inventoryTick(player, gun, helper.getLevel(), true);
			GunState off = GunItem.state(gun);
			helper.assertFalse(off.magazineFed(), "not magazine fed");
			helper.assertValueEqual(off.magazine(), Optional.empty(), "no magazine");
			helper.assertValueEqual(off.rounds(), 3, "rounds stay");
			helper.assertValueEqual(off.capacity(), 6, "the definition's capacity");
			helper.assertValueEqual(magazinesIn(player.getInventory()).size(), 1, "the empty magazine came back");
			helper.assertValueEqual(GunLogic.checkReload(player, def, off, helper.getLevel().registryAccess()), GunLogic.ReloadResult.STARTED,
				"loads loose rounds");

			TffConfig.set(before.withMagazines(true));
			GunLogic.inventoryTick(player, gun, helper.getLevel(), true);
			GunState on = GunItem.state(gun);
			helper.assertTrue(on.magazineFed(), "magazine fed again");
			helper.assertValueEqual(on.rounds(), 1, "only the chambered round stays");
			helper.assertValueEqual(player.getInventory().countItem(Items.IRON_NUGGET), 12, "two rounds came back as ammo");
		} finally {
			TffConfig.set(before);
		}
		helper.succeed();
	}
}
