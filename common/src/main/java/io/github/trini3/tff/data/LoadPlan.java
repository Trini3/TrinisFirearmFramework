package io.github.trini3.tff.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ExtraCodecs;

/**
 * The order reloads load rounds in: a list of rounds in firing order that repeats. The first entry
 * is the first shot from a full gun, the second entry the second shot, and so on, starting over
 * after the last entry.
 * <p>
 * Each place in the gun always gets the same entry, counted from the top of a full gun. Firing
 * takes rounds off the top and reloading puts them back on top, so topping up a gun that was partly
 * fired puts back the kinds the shots took out, and the order stays right however the shooter
 * mixes firing and reloading. For a gun that holds 5:
 * <ul>
 *   <li>{@code [ball]} loads only ball rounds</li>
 *   <li>{@code [ball, ball, tracer]} fires ball, ball, tracer, ball, ball (a tracer every 3rd round)</li>
 *   <li>{@code [ball, ball, ball, ball, tracer]} fires a tracer last, so the shooter sees the gun run dry</li>
 * </ul>
 * The empty plan is the gun's default: the first ammo type, in the definition's order, that the
 * shooter has. When the shooter has none of the round a place wants, the reload loads another
 * kind instead (see {@code GunLogic#findAmmo}), so a plan never stops a reload.
 *
 * @param rounds rounds in firing order, at most {@link #MAX_LENGTH}; empty for the gun's default
 */
