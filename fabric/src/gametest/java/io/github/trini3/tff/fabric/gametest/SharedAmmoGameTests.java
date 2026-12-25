package io.github.trini3.tff.fabric.gametest;

import static io.github.trini3.tff.fabric.gametest.AmmoTypeGameTests.ammoKey;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.MagazineItem;
import io.github.trini3.tff.registry.SharedAmmo;
import io.github.trini3.tff.registry.TffCreativeTab;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/**
 * Ammo shared between gun packs ({@link SharedAmmo}). The test Mosin and carbine stand in for guns
 * of two packs that fire the same round. The gametest mod itself brings the test-only shared round
 * and magazine, and {@code tff_test:test_shared} also takes a round that nobody brings.
 */
public final class SharedAmmoGameTests {
	private static final ResourceKey<AmmoDefinition> MOSIN_BALL = ammoKey(SharedAmmo.NAMESPACE, "762x54r");
	private static final ResourceKey<AmmoDefinition> SHARED = ammoKey(SharedAmmo.NAMESPACE, "test_shared_a");
	private static final ResourceKey<AmmoDefinition> NOT_INSTALLED = ammoKey(SharedAmmo.NAMESPACE, "test_not_installed");

	private static GunDefinition gun(GameTestHelper helper, String namespace, String path) {
		return TffRegistries.gun(helper.getLevel().registryAccess(), ResourceKey.create(TffRegistries.GUN, Identifier.fromNamespaceAndPath(namespace, path)))
			.orElseThrow(() -> helper.assertionException(path + " definition missing"));
	}

	/** Nobody registers the items, and two definitions that name the same one don't clash. */
	@GameTest
	public void theFrameworkRegistersSharedItems(GameTestHelper helper) {
		Item round = TffTestContent.sharedItem("test_shared_round");
		Item magazine = TffTestContent.sharedItem("test_shared_magazine");
		helper.assertTrue(magazine instanceof MagazineItem, "a magazine definition makes a magazine item");
		helper.assertTrue(MagazineItem.definition(new ItemStack(magazine), helper.getLevel().registryAccess()).isPresent(), "with its definition");

		List<Item> tab = TffCreativeTab.items(helper.getLevel().registryAccess()).stream().map(ItemStack::getItem).toList();
		helper.assertValueEqual(tab.stream().filter(item -> item == round).count(), 1L, "times the round is in the creative tab");
		List<Boolean> shared = tab.stream().map(item -> SharedAmmo.isShared(BuiltInRegistries.ITEM.getKey(item))).toList();
		helper.assertValueEqual(shared, shared.stream().sorted().toList(), "shared ammo comes after every pack's own items");
		helper.succeed();
	}

	@GameTest
	public void oneStackFeedsGunsOfTwoPacks(GameTestHelper helper) {
		HolderLookup.Provider registries = helper.getLevel().registryAccess();
		Player player = helper.makeMockServerPlayer(GameType.SURVIVAL);
		ItemStack rounds = new ItemStack(TffTestContent.mosinRound(), 10);
		player.getInventory().setItem(3, rounds);
		for (GunDefinition gun : List.of(gun(helper, "mosin", "mosin_nagant"), gun(helper, "carbine", "carbine"))) {
			GunLogic.AmmoMatch match = GunLogic.findAmmo(player, gun, GunState.EMPTY, registries)
				.orElseThrow(() -> helper.assertionException("the gun finds no ammo"));
			helper.assertValueEqual(match.key(), MOSIN_BALL, "ammo");
			helper.assertTrue(match.source().orElseThrow() == rounds, "from the same stack");
		}
		helper.succeed();
	}

	/** A gun may list rounds that only other packs bring. Without those packs they are left out everywhere. */
	@GameTest
	public void ammoNobodyBringsIsPassedOver(GameTestHelper helper) {
		HolderLookup.Provider registries = helper.getLevel().registryAccess();
		GunDefinition gun = gun(helper, "tff_test", "test_shared");
		helper.assertValueEqual(gun.ammo(), List.of(NOT_INSTALLED, SHARED), "the gun lists both");
		LoadPlan onlyShared = LoadPlan.of(new Round(SHARED));

		// Creative players load the gun's first ammo type for free, so this must not be the missing one.
		Player creative = helper.makeMockServerPlayer(GameType.CREATIVE);
		helper.assertValueEqual(GunLogic.findAmmo(creative, gun, GunState.EMPTY, registries).map(GunLogic.AmmoMatch::key).orElse(null), SHARED, "creative ammo");
		helper.assertValueEqual(GunLogic.planOptions(creative, gun, GunState.EMPTY, registries), List.of(onlyShared), "no ready-made load with the missing round");

		// A plan made while the other pack was still installed.
		GunState old = GunState.EMPTY.withPlan(gun.loads().getFirst().plan()).withCustomPlan(LoadPlan.of(new Round(NOT_INSTALLED)));
		helper.assertValueEqual(GunLogic.planFor(gun, old.plan(), registries), onlyShared, "what is left of an old plan");
		helper.assertValueEqual(GunLogic.planOptions(creative, gun, old, registries), List.of(onlyShared), "no custom plan with the missing round");

		Player survival = helper.makeMockServerPlayer(GameType.SURVIVAL);
		helper.assertTrue(GunLogic.findAmmo(survival, gun, old, registries).isEmpty(), "no rounds, no ammo");
		survival.getInventory().add(new ItemStack(TffTestContent.sharedItem("test_shared_round"), 4));
		helper.assertValueEqual(GunLogic.findAmmo(survival, gun, old, registries).map(GunLogic.AmmoMatch::key).orElse(null), SHARED, "survival ammo");
		helper.succeed();
	}
}
