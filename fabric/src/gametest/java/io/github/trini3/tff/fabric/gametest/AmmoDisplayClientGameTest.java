package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.check;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.player;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.reload;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.serverState;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.workBolt;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import io.github.trini3.tff.client.gun.GunInput;
import io.github.trini3.tff.client.gun.LoadPlanScreen;
import io.github.trini3.tff.client.hud.AmmoDisplay;
import io.github.trini3.tff.client.hud.AmmoStripRenderer;
import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.AmmoStrip;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.MagazineItem;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;

/**
 * In-game pass over the ammo display next to the hotbar: the Mosin part loaded with its load plan
 * showing faded in the empty places, a shot, a reload filling them; the carbine without a
 * magazine, after an empty reload (chambered round set apart), after three shots; a held magazine
 * showing what filling it pushes in; the shotgun empty and loaded; the load plan screen's preview
 * for the Mosin and for the carbine's magazines; the count-only tooltips; hand-loading a magazine
 * round by round with right clicks in the inventory; 30 and 50 round test
 * guns (two rows, then 20 places and a count); left-handed with something in the off hand;
 * creative (no count); and {@code ammo_display} off. Screenshots go to
 * {@code fabric/build/run/clientGameTest/screenshots}.
 */
public final class AmmoDisplayClientGameTest implements FabricClientGameTest {
	/** Ticks from data/carbine/tff/gun/carbine.json and data/shotgun/tff/gun/shotgun.json. */
	private static final int CARBINE_RELOAD_EMPTY = 48;
	private static final int SHOTGUN_RELOAD = 36;
	private static final int MOSIN_RELOAD_FIRST = 24;
	private static final int MOSIN = 0;
	private static final int CARBINE = 1;
	private static final int FULL_MAGAZINE = 2;
	private static final int PARTIAL_MAGAZINE = 3;
	private static final int SHOTGUN = 4;
	private static final int BALL_ROUNDS = 5;
	private static final int GREEN_TRACERS = 6;
	private static final int BELT = 8;
	private static final int GREEN = 0x3AFF4A;
	private static final ResourceKey<AmmoDefinition> BALL = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_ammo", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_ammo", "762x54r_tracer"));
	private static final ResourceKey<AmmoDefinition> SHELL = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("shotgun", "buckshot"));
	private static final ResourceKey<AmmoDefinition> TEST_BALL = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_test", "test_ball"));
	private static final ResourceKey<AmmoDefinition> TEST_TRACER = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_test", "test_tracer"));
	private static final Round B = new Round(BALL);
	private static final Round TG = new Round(TRACER, Optional.of(GREEN));

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("time set noon");
			world.getServer().runCommand("weather clear");
			world.getServer().runCommand("difficulty peaceful");
			world.getServer().runCommand("give @a mosin:mosin_nagant");
			world.getServer().runCommand("give @a carbine:carbine");
			world.getServer().runCommand("give @a carbine:carbine_magazine 2");
			world.getServer().runCommand("give @a shotgun:shotgun");
			world.getServer().runCommand("give @a tff_ammo:762x54r_round 20");
			world.getServer().runCommand("give @a tff_ammo:762x54r_tracer_round[minecraft:dyed_color=" + GREEN + "] 6");
			world.getServer().runCommand("give @a shotgun:shell 4");
			world.getServer().runCommand("give @a tff_test:test_belt");
			world.getServer().runCommand("give @a minecraft:iron_nugget 64");
			world.getServer().runCommand("give @a minecraft:glowstone_dust 16");
			context.waitTicks(20);
			context.getInput().lookAt(0f, 0f);
			context.waitTicks(5);

			mosin(context, world);
			carbine(context, world);
			heldMagazine(context, world);
			shotgun(context, world);
			planScreens(context, world);
			tooltips(context);
			handLoad(context, world);
			belts(context, world);
			sides(context, world);
		}
	}

	/** The Mosin with 3 of 5 rounds and a green tracer every 2nd round: the plan shows in the top two places. */
	private static void mosin(ClientGameTestContext context, TestSingleplayerContext world) {
		select(context, MOSIN);
		world.getServer().runOnServer(server -> {
			ItemStack gun = player(server).getInventory().getItem(MOSIN);
			GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(List.of(B, TG, B)).withPlan(LoadPlan.every(2, TG, B)));
		});
		context.waitTicks(5);
		context.takeScreenshot("ammo_mosin_partial");
		AmmoStrip strip = strip(context);
		check(loaded(strip).equals(List.of(Optional.empty(), Optional.empty(), Optional.of(B), Optional.of(TG), Optional.of(B))),
			"The Mosin should show two empty places then ball, green tracer, ball: " + strip);
		check(planned(strip).equals(List.of(Optional.of(B), Optional.of(TG), Optional.empty(), Optional.empty(), Optional.empty())),
			"The empty places should show the plan's ball and green tracer: " + strip);
		check(strip.next().equals(OptionalInt.of(2)), "The next round should be the third place: " + strip.next());
		check(strip.reserve().isPresent() && strip.reserve().get().count() == 26, "The reserve should count 20 ball and 6 tracer rounds: " + strip.reserve());

		// A shot empties the third place (the plan's ball shows there now) and the marker moves on.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(4);
		context.takeScreenshot("ammo_mosin_shot");
		strip = strip(context);
		check(strip.rounds() == 2 && strip.next().equals(OptionalInt.of(3)), "After a shot the next round should be the fourth place: " + strip);
		check(strip.places().get(2).planned().equals(Optional.of(B)), "The fired place should show the plan's ball round: " + strip.places().get(2));
		workBolt(context);

		// Reloading fills the places one round at a time.
		context.getInput().pressKey(GunInput.reloadKey);
		context.waitTicks(MOSIN_RELOAD_FIRST + 4);
		context.takeScreenshot("ammo_mosin_reloading");
		context.waitTicks(60);
		check(serverState(world).rounds() == 5, "The Mosin should be full: " + serverState(world));
		context.takeScreenshot("ammo_mosin_full");
		strip = strip(context);
		check(loaded(strip).equals(List.of(Optional.of(B), Optional.of(TG), Optional.of(B), Optional.of(TG), Optional.of(B))),
			"A full Mosin should fire ball, green tracer, ball, green tracer, ball: " + strip);
		check(strip.next().equals(OptionalInt.of(0)), "The next round should be the first place: " + strip.next());
	}

	/** The carbine: no magazine, an empty reload (chambered round apart), three shots. */
	private static void carbine(ClientGameTestContext context, TestSingleplayerContext world) {
		// A full magazine with a green tracer every 3rd round, and a magazine of 4 ball rounds.
		world.getServer().runOnServer(server -> {
			MagazineItem.setContents(player(server).getInventory().getItem(FULL_MAGAZINE), MagazineContents.EMPTY.with(fill(LoadPlan.every(3, TG, B), 10, 10)));
			MagazineItem.setContents(player(server).getInventory().getItem(PARTIAL_MAGAZINE), MagazineContents.EMPTY.with(B, 4));
		});
		select(context, CARBINE);
		context.waitTicks(8);
		context.takeScreenshot("ammo_carbine_no_magazine");
		AmmoStrip strip = strip(context);
		check(strip.chamber().isPresent() && !strip.chamber().get().loaded(), "An empty carbine should show an empty chamber: " + strip);
		check(strip.places().isEmpty(), "A carbine without a magazine should show no magazine places: " + strip);
		check(layout(context).columns() == 0, "No room should be left for magazine places: " + layout(context));
		check(strip.reserve().isPresent() && strip.reserve().get().count() == 2, "Both magazines should count as spares: " + strip.reserve());
		check(MagazineItem.contents(strip.reserve().get().icon()).rounds() == 10, "The spare shown should be the full magazine: " + strip.reserve());

		context.getInput().pressKey(GunInput.reloadKey);
		context.waitTicks(CARBINE_RELOAD_EMPTY + 10);
		check(serverState(world).rounds() == 10, "The carbine should hold 10 after the empty reload: " + serverState(world));
		context.takeScreenshot("ammo_carbine_loaded");
		strip = strip(context);
		check(strip.next().equals(OptionalInt.of(-1)) && strip.chamber().get().round().equals(Optional.of(B)),
			"The chambered round should be next, a ball round: " + strip);
		check(strip.places().size() == 10 && strip.rounds() == 10, "Ten magazine places, ten rounds counting the chamber: " + strip);
		check(!strip.places().getFirst().loaded() && strip.places().get(2).round().equals(Optional.of(TG)),
			"The magazine's top place gave its round to the chamber; a green tracer is 3rd to fire: " + strip);
		check(strip.reserve().isPresent() && strip.reserve().get().count() == 1, "One spare magazine left: " + strip.reserve());

		for (int i = 0; i < 3; i++) {
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitTicks(8);
		}
		context.waitTicks(4);
		check(serverState(world).rounds() == 7, "Expected 7 rounds after three shots: " + serverState(world));
		context.takeScreenshot("ammo_carbine_fired");
		strip = strip(context);
		check(strip.rounds() == 7 && strip.next().equals(OptionalInt.of(-1)), "Seven rounds, one chambered: " + strip);
		check(loaded(strip).subList(0, 4).stream().allMatch(Optional::isEmpty), "The magazine's top four places should be empty: " + strip);
	}

	/** Holding the 4-round magazine: the carbine's plan shows what filling it pushes in. */
	private static void heldMagazine(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			ItemStack gun = player(server).getInventory().getItem(CARBINE);
			GunItem.setState(gun, GunItem.state(gun).withPlan(LoadPlan.every(3, TG, B)));
		});
		select(context, PARTIAL_MAGAZINE);
		context.waitTicks(5);
		context.takeScreenshot("ammo_magazine_held");
		AmmoStrip strip = strip(context);
		check(strip.chamber().isEmpty() && strip.places().size() == 10 && strip.rounds() == 4, "A magazine of 4 out of 10: " + strip);
		check(planned(strip).subList(0, 6).equals(List.of(Optional.of(B), Optional.of(B), Optional.of(TG), Optional.of(B), Optional.of(B), Optional.of(TG))),
			"The empty places should show the carbine's plan, a green tracer every 3rd round: " + strip);
	}

	/** The shotgun: empty (the shell its reload loads, faded), then loaded. */
	private static void shotgun(ClientGameTestContext context, TestSingleplayerContext world) {
		select(context, SHOTGUN);
		context.waitTicks(5);
		context.takeScreenshot("ammo_shotgun_empty");
		AmmoStrip strip = strip(context);
		check(strip.places().size() == 1 && strip.places().getFirst().planned().map(Round::ammo).equals(Optional.of(SHELL)),
			"An empty shotgun should show a faded shell: " + strip);
		check(strip.reserve().isPresent() && strip.reserve().get().count() == 4, "Four shells to reload with: " + strip.reserve());
		context.getInput().pressKey(GunInput.reloadKey);
		context.waitTicks(SHOTGUN_RELOAD + 10);
		check(serverState(world).rounds() == 1, "The shotgun should be loaded: " + serverState(world));
		context.takeScreenshot("ammo_shotgun_loaded");
		check(strip(context).next().equals(OptionalInt.of(0)), "The shell should be next");
	}

	/** The load plan screen draws the plan with the display's sprites: the Mosin's, then the carbine's magazine. */
	private static void planScreens(ClientGameTestContext context, TestSingleplayerContext world) {
		select(context, MOSIN);
		openPlanScreen(context);
		context.takeScreenshot("ammo_load_plan_mosin");
		AmmoStrip preview = context.computeOnClient(mc -> screen(mc).preview());
		check(loaded(preview).equals(List.of(Optional.of(B), Optional.of(TG), Optional.of(B), Optional.of(TG), Optional.of(B))),
			"The Mosin's preview should fire ball, green tracer, ball, green tracer, ball: " + preview);
		closeScreen(context);

		select(context, CARBINE);
		openPlanScreen(context);
		context.takeScreenshot("ammo_load_plan_carbine");
		preview = context.computeOnClient(mc -> screen(mc).preview());
		check(preview.places().size() == 10, "The carbine's preview should show one 10-round magazine: " + preview);
		check(preview.places().get(2).round().equals(Optional.of(TG)) && preview.places().get(0).round().equals(Optional.of(B)),
			"The carbine's preview should show a green tracer every 3rd round: " + preview);
		closeScreen(context);
	}

	/** The tooltips show the count and the plan, not the rounds. */
	private static void tooltips(ClientGameTestContext context) {
		hoverHotbar(context, MOSIN, "ammo_tooltip_mosin");
		hoverHotbar(context, PARTIAL_MAGAZINE, "ammo_tooltip_magazine");
	}

	/**
	 * Hand-loading in the inventory with real clicks: green tracers on the cursor right clicked onto
	 * the 4-round magazine push in one, then the magazine on the cursor right clicked onto ball
	 * rounds and onto the tracers pushes in one of each.
	 */
	private static void handLoad(ClientGameTestContext context, TestSingleplayerContext world) {
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitFor(mc -> mc.gui.screen() instanceof InventoryScreen, 40);
		context.waitTicks(3);
		clickHotbar(context, GREEN_TRACERS, InputConstants.MOUSE_BUTTON_LEFT);
		clickHotbar(context, PARTIAL_MAGAZINE, InputConstants.MOUSE_BUTTON_RIGHT);
		context.takeScreenshot("ammo_hand_load_tracer");
		clickHotbar(context, GREEN_TRACERS, InputConstants.MOUSE_BUTTON_LEFT);
		clickHotbar(context, PARTIAL_MAGAZINE, InputConstants.MOUSE_BUTTON_LEFT);
		clickHotbar(context, BALL_ROUNDS, InputConstants.MOUSE_BUTTON_RIGHT);
		clickHotbar(context, GREEN_TRACERS, InputConstants.MOUSE_BUTTON_RIGHT);
		context.takeScreenshot("ammo_hand_load_magazine_on_cursor");
		clickHotbar(context, PARTIAL_MAGAZINE, InputConstants.MOUSE_BUTTON_LEFT);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitFor(mc -> mc.gui.screen() == null, 40);
		context.waitTicks(3);
		List<Round> loaded = world.getServer().computeOnServer(server ->
			AmmoStrip.expand(MagazineItem.contents(player(server).getInventory().getItem(PARTIAL_MAGAZINE)).loaded()));
		check(loaded.equals(List.of(B, B, B, B, TG, B, TG)), "Hand-loading should push in a green tracer, a ball and a green tracer: " + loaded);
		int tracersLeft = world.getServer().computeOnServer(server -> player(server).getInventory().getItem(GREEN_TRACERS).getCount());
		check(tracersLeft == 3, "Two green tracers should have gone in, leaving 3: " + tracersLeft);
		select(context, PARTIAL_MAGAZINE);
		context.waitTicks(5);
		context.takeScreenshot("ammo_hand_loaded");
		AmmoStrip strip = strip(context);
		check(strip.rounds() == 7 && loaded(strip).subList(3, 10).equals(List.of(Optional.of(TG), Optional.of(B), Optional.of(TG),
			Optional.of(B), Optional.of(B), Optional.of(B), Optional.of(B))), "The held magazine should show the hand-loaded rounds: " + strip);
	}

	/** With the inventory open, clicks a hotbar slot. */
	private static void clickHotbar(ClientGameTestContext context, int slot, int button) {
		double[] cursor = context.computeOnClient(mc -> {
			Window window = mc.getWindow();
			int left = (window.getGuiScaledWidth() - 176) / 2;
			int top = (window.getGuiScaledHeight() - 166) / 2;
			int scale = window.getGuiScale();
			return new double[] {(left + 16 + 18 * slot) * scale, (top + 150) * scale};
		});
		context.getInput().setCursorPos(cursor[0], cursor[1]);
		context.waitTicks(2);
		context.getInput().pressMouse(button);
		context.waitTicks(3);
	}

	/** Test guns of 30 (two rows) and 50 rounds (only the loaded rounds and a count). */
	private static void belts(ClientGameTestContext context, TestSingleplayerContext world) {
		LoadPlan plan = LoadPlan.every(4, new Round(TEST_TRACER), new Round(TEST_BALL));
		world.getServer().runOnServer(server -> {
			ItemStack gun = player(server).getInventory().getItem(BELT);
			GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(fill(plan, 22, 30)).withPlan(plan));
		});
		select(context, BELT);
		context.waitTicks(5);
		context.takeScreenshot("ammo_belt_30");
		AmmoStripRenderer.Layout layout = layout(context);
		check(layout.rows() == 2 && layout.columns() == 15 && layout.count() == null, "30 places should take two rows of 15: " + layout);
		check(strip(context).next().equals(OptionalInt.of(8)), "The next round should be the 9th place");

		world.getServer().runOnServer(server -> {
			ItemStack gun = new ItemStack(TffTestContent.TEST_BELT_LONG.get());
			GunItem.setState(gun, GunItem.state(gun).withRoundsLoaded(fill(plan, 37, 50)).withPlan(plan));
			player(server).getInventory().setItem(BELT, gun);
		});
		context.waitTicks(5);
		context.takeScreenshot("ammo_belt_50");
		layout = layout(context);
		check(layout.from() == 13 && layout.shown() == 20 && layout.rows() == 2 && layout.columns() == 10 && "37/50".equals(layout.count()),
			"50 places should show two rows of 10 from the next round, with a count: " + layout);
	}

	/** Left-handed with a torch in the off hand (the display moves past the off hand slot), creative, and the display off. */
	private static void sides(ClientGameTestContext context, TestSingleplayerContext world) {
		select(context, MOSIN);
		world.getServer().runCommand("item replace entity @a weapon.offhand with minecraft:torch");
		context.runOnClient(mc -> {
			mc.options.mainHand().set(HumanoidArm.LEFT);
			mc.options.broadcastOptions();
		});
		context.waitFor(mc -> mc.player.getMainArm() == HumanoidArm.LEFT, 40);
		context.waitTicks(3);
		context.takeScreenshot("ammo_left_handed");
		context.runOnClient(mc -> {
			mc.options.mainHand().set(HumanoidArm.RIGHT);
			mc.options.broadcastOptions();
		});
		context.waitFor(mc -> mc.player.getMainArm() == HumanoidArm.RIGHT, 40);
		world.getServer().runCommand("item replace entity @a weapon.offhand with minecraft:air");

		// Creative loads for free: the reserve shows the round without a count.
		world.getServer().runCommand("gamemode creative @a");
		world.getServer().runOnServer(server -> {
			ItemStack gun = player(server).getInventory().getItem(MOSIN);
			GunItem.setState(gun, GunItem.state(gun).withLoadedRounds(List.of()));
		});
		context.waitTicks(5);
		context.takeScreenshot("ammo_creative");
		AmmoStrip strip = strip(context);
		check(strip.reserve().isPresent() && strip.reserve().get().count() == AmmoStrip.Reserve.FREE, "Creative should reload for free: " + strip.reserve());
		check(planned(strip).equals(List.of(Optional.of(B), Optional.of(TG), Optional.of(B), Optional.of(TG), Optional.of(B))),
			"An empty Mosin should show its whole plan faded: " + strip);
		world.getServer().runCommand("gamemode survival @a");

		context.runOnClient(mc -> TffConfig.set(TffConfig.get().withAmmoDisplay(false)));
		context.waitTicks(3);
		context.takeScreenshot("ammo_display_off");
		context.runOnClient(mc -> TffConfig.set(TffConfig.get().withAmmoDisplay(true)));
		context.waitTicks(3);
	}

	/** The rounds {@code plan} loads into the bottom {@code count} places of {@code capacity}, bottom first. */
	private static List<Round> fill(LoadPlan plan, int count, int capacity) {
		List<Round> rounds = new ArrayList<>(count);
		for (int position = 0; position < count; position++) {
			rounds.add(plan.at(position, capacity).orElseThrow());
		}
		return rounds;
	}

	private static void select(ClientGameTestContext context, int slot) {
		context.getInput().pressKey(options -> options.keyHotbarSlots[slot]);
		context.waitTicks(3);
	}

	private static AmmoStrip strip(ClientGameTestContext context) {
		return context.computeOnClient(mc -> AmmoDisplay.strip(mc.player).orElseThrow(() -> new AssertionError("The display shows nothing")));
	}

	private static AmmoStripRenderer.Layout layout(ClientGameTestContext context) {
		return context.computeOnClient(mc -> AmmoStripRenderer.layout(AmmoDisplay.strip(mc.player).orElseThrow(), mc.player.registryAccess(), mc.font, true));
	}

	private static List<Optional<Round>> loaded(AmmoStrip strip) {
		return map(strip, AmmoStrip.Place::round);
	}

	private static List<Optional<Round>> planned(AmmoStrip strip) {
		return map(strip, AmmoStrip.Place::planned);
	}

	private static List<Optional<Round>> map(AmmoStrip strip, Function<AmmoStrip.Place, Optional<Round>> part) {
		return strip.places().stream().map(part).toList();
	}

	private static LoadPlanScreen screen(Minecraft mc) {
		if (mc.gui.screen() instanceof LoadPlanScreen screen) {
			return screen;
		}
		throw new AssertionError("The load plan screen is not open: " + mc.gui.screen());
	}

	private static void openPlanScreen(ClientGameTestContext context) {
		context.getInput().pressKey(GunInput.loadPlanKey);
		context.waitFor(mc -> mc.gui.screen() instanceof LoadPlanScreen, 40);
		context.waitTicks(3);
	}

	private static void closeScreen(ClientGameTestContext context) {
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitFor(mc -> mc.gui.screen() == null, 40);
		context.waitTicks(3);
	}

	/** Opens the inventory with the cursor over a hotbar slot, for its tooltip. */
	private static void hoverHotbar(ClientGameTestContext context, int slot, String name) {
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitFor(mc -> mc.gui.screen() instanceof InventoryScreen, 40);
		double[] cursor = context.computeOnClient(mc -> {
			Window window = mc.getWindow();
			int left = (window.getGuiScaledWidth() - 176) / 2;
			int top = (window.getGuiScaledHeight() - 166) / 2;
			int scale = window.getGuiScale();
			// The hotbar slots are at (8 + 18 * slot, 142) in the inventory, 16 pixels square.
			return new double[] {(left + 16 + 18 * slot) * scale, (top + 150) * scale};
		});
		context.getInput().setCursorPos(cursor[0], cursor[1]);
		context.waitTicks(3);
		context.takeScreenshot(name);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(5);
	}
}
