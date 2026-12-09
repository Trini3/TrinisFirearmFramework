package io.github.trini3.tff.client.gun;

import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.gun.GunItem;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Animation inputs for guns held by other players (and mobs), read from the synced gun state:
 * a change of {@code lastShot} is a shot (or a dry click, when the gun had no rounds), and the
 * reload and bolt windows run on the world clock. A reload step that ends early (closing up a
 * round-by-round reload, or a cancel) fades out. Only bones that also animate in third person move.
 */
public final class RemoteGuns {
	/** A shot older than this when first seen is not flashed (the holder just came into view). */
	private static final long STALE_TICKS = 10;
	private static final long FORGET_TICKS = 200;
	private static final float FADE_SECONDS = 0.2f;

	private static final class Entry {
		long lastShot;
		int rounds;
		double shotTime = Double.NEGATIVE_INFINITY;
		double dryTime = Double.NEGATIVE_INFINITY;
		long shots;
		long seen;
		long reloadStart;
		long reloadEnd;
		int reloadStep;
		boolean reloadEmpty;
		boolean fadeEmpty;
		double fadeTime = Double.NEGATIVE_INFINITY;
		float fadeProgress;
		int fadeStep;
	}

	private static final Int2ObjectMap<Entry> ENTRIES = new Int2ObjectOpenHashMap<>();

	private RemoteGuns() {}

	public static GunView fill(GunView view, LivingEntity owner, ItemStack stack, ClientLevel level, double now, float partialTick) {
		GunState state = GunItem.state(stack);
		long gameTime = level.getGameTime();
		Entry entry = ENTRIES.get(owner.getId());
		if (entry == null) {
			entry = new Entry();
			entry.lastShot = state.lastShot();
			entry.rounds = state.rounds();
			entry.reloadStart = state.reloadStart();
			entry.reloadEnd = state.reloadEnd();
			entry.reloadStep = state.reloadStep();
			entry.reloadEmpty = state.reloadEmpty();
			ENTRIES.put(owner.getId(), entry);
		}
		if (state.lastShot() != entry.lastShot) {
			if (gameTime - state.lastShot() <= STALE_TICKS) {
				if (entry.rounds > 0) {
					entry.shotTime = now;
					entry.shots++;
				} else {
					entry.dryTime = now;
				}
			}
			entry.lastShot = state.lastShot();
		}
		entry.rounds = state.rounds();
		entry.seen = gameTime;
		if (state.reloadStart() != entry.reloadStart) {
			if (entry.reloadEnd > 0L && gameTime < entry.reloadEnd - 1) {
				// The step we were showing stopped early: fade it out.
				entry.fadeTime = now;
				entry.fadeProgress = Mth.clamp((gameTime - entry.reloadStart) / (float) Math.max(1L, entry.reloadEnd - entry.reloadStart), 0f, 1f);
				entry.fadeStep = entry.reloadStep;
				entry.fadeEmpty = entry.reloadEmpty;
			}
			entry.reloadStart = state.reloadStart();
			entry.reloadEnd = state.reloadEnd();
			entry.reloadStep = state.reloadStep();
			entry.reloadEmpty = state.reloadEmpty();
		}

		view.clear();
		boolean aiming = GunItem.isAiming(owner, stack);
		view.aim = aiming ? 1f : 0f;
		view.empty = emptyBlend(state, gameTime, partialTick);
		if (entry.shotTime > Double.NEGATIVE_INFINITY) {
			view.fireAge = (float) Math.max(0.0, now - entry.shotTime);
			view.fireAimed = aiming;
			view.shotNumber = entry.shots;
		}
		if (entry.dryTime > Double.NEGATIVE_INFINITY) {
			view.dryAge = (float) Math.max(0.0, now - entry.dryTime);
		}
		float fade = now - entry.fadeTime < FADE_SECONDS ? (float) (now - entry.fadeTime) / FADE_SECONDS : 1f;
		if (state.reloading()) {
			view.reloadProgress = window(state.reloadStart(), state.reloadEnd(), gameTime, partialTick);
			view.reloadWeight = fade;
			view.reloadStep = state.reloadStep();
			view.reloadEmpty = state.reloadEmpty();
		}
		if (fade < 1f) {
			view.fadingReloadProgress = entry.fadeProgress;
			view.fadingReloadWeight = 1f - fade;
			view.fadingReloadStep = entry.fadeStep;
			view.fadingReloadEmpty = entry.fadeEmpty;
		}
		if (state.cycling()) {
			view.cycleProgress = window(state.cycleStart(), state.cycleEnd(), gameTime, partialTick);
			view.cycleWeight = 1f;
		}
		return view;
	}

	private static float window(long start, long end, long gameTime, float partialTick) {
		return Mth.clamp((gameTime - start + partialTick) / (float) Math.max(1L, end - start), 0f, 1f);
	}

	/** Same blend as the shooter sees: snaps in when empty, eases out over the start of a reload. */
	private static float emptyBlend(GunState state, long gameTime, float partialTick) {
		if (state.rounds() > 0) {
			return 0f;
		}
		if (!state.reloading()) {
			return 1f;
		}
		float seconds = (gameTime - state.reloadStart() + partialTick) / 20f;
		return Mth.clamp(1f - seconds / GunView.EMPTY_FADE_SECONDS, 0f, 1f);
	}

	/** Forgets holders that haven't been drawn for a while. */
	public static void tick(ClientLevel level) {
		long gameTime = level.getGameTime();
		if (gameTime % 100 == 0) {
			ENTRIES.values().removeIf(entry -> gameTime - entry.seen > FORGET_TICKS || entry.seen > gameTime);
		}
	}

	public static void clear() {
		ENTRIES.clear();
	}
}
