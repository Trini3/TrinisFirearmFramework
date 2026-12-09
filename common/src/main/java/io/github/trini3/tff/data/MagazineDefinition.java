package io.github.trini3.tff.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * A detachable magazine, loaded from {@code data/<namespace>/tff/magazine/<name>.json}. Guns whose
 * {@linkplain GunDefinition.Feed feed} is {@code magazine} reload by swapping one of these in. The
 * magazine item keeps its rounds in the {@code tff:magazine_contents} component, with the same
 * per-round data (ammo type and tracer colour) as a gun, so a magazine loaded with a pattern of
 * tracers fires that pattern.
 *
 * @param item       the magazine item
 * @param capacity   rounds it holds
 * @param ammo       ammo types it takes; a gun only fires those of them it also takes
 * @param fillTicks  ticks per round when the player fills it by holding use
 * @param fillSound  played for every round pushed in by hand
 * @param swapSound  played for the player when a gun reload takes this magazine (optional, most
 *                   guns time their own reload sounds instead)
 */
public record MagazineDefinition(
	Holder<Item> item,
	int capacity,
	List<ResourceKey<AmmoDefinition>> ammo,
	int fillTicks,
	Optional<Holder<SoundEvent>> fillSound,
	Optional<Holder<SoundEvent>> swapSound
) {
	public static final Codec<MagazineDefinition> CODEC = RecordCodecBuilder.create(i -> i.group(
		Item.CODEC.fieldOf("item").forGetter(MagazineDefinition::item),
		ExtraCodecs.intRange(1, 1024).fieldOf("capacity").forGetter(MagazineDefinition::capacity),
		ExtraCodecs.nonEmptyList(ResourceKey.codec(TffRegistries.AMMO).listOf()).fieldOf("ammo").forGetter(MagazineDefinition::ammo),
		ExtraCodecs.intRange(1, 200).optionalFieldOf("fill_ticks", 4).forGetter(MagazineDefinition::fillTicks),
		SoundEvent.CODEC.optionalFieldOf("fill_sound").forGetter(MagazineDefinition::fillSound),
		SoundEvent.CODEC.optionalFieldOf("swap_sound").forGetter(MagazineDefinition::swapSound)
	).apply(i, MagazineDefinition::new));

	public boolean matches(ItemStack stack) {
		return stack.is(this.item);
	}

	/** Whether this magazine takes rounds of {@code ammo}. */
	public boolean takes(ResourceKey<AmmoDefinition> ammo) {
		return this.ammo.contains(ammo);
	}
}
