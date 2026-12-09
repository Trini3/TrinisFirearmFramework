package io.github.trini3.tff.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.trini3.tff.Tff;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec2;

/**
 * One ammo type, loaded from {@code data/<namespace>/tff/ammo/<name>.json}. Ammo decides how its
 * projectiles fly and hit; guns only scale them.
 *
 * @param item         the inventory item used up when reloading
 * @param behavior     id of a registered {@link io.github.trini3.tff.api.ProjectileBehavior}
 * @param pellets      projectiles per shot (buckshot has several); defaults to the pattern's size
 * @param pattern      fixed spot for each pellet, in degrees off the aim (see {@link PelletPattern}).
 *                     Empty means each pellet picks its own random spot inside the gun's spread;
 *                     with a pattern, the gun's spread moves the whole pattern instead
 * @param damage       damage per projectile at close range
 * @param minDamage    damage per projectile at or beyond {@code falloffEnd}
 * @param falloffStart distance in blocks where damage starts to drop
 * @param falloffEnd   distance in blocks where damage reaches {@code minDamage}
 * @param speed        starting speed in blocks per tick
 * @param gravity      downward acceleration in blocks per tick squared
 * @param drag         speed multiplier applied every tick (1 = none)
 * @param lifetime     ticks before the projectile disappears
 * @param pierce       extra entities the projectile can pass through
 * @param tracer       makes the rounds tracers: they glow in flight (see {@link Tracer})
 */
