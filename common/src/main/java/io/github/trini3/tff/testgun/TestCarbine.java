package io.github.trini3.tff.testgun;

import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.MagazineItem;
import java.util.function.Supplier;
import net.minecraft.resources.Identifier;

/**
 * The framework's magazine-fed test gun: a short, vanilla-style semi-automatic carbine (namespace
 * {@code carbine}, model and animation written by {@code tools/models/gen_carbine.py} and
 * {@code tools/animations/gen_carbine.py}) fed by 10-round detachable magazines of the Mosin's
 * 7.62x54R ball and tracer rounds. It shows tactical reloads (a round stays chambered: 11 rounds),
 * empty reloads (longer, with the charging handle pulled) and partial magazines coming back. Like
 * {@link TestShotgun}, content branches can delete this class and its {@code carbine} files.
 */
public final class TestCarbine {
	public static final String NAMESPACE = "carbine";

	public static Supplier<GunItem> CARBINE;
	public static Supplier<MagazineItem> MAGAZINE;

	private TestCarbine() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(NAMESPACE, path);
	}

	public static void init() {
		CARBINE = TffApi.registerGun(id("carbine"));
		MAGAZINE = TffApi.registerMagazine(id("carbine_magazine"));
	}
}
