package io.github.trini3.tff.fabric.gametest;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.trini3.tff.client.gun.GunInput;
import io.github.trini3.tff.client.gun.LocalGun;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.testgun.TestMosin;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * In-game pass over the test Mosin-Nagant: the round-by-round reload (bolt open, five rounds,
 * bolt closed), a shot, working the bolt with a second click (from the hip and aimed), one-shot
 * kills (a zombie in the body, a vindicator and an evoker in the head), a body shot that only
 * wounds a vindicator, closing the bolt early with a click, the empty click, third person, the
 * inventory icon, the rifle on the ground and left-handed, with screenshots of each. Subtitles are
 * on, so on a machine with a sound device the pictures also show which sounds played. Run on demand
 * with {@code ./gradlew :fabric:runClientGameTest} (needs a display; see docs/KNOWN_ISSUES.md).
 *
 * <p>A screenshot takes about a tick of its own, so the series name each picture by the ticks
 * really gone by since the action started, read from the level's clock.
 */
public final class MosinClientGameTest implements FabricClientGameTest {
	/** Ticks from data/mosin/tff/gun/mosin_nagant.json. */
	private static final int RELOAD_FIRST = 24;
	private static final int RELOAD_ROUND = 12;
	private static final int RELOAD_END = 12;
	private static final int CYCLE = 16;
	private static final int CAPACITY = 5;
	/** A full reload of an empty rifle: open and load one, four more rounds, close. */
	private static final int FULL_RELOAD = RELOAD_FIRST + (CAPACITY - 1) * RELOAD_ROUND + RELOAD_END;
	/** Long enough for vanilla's re-equip dip after the held stack changes. */
	private static final int EQUIP_TICKS = 15;
	private static final int ROUNDS_GIVEN = 20;

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("time set noon");
			world.getServer().runCommand("weather clear");
			world.getServer().runCommand("difficulty normal");
			world.getServer().runCommand("give @a mosin:mosin_nagant");
			world.getServer().runCommand("give @a mosin:762x54r_round " + ROUNDS_GIVEN);
			context.runOnClient(mc -> mc.options.showSubtitles().set(true));
			context.waitTicks(20);
			context.getInput().lookAt(0f, 0f);
			context.waitTicks(5);
			context.takeScreenshot("mosin_hip_empty");

			// The full reload: bolt open and the first round, the second round, then (skipping the
			// other rounds) closing the bolt.
			long start = gameTime(context);
			context.getInput().pressKey(GunInput.reloadKey);
			while (since(context, start) < RELOAD_FIRST + RELOAD_ROUND) {
				context.waitTicks(2);
				context.takeScreenshot("mosin_reload_t" + pad(since(context, start)));
			}
			context.waitFor(mc -> GunItem.state(mc.player.getMainHandItem()).inEndStep(), FULL_RELOAD);
			check(since(context, start) >= FULL_RELOAD - RELOAD_END - 2, "The bolt closed early, after " + since(context, start) + " ticks");
			while (context.computeOnClient(mc -> LocalGun.isReloading())) {
				context.takeScreenshot("mosin_reload_t" + pad(since(context, start)));
				context.waitTicks(1);
			}
			context.waitTicks(10);
			expectRounds(context, CAPACITY, "after a full reload");
			int left = context.computeOnClient(mc -> mc.player.getInventory().countItem(TestMosin.ROUND.get()));
			check(left == ROUNDS_GIVEN - CAPACITY, "Expected " + (ROUNDS_GIVEN - CAPACITY) + " rounds left in the inventory, got " + left);
			context.takeScreenshot("mosin_hip_loaded");

			// A body shot from the hip kills a zombie at 5 blocks (the hip spread stays inside it there).
			float zombie = shoot(context, world, "zombie", 5, 1.0, false, "mosin_zombie_body");
			check(zombie <= 0f, "A body shot did not kill the zombie, health left " + zombie);
			check(context.computeOnClient(mc -> LocalGun.isSpent()), "The case should stay in after a shot");
			check(world.getServer().computeOnServer(server -> GunItem.state(player(server).getMainHandItem()).spent()), "The server should keep the case in too");
			expectRounds(context, CAPACITY - 1, "after the first shot");

			// The next click works the bolt instead of firing.
			cycleSeries(context, "mosin_cycle_t");
			context.waitTicks(6);
			check(!context.computeOnClient(mc -> LocalGun.isSpent() || LocalGun.isCycling()), "The bolt should be worked by now");
			check(!world.getServer().computeOnServer(server -> GunItem.state(player(server).getMainHandItem()).spent()), "The server still has the case in");
			expectRounds(context, CAPACITY - 1, "after working the bolt (no shot)");

