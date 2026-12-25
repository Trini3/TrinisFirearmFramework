package io.github.trini3.tff.testgun;

import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.gun.GunItem;
import java.util.function.Supplier;
import net.minecraft.resources.Identifier;

/**
 * The framework's manual-action test gun: a Mosin-Nagant bolt-action rifle (namespace
 * {@code mosin}, model and texture from Trini3's Simpleguns Mosin resource pack) firing 7.62x54R
 * rounds: plain ball rounds or tracers, which can be loaded together. The rounds are
 * {@linkplain io.github.trini3.tff.registry.SharedAmmo shared ammo} (the {@code ammo} folder), so
 * nothing registers them here. After every shot the next click works the bolt, and it reloads round
 * by round, opening the bolt first and closing it at the end. Like {@link TestShotgun}, content
 * branches can delete this class and its {@code mosin} files.
 */
public final class TestMosin {
	public static final String NAMESPACE = "mosin";

	public static Supplier<GunItem> MOSIN_NAGANT;

	private TestMosin() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(NAMESPACE, path);
	}

	public static void init() {
		MOSIN_NAGANT = TffApi.registerGun(id("mosin_nagant"));
	}
}
