package io.github.trini3.tff.data;

import com.mojang.serialization.Codec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The rounds in a magazine item, stored in the {@code tff:magazine_contents} component. Like a gun
 * ({@link GunState#loaded()}), rounds are runs of one kind, bottom first, and the top round (the last
 * run) comes out first: it is the next to fire once the magazine is in a gun.
 *
 * @param loaded runs of rounds, bottom first
 */
public record MagazineContents(List<GunState.Rounds> loaded) {
	public static final MagazineContents EMPTY = new MagazineContents(List.of());
	private static final int MAX_RUNS = 1024;
	public static final Codec<MagazineContents> CODEC = GunState.Rounds.CODEC.listOf().xmap(MagazineContents::new, MagazineContents::loaded);
	public static final StreamCodec<RegistryFriendlyByteBuf, MagazineContents> STREAM_CODEC =
		GunState.Rounds.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_RUNS)).map(MagazineContents::new, MagazineContents::loaded);

	public MagazineContents {
		loaded = GunState.merge(loaded);
	}

	public int rounds() {
		int total = 0;
		for (GunState.Rounds run : this.loaded) {
			total += run.count();
		}
		return total;
	}

	public boolean isEmpty() {
		return this.loaded.isEmpty();
	}

	/** The kind of round on top (the next out), or empty. */
	public Optional<Round> top() {
		return this.loaded.isEmpty() ? Optional.empty() : Optional.of(this.loaded.getLast().round());
	}

	/** {@code rounds} pushed in one after another: the last one ends up on top. */
	public MagazineContents with(List<Round> rounds) {
		if (rounds.isEmpty()) {
			return this;
		}
		List<GunState.Rounds> next = new ArrayList<>(this.loaded);
		for (Round round : rounds) {
			next.add(new GunState.Rounds(round, 1));
		}
		return new MagazineContents(next);
	}

	/** {@code count} rounds of {@code round} pushed in on top. */
	public MagazineContents with(Round round, int count) {
		if (count <= 0) {
			return this;
		}
		List<GunState.Rounds> next = new ArrayList<>(this.loaded);
		next.add(new GunState.Rounds(round, count));
		return new MagazineContents(next);
	}

	/** Takes up to {@code count} rounds off the top, of the top round's kind only. */
	public MagazineContents withoutTop(int count) {
		if (this.loaded.isEmpty() || count <= 0) {
			return this;
		}
		List<GunState.Rounds> next = new ArrayList<>(this.loaded);
		GunState.Rounds top = next.removeLast();
		if (top.count() > count) {
			next.add(new GunState.Rounds(top.ammo(), top.color(), top.count() - count));
		}
		return new MagazineContents(next);
	}

	/** Rounds in the top run (the top round's kind, next to each other). */
	public int topCount() {
		return this.loaded.isEmpty() ? 0 : this.loaded.getLast().count();
	}
}
