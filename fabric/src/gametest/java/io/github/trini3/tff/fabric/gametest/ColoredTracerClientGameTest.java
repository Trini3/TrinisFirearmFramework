package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.check;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.count;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.expectRounds;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.player;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.reload;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.serverState;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.standAt;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.tooltip;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.tracers;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.workBolt;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.trini3.tff.api.ProjectileBehavior;
import io.github.trini3.tff.client.gun.GunInput;
import io.github.trini3.tff.client.gun.LoadPlanScreen;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunState.Rounds;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffEntities;
import io.github.trini3.tff.registry.TffRegistries;
import io.github.trini3.tff.testgun.TestMosin;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * In-game pass over coloured tracers and load plans with the Mosin, at night: dyed tracer rounds
 * in the hotbar, the switch-ammo key naming colours, the load plan screen (one kind, a green tracer
 * every 2nd round, then a custom magazine of tracers in three colours), reloads following the
 * plan, each shot's tracer in its round's colour, the rifle's tooltip, and tracers of every
 * colour crossing the view. Run on demand with {@code ./gradlew :fabric:runClientGameTest}.
 */
public final class ColoredTracerClientGameTest implements FabricClientGameTest {
	private static final int CAPACITY = 5;
	private static final ResourceKey<AmmoDefinition> BALL_AMMO = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER_AMMO = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r_tracer"));
	private static final int GREEN = 0x3AFF4A;
	private static final int BLUE = 0x3A6AFF;
	private static final Round B = new Round(BALL_AMMO);
	private static final Round T = new Round(TRACER_AMMO);
	private static final Round TG = new Round(TRACER_AMMO, Optional.of(GREEN));
	private static final Round TB = new Round(TRACER_AMMO, Optional.of(BLUE));
	/** Colours for the tracers crossing the view at the end: the ammo's own, then each dye recipe's. */
	private static final List<Optional<Integer>> CROSSING = List.of(Optional.empty(), Optional.of(GREEN), Optional.of(0xFFD83A), Optional.of(0xF4F6FF),
		Optional.of(BLUE), Optional.of(0x2EF0FF), Optional.of(0xA64AFF), Optional.of(0xFF7AB8));

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("time set midnight");
			world.getServer().runCommand("weather clear");
			world.getServer().runCommand("difficulty peaceful");
			world.getServer().runCommand("give @a mosin:mosin_nagant");
			world.getServer().runCommand("give @a mosin:762x54r_round 10");
			world.getServer().runCommand("give @a mosin:762x54r_tracer_round 6");
			world.getServer().runCommand("give @a mosin:762x54r_tracer_round[minecraft:dyed_color=" + GREEN + "] 6");
			world.getServer().runCommand("give @a mosin:762x54r_tracer_round[minecraft:dyed_color=" + BLUE + "] 6");
			context.waitTicks(20);
			context.getInput().lookAt(0f, 0f);
			context.waitTicks(5);
			BlockPos home = world.getServer().computeOnServer(server -> player(server).blockPosition());
			// The tracer rounds' tips show the colour they burn in.
			context.takeScreenshot("colored_hotbar");
			check(count(context, TestMosin.TRACER_ROUND.get()) == 18, "Expected 18 tracer rounds in three colours");

			// The switch key goes ball (the default) -> tracer -> green tracer, naming the colour.
			context.getInput().pressKey(GunInput.switchAmmoKey);
			context.waitTicks(4);
			check(serverState(world).plan().equals(LoadPlan.of(T)), "First switch should load tracers, got " + serverState(world).plan());
			context.getInput().pressKey(GunInput.switchAmmoKey);
			context.waitTicks(4);
			context.takeScreenshot("colored_switch_green");
			check(serverState(world).plan().equals(LoadPlan.of(TG)), "Second switch should load green tracers, got " + serverState(world).plan());

			// The load plan screen opens on the plan the rifle has: one kind, green tracers.
			openPlanScreen(context);
			check(context.computeOnClient(mc -> screen(mc).mode()) == LoadPlanScreen.Mode.ONE, "The screen should open on One Kind");
			check(screenPlan(context).equals(LoadPlan.of(TG)), "The screen should show green tracers, got " + screenPlan(context));
			context.takeScreenshot("load_plan_one");

			// Every N: a green tracer every 2nd round, ball rounds in between.
			clickButton(context, "Every N", InputConstants.MOUSE_BUTTON_LEFT);
			check(context.computeOnClient(mc -> screen(mc).mode()) == LoadPlanScreen.Mode.EVERY, "Every N did not open");
			clickRound(context, 0, InputConstants.MOUSE_BUTTON_LEFT);
			clickButton(context, "-", InputConstants.MOUSE_BUTTON_LEFT);
			LoadPlan every2 = LoadPlan.every(2, TG, B);
			check(screenPlan(context).equals(every2), "Expected a green tracer every 2nd round, got " + screenPlan(context));
			context.takeScreenshot("load_plan_every");
			done(context);
			check(serverState(world).plan().equals(every2), "The server should have the every-2 plan, got " + serverState(world).plan());
			check(serverState(world).customPlan().equals(every2), "The screen's plan should be kept as the custom plan");
			context.takeScreenshot("load_plan_every_set");

