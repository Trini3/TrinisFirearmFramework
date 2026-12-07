package io.github.trini3.tff.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ExtraCodecs;

/**
 * Per-stack gun state, stored in the {@code tff:gun_state} component. Times are level game times.
 * The component ignores the hand swap animation, so changing it on every shot does not replay the
 * equip motion in first person. Timing fields are synced to clients (so other players see reloads,
 * bolt work and muzzle flashes) but not saved: a world saved mid-reload just loses that reload.
 * <p>
 * Rounds of different ammo types can be loaded together. They stack like rounds pushed into a
 * magazine: each reload puts its rounds on top, and the top round fires first.
 *
 * @param loaded       loaded rounds as runs of one ammo type, bottom first: the last run fires next
 * @param selectedAmmo ammo type the player picked for reloads (empty = the gun's own order)
 * @param capacity     capacity copied from the definition, so the client can draw the ammo bar
 * @param lastShot     game time of the last shot (or dry fire)
 * @param reloadStart  game time the current reload step started (0 = not reloading)
 * @param reloadEnd    game time the current reload step ends (0 = not reloading)
 * @param reloadStep   0 for the first (or only) reload step, then 1, 2, ... for each further round,
 *                     or {@link #END_STEP} for the step that closes the gun after the last round
 * @param spent        whether a manual action still holds the case of the last shot: the next click
 *                     works the action instead of firing. Saved, unlike the times
 * @param cycleStart   game time the shooter started working the action (0 = not working it)
 * @param cycleEnd     game time working the action ends (0 = not working it)
 */
