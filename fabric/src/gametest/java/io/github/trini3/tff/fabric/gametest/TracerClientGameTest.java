package io.github.trini3.tff.fabric.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import io.github.trini3.tff.api.ProjectileBehavior;
import io.github.trini3.tff.client.compat.TracerLights;
import io.github.trini3.tff.client.gun.GunInput;
import io.github.trini3.tff.client.gun.LocalGun;
import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.GunState.Rounds;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.platform.TffPlatform;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffEntities;
import io.github.trini3.tff.registry.TffRegistries;
import io.github.trini3.tff.testgun.TestMosin;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * In-game pass over ammo types and the Mosin's tracer round, at night: the switch-ammo key, a
 * tracer reload, tracers in flight from first person (hip and aimed) and third person, a mixed
 * load (ball rounds on top of tracers) with the rifle's tooltip, plain shots drawing nothing, a
 * tracer from the side and hitting a wall, {@code tracer_lights} on and off, and other people's
 * tracers seen from afar. Shots are frozen with {@code /tick freeze} and stepped a tick at a time,
 * with a screenshot after each step. Run on demand with {@code ./gradlew :fabric:runClientGameTest}.
 */
public final class TracerClientGameTest implements FabricClientGameTest {
	/** Ticks from data/mosin/tff/gun/mosin_nagant.json. */
	private static final int RELOAD_FIRST = 24;
	private static final int RELOAD_ROUND = 12;
	private static final int RELOAD_END = 12;
	private static final int CYCLE = 16;
	private static final int CAPACITY = 5;
	private static final ResourceKey<AmmoDefinition> BALL = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("mosin", "762x54r_tracer"));
	private static final int BALL_GIVEN = 5;
	private static final int TRACERS_GIVEN = 10;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("time set midnight");
			world.getServer().runCommand("weather clear");
			world.getServer().runCommand("difficulty peaceful");
			world.getServer().runCommand("give @a mosin:mosin_nagant");
			world.getServer().runCommand("give @a mosin:762x54r_round " + BALL_GIVEN);
			world.getServer().runCommand("give @a mosin:762x54r_tracer_round " + TRACERS_GIVEN);
			context.waitTicks(20);
			context.getInput().lookAt(0f, 0f);
			context.waitTicks(5);
			BlockPos home = world.getServer().computeOnServer(server -> player(server).blockPosition());

			// The switch key moves from ball (the first type) to tracers, and says so above the hotbar.
			context.getInput().pressKey(GunInput.switchAmmoKey);
			context.waitTicks(4);
			context.takeScreenshot("tracer_switch");
			check(serverState(world).plan().equals(LoadPlan.of(new Round(TRACER))), "The switch key did not select tracers: " + serverState(world).plan());

			// R loads five tracers and leaves the ball rounds.
			reload(context, CAPACITY);
			check(serverState(world).loaded().equals(List.of(new Rounds(TRACER, CAPACITY))), "Expected five tracers loaded, got " + serverState(world).loaded());
			check(count(context, TestMosin.TRACER_ROUND.get()) == TRACERS_GIVEN - CAPACITY, "Tracer rounds were not used up");
			check(count(context, TestMosin.ROUND.get()) == BALL_GIVEN, "Ball rounds were used for a tracer reload");

			// Tracers from first person, from the hip and aimed, then from behind in third person.
			frozenShot(context, world, "tracer_hip", 4);
			workBolt(context);
			context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(12);
			frozenShot(context, world, "tracer_aim", 3);
			workBolt(context);
			context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(10);
			// From behind and to one side, as a squadmate sees it (third person hides it behind the head).
			world.getServer().runCommand("tick freeze");
			context.waitTicks(2);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitFor(mc -> newestTracer(mc) != null, 40);
			context.waitTicks(1);
			standAt(context, world, Vec3.atBottomCenterOf(home).add(-2.5, 0.4, -3.5), -12f, 4f);
			for (int step = 0; step <= 3; step++) {
				if (step > 0) {
					world.getServer().runCommand("tick step 1");
					context.waitTicks(2);
				}
				context.takeScreenshot("tracer_behind_t0" + step);
			}
			world.getServer().runCommand("tick unfreeze");
			standAt(context, world, Vec3.atBottomCenterOf(home), 0f, 0f);
			workBolt(context);
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
			context.waitTicks(3);
			context.takeScreenshot("tracer_third_person");
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
			context.waitTicks(3);
			expectRounds(world, List.of(new Rounds(TRACER, 2)), "after three tracer shots");

			// The switch key goes on through the rifle's ready-made loads (a tracer every 2nd round, the
			// last round a tracer) and back to ball rounds. Top up with ball: they go in on top of the
			// two tracers left, and the tooltip lists what fires next.
			Round ball = new Round(BALL);
			Round tracer = new Round(TRACER);
			List<LoadPlan> switches = List.of(LoadPlan.every(2, tracer, ball), new LoadPlan(List.of(ball, ball, ball, ball, tracer)), LoadPlan.of(ball));
			List<String> shots = List.of("tracer_switch_every2", "tracer_switch_last_round", "tracer_switch_back");
			for (int i = 0; i < switches.size(); i++) {
				context.getInput().pressKey(GunInput.switchAmmoKey);
				context.waitTicks(4);
				context.takeScreenshot(shots.get(i));
				check(serverState(world).plan().equals(switches.get(i)), "Switch " + (i + 2) + " should load " + switches.get(i) + ", got " + serverState(world).plan());
			}
			reload(context, CAPACITY);
			expectRounds(world, List.of(new Rounds(TRACER, 2), new Rounds(BALL, 3)), "after topping up with ball rounds");
			tooltip(context, "tracer_tooltip");

			// The three ball rounds on top fire first and draw nothing.
			for (int shot = 1; shot <= 3; shot++) {
				context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
				context.waitTicks(2);
				check(context.computeOnClient(mc -> newestTracer(mc) == null), "A ball round drew a tracer (shot " + shot + ")");
				if (shot == 1) {
					context.takeScreenshot("tracer_ball_shot_t02");
				}
				context.waitTicks(4);
				workBolt(context);
			}
			expectRounds(world, List.of(new Rounds(TRACER, 2)), "after the three ball rounds");

			// From the side, as someone else sees it: fire, let it fly two ticks, and step off the line.
			// Then the light it casts with tracer_lights on, and off (it still glows).
			world.getServer().runCommand("tick freeze");
			context.waitTicks(2);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitFor(mc -> newestTracer(mc) != null, 40);
			context.takeScreenshot("tracer_side_t00");
			world.getServer().runCommand("tick step 2");
			context.waitTicks(4);
			Vec3 head = context.computeOnClient(mc -> newestTracer(mc).position());
			standAt(context, world, head.add(9, -1.62, -5), 90f, 0f);
			context.takeScreenshot("tracer_side_t02");
			standAt(context, world, head.add(3, 2, -14), 30f, 25f);
			context.takeScreenshot("tracer_side_above_t02");
			int lit = context.computeOnClient(mc -> TracerLights.luminance(newestTracer(mc)));
			check(lit == 9, "A flying tracer should cast light level 9 with tracer_lights on, got " + lit);
			Path config = TffPlatform.INSTANCE.configDir().resolve(TffConfig.FILE_NAME);
			String saved = readConfig(config);
			JsonObject off = JsonParser.parseString(saved).getAsJsonObject();
			off.addProperty("tracer_lights", false);
			writeConfig(config, off.toString());
			TffConfig.load();
			check(!TffConfig.get().tracerLights(), "tracer_lights: false in the file did not turn the lights off");
			int unlit = context.computeOnClient(mc -> TracerLights.luminance(newestTracer(mc)));
			check(unlit == 0, "With tracer_lights off a tracer should cast no light, got " + unlit);
			context.takeScreenshot("tracer_side_lights_off");
			writeConfig(config, saved);
			TffConfig.load();
			check(TffConfig.get().tracerLights(), "tracer_lights did not come back on");
			world.getServer().runCommand("tick unfreeze");
			standAt(context, world, Vec3.atBottomCenterOf(home), 0f, 0f);
			workBolt(context);

			// Hitting a wall 40 blocks away, seen from the side: the streak runs into the wall and goes out.
			world.getServer().runCommand("fill " + (home.getX() - 2) + " " + home.getY() + " " + (home.getZ() + 40) + " "
				+ (home.getX() + 2) + " " + (home.getY() + 4) + " " + (home.getZ() + 40) + " stone");
			context.waitTicks(5);
			world.getServer().runCommand("tick freeze");
			context.waitTicks(2);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitFor(mc -> newestTracer(mc) != null, 40);
			context.waitTicks(1);
			standAt(context, world, Vec3.atBottomCenterOf(home).add(12, 0, 30), 90f, 0f);
			for (int step = 1; step <= 4; step++) {
				world.getServer().runCommand("tick step 1");
				context.waitTicks(2);
				context.takeScreenshot("tracer_wall_t0" + step);
			}
			BulletEntity stray = context.computeOnClient(TracerClientGameTest::newestTracer);
			check(stray == null || stray.impacted() || stray.position().z < home.getZ() + 40.5,
				"The tracer flew through the wall to " + (stray == null ? null : stray.position()));
			world.getServer().runCommand("tick unfreeze");
			standAt(context, world, Vec3.atBottomCenterOf(home), 0f, 0f);
			workBolt(context);
			expectRounds(world, List.of(), "after the last tracer");

			// Other people's tracers crossing the view, near and far.
			world.getServer().runCommand("fill " + (home.getX() - 2) + " " + home.getY() + " " + (home.getZ() + 40) + " "
				+ (home.getX() + 2) + " " + (home.getY() + 4) + " " + (home.getZ() + 40) + " air");
			world.getServer().runCommand("tick freeze");
			context.waitTicks(2);
			world.getServer().runOnServer(server -> {
				Vec3 eye = player(server).getEyePosition();
				crossing(server.overworld(), eye.add(-6, 0.5, 20), 1);
				crossing(server.overworld(), eye.add(4, 4, 45), -1);
				// The test world's view distance is 5 chunks, which is as far as players see entities.
				crossing(server.overworld(), eye.add(-14, 9, 70), 1);
			});
			context.waitFor(mc -> tracers(mc).size() >= 3, 40);
			context.waitTicks(2);
			context.takeScreenshot("tracer_crossing");
			world.getServer().runCommand("tick step 1");
			context.waitTicks(2);
			context.takeScreenshot("tracer_crossing_t01");
			world.getServer().runCommand("tick unfreeze");
			context.waitTicks(50);
			check(context.computeOnClient(mc -> tracers(mc).isEmpty()), "Tracers should be gone after their 40-tick lifetime");
		}
	}

	/**
	 * Freezes the world, fires, waits for the tracer to show up, then steps the world a tick at a
	 * time with a screenshot after each step, and unfreezes it.
	 */
	static void frozenShot(ClientGameTestContext context, TestSingleplayerContext world, String name, int steps) {
		world.getServer().runCommand("tick freeze");
		context.waitTicks(2);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> newestTracer(mc) != null, 40);
		context.takeScreenshot(name + "_t00");
		for (int step = 1; step <= steps; step++) {
			world.getServer().runCommand("tick step 1");
			context.waitTicks(2);
			context.takeScreenshot(name + "_t0" + step);
		}
		world.getServer().runCommand("tick unfreeze");
		context.waitTicks(2);
	}

	/** A tracer with no shooter flying across the view (east if {@code way} is 1, west if -1), 34 blocks past where it was fired. */
	private static void crossing(ServerLevel level, Vec3 at, int way) {
		AmmoDefinition ammo = TffRegistries.ammo(level.registryAccess(), TRACER).orElseThrow();
		BulletEntity bullet = new BulletEntity(TffEntities.TRACER.get(), level);
		bullet.configure(TRACER, ammo, ProjectileBehavior.BULLET, 1f, at.add(-34 * way, 0, 0));
		bullet.setPos(at);
		bullet.setDeltaMovement(new Vec3(ammo.speed() * way, 0, 0));
		bullet.alignRotationToMovement();
		level.addFreshEntity(bullet);
	}

	/** Opens the inventory with the cursor over the rifle in the first hotbar slot. */
	static void tooltip(ClientGameTestContext context, String name) {
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitFor(mc -> mc.gui.screen() instanceof InventoryScreen, 40);
		double[] cursor = context.computeOnClient(mc -> {
			Window window = mc.getWindow();
			int left = (window.getGuiScaledWidth() - 176) / 2;
			int top = (window.getGuiScaledHeight() - 166) / 2;
			int scale = window.getGuiScale();
			// The first hotbar slot is at (8, 142) in the inventory, 16 pixels square.
			return new double[] {(left + 16) * scale, (top + 150) * scale};
		});
		context.getInput().setCursorPos(cursor[0], cursor[1]);
		context.waitTicks(3);
		context.takeScreenshot(name);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(5);
	}

	/** Teleports the player (feet at {@code feet}) and turns them to look along {@code yRot}, {@code xRot}. */
	static void standAt(ClientGameTestContext context, TestSingleplayerContext world, Vec3 feet, float yRot, float xRot) {
		world.getServer().runCommand(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f %.1f %.1f", feet.x, feet.y, feet.z, yRot, xRot));
		context.waitTicks(3);
		context.getInput().lookAt(yRot, xRot);
		context.waitTicks(3);
	}

	static List<BulletEntity> tracers(Minecraft mc) {
		return mc.level.getEntitiesOfClass(BulletEntity.class, mc.player.getBoundingBox().inflate(256), b -> b.tracer().isPresent());
	}

	static @Nullable BulletEntity newestTracer(Minecraft mc) {
		return tracers(mc).stream().max(Comparator.comparingInt(Entity::getId)).orElse(null);
	}

	static int count(ClientGameTestContext context, Item item) {
		return context.computeOnClient(mc -> mc.player.getInventory().countItem(item));
	}

	static GunState serverState(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> GunItem.state(player(server).getMainHandItem()));
	}

	static void expectRounds(TestSingleplayerContext world, List<Rounds> expected, String when) {
		List<Rounds> loaded = serverState(world).loaded();
		check(loaded.equals(expected), "Expected " + expected + " loaded " + when + ", got " + loaded);
	}

	/** Clicks to work the bolt and waits until it is done. */
	static void workBolt(ClientGameTestContext context) {
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(CYCLE + 6);
		check(!context.computeOnClient(mc -> LocalGun.isSpent()), "The bolt should be worked");
	}

	/** Reloads with the R key until the rifle holds {@code rounds}, and waits for the bolt to close. */
	static void reload(ClientGameTestContext context, int rounds) {
		int loaded = context.computeOnClient(mc -> GunItem.state(mc.player.getMainHandItem()).rounds());
		context.getInput().pressKey(GunInput.reloadKey);
		context.waitTicks(RELOAD_FIRST + (rounds - loaded - 1) * RELOAD_ROUND + RELOAD_END + 10);
		int now = context.computeOnClient(mc -> GunItem.state(mc.player.getMainHandItem()).rounds());
		check(now == rounds, "Expected " + rounds + " rounds after reloading, got " + now);
	}

	static ServerPlayer player(MinecraftServer server) {
		return server.getPlayerList().getPlayers().getFirst();
	}

	static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	private static String readConfig(Path file) {
		try {
			return Files.readString(file, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void writeConfig(Path file, String text) {
		try {
			Files.writeString(file, text, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