			reload(context, CAPACITY);
			expectRounds(world, List.of(new Rounds(B, 1), new Rounds(TG, 1), new Rounds(B, 1), new Rounds(TG, 1), new Rounds(B, 1)),
				"after loading a green tracer every 2nd round");
			// Ball, green tracer, ball, green tracer, ball.
			for (int shot = 1; shot <= CAPACITY; shot++) {
				if (shot == 2) {
					Optional<Integer> colour = sideShot(context, world, home, "colored_every2_shot2");
					check(colour.equals(Optional.of(GREEN)), "Shot 2 should be a green tracer, got " + colour);
				} else {
					int before = newestTracerId(context);
					context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
					context.waitTicks(4);
					Optional<Integer> colour = context.computeOnClient(mc -> tracerSince(mc, before).map(ColoredTracerClientGameTest::colour).orElse(null));
					if (shot % 2 == 0) {
						check(colour != null && colour.equals(Optional.of(GREEN)), "Shot " + shot + " should be a green tracer, got " + colour);
					} else {
						check(colour == null, "Shot " + shot + " should be a ball round, but drew a tracer coloured " + colour);
					}
				}
				workBolt(context);
			}

			// Custom: tracers in three colours from one magazine.
			openPlanScreen(context);
			check(context.computeOnClient(mc -> screen(mc).mode()) == LoadPlanScreen.Mode.EVERY, "The screen should open on Every N");
			clickButton(context, "Custom", InputConstants.MOUSE_BUTTON_LEFT);
			check(screenPlan(context).equals(new LoadPlan(List.of(B, TG, B, TG, B))), "Custom should start from the every-2 order, got " + screenPlan(context));
			clickRound(context, 0, InputConstants.MOUSE_BUTTON_LEFT);
			clickRound(context, 2, InputConstants.MOUSE_BUTTON_RIGHT);
			clickRound(context, 4, InputConstants.MOUSE_BUTTON_LEFT);
			LoadPlan custom = new LoadPlan(List.of(T, TG, TB, TG, T));
			check(screenPlan(context).equals(custom), "Expected the custom order " + custom + ", got " + screenPlan(context));
			hoverRound(context, 2);
			context.takeScreenshot("load_plan_custom");
			done(context);
			check(serverState(world).plan().equals(custom), "The server should have the custom plan, got " + serverState(world).plan());
			reload(context, CAPACITY);
			expectRounds(world, List.of(new Rounds(T, 1), new Rounds(TG, 1), new Rounds(TB, 1), new Rounds(TG, 1), new Rounds(T, 1)),
				"after loading the custom order");
			tooltip(context, "colored_tooltip");

			// Each tracer in its own colour: red-orange, green, blue, green, red-orange. Each is seen
			// from beside its path two ticks after the shot.
			List<Optional<Integer>> expected = List.of(Optional.empty(), Optional.of(GREEN), Optional.of(BLUE), Optional.of(GREEN), Optional.empty());
			for (int shot = 1; shot <= CAPACITY; shot++) {
				Optional<Integer> colour = sideShot(context, world, home, "colored_custom_shot" + shot);
				check(colour.equals(expected.get(shot - 1)), "Shot " + shot + " should be coloured " + expected.get(shot - 1) + ", got " + colour);
				workBolt(context);
			}
			expectRounds(world, List.of(), "after the custom magazine");