public record GunState(List<Rounds> loaded, Optional<ResourceKey<AmmoDefinition>> selectedAmmo, int capacity, long lastShot, long reloadStart,
					   long reloadEnd, int reloadStep, boolean spent, long cycleStart, long cycleEnd) {
	public static final long NEVER = Long.MIN_VALUE / 2;
	/** {@link #reloadStep} of the step that ends a round-by-round reload, such as pushing a bolt home. */
	public static final int END_STEP = -1;
	public static final GunState EMPTY = new GunState(List.of(), Optional.empty(), 0, NEVER, 0L, 0L, 0, false, 0L, 0L);
	/** Most runs of rounds a synced state may hold (the largest capacity a gun can have). */
	private static final int MAX_RUNS = 1024;

	public static final Codec<GunState> CODEC = RecordCodecBuilder.create(i -> i.group(
		Rounds.CODEC.listOf().optionalFieldOf("loaded", List.of()).forGetter(GunState::loaded),
		ResourceKey.codec(TffRegistries.AMMO).optionalFieldOf("selected_ammo").forGetter(GunState::selectedAmmo),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("capacity", 0).forGetter(GunState::capacity),
		Codec.BOOL.optionalFieldOf("spent", false).forGetter(GunState::spent),
		// How 0.2.0 test builds before mixed loads saved the rounds: one count and one ammo type. Read, never written.
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("rounds", 0).forGetter(state -> 0),
		ResourceKey.codec(TffRegistries.AMMO).optionalFieldOf("ammo").forGetter(state -> Optional.empty())
	).apply(i, (loaded, selected, capacity, spent, oldRounds, oldAmmo) -> {
		List<Rounds> rounds = loaded.isEmpty() && oldRounds > 0 && oldAmmo.isPresent() ? List.of(new Rounds(oldAmmo.get(), oldRounds)) : loaded;
		return new GunState(rounds, selected, capacity, NEVER, 0L, 0L, 0, spent, 0L, 0L);
	}));

	public static final StreamCodec<RegistryFriendlyByteBuf, GunState> STREAM_CODEC = StreamCodec.composite(
		Rounds.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_RUNS)), GunState::loaded,
		ByteBufCodecs.optional(ResourceKey.streamCodec(TffRegistries.AMMO)), GunState::selectedAmmo,
		ByteBufCodecs.VAR_INT, GunState::capacity,
		ByteBufCodecs.VAR_LONG, GunState::lastShot,
		ByteBufCodecs.VAR_LONG, GunState::reloadStart,
		ByteBufCodecs.VAR_LONG, GunState::reloadEnd,
		ByteBufCodecs.VAR_INT, GunState::reloadStep,
		ByteBufCodecs.BOOL, GunState::spent,
		ByteBufCodecs.VAR_LONG, GunState::cycleStart,
		ByteBufCodecs.VAR_LONG, GunState::cycleEnd,
		GunState::new);

	public GunState {
		loaded = merge(loaded);
	}

	/**
	 * {@code count} rounds of one ammo type, next to each other in the gun.
	 *
	 * @param ammo  the ammo type
	 * @param count how many, at least 1
	 */
	public record Rounds(ResourceKey<AmmoDefinition> ammo, int count) {
		public static final Codec<Rounds> CODEC = RecordCodecBuilder.create(i -> i.group(
			ResourceKey.codec(TffRegistries.AMMO).fieldOf("ammo").forGetter(Rounds::ammo),
			ExtraCodecs.POSITIVE_INT.fieldOf("count").forGetter(Rounds::count)
		).apply(i, Rounds::new));
		public static final StreamCodec<RegistryFriendlyByteBuf, Rounds> STREAM_CODEC = StreamCodec.composite(
			ResourceKey.streamCodec(TffRegistries.AMMO), Rounds::ammo,
			ByteBufCodecs.VAR_INT, Rounds::count,
			Rounds::new);
	}

	/** Drops empty runs and joins neighbours of the same type, so equal loads compare equal. */
	private static List<Rounds> merge(List<Rounds> runs) {
		boolean tidy = true;
		for (int i = 0; i < runs.size() && tidy; i++) {
			tidy = runs.get(i).count() > 0 && (i == 0 || !runs.get(i - 1).ammo().equals(runs.get(i).ammo()));
		}
		if (tidy) {
			return List.copyOf(runs);
		}
		List<Rounds> merged = new ArrayList<>(runs.size());
		for (Rounds run : runs) {
			if (run.count() <= 0) {
				continue;
			}
			if (!merged.isEmpty() && merged.getLast().ammo().equals(run.ammo())) {
				merged.set(merged.size() - 1, new Rounds(run.ammo(), merged.getLast().count() + run.count()));
			} else {
				merged.add(run);
			}
		}
		return List.copyOf(merged);
	}

	/** Rounds loaded, of every type. */
	public int rounds() {
		int total = 0;
		for (Rounds run : this.loaded) {
			total += run.count();
		}
		return total;
	}

	/** Ammo type of the round that fires next (the top one), or empty when unloaded. */
	public Optional<ResourceKey<AmmoDefinition>> ammo() {
		return this.loaded.isEmpty() ? Optional.empty() : Optional.of(this.loaded.getLast().ammo());
	}

	/** Loaded rounds of {@code ammo}. */
	public int rounds(ResourceKey<AmmoDefinition> ammo) {
		int total = 0;
		for (Rounds run : this.loaded) {
			if (run.ammo().equals(ammo)) {
				total += run.count();
			}
		}
		return total;
	}

	public boolean reloading() {
		return this.reloadEnd > 0L;
	}

	/** Whether the reload is in its closing step (see {@link #END_STEP}). */
	public boolean inEndStep() {
		return this.reloading() && this.reloadStep == END_STEP;
	}

	/** Whether the shooter is working the action (see {@link #spent}). */
	public boolean cycling() {
		return this.cycleEnd > 0L;
	}

	public boolean isFull() {
		return this.rounds() >= this.capacity;
	}

	/** 0 to 1 progress of the current reload step, or 0 when not reloading. */
	public float reloadProgress(float gameTime) {
		return progress(this.reloading(), this.reloadStart, this.reloadEnd, gameTime);
	}

	/** 0 to 1 progress of working the action, or 0 when not working it. */
	public float cycleProgress(float gameTime) {
		return progress(this.cycling(), this.cycleStart, this.cycleEnd, gameTime);
	}

	private static float progress(boolean running, long start, long end, float gameTime) {
		if (!running || end <= start) {
			return 0f;
		}
		return Math.clamp((gameTime - start) / (float) (end - start), 0f, 1f);
	}

	private GunState withLoaded(List<Rounds> loaded) {
		return new GunState(loaded, this.selectedAmmo, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, this.cycleStart, this.cycleEnd);
	}

	/** Replaces whatever is loaded with {@code rounds} rounds of one type (none when {@code ammo} is empty). */
	public GunState withRounds(int rounds, Optional<ResourceKey<AmmoDefinition>> ammo) {
		return this.withLoaded(rounds > 0 && ammo.isPresent() ? List.of(new Rounds(ammo.get(), rounds)) : List.of());
	}

	/** Loads {@code count} rounds of {@code ammo} on top of what is already in the gun, so they fire first. */
	public GunState withRoundsLoaded(ResourceKey<AmmoDefinition> ammo, int count) {
		if (count <= 0) {
			return this;
		}
		List<Rounds> next = new ArrayList<>(this.loaded);
		next.add(new Rounds(ammo, count));
		return this.withLoaded(next);
	}

	/** Takes the top round out (it was fired). */
	private List<Rounds> withoutTopRound() {
		if (this.loaded.isEmpty()) {
			return List.of();
		}
		List<Rounds> next = new ArrayList<>(this.loaded);
		Rounds top = next.removeLast();
		if (top.count() > 1) {
			next.add(new Rounds(top.ammo(), top.count() - 1));
		}
		return next;
	}

	/** Sets the capacity. Rounds that no longer fit come off the top, the last ones loaded. */
	public GunState withCapacity(int capacity) {
		List<Rounds> kept = this.loaded;
		int extra = this.rounds() - capacity;
		if (extra > 0) {
			List<Rounds> next = new ArrayList<>(this.loaded);
			while (extra > 0 && !next.isEmpty()) {
				Rounds top = next.removeLast();
				int removed = Math.min(extra, top.count());
				extra -= removed;
				if (top.count() > removed) {
					next.add(new Rounds(top.ammo(), top.count() - removed));
				}
			}
			kept = next;
		}
		return new GunState(kept, this.selectedAmmo, capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep, this.spent,
			this.cycleStart, this.cycleEnd);
	}

	/** Picks the ammo type reloads load first (empty = the gun's own order). */
	public GunState withSelectedAmmo(Optional<ResourceKey<AmmoDefinition>> ammo) {
		return new GunState(this.loaded, ammo, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep, this.spent,
			this.cycleStart, this.cycleEnd);
	}

	/**
	 * The top round fired at {@code gameTime}. Firing always ends a reload.
	 *
	 * @param manualAction whether the gun has a manual action, which then needs working before the next shot
	 */
	public GunState withShot(long gameTime, boolean manualAction) {
		return new GunState(this.withoutTopRound(), this.selectedAmmo, this.capacity, gameTime, 0L, 0L, 0, manualAction, 0L, 0L);
	}

	/** One round fired at {@code gameTime} from a gun that works its own action. */
	public GunState withShot(long gameTime) {
		return this.withShot(gameTime, false);
	}

	/** The trigger was pulled on an empty gun: no round, but the click counts toward the fire rate. */
	public GunState withDryFire(long gameTime) {
		return new GunState(List.of(), this.selectedAmmo, this.capacity, gameTime, this.reloadStart, this.reloadEnd, this.reloadStep, this.spent,
			this.cycleStart, this.cycleEnd);
	}

	/** Starts reload step {@code step} (0 = the first, {@link #END_STEP} = the end step) running from {@code start} to {@code end}. */
	public GunState withReload(long start, long end, int step) {
		return new GunState(this.loaded, this.selectedAmmo, this.capacity, this.lastShot, start, end, step, this.spent, this.cycleStart,
			this.cycleEnd);
	}

	public GunState withReload(long start, long end) {
		return this.withReload(start, end, 0);
	}

	public GunState withoutReload() {
		return this.withReload(0L, 0L, 0);
	}

	public GunState withSpent(boolean spent) {
		return new GunState(this.loaded, this.selectedAmmo, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			spent, this.cycleStart, this.cycleEnd);
	}

	/** Starts working the action, from {@code start} to {@code end}. */
	public GunState withCycle(long start, long end) {
		return new GunState(this.loaded, this.selectedAmmo, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, start, end);
	}

	/** Stops working the action. The case stays in (see {@link #spent}) unless {@link #withSpent} takes it out. */
	public GunState withoutCycle() {
		return this.withCycle(0L, 0L);
	}
}
