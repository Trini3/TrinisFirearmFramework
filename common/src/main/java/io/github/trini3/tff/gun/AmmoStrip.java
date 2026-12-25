package io.github.trini3.tff.gun;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.MagazineDefinition;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.registry.TffComponents;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What the ammo display next to the hotbar (and the load plan screen) shows of a gun or a
 * magazine: a place for every round it holds, the first to fire on the left. Places keep their
 * spot as rounds are fired, like the inside of a magazine: the top of the gun is on the left, so
 * fired rounds leave empty places on the left and the next round is the leftmost one left. An
 * empty place can show the round the next reload puts there ({@link Place#planned()}). A gun fed
 * by detachable magazines shows its chamber apart, left of the magazine.
 *
 * <p>Built from game state alone, so server game tests can check it; the client draws it.
 *
 * @param chamber  the chamber of a gun fed by magazines that has one, empty for other guns
 * @param places   the places in the gun or magazine, the first to fire on the left
 * @param ammo     the ammo type an empty place is drawn for when it shows no planned round
 * @param reserve  what the player carries to reload with, if anything
 */
public record AmmoStrip(Optional<Place> chamber, List<Place> places, Optional<ResourceKey<AmmoDefinition>> ammo, Optional<Reserve> reserve) {
	/**
	 * One place for a round.
	 *
	 * @param round   the round in it
	 * @param planned for an empty place, the round the next reload puts there (shown faded)
	 */
	public record Place(Optional<Round> round, Optional<Round> planned) {
		public static final Place EMPTY = new Place(Optional.empty(), Optional.empty());

		public static Place of(Round round) {
			return new Place(Optional.of(round), Optional.empty());
		}

		public static Place planned(Optional<Round> planned) {
			return new Place(Optional.empty(), planned);
		}

		public boolean loaded() {
			return this.round.isPresent();
		}

		/** The round shown in this place, loaded or planned. */
		public Optional<Round> shown() {
			return this.round.or(() -> this.planned);
		}
	}

	/**
	 * What the player carries to reload with.
	 *
	 * @param icon  the magazine the next reload takes, or the kind of round it loads first
	 * @param count rounds of every kind the gun (or magazine) takes, or magazines it can swap in;
	 *              {@link #FREE} for players who load for free
	 */
	public record Reserve(ItemStack icon, int count) {
		public static final int FREE = -1;
	}

	/** Index in {@link #places} of the next round to fire: -1 when it is the chambered round, empty when the gun is empty. */
	public OptionalInt next() {
		if (this.chamber.isPresent() && this.chamber.get().loaded()) {
			return OptionalInt.of(-1);
		}
		for (int i = 0; i < this.places.size(); i++) {
			if (this.places.get(i).loaded()) {
				return OptionalInt.of(i);
			}
		}
		return OptionalInt.empty();
	}

	/** Rounds in the gun or magazine, the chambered one included. */
	public int rounds() {
		int rounds = this.chamber.isPresent() && this.chamber.get().loaded() ? 1 : 0;
		for (Place place : this.places) {
			rounds += place.loaded() ? 1 : 0;
		}
		return rounds;
	}

	/** Places counting the chamber. */
	public int capacity() {
		return this.places.size() + (this.chamber.isPresent() ? 1 : 0);
	}

	/**
	 * The places of a gun loaded from the inventory, or of a magazine, holding {@code loaded}
	 * (runs of rounds, bottom first) out of {@code capacity}. The empty places show what
	 * {@code plan} puts there (nothing for the default plan).
	 */
	public static List<Place> places(List<GunState.Rounds> loaded, int capacity, LoadPlan plan) {
		List<Round> rounds = expand(loaded);
		int size = Math.max(capacity, rounds.size());
		List<Place> places = new ArrayList<>(size);
		for (int i = 0; i < size; i++) {
			int position = size - 1 - i;
			places.add(position < rounds.size() ? Place.of(rounds.get(position)) : Place.planned(plan.at(position, size)));
		}
		return places;
	}

	/** Every round in {@code loaded} (runs of rounds, bottom first), bottom first. */
	public static List<Round> expand(List<GunState.Rounds> loaded) {
		List<Round> rounds = new ArrayList<>();
		for (GunState.Rounds run : loaded) {
			Round round = run.round();
			for (int i = 0; i < run.count(); i++) {
				rounds.add(round);
			}
		}
		return rounds;
	}

	/**
	 * What the display shows for {@code gun} in {@code state}, carried by {@code player}. A gun
	 * loaded from the inventory shows what its next reload loads in its empty places: the rounds
	 * its load plan wants, or with the default plan the kind it would load first. A gun fed by
	 * magazines shows its chamber and the magazine in it, if any (the next magazine's rounds are
	 * not known until it goes in).
	 */
	public static AmmoStrip forGun(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		Optional<ResourceKey<AmmoDefinition>> firstAmmo = gun.ammo().stream().findFirst();
		if (state.magazineFed()) {
			int magazine = state.magazine().flatMap(key -> TffRegistries.magazine(registries, key)).map(MagazineDefinition::capacity).orElse(0);
			List<Round> all = expand(state.loaded());
			boolean chambered = gun.feed().chamber() && GunLogic.chambered(gun, state) && !all.isEmpty();
			Optional<Place> chamber = gun.feed().chamber() ? Optional.of(chambered ? Place.of(all.getLast()) : Place.EMPTY) : Optional.empty();
			List<GunState.Rounds> inMagazine = chambered ? state.below(1) : state.loaded();
			Optional<ResourceKey<AmmoDefinition>> shownAmmo = all.isEmpty() ? firstAmmo : Optional.of(all.getLast().ammo());
			return new AmmoStrip(chamber, places(inMagazine, magazine, LoadPlan.DEFAULT), shownAmmo, magazineReserve(player, gun, state, registries));
		}
		LoadPlan plan = GunLogic.planFor(gun, state.plan(), registries);
		Optional<GunLogic.AmmoMatch> next = GunLogic.findAmmo(player, gun, state, registries);
		LoadPlan planned = plan.isDefault() ? next.map(match -> LoadPlan.of(match.round())).orElse(LoadPlan.DEFAULT) : plan;
		return new AmmoStrip(Optional.empty(), places(state.loaded(), gun.capacity(), planned), firstAmmo, roundReserve(player, gun.ammo(), next, registries));
	}

	/**
	 * What the display shows for a magazine item held in {@code hand}: its rounds, and in its empty
	 * places what filling it by hand pushes in next (by the load plan of a gun the player carries
	 * that takes it, as {@link MagazineItem} fills it).
	 */
	public static Optional<AmmoStrip> forMagazine(Player player, InteractionHand hand, ItemStack stack, HolderLookup.Provider registries) {
		Optional<Holder.Reference<MagazineDefinition>> magazine = MagazineItem.definition(stack, registries);
		if (magazine.isEmpty()) {
			return Optional.empty();
		}
		MagazineContents contents = MagazineItem.contents(stack);
		int capacity = magazine.get().value().capacity();
		Optional<GunLogic.AmmoMatch> next = contents.rounds() < capacity
			? MagazineItem.nextRound(player, hand, magazine.get(), contents, registries)
			: Optional.empty();
		LoadPlan plan = MagazineItem.fillPlan(player, hand, magazine.get(), registries);
		LoadPlan planned = plan.isDefault() ? next.map(match -> LoadPlan.of(match.round())).orElse(LoadPlan.DEFAULT) : plan;
		List<ResourceKey<AmmoDefinition>> accepted = magazine.get().value().ammo();
		return Optional.of(new AmmoStrip(Optional.empty(), places(contents.loaded(), capacity, planned), accepted.stream().findFirst(),
			roundReserve(player, accepted, next, registries)));
	}

	/**
	 * What a full gun (or, for a gun fed by magazines, a full magazine) fires with {@code plan}:
	 * {@code capacity} places, each holding the round the plan puts there ({@code fallback} for the
	 * default plan).
	 */
	public static AmmoStrip forPlan(LoadPlan plan, int capacity, Round fallback) {
		List<Place> places = new ArrayList<>(capacity);
		for (int i = 0; i < capacity; i++) {
			places.add(Place.of(plan.at(capacity - 1 - i, capacity).orElse(fallback)));
		}
		return new AmmoStrip(Optional.empty(), places, Optional.of(fallback.ammo()), Optional.empty());
	}

	/** Rounds of the {@code accepted} ammo types the player carries, shown as the kind {@code next} loads. */
	private static Optional<Reserve> roundReserve(Player player, List<ResourceKey<AmmoDefinition>> accepted, Optional<GunLogic.AmmoMatch> next,
												  HolderLookup.Provider registries) {
		if (next.isEmpty()) {
			return Optional.empty();
		}
		ItemStack icon = GunLogic.stackOf(registries, next.get().round());
		if (player.hasInfiniteMaterials()) {
			return Optional.of(new Reserve(icon, Reserve.FREE));
		}
		Set<Item> counted = new HashSet<>();
		int count = 0;
		for (ResourceKey<AmmoDefinition> key : accepted) {
			Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, key);
			if (ammo.isPresent() && counted.add(ammo.get().item().value())) {
				count += GunLogic.countAmmo(player, ammo.get());
			}
		}
		return count > 0 ? Optional.of(new Reserve(icon, count)) : Optional.empty();
	}

	/** Magazines with rounds that the gun takes, shown as the fullest of them. */
	private static Optional<Reserve> magazineReserve(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		Inventory inventory = player.getInventory();
		ItemStack fullest = ItemStack.EMPTY;
		int fullestRounds = 0;
		int count = 0;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			Optional<Holder.Reference<MagazineDefinition>> magazine = TffRegistries.magazineFor(registries, candidate);
			if (magazine.isEmpty() || !gun.feed().magazines().contains(magazine.get().key())) {
				continue;
			}
			MagazineContents contents = candidate.getOrDefault(TffComponents.MAGAZINE_CONTENTS.get(), MagazineContents.EMPTY);
			if (contents.isEmpty() || !GunLogic.firesAll(gun, contents)) {
				continue;
			}
			count += candidate.getCount();
			if (contents.rounds() > fullestRounds) {
				fullest = candidate;
				fullestRounds = contents.rounds();
			}
		}
		if (count > 0) {
			return Optional.of(new Reserve(fullest.copyWithCount(1), count));
		}
		if (player.hasInfiniteMaterials()) {
			return GunLogic.findMagazine(player, gun, state, registries)
				.map(match -> {
					ItemStack icon = new ItemStack(match.magazine().item());
					icon.set(TffComponents.MAGAZINE_CONTENTS.get(), match.contents());
					return new Reserve(icon, Reserve.FREE);
				});
		}
		return Optional.empty();
	}
}
