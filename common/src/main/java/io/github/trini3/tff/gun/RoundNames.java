package io.github.trini3.tff.gun;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import org.jspecify.annotations.Nullable;

/** Names shown for kinds of round, tracer colours and load plans. */
public final class RoundNames {
	private RoundNames() {}

	/** The name shown for an ammo type: its item's name. */
	public static Component ammoName(HolderLookup.Provider registries, ResourceKey<AmmoDefinition> key) {
		return TffRegistries.ammo(registries, key).map(GunItem::ammoName).orElseGet(() -> Component.literal(key.identifier().toString()));
	}

	/** The ammo's name, followed by its colour when the round has one, such as "7.62x54R Tracer Round (green)". */
	public static Component roundName(HolderLookup.Provider registries, Round round) {
		Component ammo = ammoName(registries, round.ammo());
		return round.color().<Component>map(rgb -> Component.translatable("round.tff.colored", ammo, colorName(rgb))).orElse(ammo);
	}

	/** A colour's name (red, orange, yellow, green, cyan, blue, purple, pink or white), drawn in that colour. */
	public static Component colorName(int rgb) {
		return Component.translatable("color.tff." + colorWord(rgb)).withColor(rgb & 0xFFFFFF);
	}

	/** The word for a colour, by its hue: {@code red}, {@code orange}, ... or {@code white} for pale colours. */
	public static String colorWord(int rgb) {
		float r = (rgb >> 16 & 0xFF) / 255f;
		float g = (rgb >> 8 & 0xFF) / 255f;
		float b = (rgb & 0xFF) / 255f;
		float max = Math.max(r, Math.max(g, b));
		float min = Math.min(r, Math.min(g, b));
		float chroma = max - min;
		if (max <= 0f || chroma / max < 0.25f) {
			return "white";
		}
		float hue;
		if (max == r) {
			hue = 60f * ((g - b) / chroma);
		} else if (max == g) {
			hue = 60f * ((b - r) / chroma) + 120f;
		} else {
			hue = 60f * ((r - g) / chroma) + 240f;
		}
		hue = (hue + 360f) % 360f;
		if (hue < 15f || hue >= 345f) {
			return "red";
		} else if (hue < 40f) {
			return "orange";
		} else if (hue < 70f) {
			return "yellow";
		} else if (hue < 160f) {
			return "green";
		} else if (hue < 200f) {
			return "cyan";
		} else if (hue < 255f) {
			return "blue";
		} else if (hue < 290f) {
			return "purple";
		}
		return "pink";
	}

	/**
	 * The name shown for a load plan: the name of the gun's ready-made load it matches, if that has
	 * one; else the round's name for a plan of one kind, "1 in N: tracer, rest fill" for a round
	 * every N rounds, or "Custom load (N rounds)".
	 *
	 * @param gun the gun the plan is for, to find the names of its ready-made loads (null for none)
	 */
	public static Component planName(HolderLookup.Provider registries, @Nullable GunDefinition gun, LoadPlan plan) {
		if (gun != null) {
			for (LoadPlan.Preset load : gun.loads()) {
				if (load.plan().equals(plan) && load.name().isPresent()) {
					return load.name().get();
				}
			}
		}
		if (plan.isDefault()) {
			return Component.translatable("plan.tff.default");
		}
		if (plan.size() == 1) {
			return roundName(registries, plan.rounds().getFirst());
		}
		Optional<LoadPlan.Every> every = plan.asEvery();
		if (every.isPresent()) {
			return Component.translatable("plan.tff.every", every.get().every(), roundName(registries, every.get().tracer()),
				roundName(registries, every.get().fill()));
		}
		return Component.translatable("plan.tff.custom", plan.size());
	}
}
