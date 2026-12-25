package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.check;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.player;
import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.serverState;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import io.github.trini3.tff.client.gun.GunInput;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.GunState.Rounds;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.MagazineItem;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * In-game pass over the magazine-fed test carbine: filling a magazine by holding use (a tracer
 * every 3rd round, from the gun's load plan), an empty reload (longer, charging handle pulled),
 * firing, a tactical reload that keeps the chambered round (11 rounds) and hands back the partial
 * magazine, third person, the magazines' item bars and tooltip, and the empty pose. Screenshots go
 * to {@code fabric/build/run/clientGameTest/screenshots}.
 */
public final class CarbineClientGameTest implements FabricClientGameTest {
	/** Ticks from data/carbine/tff/gun/carbine.json. */
	private static final int RELOAD = 36;
	private static final int RELOAD_EMPTY = 48;
	private static final ResourceKey<AmmoDefinition> BALL = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_ammo", "762x54r"));
	private static final ResourceKey<AmmoDefinition> TRACER = ResourceKey.create(TffRegistries.AMMO, Identifier.fromNamespaceAndPath("tff_ammo", "762x54r_tracer"));
	private static final Round B = new Round(BALL);
	private static final Round T = new Round(TRACER);

	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("time set noon");
			world.getServer().runCommand("weather clear");
			world.getServer().runCommand("difficulty peaceful");
			world.getServer().runCommand("give @a carbine:carbine");
			world.getServer().runCommand("give @a carbine:carbine_magazine 2");
			world.getServer().runCommand("give @a tff_ammo:762x54r_round 40");
			world.getServer().runCommand("give @a tff_ammo:762x54r_tracer_round 10");
			context.waitTicks(20);
			context.getInput().lookAt(0f, 0f);
			context.waitTicks(5);
			context.takeScreenshot("carbine_hip_no_magazine");

			// The carbine's plan: a tracer every third round. Filling a magazine by hand follows it.
			world.getServer().runOnServer(server -> {
				ItemStack gun = player(server).getInventory().getItem(0);
				GunItem.setState(gun, GunItem.state(gun).withPlan(LoadPlan.every(3, T, B)));
			});
			context.getInput().pressKey(options -> options.keyHotbarSlots[1]);
			context.waitTicks(3);
			context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(20);
			context.takeScreenshot("carbine_magazine_filling");
			context.waitTicks(30);
			context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(3);
			List<Round> filled = flatten(world.getServer().computeOnServer(server -> MagazineItem.contents(player(server).getInventory().getItem(1))).loaded());
			// Bottom first. Places count from the top, so a full magazine fires ball, ball, tracer, ball, ball, tracer, ...
			check(filled.equals(List.of(B, T, B, B, T, B, B, T, B, B)), "Magazine filled as " + filled);

			// The second magazine holds 4 ball rounds (a partial magazine).
			world.getServer().runOnServer(server -> MagazineItem.setContents(player(server).getInventory().getItem(2),
				MagazineContents.EMPTY.with(B, 4)));
			context.getInput().pressKey(options -> options.keyHotbarSlots[0]);
			context.waitTicks(5);

			// Empty reload: the fuller magazine goes in and the charging handle is pulled.
			context.getInput().pressKey(GunInput.reloadKey);
			for (int tick : new int[] {6, 12, 22, 28, 36, 40}) {
				context.waitTicks(tick - (tick == 6 ? 0 : previous(tick)));
				context.takeScreenshot("carbine_reload_empty_t" + tick);
			}
			context.waitTicks(RELOAD_EMPTY - 40 + 6);
			GunState state = serverState(world);
			check(state.rounds() == 10 && state.magazine().isPresent(), "After the empty reload: " + state);
			check(!state.reloading(), "Still reloading");
			context.takeScreenshot("carbine_hip_loaded");

			// Fire three: ball, ball, tracer.
			for (int i = 1; i <= 3; i++) {
				context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
				context.waitTicks(1);
				if (i == 3) {
					context.takeScreenshot("carbine_fire_tracer");
				}
				context.waitTicks(7);
			}
			check(serverState(world).rounds() == 7, "Expected 7 rounds after three shots, got " + serverState(world).rounds());

			// R does nothing now: the spare magazine holds 4, fewer than the 6 in the gun.
			context.getInput().pressKey(GunInput.reloadKey);
			context.waitTicks(5);
			check(!serverState(world).reloading(), "Reloaded with a magazine holding fewer rounds");

			// Refill the spare to 10 and reload with a round chambered: 10 + 1, and the 6 come back.
			world.getServer().runOnServer(server -> MagazineItem.setContents(player(server).getInventory().getItem(2),
				MagazineContents.EMPTY.with(B, 10)));
			context.waitTicks(3);
			context.getInput().pressKey(GunInput.reloadKey);
			context.waitTicks(8);
			context.takeScreenshot("carbine_reload_t8");
			context.waitTicks(10);
			context.takeScreenshot("carbine_reload_t18");
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
			context.waitTicks(6);
			context.takeScreenshot("carbine_reload_third_person");
			context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
			context.waitTicks(RELOAD - 24 + 6);
			state = serverState(world);
			check(state.rounds() == 11, "Expected 11 rounds after the tactical reload, got " + state.rounds());
			List<Integer> spares = world.getServer().computeOnServer(server -> magazineRounds(player(server)));
			check(spares.equals(List.of(6)), "Expected the partial magazine back with 6 rounds: " + spares);

			// Aimed, then fire everything to see the empty pose with the handle locked back.
			context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(12);
			context.takeScreenshot("carbine_aim");
			context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
			context.waitTicks(8);
			for (int i = 0; i < 11; i++) {
				context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
				context.waitTicks(6);
			}
			context.waitTicks(10);
			check(serverState(world).rounds() == 0, "Expected an empty carbine");
			context.takeScreenshot("carbine_empty");

			inventory(context);
		}
	}

	private static int previous(int tick) {
		return switch (tick) {
			case 12 -> 6;
			case 22 -> 12;
			case 28 -> 22;
			case 36 -> 28;
			default -> 36;
		};
	}

	private static List<Integer> magazineRounds(ServerPlayer player) {
		Inventory inventory = player.getInventory();
		List<Integer> rounds = new ArrayList<>();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			if (inventory.getItem(slot).getItem() instanceof MagazineItem) {
				rounds.add(MagazineItem.contents(inventory.getItem(slot)).rounds());
			}
		}
		return rounds;
	}

	private static List<Round> flatten(List<Rounds> loaded) {
		List<Round> list = new ArrayList<>();
		for (Rounds run : loaded) {
			for (int i = 0; i < run.count(); i++) {
				list.add(run.round());
			}
		}
		return list;
	}

	/** Opens the inventory with the cursor over the first magazine (hotbar slot 2): bars and tooltip. */
	private static void inventory(ClientGameTestContext context) {
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitFor(mc -> mc.gui.screen() instanceof InventoryScreen, 40);
		double[] cursor = context.computeOnClient(mc -> {
			Window window = mc.getWindow();
			int left = (window.getGuiScaledWidth() - 176) / 2;
			int top = (window.getGuiScaledHeight() - 166) / 2;
			int scale = window.getGuiScale();
			return new double[] {(left + 34) * scale, (top + 150) * scale};
		});
		context.getInput().setCursorPos(cursor[0], cursor[1]);
		context.waitTicks(3);
		context.takeScreenshot("carbine_magazine_tooltip");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(5);
	}
}
