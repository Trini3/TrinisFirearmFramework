package io.github.trini3.tff.data;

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
 * Per-stack gun state, stored in the {@code tff:gun_state} component. Times are level game times.
 * The component ignores the hand swap animation, so changing it on every shot does not replay the
 * equip motion in first person. Timing fields are synced to clients (so other players see reloads,
 * bolt work and muzzle flashes) but not saved: a world saved mid-reload just loses that reload.
 *
 * @param rounds      rounds loaded
 * @param ammo        ammo type of the loaded rounds (empty when unloaded)
 * @param capacity    capacity copied from the definition, so the client can draw the ammo bar
 * @param lastShot    game time of the last shot (or dry fire)
 * @param reloadStart game time the current reload step started (0 = not reloading)
 * @param reloadEnd   game time the current reload step ends (0 = not reloading)
 * @param reloadStep  0 for the first (or only) reload step, then 1, 2, ... for each further round,
 *                    or {@link #END_STEP} for the step that closes the gun after the last round
 * @param spent       whether a manual action still holds the case of the last shot: the next click
 *                    works the action instead of firing. Saved, unlike the times
 * @param cycleStart  game time the shooter started working the action (0 = not working it)
 * @param cycleEnd    game time working the action ends (0 = not working it)
 */
public record GunState(int rounds, Optional<ResourceKey<AmmoDefinition>> ammo, int capacity, long lastShot, long reloadStart, long reloadEnd,
					   int reloadStep, boolean spent, long cycleStart, long cycleEnd) {
	public static final long NEVER = Long.MIN_VALUE / 2;
	/** {@link #reloadStep} of the step that ends a round-by-round reload, such as pushing a bolt home. */
	public static final int END_STEP = -1;
	public static final GunState EMPTY = new GunState(0, Optional.empty(), 0, NEVER, 0L, 0L, 0, false, 0L, 0L);

	public static final Codec<GunState> CODEC = RecordCodecBuilder.create(i -> i.group(
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("rounds", 0).forGetter(GunState::rounds),
		ResourceKey.codec(TffRegistries.AMMO).optionalFieldOf("ammo").forGetter(GunState::ammo),
		ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("capacity", 0).forGetter(GunState::capacity),
		Codec.BOOL.optionalFieldOf("spent", false).forGetter(GunState::spent)
	).apply(i, (rounds, ammo, capacity, spent) -> new GunState(rounds, ammo, capacity, NEVER, 0L, 0L, 0, spent, 0L, 0L)));

	public static final StreamCodec<RegistryFriendlyByteBuf, GunState> STREAM_CODEC = StreamCodec.composite(
		ByteBufCodecs.VAR_INT, GunState::rounds,
		ByteBufCodecs.optional(ResourceKey.streamCodec(TffRegistries.AMMO)), GunState::ammo,
		ByteBufCodecs.VAR_INT, GunState::capacity,
		ByteBufCodecs.VAR_LONG, GunState::lastShot,
		ByteBufCodecs.VAR_LONG, GunState::reloadStart,
		ByteBufCodecs.VAR_LONG, GunState::reloadEnd,
		ByteBufCodecs.VAR_INT, GunState::reloadStep,
		ByteBufCodecs.BOOL, GunState::spent,
		ByteBufCodecs.VAR_LONG, GunState::cycleStart,
		ByteBufCodecs.VAR_LONG, GunState::cycleEnd,
		GunState::new);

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
		return this.rounds >= this.capacity;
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

	public GunState withRounds(int rounds, Optional<ResourceKey<AmmoDefinition>> ammo) {
		return new GunState(rounds, rounds > 0 ? ammo : Optional.empty(), this.capacity, this.lastShot, this.reloadStart, this.reloadEnd,
			this.reloadStep, this.spent, this.cycleStart, this.cycleEnd);
	}

	public GunState withCapacity(int capacity) {
		return new GunState(Math.min(this.rounds, capacity), this.ammo, capacity, this.lastShot, this.reloadStart, this.reloadEnd,
			this.reloadStep, this.spent, this.cycleStart, this.cycleEnd);
	}

	/**
	 * One round fired at {@code gameTime}. Firing always ends a reload.
	 *
	 * @param manualAction whether the gun has a manual action, which then needs working before the next shot
	 */
	public GunState withShot(long gameTime, boolean manualAction) {
		int left = Math.max(0, this.rounds - 1);
		return new GunState(left, left > 0 ? this.ammo : Optional.empty(), this.capacity, gameTime, 0L, 0L, 0, manualAction, 0L, 0L);
	}

	/** One round fired at {@code gameTime} from a gun that works its own action. */
	public GunState withShot(long gameTime) {
		return this.withShot(gameTime, false);
	}

	/** The trigger was pulled on an empty gun: no round, but the click counts toward the fire rate. */
	public GunState withDryFire(long gameTime) {
		return new GunState(0, Optional.empty(), this.capacity, gameTime, this.reloadStart, this.reloadEnd, this.reloadStep, this.spent,
			this.cycleStart, this.cycleEnd);
	}

	/** Starts reload step {@code step} (0 = the first, {@link #END_STEP} = the end step) running from {@code start} to {@code end}. */
	public GunState withReload(long start, long end, int step) {
		return new GunState(this.rounds, this.ammo, this.capacity, this.lastShot, start, end, step, this.spent, this.cycleStart, this.cycleEnd);
	}

	public GunState withReload(long start, long end) {
		return this.withReload(start, end, 0);
	}

	public GunState withoutReload() {
		return this.withReload(0L, 0L, 0);
	}

	public GunState withSpent(boolean spent) {
		return new GunState(this.rounds, this.ammo, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep, spent,
			this.cycleStart, this.cycleEnd);
	}

	/** Starts working the action, from {@code start} to {@code end}. */
	public GunState withCycle(long start, long end) {
		return new GunState(this.rounds, this.ammo, this.capacity, this.lastShot, this.reloadStart, this.reloadEnd, this.reloadStep,
			this.spent, start, end);
	}

	/** Stops working the action. The case stays in (see {@link #spent}) unless {@link #withSpent} takes it out. */
	public GunState withoutCycle() {
		return this.withCycle(0L, 0L);
	}
}
