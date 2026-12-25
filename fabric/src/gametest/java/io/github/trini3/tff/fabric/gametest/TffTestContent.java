package io.github.trini3.tff.fabric.gametest;

import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.MagazineItem;
import io.github.trini3.tff.registry.SharedAmmo;
import java.util.function.Supplier;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

/** Test-only guns, defined like a content mod would: one line of Java each plus JSON. */
public final class TffTestContent implements ModInitializer {
	public static Supplier<GunItem> TEST_GUN;
	public static Supplier<GunItem> TEST_TUBE;
	public static Supplier<GunItem> TEST_BOLT;
	public static Supplier<GunItem> TEST_MIXED;
	public static Supplier<GunItem> TEST_MIXED_MAGAZINE;
	public static Supplier<GunItem> TEST_MAG_RIFLE;
	public static Supplier<GunItem> TEST_MAG_OPEN_BOLT;
	/** Big direct-fed guns for the ammo display's two-row (30) and shortened (50) layouts. */
	public static Supplier<GunItem> TEST_BELT;
	public static Supplier<GunItem> TEST_BELT_LONG;
	public static Supplier<MagazineItem> TEST_MAGAZINE;
	public static Supplier<MagazineItem> TEST_DRUM;

	/** The Mosin's rounds are shared ammo, so the framework registers their items, not a pack. */
	static Item mosinRound() {
		return sharedItem("762x54r_round");
	}

	static Item mosinTracerRound() {
		return sharedItem("762x54r_tracer_round");
	}

	static Item sharedItem(String path) {
		return BuiltInRegistries.ITEM.getValueOrThrow(ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(SharedAmmo.NAMESPACE, path)));
	}

	@Override
	public void onInitialize() {
		TEST_GUN = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_gun"));
		TEST_TUBE = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_tube"));
		TEST_BOLT = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_bolt"));
		TEST_MIXED = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_mixed"));
		TEST_MIXED_MAGAZINE = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_mixed_magazine"));
		TEST_MAG_RIFLE = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_mag_rifle"));
		TEST_MAG_OPEN_BOLT = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_mag_open_bolt"));
		TEST_BELT = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_belt"));
		TEST_BELT_LONG = TffApi.registerGun(Identifier.fromNamespaceAndPath("tff_test", "test_belt_long"));
		TEST_MAGAZINE = TffApi.registerMagazine(Identifier.fromNamespaceAndPath("tff_test", "test_magazine"));
		TEST_DRUM = TffApi.registerMagazine(Identifier.fromNamespaceAndPath("tff_test", "test_drum"));
	}
}