			// Aim, fire aimed, and work the bolt while aiming.
			context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(2);
			context.takeScreenshot("mosin_aim_t02");
			context.waitTicks(10);
			check(context.computeOnClient(mc -> LocalGun.isAiming(mc.player)), "Right click did not aim the rifle");
			context.takeScreenshot("mosin_aim_t12");
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.takeScreenshot("mosin_aim_fire_t00");
			context.waitTicks(3);
			context.takeScreenshot("mosin_aim_fire_t03");
			context.waitTicks(10);
			expectRounds(context, CAPACITY - 2, "after the aimed shot");
			cycleSeries(context, "mosin_cycle_aim_t");
			context.waitTicks(6);
			context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(10);
			check(!context.computeOnClient(mc -> LocalGun.isSpent()), "The bolt should be worked after the aimed cycle");

			// Headshots kill a vindicator and an evoker; a body shot leaves a vindicator on 2 health.
			float vindicatorHead = shoot(context, world, "vindicator", 8, 1.75, true, "mosin_vindicator_head");
			check(vindicatorHead <= 0f, "A headshot did not kill the vindicator, health left " + vindicatorHead);
			workBolt(context);
			float evokerHead = shoot(context, world, "evoker", 8, 1.75, true, "mosin_evoker_head");
			check(evokerHead <= 0f, "A headshot did not kill the evoker, health left " + evokerHead);
			workBolt(context);
			float vindicatorBody = shoot(context, world, "vindicator", 8, 1.0, true, "mosin_vindicator_body");
			check(Math.abs(vindicatorBody - 2f) < 0.01f, "A body shot should leave the vindicator on 2 health, it has " + vindicatorBody);
			world.getServer().runCommand("kill @e[type=vindicator]");
			expectRounds(context, 0, "after five shots");

			// Out of rounds: working the bolt brings nothing up, and the next click is the empty click.
			workBolt(context);
			context.takeScreenshot("mosin_empty_worked");
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitTicks(2);
			context.takeScreenshot("mosin_dry_fire_t02");
			context.waitTicks(10);

			// A click while loading closes the bolt on the rounds loaded so far.
			context.getInput().pressKey(GunInput.reloadKey);
			context.waitTicks(RELOAD_FIRST + 3);
			expectRounds(context, 1, "after the first round of a reload");
			start = gameTime(context);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			while (since(context, start) < RELOAD_END) {
				context.waitTicks(2);
				context.takeScreenshot("mosin_close_early_t" + pad(since(context, start)));
			}
			context.waitTicks(10);
			check(!context.computeOnClient(mc -> LocalGun.isReloading()), "The click should have closed the bolt");
			expectRounds(context, 1, "after closing the bolt early");
			reload(context, CAPACITY);

			// Third person: standing, working the bolt and reloading.
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
			context.waitTicks(3);
			context.takeScreenshot("mosin_third_person_back");
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
			context.waitTicks(3);
			context.takeScreenshot("mosin_third_person_front");
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitTicks(10);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitTicks(6);
			context.takeScreenshot("mosin_third_person_cycle");
			context.waitTicks(CYCLE);
			context.getInput().pressKey(GunInput.reloadKey);
			context.waitTicks(12);
			context.takeScreenshot("mosin_third_person_reload");
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
			context.waitTicks(RELOAD_FIRST + RELOAD_END + 10);
			expectRounds(context, CAPACITY, "after the third person reload");

			// The inventory icon, and the rifle lying on the ground.
			context.getInput().pressKey(options -> options.keyInventory);
			context.waitTicks(5);
			context.takeScreenshot("mosin_inventory");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitTicks(5);
			BlockPos drop = world.getServer().computeOnServer(server -> player(server).blockPosition().south(2));
			world.getServer().runCommand("summon item " + drop.getX() + ".5 " + drop.getY() + " " + drop.getZ() + ".5 {Item:{id:\"mosin:mosin_nagant\",count:1},PickupDelay:32767,Age:-32768}");
			context.getInput().lookAt(0f, 50f);
			context.waitTicks(10);
			context.takeScreenshot("mosin_ground");
			world.getServer().runCommand("kill @e[type=item]");
			context.getInput().lookAt(0f, 0f);

			// Left-handed: everything mirrors.
			setMainHand(context, HumanoidArm.LEFT);
			context.waitTicks(EQUIP_TICKS);
			context.takeScreenshot("mosin_left_hip");
			context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(12);
			context.takeScreenshot("mosin_left_aim");
			context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(10);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitTicks(10);
			start = gameTime(context);
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			while (since(context, start) < CYCLE) {
				context.waitTicks(3);
				context.takeScreenshot("mosin_left_cycle_t" + pad(since(context, start)));
			}
			context.waitTicks(6);
			context.getInput().pressKey(GunInput.reloadKey);
			context.waitTicks(12);
			context.takeScreenshot("mosin_left_reload_t12");
			context.waitTicks(RELOAD_FIRST + RELOAD_END + 10);
			setMainHand(context, HumanoidArm.RIGHT);

