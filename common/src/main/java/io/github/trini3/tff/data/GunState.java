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
 * Rounds of different kinds (ammo types, and colours of tracer ammo) can be loaded together. They
 * stack like rounds pushed into a magazine: each reload puts its rounds on top, and the top round
 * fires first. Which kinds reloads load, and in what order, is the gun's {@link LoadPlan}.
 *
 * @param loaded       loaded rounds as runs of one kind, bottom first: the last run fires next
 * @param plan         the order reloads load rounds in (the default plan = the gun's own order)
 * @param customPlan   the shooter's own plan from the load plan screen, kept while the switch-ammo
 *                     key goes through other plans so it can come back to it (default = none)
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
public record GunState(List<Rounds> loaded, LoadPlan plan, LoadPlan customPlan, int capacity, long lastShot, long reloadStart,
					   long reloadEnd, int reloadStep, boolean spent, long cycleStart, long cycleEnd) {
	public static final long NEVER = Long.MIN_VALUE / 2;
	/** {@link #reloadStep} of the step that ends a round-by-round reload, such as pushing a bolt home. */
	public static final int END_STEP = -1;
	public static final GunState EMPTY = new GunState(List.of(), LoadPlan.DEFAULT, LoadPlan.DEFAULT, 0, NEVER, 0L, 0L, 0, false, 0L, 0L);
	/** Most runs of rounds a synced state may hold (the largest capacity a gun can have). */
	private static final int MAX_RUNS = 1024;

	public static final Codec<GunState> CODEC = RecordCodecBuilder.create(i -> i.group(
		Rounds.CODEC.listOf().optionalFieldOf("loaded", List.of()).forGetter(GunState::loaded),
		LoadPlan.CODEC.optionalFieldOf("plan", LoadPlan.DEFAULT).forGetter(GunState::plan),
		LoadPlan.CODEC.optionalFieldOf("custom_plan", LoadPlan.DEFAULT).forGetter(GunState::customPlan),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("capacity", 0).forGetter(GunState::capacity),
		Codec.BOOL.optionalFieldOf("spent", false).forGetter(GunState::spent),
		// How earlier 0.2.0 test builds saved things. Read, never written: the ammo type picked for
		// reloads before load plans, and the rounds (one count of one type) before mixed loads.
		ResourceKey.codec(TffRegistries.AMMO).optionalFieldOf("selected_ammo").forGetter(state -> Optional.empty()),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("rounds", 0).forGetter(state -> 0),
		ResourceKey.codec(TffRegistries.AMMO).optionalFieldOf("ammo").forGetter(state -> Optional.empty())
	).apply(i, (loaded, plan, customPlan, capacity, spent, oldSelected, oldRounds, oldAmmo) -> {
		List<Rounds> rounds = loaded.isEmpty() && oldRounds > 0 && oldAmmo.isPresent() ? List.of(new Rounds(oldAmmo.get(), oldRounds)) : loaded;
		LoadPlan current = plan.isDefault() && oldSelected.isPresent() ? LoadPlan.of(new Round(oldSelected.get())) : plan;
		return new GunState(rounds, current, customPlan, capacity, NEVER, 0L, 0L, 0, spent, 0L, 0L);
	}));

	public static final StreamCodec<RegistryFriendlyByteBuf, GunState> STREAM_CODEC = StreamCodec.composite(
		Rounds.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_RUNS)), GunState::loaded,
		LoadPlan.STREAM_CODEC, GunState::plan,
		LoadPlan.STREAM_CODEC, GunState::customPlan,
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
	 * {@code count} rounds of one kind, next to each other in the gun.
	 *
	 * @param ammo  the ammo type
	 * @param color the tracer colour as {@code 0xRRGGBB}, empty for the ammo's own (see {@link Round})
	 * @param count how many, at least 1
	 */
	public record Rounds(ResourceKey<AmmoDefinition> ammo, Optional<Integer> color, int count) {
		public static final Codec<Rounds> CODEC = RecordCodecBuilder.create(i -> i.group(
			ResourceKey.codec(TffRegistries.AMMO).fieldOf("ammo").forGetter(Rounds::ammo),
			ExtraCodecs.STRING_RGB_COLOR.optionalFieldOf("color").forGetter(Rounds::color),
			ExtraCodecs.POSITIVE_INT.fieldOf("count").forGetter(Rounds::count)
		).apply(i, Rounds::new));
		public static final StreamCodec<RegistryFriendlyByteBuf, Rounds> STREAM_CODEC = StreamCodec.composite(
			ResourceKey.streamCodec(TffRegistries.AMMO), Rounds::ammo,
			ByteBufCodecs.optional(ByteBufCodecs.INT), Rounds::color,
			ByteBufCodecs.VAR_INT, Rounds::count,
			Rounds::new);

		public Rounds {
			color = color.map(rgb -> rgb & 0xFFFFFF);
		}

		/** {@code count} rounds of {@code ammo} in its own colour. */
		public Rounds(ResourceKey<AmmoDefinition> ammo, int count) {
			this(ammo, Optional.empty(), count);
		}

		public Rounds(Round round, int count) {
			this(round.ammo(), round.color(), count);
		}

		/** The kind of round in this run. */
		public Round round() {
			return new Round(this.ammo, this.color);
		}

		private boolean sameKind(Rounds other) {
			return this.ammo.equals(other.ammo) && this.color.equals(other.color);
		}
	}

	/** Drops empty runs and joins neighbours of the same kind, so equal loads compare equal. */
	private static List<Rounds> merge(List<Rounds> runs) {
		boolean tidy = true;
		for (int i = 0; i < runs.size() && tidy; i++) {
			tidy = runs.get(i).count() > 0 && (i == 0 || !runs.get(i - 1).sameKind(runs.get(i)));
		}
		if (tidy) {
			return List.copyOf(runs);
		}
		List<Rounds> merged = new ArrayList<>(runs.size());
		for (Rounds run : runs) {
			if (run.count() <= 0) {
				continue;
			}
			if (!merged.isEmpty() && merged.getLast().sameKind(run)) {
				merged.set(merged.size() - 1, new Rounds(run.ammo(), run.color(), merged.getLast().count() + run.count()));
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

	/** The kind of round that fires next (the top one), or empty when unloaded. */
	public Optional<Round> round() {
		return this.loaded.isEmpty() ? Optional.empty() : Optional.of(this.loaded.getLast().round());
	}

	/** Loaded rounds of {@code ammo}, in any colour. */
	public int rounds(ResourceKey<AmmoDefinition> ammo) {
		int total = 0;
		for (Rounds run : this.loaded) {
			if (run.ammo().equals(ammo)) {
				total += run.count();
			}
		}
		return total;
	}

	/** Loaded rounds of exactly {@code round} (ammo type and colour). */
	public int rounds(Round round) {
		int total = 0;
		for (Rounds run : this.loaded) {
			if (run.round().equals(round)) {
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
		return new GunState(loaded, this.plan, this.customPlan, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, this.cycleStart, this.cycleEnd);
	}

	/** Replaces whatever is loaded with {@code rounds} rounds of one type (none when {@code ammo} is empty). */
	public GunState withRounds(int rounds, Optional<ResourceKey<AmmoDefinition>> ammo) {
		return this.withLoaded(rounds > 0 && ammo.isPresent() ? List.of(new Rounds(ammo.get(), rounds)) : List.of());
	}

	/** Loads {@code count} rounds of {@code ammo} (in its own colour) on top of what is already in the gun, so they fire first. */
	public GunState withRoundsLoaded(ResourceKey<AmmoDefinition> ammo, int count) {
		return this.withRoundsLoaded(new Round(ammo), count);
	}

	/** Loads {@code count} rounds of {@code round} on top of what is already in the gun, so they fire first. */
	public GunState withRoundsLoaded(Round round, int count) {
		if (count <= 0) {
			return this;
		}
		List<Rounds> next = new ArrayList<>(this.loaded);
		next.add(new Rounds(round, count));
		return this.withLoaded(next);
	}

	/** Loads {@code rounds} one after another on top of what is already in the gun: the last one fires first. */
	public GunState withRoundsLoaded(List<Round> rounds) {
		if (rounds.isEmpty()) {
			return this;
		}
		List<Rounds> next = new ArrayList<>(this.loaded.size() + rounds.size());
		next.addAll(this.loaded);
		for (Round round : rounds) {
			next.add(new Rounds(round, 1));
		}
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
			next.add(new Rounds(top.ammo(), top.color(), top.count() - 1));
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
					next.add(new Rounds(top.ammo(), top.color(), top.count() - removed));
				}
			}
			kept = next;
		}
		return new GunState(kept, this.plan, this.customPlan, capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, this.cycleStart, this.cycleEnd);
	}

	/** Sets the order reloads load rounds in. Rounds already loaded stay. */
	public GunState withPlan(LoadPlan plan) {
		return new GunState(this.loaded, plan, this.customPlan, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, this.cycleStart, this.cycleEnd);
	}

	/** Keeps {@code plan} as the shooter's own plan (see {@link #customPlan}). */
	public GunState withCustomPlan(LoadPlan plan) {
		return new GunState(this.loaded, this.plan, plan, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, this.cycleStart, this.cycleEnd);
	}

	/**
	 * The top round fired at {@code gameTime}. Firing always ends a reload.
	 *
	 * @param manualAction whether the gun has a manual action, which then needs working before the next shot
	 */
	public GunState withShot(long gameTime, boolean manualAction) {
		return new GunState(this.withoutTopRound(), this.plan, this.customPlan, this.capacity, gameTime, 0L, 0L, 0, manualAction, 0L, 0L);
	}

	/** One round fired at {@code gameTime} from a gun that works its own action. */
	public GunState withShot(long gameTime) {
		return this.withShot(gameTime, false);
	}

	/** The trigger was pulled on an empty gun: no round, but the click counts toward the fire rate. */
	public GunState withDryFire(long gameTime) {
		return new GunState(List.of(), this.plan, this.customPlan, this.capacity, gameTime, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, this.cycleStart, this.cycleEnd);
	}

	/** Starts reload step {@code step} (0 = the first, {@link #END_STEP} = the end step) running from {@code start} to {@code end}. */
	public GunState withReload(long start, long end, int step) {
		return new GunState(this.loaded, this.plan, this.customPlan, this.capacity, this.lastShot, start, end, step, this.spent,
			this.cycleStart, this.cycleEnd);
	}

	public GunState withReload(long start, long end) {
		return this.withReload(start, end, 0);
	}

	public GunState withoutReload() {
		return this.withReload(0L, 0L, 0);
	}

	public GunState withSpent(boolean spent) {
		return new GunState(this.loaded, this.plan, this.customPlan, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			spent, this.cycleStart, this.cycleEnd);
	}

	/** Starts working the action, from {@code start} to {@code end}. */
	public GunState withCycle(long start, long end) {
		return new GunState(this.loaded, this.plan, this.customPlan, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, start, end);
	}

	/** Stops working the action. The case stays in (see {@link #spent}) unless {@link #withSpent} takes it out. */
	public GunState withoutCycle() {
		return this.withCycle(0L, 0L);
	}
}