			// Tracers of every colour crossing the view at once.
			context.waitTicks(45);
			world.getServer().runCommand("tick freeze");
			context.waitTicks(2);
			world.getServer().runOnServer(server -> {
				Vec3 eye = player(server).getEyePosition();
				for (int i = 0; i < CROSSING.size(); i++) {
					crossing(server.overworld(), eye.add(i % 2 == 0 ? -4 : 4, 1.5 + i * 1.6, 24 + i * 3), i % 2 == 0 ? 1 : -1, CROSSING.get(i));
				}
			});
			context.waitFor(mc -> tracers(mc).size() >= CROSSING.size(), 40);
			context.waitTicks(2);
			context.takeScreenshot("colored_crossing");
			Set<Optional<Integer>> seen = context.computeOnClient(mc -> {
				Set<Optional<Integer>> colours = new HashSet<>();
				tracers(mc).forEach(tracer -> colours.add(colour(tracer)));
				return colours;
			});
			check(seen.equals(new HashSet<>(CROSSING)), "The client should see every colour crossing, saw " + seen);
			standAt(context, world, Vec3.atBottomCenterOf(home), 0f, -12f);
			context.takeScreenshot("colored_crossing_up");
			world.getServer().runCommand("tick unfreeze");
			context.waitTicks(50);
		}
	}

	/**
	 * Freezes the world, fires, lets the tracer fly two ticks and takes a screenshot from beside its
	 * path, then unfreezes and goes back to {@code home}.
	 *
	 * @return the tracer's colour (empty for the ammo's own)
	 */
	private static Optional<Integer> sideShot(ClientGameTestContext context, TestSingleplayerContext world, BlockPos home, String name) {
		int before = newestTracerId(context);
		world.getServer().runCommand("tick freeze");
		context.waitTicks(2);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> tracerSince(mc, before).isPresent(), 40);
		world.getServer().runCommand("tick step 2");
		context.waitTicks(4);
		Vec3 head = context.computeOnClient(mc -> tracerSince(mc, before).orElseThrow().position());
		Optional<Integer> colour = context.computeOnClient(mc -> colour(tracerSince(mc, before).orElseThrow()));
		standAt(context, world, head.add(9, -1.62, -5), 90f, 0f);
		context.takeScreenshot(name);
		world.getServer().runCommand("tick unfreeze");
		standAt(context, world, Vec3.atBottomCenterOf(home), 0f, 0f);
		return colour;
	}

	private static LoadPlanScreen screen(Minecraft mc) {
		if (mc.gui.screen() instanceof LoadPlanScreen screen) {
			return screen;
		}
		throw new AssertionError("The load plan screen is not open: " + mc.gui.screen());
	}

	private static LoadPlan screenPlan(ClientGameTestContext context) {
		return context.computeOnClient(mc -> screen(mc).plan());
	}

	private static void openPlanScreen(ClientGameTestContext context) {
		context.getInput().pressKey(GunInput.loadPlanKey);
		context.waitFor(mc -> mc.gui.screen() instanceof LoadPlanScreen, 40);
		context.waitTicks(3);
	}

	/** Presses Done and waits for the screen to close and the plan to reach the server. */
	private static void done(ClientGameTestContext context) {
		clickButton(context, "Done", InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> mc.gui.screen() == null, 40);
		context.waitTicks(4);
	}

	/** Moves the cursor to the middle of a widget on the load plan screen. */
	private static void hover(ClientGameTestContext context, Function<LoadPlanScreen, AbstractWidget> find) {
		double[] at = context.computeOnClient(mc -> {
			AbstractWidget widget = find.apply(screen(mc));
			int scale = mc.getWindow().getGuiScale();
			return new double[] {(widget.getX() + widget.getWidth() / 2.0) * scale, (widget.getY() + widget.getHeight() / 2.0) * scale};
		});
		context.getInput().setCursorPos(at[0], at[1]);
		context.waitTicks(2);
	}

	private static void click(ClientGameTestContext context, Function<LoadPlanScreen, AbstractWidget> find, int button) {
		hover(context, find);
		context.getInput().pressMouse(button);
		context.waitTicks(2);
	}

	private static void clickButton(ClientGameTestContext context, String label, int button) {
		click(context, screen -> screen.children().stream()
			.filter(child -> child instanceof Button b && b.getMessage().getString().equals(label))
			.map(child -> (AbstractWidget) child)
			.findFirst()
			.orElseThrow(() -> new AssertionError("No \"" + label + "\" button on the load plan screen")), button);
	}

	private static void clickRound(ClientGameTestContext context, int index, int button) {
		click(context, screen -> screen.roundButtons().get(index), button);
	}

	private static void hoverRound(ClientGameTestContext context, int index) {
		hover(context, screen -> screen.roundButtons().get(index));
		context.waitTicks(10);
	}

	/** A tracer's own colour as the client sees it (empty = the ammo's), checked against what it draws. */
	private static Optional<Integer> colour(BulletEntity tracer) {
		Optional<Integer> own = tracer.tracerColor();
		int drawn = tracer.tracer().orElseThrow().color() & 0xFFFFFF;
		check(drawn == own.orElse(0xFF4A1C), "A tracer coloured " + own + " draws in " + Integer.toHexString(drawn));
		return own;
	}

	private static int newestTracerId(ClientGameTestContext context) {
		return context.computeOnClient(mc -> tracers(mc).stream().mapToInt(Entity::getId).max().orElse(-1));
	}

	private static Optional<BulletEntity> tracerSince(Minecraft mc, int id) {
		return tracers(mc).stream().filter(tracer -> tracer.getId() > id).max(Comparator.comparingInt(Entity::getId));
	}

	/** A tracer with no shooter flying across the view (east if {@code way} is 1, west if -1), in {@code colour}. */
	private static void crossing(ServerLevel level, Vec3 at, int way, Optional<Integer> colour) {
		AmmoDefinition ammo = TffRegistries.ammo(level.registryAccess(), TRACER_AMMO).orElseThrow();
		BulletEntity bullet = new BulletEntity(TffEntities.TRACER.get(), level);
		bullet.configure(TRACER_AMMO, ammo, ProjectileBehavior.BULLET, 1f, at.add(-34 * way, 0, 0));
		bullet.setTracerColor(colour);
		bullet.setPos(at);
		bullet.setDeltaMovement(new Vec3(ammo.speed() * way, 0, 0));
		bullet.alignRotationToMovement();
		level.addFreshEntity(bullet);
	}
}