			// Sprinting lowers the rifle.
			context.getInput().holdKey(options -> options.keyUp);
			context.getInput().holdKey(options -> options.keySprint);
			context.waitTicks(12);
			context.takeScreenshot("mosin_sprint");
			context.getInput().releaseKey(options -> options.keySprint);
			context.getInput().releaseKey(options -> options.keyUp);
			context.waitTicks(10);
		}
	}

	private static String pad(long ticks) {
		return ticks < 10 ? "0" + ticks : Long.toString(ticks);
	}

	private static long gameTime(ClientGameTestContext context) {
		return context.computeOnClient(mc -> mc.level.getGameTime());
	}

	/** Ticks gone by since game time {@code start}. */
	private static long since(ClientGameTestContext context, long start) {
		return gameTime(context) - start;
	}

	/** Clicks to work the bolt, with a picture about every other tick until it is done. */
	private static void cycleSeries(ClientGameTestContext context, String name) {
		long start = gameTime(context);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		while (since(context, start) < CYCLE) {
			context.waitTicks(1);
			context.takeScreenshot(name + pad(since(context, start)));
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}

	private static ServerPlayer player(MinecraftServer server) {
		return server.getPlayerList().getPlayers().getFirst();
	}

	private static void expectRounds(ClientGameTestContext context, int expected, String when) {
		int rounds = context.computeOnClient(mc -> GunItem.state(mc.player.getMainHandItem()).rounds());
		check(rounds == expected, "Expected " + expected + " rounds " + when + ", got " + rounds);
	}

	/** Clicks to work the bolt and waits until it is done. */
	private static void workBolt(ClientGameTestContext context) {
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(CYCLE + 6);
		check(!context.computeOnClient(mc -> LocalGun.isSpent()), "The bolt should be worked");
	}

	/** Reloads with the R key until the rifle holds {@code rounds}, and waits for the bolt to close. */
	private static void reload(ClientGameTestContext context, int rounds) {
		int loaded = context.computeOnClient(mc -> GunItem.state(mc.player.getMainHandItem()).rounds());
		context.getInput().pressKey(GunInput.reloadKey);
		context.waitTicks(RELOAD_FIRST + (rounds - loaded - 1) * RELOAD_ROUND + RELOAD_END + 10);
		expectRounds(context, rounds, "after reloading");
	}

	/**
	 * Stands a mob {@code blocks} south, facing the player, under a stone block (no sunburn), aims at
	 * {@code height} blocks above its feet (through the sights if {@code aimed}) and fires once.
	 * Returns the health it has left, 0 if it died.
	 */
	private static float shoot(ClientGameTestContext context, TestSingleplayerContext world, String type, int blocks, double height, boolean aimed, String name) {
		BlockPos at = world.getServer().computeOnServer(server -> player(server).blockPosition().south(blocks));
		world.getServer().runCommand("setblock " + at.getX() + " " + (at.getY() + 3) + " " + at.getZ() + " stone");
		world.getServer().runCommand("summon " + type + " " + at.getX() + ".5 " + at.getY() + " " + at.getZ() + ".5 {NoAI:1b,PersistenceRequired:1b,Rotation:[180f,0f]}");
		context.waitTicks(10);
		float[] rot = world.getServer().computeOnServer(server -> {
			Mob mob = mobNear(server, at);
			if (mob == null) {
				return null;
			}
			mob.clearFire();
			mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 600, 0, false, false));
			mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
			Vec3 d = mob.position().add(0, height, 0).subtract(player(server).getEyePosition());
			return new float[] {(float) Math.toDegrees(Math.atan2(-d.x, d.z)), (float) -Math.toDegrees(Math.atan2(d.y, d.horizontalDistance()))};
		});
		check(rot != null, "No " + type + " at " + blocks + " blocks");
		context.getInput().lookAt(rot[0], rot[1]);
		if (aimed) {
			context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(15);
		} else {
			context.waitTicks(5);
		}
		context.takeScreenshot(name + "_aim");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.takeScreenshot(name + "_t00");
		context.waitTicks(2);
		context.takeScreenshot(name + "_t02");
		context.waitTicks(3);
		context.takeScreenshot(name + "_t05");
		context.waitTicks(10);
		if (aimed) {
			context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(5);
		}
		float health = world.getServer().computeOnServer(server -> {
			Mob mob = mobNear(server, at);
			return mob == null || !mob.isAlive() ? 0f : mob.getHealth();
		});
		world.getServer().runCommand("setblock " + at.getX() + " " + (at.getY() + 3) + " " + at.getZ() + " air");
		return health;
	}

	private static @Nullable Mob mobNear(MinecraftServer server, BlockPos at) {
		return server.overworld().getEntitiesOfClass(Mob.class, new AABB(at).inflate(3), LivingEntity::isAlive).stream().findFirst().orElse(null);
	}

	/** Changes the main hand option and lets the server sync it back to the player. */
	private static void setMainHand(ClientGameTestContext context, HumanoidArm arm) {
		context.runOnClient(mc -> {
			mc.options.mainHand().set(arm);
			mc.options.broadcastOptions();
		});
		context.waitFor(mc -> mc.player.getMainArm() == arm, 40);
		context.waitTicks(3);
	}
}
