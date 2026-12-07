package io.github.trini3.tff.testgun;

import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.gun.GunItem;
import java.util.function.Supplier;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;

/**
 * The framework's manual-action test gun: a Mosin-Nagant bolt-action rifle (namespace
 * {@code mosin}, model and texture from Trini3's Simpleguns Mosin resource pack) firing 7.62x54R
 * rounds: plain ball rounds or green-tipped tracers, which can be loaded together. After every
 * shot the next click works the bolt, and it reloads round by round, opening the bolt first and
 * closing it at the end. Like {@link TestShotgun}, content branches can delete this class and its
 * {@code mosin} files.
 */
public final class TestMosin {
	public static final String NAMESPACE = "mosin";

	public static Supplier<GunItem> MOSIN_NAGANT;
	public static Supplier<Item> ROUND;
	public static Supplier<Item> TRACER_ROUND;

	private TestMosin() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(NAMESPACE, path);
	}

	public static void init() {
		MOSIN_NAGANT = TffApi.registerGun(id("mosin_nagant"));
		ROUND = TffApi.registerItem(id("762x54r_round"), p -> p);
		TRACER_ROUND = TffApi.registerItem(id("762x54r_tracer_round"), p -> p);
	}
}
