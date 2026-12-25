package io.github.trini3.tff.registry;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.trini3.tff.Tff;
import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.platform.TffPlatform;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.minecraft.resources.Identifier;

/**
 * Ammo that several gun packs share. Packs put a round they don't want to keep to themselves in the
 * {@code tff_ammo} namespace instead of their own, and every pack whose guns fire it brings a copy
 * (see {@code docs/SHARED_AMMO.md}). No pack owns the round's item, so none registers it: the
 * framework does, once, for every item that a {@code data/tff_ammo/tff/ammo/*.json} or
 * {@code data/tff_ammo/tff/magazine/*.json} in any installed mod names as its {@code item}.
 */
public final class SharedAmmo {
	public static final String NAMESPACE = "tff_ammo";

	private SharedAmmo() {}

	public static void init() {
		registerItems("ammo", id -> TffApi.registerItem(id, UnaryOperator.identity()));
		registerItems("magazine", TffApi::registerMagazine);
	}

	private static void registerItems(String registry, Consumer<Identifier> register) {
		// Sorted, so every game with the same rounds lists them in the same order.
		Set<Identifier> items = new TreeSet<>();
		for (TffPlatform.ModFile file : TffPlatform.INSTANCE.modFiles("data/" + NAMESPACE + "/tff/" + registry)) {
			if (file.path().endsWith(".json")) {
				itemOf(file).ifPresent(items::add);
			}
		}
		items.forEach(register);
	}

	/** The shared item a definition names, if it names one (it may also use an item of another mod or of vanilla). */
	private static Optional<Identifier> itemOf(TffPlatform.ModFile file) {
		try {
			JsonElement item = JsonParser.parseString(file.text()).getAsJsonObject().get("item");
			return Optional.ofNullable(item == null ? null : Identifier.tryParse(item.getAsString())).filter(SharedAmmo::isShared);
		} catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
			// The game reports the broken file again, with the reason, when it loads a world.
			Tff.LOGGER.error("Can't read shared ammo {} of mod {}", file.path(), file.modId(), e);
			return Optional.empty();
		}
	}

	public static boolean isShared(Identifier id) {
		return id.getNamespace().equals(NAMESPACE);
	}
}
