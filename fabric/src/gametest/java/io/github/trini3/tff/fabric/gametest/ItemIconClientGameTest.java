package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.TracerClientGameTest.check;

import io.github.trini3.tff.registry.TffCreativeTab;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.creativetab.v1.FabricCreativeModeInventoryScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

/**
 * Every item a mod registers has an item model (no purple and black square in the inventory), and
 * the guns, ammo and magazines look right in the survival inventory and the Firearms creative tab.
 * Screenshots: {@code item_icons_survival}, {@code item_icons_creative}.
 */
public final class ItemIconClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		List<String> missing = context.computeOnClient(mc -> {
			List<String> ids = new ArrayList<>();
			for (Item item : BuiltInRegistries.ITEM) {
				Identifier id = BuiltInRegistries.ITEM.getKey(item);
				if (id.getNamespace().equals("minecraft")) {
					continue;
				}
				// Items get the model named after them unless they say otherwise (none here do).
				if (mc.getModelManager().getItemModel(id) instanceof MissingItemModel) {
					ids.add(id.toString());
				}
			}
			return ids;
		});
		check(missing.isEmpty(), "These items have no item model (missing texture icon): " + missing);

		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("time set noon");
			world.getServer().runCommand("difficulty peaceful");
			for (String give : List.of("mosin:mosin_nagant", "carbine:carbine", "shotgun:shotgun", "carbine:carbine_magazine 2",
				"tff_ammo:762x54r_round 20", "tff_ammo:762x54r_tracer_round 8", "shotgun:shell 6", "tff:attachment_bench",
				"tff_test:test_belt", "tff_test:test_gun", "tff_test:test_magazine")) {
				world.getServer().runCommand("give @a " + give);
			}
			context.waitTicks(20);

			context.getInput().pressKey(options -> options.keyInventory);
			context.waitFor(mc -> mc.gui.screen() instanceof InventoryScreen, 40);
			context.waitTicks(5);
			context.takeScreenshot("item_icons_survival");
			context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
			context.waitTicks(5);

			world.getServer().runCommand("gamemode creative @a");
			context.waitTicks(10);
			context.getInput().pressKey(options -> options.keyInventory);
			context.waitFor(mc -> mc.gui.screen() instanceof CreativeModeInventoryScreen, 40);
			context.runOnClient(mc -> ((FabricCreativeModeInventoryScreen) mc.gui.screen()).setSelectedTab(TffCreativeTab.FIREARMS.get()));
			context.waitTicks(5);
			context.takeScreenshot("item_icons_creative");
			context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE);
			context.waitTicks(5);
		}
	}
}
