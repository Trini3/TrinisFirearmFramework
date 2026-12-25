package io.github.trini3.tff.data;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.Optional;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ExtraCodecs;

/**
 * One kind of round: an ammo type, and for tracer ammo the colour it burns. Rounds of one ammo
 * type in different colours are different kinds: they load, fire and show apart.
 * <p>
 * In data a round is written as the ammo id ({@code "tff_ammo:762x54r"}), or with a colour as
 * {@code {"ammo": "tff_ammo:762x54r_tracer", "color": "#3AFF4A"}}.
 *
 * @param ammo  the ammo type
 * @param color colour as {@code 0xRRGGBB}, only for tracer ammo; empty means the ammo's own
 *              {@linkplain AmmoDefinition.Tracer#color() colour}
 */
public record Round(ResourceKey<AmmoDefinition> ammo, Optional<Integer> color) {
	private static final Codec<Round> FULL_CODEC = RecordCodecBuilder.create(i -> i.group(
		ResourceKey.codec(TffRegistries.AMMO).fieldOf("ammo").forGetter(Round::ammo),
		ExtraCodecs.STRING_RGB_COLOR.optionalFieldOf("color").forGetter(Round::color)
	).apply(i, Round::new));
	public static final Codec<Round> CODEC = Codec.either(ResourceKey.codec(TffRegistries.AMMO), FULL_CODEC).xmap(
		either -> either.map(Round::new, round -> round),
		round -> round.color.isEmpty() ? Either.left(round.ammo) : Either.right(round));
	public static final StreamCodec<RegistryFriendlyByteBuf, Round> STREAM_CODEC = StreamCodec.composite(
		ResourceKey.streamCodec(TffRegistries.AMMO), Round::ammo,
		ByteBufCodecs.optional(ByteBufCodecs.INT), Round::color,
		Round::new);

	public Round {
		color = color.map(rgb -> rgb & 0xFFFFFF);
	}

	/** A round of {@code ammo} in its own colour. */
	public Round(ResourceKey<AmmoDefinition> ammo) {
		this(ammo, Optional.empty());
	}

	/** The same ammo in {@code color} (empty for the ammo's own colour). */
	public Round withColor(Optional<Integer> color) {
		return new Round(this.ammo, color);
	}
}