public record AmmoDefinition(
	Holder<Item> item,
	Identifier behavior,
	int pellets,
	List<Vec2> pattern,
	float damage,
	float minDamage,
	float falloffStart,
	float falloffEnd,
	float speed,
	float gravity,
	float drag,
	int lifetime,
	int pierce,
	Optional<Tracer> tracer
) {
	public static final Identifier DEFAULT_BEHAVIOR = Tff.id("bullet");
	public static final int MAX_PELLETS = 64;

	public static final Codec<AmmoDefinition> CODEC = RecordCodecBuilder.<AmmoDefinition>create(i -> i.group(
		Item.CODEC.fieldOf("item").forGetter(AmmoDefinition::item),
		Identifier.CODEC.optionalFieldOf("behavior", DEFAULT_BEHAVIOR).forGetter(AmmoDefinition::behavior),
		ExtraCodecs.intRange(1, MAX_PELLETS).optionalFieldOf("pellets").forGetter(a -> Optional.of(a.pellets())),
		PelletPattern.CODEC.optionalFieldOf("pattern", List.of()).forGetter(AmmoDefinition::pattern),
		ExtraCodecs.POSITIVE_FLOAT.fieldOf("damage").forGetter(AmmoDefinition::damage),
		ExtraCodecs.NON_NEGATIVE_FLOAT.optionalFieldOf("min_damage").forGetter(a -> Optional.of(a.minDamage())),
		ExtraCodecs.NON_NEGATIVE_FLOAT.optionalFieldOf("falloff_start", 16f).forGetter(AmmoDefinition::falloffStart),
		ExtraCodecs.NON_NEGATIVE_FLOAT.optionalFieldOf("falloff_end", 48f).forGetter(AmmoDefinition::falloffEnd),
		ExtraCodecs.POSITIVE_FLOAT.optionalFieldOf("speed", 6f).forGetter(AmmoDefinition::speed),
		Codec.FLOAT.optionalFieldOf("gravity", 0.01f).forGetter(AmmoDefinition::gravity),
		Codec.floatRange(0f, 1f).optionalFieldOf("drag", 0.99f).forGetter(AmmoDefinition::drag),
		ExtraCodecs.POSITIVE_INT.optionalFieldOf("lifetime", 60).forGetter(AmmoDefinition::lifetime),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("pierce", 0).forGetter(AmmoDefinition::pierce),
		Tracer.CODEC.optionalFieldOf("tracer").forGetter(AmmoDefinition::tracer)
	).apply(i, (item, behavior, pellets, pattern, damage, minDamage, start, end, speed, gravity, drag, lifetime, pierce, tracer) ->
		new AmmoDefinition(item, behavior, pellets.orElse(pattern.isEmpty() ? 1 : pattern.size()), pattern, damage, minDamage.orElse(damage),
			start, Math.max(start, end), speed, gravity, drag, lifetime, pierce, tracer))
	).validate(AmmoDefinition::validate);

	private static DataResult<AmmoDefinition> validate(AmmoDefinition ammo) {
		int points = ammo.pattern().size();
		if (points > MAX_PELLETS) {
			return DataResult.error(() -> "pattern has " + points + " points, at most " + MAX_PELLETS + " allowed");
		}
		if (points > 0 && points != ammo.pellets()) {
			return DataResult.error(() -> "pellets is " + ammo.pellets() + " but the pattern has " + points + " points; leave pellets out to use the pattern's count");
		}
		return DataResult.success(ammo);
	}

	public boolean matches(ItemStack stack) {
		return stack.is(this.item);
	}

	/**
	 * A tracer round: a compound in the bullet's base burns brightly in flight, so the path shows as
	 * a glowing streak. Drawn with a vanilla render type that shader packs treat as glowing, and
	 * with LambDynamicLights installed it also lights up what it passes (unless the client turns
	 * {@code tracer_lights} off in {@code config/tff.json}).
	 *
	 * Rounds of tracer ammo can burn in other colours than the ammo's own: a round's colour comes
	 * from the {@code minecraft:dyed_color} component of its item (see {@link Round}).
	 *
	 * @param color     colour of the glow (ARGB, opaque) for rounds that have no colour of their own;
	 *                  the core burns closer to white
	 * @param length    longest streak in blocks (shorter right after leaving the muzzle)
	 * @param size      scales the streak's width and the glow at its head
	 * @param light     light level (0 to 15) the tracer casts on its surroundings, 0 for none
	 * @param burnTicks ticks the tracer burns before it goes out, 0 to burn for the whole flight
	 * @param colors    other colours ({@code 0xRRGGBB}) to offer for this ammo: in the creative tab,
	 *                  and for players who have none of the ammo to pick from
	 */
	public record Tracer(int color, float length, float size, int light, int burnTicks, List<Integer> colors) {
		/** Red-orange, like most real tracers (strontium salts burning). */
		public static final int DEFAULT_COLOR = 0xFFFF4A1C;
		public static final int MAX_COLORS = 32;
		public static final Tracer DEFAULT = new Tracer(DEFAULT_COLOR, 10f, 1f, 9, 0, List.of());

		public static final Codec<Tracer> CODEC = RecordCodecBuilder.create(i -> i.group(
			ExtraCodecs.STRING_RGB_COLOR.optionalFieldOf("color", DEFAULT.color()).forGetter(Tracer::color),
			Codec.floatRange(0.5f, 64f).optionalFieldOf("length", DEFAULT.length()).forGetter(Tracer::length),
			Codec.floatRange(0.1f, 8f).optionalFieldOf("size", DEFAULT.size()).forGetter(Tracer::size),
			Codec.intRange(0, 15).optionalFieldOf("light", DEFAULT.light()).forGetter(Tracer::light),
			ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("burn_ticks", DEFAULT.burnTicks()).forGetter(Tracer::burnTicks),
			ExtraCodecs.STRING_RGB_COLOR.listOf(0, MAX_COLORS).optionalFieldOf("colors", List.of()).forGetter(Tracer::colors)
		).apply(i, Tracer::new));

		public Tracer {
			color = 0xFF000000 | color;
			colors = colors.stream().map(rgb -> rgb & 0xFFFFFF).distinct().toList();
		}

		/** Whether the tracer still burns {@code age} ticks after it was fired. */
		public boolean burning(float age) {
			return this.burnTicks <= 0 || age < this.burnTicks;
		}

		/** The ammo's own colour as {@code 0xRRGGBB}. */
		public int rgb() {
			return this.color & 0xFFFFFF;
		}

		/** This tracer burning in {@code rgb} ({@code 0xRRGGBB}) instead. */
		public Tracer withColor(int rgb) {
			return new Tracer(0xFF000000 | rgb, this.length, this.size, this.light, this.burnTicks, this.colors);
		}
	}
}