public record LoadPlan(List<Round> rounds) {
	/** Most entries a plan may have. Guns that hold more repeat the plan. */
	public static final int MAX_LENGTH = 64;
	public static final LoadPlan DEFAULT = new LoadPlan(List.of());
	public static final Codec<LoadPlan> CODEC = Round.CODEC.listOf(0, MAX_LENGTH).xmap(LoadPlan::new, LoadPlan::rounds);
	public static final StreamCodec<RegistryFriendlyByteBuf, LoadPlan> STREAM_CODEC =
		Round.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_LENGTH)).map(LoadPlan::new, LoadPlan::rounds);

	public LoadPlan {
		rounds = List.copyOf(rounds);
	}

	/** Only {@code round}. */
	public static LoadPlan of(Round round) {
		return new LoadPlan(List.of(round));
	}

	/**
	 * {@code tracer} as every {@code every}th round, with {@code fill} in between: {@code every - 1}
	 * fill rounds, then the tracer. Every 1 is only tracers.
	 */
	public static LoadPlan every(int every, Round tracer, Round fill) {
		if (every <= 1) {
			return of(tracer);
		}
		List<Round> rounds = new ArrayList<>(Collections.nCopies(every - 1, fill));
		rounds.add(tracer);
		return new LoadPlan(rounds);
	}

	/** Whether this is the gun's default order (no plan). */
	public boolean isDefault() {
		return this.rounds.isEmpty();
	}

	public int size() {
		return this.rounds.size();
	}

	/** The round for shot {@code shot} from a full gun (0 = the first shot), or empty for the default plan. */
	public Optional<Round> forShot(int shot) {
		return this.rounds.isEmpty() ? Optional.empty() : Optional.of(this.rounds.get(Math.floorMod(shot, this.rounds.size())));
	}

	/**
	 * The round this plan puts at {@code position} in a gun that holds {@code capacity}: position 0
	 * is the bottom round (fired last from a full gun), {@code capacity - 1} the top (fired first).
	 */
	public Optional<Round> at(int position, int capacity) {
		return this.forShot(capacity - 1 - position);
	}

	/**
	 * The shortest plan that loads the same: a plan that repeats itself, such as
	 * {@code [ball, tracer, ball, tracer]}, becomes one round of the repeat ({@code [ball, tracer]}).
	 */
	public LoadPlan simplified() {
		int size = this.rounds.size();
		for (int period = 1; period < size; period++) {
			if (size % period != 0) {
				continue;
			}
			boolean repeats = true;
			for (int i = period; i < size && repeats; i++) {
				repeats = this.rounds.get(i).equals(this.rounds.get(i - period));
			}
			if (repeats) {
				return new LoadPlan(this.rounds.subList(0, period));
			}
		}
		return this;
	}

	/** The kinds of round in this plan, each once, in plan order. */
	public List<Round> kinds() {
		return List.copyOf(new LinkedHashSet<>(this.rounds));
	}

	/** The ammo types in this plan, each once, in plan order. */
	public Set<ResourceKey<AmmoDefinition>> ammoTypes() {
		Set<ResourceKey<AmmoDefinition>> types = new LinkedHashSet<>();
		for (Round round : this.rounds) {
			types.add(round.ammo());
		}
		return types;
	}

	/**
	 * This plan as one kind of round every N rounds with another kind in between, if it has that
	 * shape: two or more entries, all the same but the last.
	 */
	public Optional<Every> asEvery() {
		int size = this.rounds.size();
		if (size < 2) {
			return Optional.empty();
		}
		Round fill = this.rounds.getFirst();
		Round tracer = this.rounds.getLast();
		if (tracer.equals(fill)) {
			return Optional.empty();
		}
		for (int i = 1; i < size - 1; i++) {
			if (!this.rounds.get(i).equals(fill)) {
				return Optional.empty();
			}
		}
		return Optional.of(new Every(size, tracer, fill));
	}

	/** One kind of round every {@code every} rounds, with {@code fill} in between (see {@link #every}). */
	public record Every(int every, Round tracer, Round fill) {}

	/**
	 * A ready-made plan a gun offers in its {@code "loads"} list, for the switch-ammo key to go
	 * through. Written either as {@code {"rounds": [...]}} (any order) or as
	 * {@code {"every": 3, "tracer": <round>, "fill": <round>}} (a tracer every 3rd round), with an
	 * optional {@code "name"} text component to show instead of a description of the rounds.
	 *
	 * @param name name shown for the plan, if it has one
	 * @param plan the plan
	 */
	public record Preset(Optional<Component> name, LoadPlan plan) {
		private record Written(Optional<Component> name, Optional<List<Round>> rounds, Optional<Integer> every, Optional<Round> tracer,
							   Optional<Round> fill) {}

		public static final Codec<Preset> CODEC = RecordCodecBuilder.<Written>create(i -> i.group(
			ComponentSerialization.CODEC.optionalFieldOf("name").forGetter(Written::name),
			Round.CODEC.listOf(1, MAX_LENGTH).optionalFieldOf("rounds").forGetter(Written::rounds),
			ExtraCodecs.intRange(1, MAX_LENGTH).optionalFieldOf("every").forGetter(Written::every),
			Round.CODEC.optionalFieldOf("tracer").forGetter(Written::tracer),
			Round.CODEC.optionalFieldOf("fill").forGetter(Written::fill)
		).apply(i, Written::new)).comapFlatMap(Preset::read, Preset::write);

		private static DataResult<Preset> read(Written written) {
			if (written.rounds().isPresent() && written.every().isEmpty()) {
				return DataResult.success(new Preset(written.name(), new LoadPlan(written.rounds().get()).simplified()));
			}
			if (written.rounds().isEmpty() && written.every().isPresent() && written.tracer().isPresent()
				&& (written.fill().isPresent() || written.every().get() == 1)) {
				Round tracer = written.tracer().get();
				return DataResult.success(new Preset(written.name(), every(written.every().get(), tracer, written.fill().orElse(tracer))));
			}
			return DataResult.error(() -> "a load needs either \"rounds\", or \"every\" with \"tracer\" and \"fill\"");
		}

		private static Written write(Preset preset) {
			return new Written(preset.name(), Optional.of(preset.plan().rounds()), Optional.empty(), Optional.empty(), Optional.empty());
		}
	}
}
