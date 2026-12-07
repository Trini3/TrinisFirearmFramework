package io.github.trini3.tff.gun;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.api.ProjectileBehavior;
import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.SoundCue;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffEntities;
import io.github.trini3.tff.registry.TffRegistries;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.ByIdMap;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Gun rules: firing, working manual actions, reloading and state upkeep. The server is
 * authoritative; the shooter's client runs the same checks ({@link #findAmmo},
 * {@link GunMath#cooledDown}) to predict its own shots and reloads, and plays its own sounds and
 * effects right away. That is why sounds and smoke sent from here skip the shooter.
 */
public final class GunLogic {
	/** Ticks of fire-rate slack, so a client firing exactly on time is never refused because of jitter. */
	public static final int COOLDOWN_TOLERANCE = 1;
	/**
	 * Ticks before the end of a magazine reload in which a shot finishes the reload instead of being
	 * refused. The shooter's client starts (and so ends) its reload a little earlier than the server.
	 */
	public static final int RELOAD_TOLERANCE = 3;
	/** Like {@link #RELOAD_TOLERANCE}, for the end of working a manual action. */
	public static final int ACTION_TOLERANCE = 3;

	/**
	 * What a click is meant to do, as the shooter's client predicted it. The server only does that,
	 * so a client that is a little behind never fires a round it showed as working the bolt.
	 */
	public enum Click {
		/** Fire, or click on an empty chamber. */
		FIRE,
		/** Work the manual action, throwing out the spent case. */
		CYCLE,
		/** Skip the rest of a round-by-round reload to its end step (close the bolt). */
		CLOSE,
		/** Whatever the gun is ready for (for callers that don't predict, such as tests). */
		ANY;

		private static final IntFunction<Click> BY_ID = ByIdMap.continuous(Click::ordinal, values(), ByIdMap.OutOfBoundsStrategy.ZERO);
		public static final StreamCodec<ByteBuf, Click> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, Click::ordinal);
	}

	public enum FireResult {
		FIRED,
		NOT_A_GUN,
		COOLDOWN,
		RELOADING,
		EMPTY,
		/** Started working the manual action. */
		CYCLED,
		/** Still working the manual action. */
		CYCLING,
		/** A shot was asked for, but the action needs working first. */
		SPENT,
		/** Skipped the rest of a round-by-round reload to its end step. */
		CLOSING,
		/** There was nothing to do for the click (working an action that is clear, closing with no reload). */
		NOTHING
	}

	public enum ReloadResult { STARTED, NOT_A_GUN, ALREADY_RELOADING, FULL, NO_AMMO, CYCLING }

	private GunLogic() {}

	/** Clicks the gun in the player's main hand, doing whatever it is ready for. */
	public static FireResult tryFire(Player player, float yRot, float xRot) {
		return tryFire(player, yRot, xRot, Click.ANY);
	}

	/**
	 * Clicks the gun in the player's main hand: fires it, works its manual action, or ends a
	 * round-by-round reload, depending on its state and on what the click is meant to do.
	 *
	 * @param yRot  aim yaw sent by the client (like vanilla's use-item packet)
	 * @param xRot  aim pitch sent by the client
	 * @param click what the client predicted the click does
	 */
	public static FireResult tryFire(Player player, float yRot, float xRot, Click click) {
		if (!(player.level() instanceof ServerLevel level)) {
			return FireResult.NOT_A_GUN;
		}
		ItemStack stack = player.getMainHandItem();
		if (!GunItem.isGun(stack) || player.isSpectator()) {
			return FireResult.NOT_A_GUN;
		}
		Optional<GunDefinition> maybeGun = GunItem.definition(stack, level.registryAccess());
		if (maybeGun.isEmpty()) {
			return FireResult.NOT_A_GUN;
		}
		GunDefinition gun = maybeGun.get();
		GunState state = GunItem.state(stack);
		long now = level.getGameTime();

		if (!GunMath.cooledDown(now, state.lastShot(), gun.fireInterval(), COOLDOWN_TOLERANCE)) {
			return FireResult.COOLDOWN;
		}
		if (state.cycling()) {
			if (now < state.cycleEnd() - ACTION_TOLERANCE) {
				return FireResult.CYCLING;
			}
			// The shooter's client finished working the action a moment before us.
			state = state.withSpent(false).withoutCycle();
			GunItem.setState(stack, state);
		}
		if (state.reloading()) {
			if (gun.reload().mode() == GunDefinition.ReloadMode.MAGAZINE || state.inEndStep()) {
				if (now < state.reloadEnd() - RELOAD_TOLERANCE) {
					return FireResult.RELOADING;
				}
				finishReloadStep(player, stack, level, gun, state);
				state = GunItem.state(stack);
			} else if (gun.reloadEndsWithStep()) {
				startEndStep(level, player, stack, gun, state, now);
				return FireResult.CLOSING;
			}
			// Otherwise the shot below interrupts the round-by-round reload.
		}
		boolean spent = state.spent() && gun.manualAction();
		if (click == Click.ANY) {
			click = spent ? Click.CYCLE : Click.FIRE;
		}
		if (click == Click.CLOSE) {
			return FireResult.NOTHING;
		}
		if (spent) {
			if (click != Click.CYCLE) {
				return FireResult.SPENT;
			}
			GunItem.setState(stack, state.withCycle(now, now + gun.action().ticks()));
			playCues(level, player, gun.action().sounds(), 0);
			return FireResult.CYCLED;
		}
		if (click == Click.CYCLE) {
			return FireResult.NOTHING;
		}
		Optional<ResourceKey<AmmoDefinition>> ammoKey = state.ammo();
		Optional<AmmoDefinition> ammo = ammoKey.flatMap(key -> TffRegistries.ammo(level.registryAccess(), key));
		if (state.rounds() <= 0 || ammo.isEmpty()) {
			// Remember the click so an empty gun clicks at the fire rate, not every tick.
			GunItem.setState(stack, state.withDryFire(now));
			gun.sounds().dryFire().ifPresent(sound -> playToOthers(level, player, sound, 0.8f, 1f));
			return FireResult.EMPTY;
		}

		boolean aiming = GunItem.isAiming(player, stack);
		// Firing interrupts a per-round reload and always clears reload timing. A manual action
		// keeps the case until the shooter works it.
		GunItem.setState(stack, state.withShot(now, gun.manualAction()));
		spawnProjectiles(level, player, stack, gun, ammoKey.get(), ammo.get(), yRot, xRot, aiming);
		gun.sounds().fire().ifPresent(sound -> playToOthers(level, player, sound, 1f, 1f));
		muzzleSmokeForOthers(level, player, gun, yRot, xRot, aiming);
		return FireResult.FIRED;
	}

	private static void spawnProjectiles(ServerLevel level, Player player, ItemStack stack, GunDefinition gun, ResourceKey<AmmoDefinition> key,
										 AmmoDefinition ammo, float yRot, float xRot, boolean aiming) {
		ProjectileBehavior behavior = TffApi.projectileBehavior(ammo.behavior()).orElseGet(() -> {
			Tff.LOGGER.warn("Unknown projectile behavior {}, using tff:bullet", ammo.behavior());
			return ProjectileBehavior.BULLET;
		});
		float spread = GunStats.spread(gun, stack, level.registryAccess(), aiming);
		Vec3 aim = Vec3.directionFromRotation(xRot, yRot).normalize();
		Vec3 origin = player.getEyePosition();
		RandomSource random = player.getRandom();
		float speed = ammo.speed() * gun.velocityMultiplier();

		List<Vec2> pattern = ammo.pattern();
		if (pattern.isEmpty()) {
			// No pattern: every pellet lands somewhere random inside the spread.
			for (int i = 0; i < ammo.pellets(); i++) {
				spawnBullet(level, player, gun, key, ammo, behavior, origin, GunMath.spread(aim, spread, random.nextDouble(), random.nextDouble()), speed);
			}
			return;
		}
		// A pattern keeps its shape; the spread only moves where the whole pattern lands.
		Vec3 centre = GunMath.spread(aim, spread, random.nextDouble(), random.nextDouble());
		Vec3 right = GunMath.viewRight(yRot);
		Vec3 up = GunMath.viewUp(xRot, yRot);
		for (Vec2 point : pattern) {
			spawnBullet(level, player, gun, key, ammo, behavior, origin, GunMath.offset(centre, right, up, point.x, point.y), speed);
		}
	}

	private static void spawnBullet(ServerLevel level, Player player, GunDefinition gun, ResourceKey<AmmoDefinition> key, AmmoDefinition ammo,
									ProjectileBehavior behavior, Vec3 origin, Vec3 dir, float speed) {
		// Tracers are their own entity type: clients draw them, and track them from further away.
		BulletEntity bullet = new BulletEntity(ammo.tracer().isPresent() ? TffEntities.TRACER.get() : TffEntities.BULLET.get(), level);
		bullet.setOwner(player);
		bullet.configure(key, ammo, behavior, gun.damageMultiplier(), origin);
		// The bullet's position is where its hit test starts, so start it exactly at the eye: the
		// pellets then fly along the crosshair line.
		bullet.setPos(origin);
		bullet.setDeltaMovement(dir.scale(speed));
		bullet.alignRotationToMovement();
		level.addFreshEntity(bullet);
	}

	/** Muzzle smoke for everyone but the shooter, whose client puffs its own at the gun it sees. */
	private static void muzzleSmokeForOthers(ServerLevel level, Player player, GunDefinition gun, float yRot, float xRot, boolean aiming) {
		GunDefinition.Muzzle muzzle = gun.muzzle();
		if (muzzle.count() <= 0) {
			return;
		}
		float side = player.getMainArm() == HumanoidArm.RIGHT ? 1f : -1f;
		Vec3 pos = GunMath.muzzlePosition(player.getEyePosition(), yRot, xRot, side, aiming);
		for (ServerPlayer viewer : level.players()) {
			if (viewer != player) {
				level.sendParticles(viewer, muzzle.particle(), false, false, pos.x, pos.y, pos.z, muzzle.count(), 0.04, 0.04, 0.04, muzzle.speed());
			}
		}
	}

	/** Starts reloading the gun in the player's main hand. */
	public static ReloadResult startReload(Player player) {
		if (!(player.level() instanceof ServerLevel level)) {
			return ReloadResult.NOT_A_GUN;
		}
		ItemStack stack = player.getMainHandItem();
		Optional<GunDefinition> maybeGun = GunItem.isGun(stack) ? GunItem.definition(stack, level.registryAccess()) : Optional.empty();
		if (maybeGun.isEmpty() || player.isSpectator()) {
			return ReloadResult.NOT_A_GUN;
		}
		GunDefinition gun = maybeGun.get();
		GunState state = GunItem.state(stack).withCapacity(gun.capacity());
		long now = level.getGameTime();
		if (state.cycling() && now >= state.cycleEnd() - ACTION_TOLERANCE) {
			// The shooter's client finished working the action a moment before us.
			state = state.withSpent(false).withoutCycle();
		}
		ReloadResult check = checkReload(player, gun, state, level.registryAccess());
		if (check != ReloadResult.STARTED) {
			return check;
		}
		// Opening the action to load also throws out a spent case.
		GunItem.setState(stack, state.withSpent(false).withReload(now, now + gun.reload().ticks(), 0));
		playCues(level, player, gun.reload().sounds(), 0);
		return ReloadResult.STARTED;
	}

	/** Whether a reload could start now. Shared with the client, which predicts its own reloads. */
	public static ReloadResult checkReload(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		if (state.reloading()) {
			return ReloadResult.ALREADY_RELOADING;
		}
		if (state.cycling()) {
			return ReloadResult.CYCLING;
		}
		if (state.rounds() >= gun.capacity()) {
			return ReloadResult.FULL;
		}
		if (findAmmo(player, gun, state, registries).isEmpty()) {
			return ReloadResult.NO_AMMO;
		}
		return ReloadResult.STARTED;
	}

	/** Called every server tick for each gun in a player's inventory. */
	public static void inventoryTick(Player player, ItemStack stack, ServerLevel level, boolean selected) {
		Optional<GunDefinition> maybeGun = GunItem.definition(stack, level.registryAccess());
		if (maybeGun.isEmpty()) {
			return;
		}
		GunDefinition gun = maybeGun.get();
		GunState state = GunItem.state(stack);
		boolean spent = state.spent() && gun.manualAction();
		if (state.capacity() != gun.capacity() || state.spent() != spent) {
			// Keeps the client's ammo bar right, also after a datapack changes the capacity (or
			// takes away a manual action that still held a case).
			state = state.withCapacity(gun.capacity()).withSpent(spent);
			GunItem.setState(stack, state);
		}
		long now = level.getGameTime();
		if (state.cycling()) {
			if (!selected) {
				// Put away mid-way: the case stays in, so the action needs working again.
				state = state.withoutCycle();
				GunItem.setState(stack, state);
			} else {
				long elapsed = now - state.cycleStart();
				if (elapsed >= 1) {
					playCues(level, player, gun.action().sounds(), elapsed);
				}
				if (now >= state.cycleEnd()) {
					state = state.withSpent(false).withoutCycle();
					GunItem.setState(stack, state);
				}
			}
		}
		if (!state.reloading()) {
			return;
		}
		if (!selected) {
			GunItem.setState(stack, state.withoutReload());
			return;
		}
		long elapsed = now - state.reloadStart();
		if (elapsed >= 1) {
			// Tick 0 cues were played when the step started.
			playCues(level, player, gun.reload().soundsFor(state.reloadStep()), elapsed);
		}
		if (now >= state.reloadEnd()) {
			finishReloadStep(player, stack, level, gun, state);
		}
	}

	private static void finishReloadStep(Player player, ItemStack stack, ServerLevel level, GunDefinition gun, GunState state) {
		long now = level.getGameTime();
		if (state.inEndStep()) {
			GunItem.setState(stack, state.withoutReload());
			return;
		}
		boolean perRound = gun.reload().mode() == GunDefinition.ReloadMode.PER_ROUND;
		GunState next = state;
		int loaded = 0;
		Optional<AmmoMatch> match = findAmmo(player, gun, state, level.registryAccess());
		if (match.isPresent()) {
			AmmoMatch ammo = match.get();
			loaded = ammo.take(perRound ? 1 : gun.capacity() - state.rounds());
			next = state.withRoundsLoaded(ammo.key(), loaded);
		}
		if (perRound && loaded > 0 && next.rounds() < gun.capacity() && findAmmo(player, gun, next, level.registryAccess()).isPresent()) {
			GunItem.setState(stack, next.withReload(now, now + gun.reload().roundTicks(), state.reloadStep() + 1));
			playCues(level, player, gun.reload().roundSounds(), 0);
		} else if (gun.reloadEndsWithStep()) {
			// Last round in (or out of ammo): close up.
			startEndStep(level, player, stack, gun, next, now);
		} else {
			GunItem.setState(stack, next.withoutReload());
		}
	}

	private static void startEndStep(ServerLevel level, Player player, ItemStack stack, GunDefinition gun, GunState state, long now) {
		GunItem.setState(stack, state.withReload(now, now + gun.reload().endTicks(), GunState.END_STEP));
		playCues(level, player, gun.reload().endSounds(), 0);
	}

	/**
	 * An ammo type the player can load, and the stack it comes from (empty for players with
	 * infinite materials, who load for free).
	 */
	public record AmmoMatch(ResourceKey<AmmoDefinition> key, Optional<ItemStack> source) {
		/** Takes up to {@code wanted} rounds and returns how many were taken. */
		int take(int wanted) {
			if (this.source.isEmpty()) {
				return wanted;
			}
			ItemStack from = this.source.get();
			int taken = Math.min(wanted, from.getCount());
			from.shrink(taken);
			return taken;
		}
	}

	/**
	 * Finds ammo for a reload: the ammo type the player selected if they have some, else the first
	 * type, in the definition's order, found in the inventory. Rounds of any type go on top of what
	 * is already loaded. Players with infinite materials (creative) load the selected type, or else
	 * the first type, for free.
	 */
	public static Optional<AmmoMatch> findAmmo(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		Optional<ResourceKey<AmmoDefinition>> selected = selectedAmmo(gun, state);
		if (player.hasInfiniteMaterials() && selected.isPresent()) {
			return Optional.of(new AmmoMatch(selected.get(), Optional.empty()));
		}
		for (ResourceKey<AmmoDefinition> key : reloadOrder(gun, selected)) {
			Optional<ItemStack> source = TffRegistries.ammo(registries, key).flatMap(ammo -> findStack(player.getInventory(), ammo));
			if (source.isPresent()) {
				return Optional.of(new AmmoMatch(key, player.hasInfiniteMaterials() ? Optional.empty() : source));
			}
		}
		if (player.hasInfiniteMaterials()) {
			return Optional.of(new AmmoMatch(gun.ammo().getFirst(), Optional.empty()));
		}
		return Optional.empty();
	}

	/** The ammo type the player selected for {@code gun}, if the gun still takes it. */
	public static Optional<ResourceKey<AmmoDefinition>> selectedAmmo(GunDefinition gun, GunState state) {
		return state.selectedAmmo().filter(gun.ammo()::contains);
	}

	/** Ammo types in the order a reload tries them: the selected type first, then the definition's order. */
	private static List<ResourceKey<AmmoDefinition>> reloadOrder(GunDefinition gun, Optional<ResourceKey<AmmoDefinition>> selected) {
		if (selected.isEmpty()) {
			return gun.ammo();
		}
		List<ResourceKey<AmmoDefinition>> order = new ArrayList<>(gun.ammo().size());
		order.add(selected.get());
		for (ResourceKey<AmmoDefinition> key : gun.ammo()) {
			if (!key.equals(selected.get())) {
				order.add(key);
			}
		}
		return order;
	}

	private static Optional<ItemStack> findStack(Inventory inventory, AmmoDefinition ammo) {
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			if (!candidate.isEmpty() && ammo.matches(candidate)) {
				return Optional.of(candidate);
			}
		}
		return Optional.empty();
	}

	/** Rounds of {@code ammo} in the player's inventory. */
	public static int countAmmo(Player player, AmmoDefinition ammo) {
		Inventory inventory = player.getInventory();
		int count = 0;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			if (!candidate.isEmpty() && ammo.matches(candidate)) {
				count += candidate.getCount();
			}
		}
		return count;
	}

	/**
	 * The ammo type the switch-ammo key moves to: the next one after the one reloads load now, in
	 * the definition's order, skipping types the player has none of. Players with none of any type,
	 * or with infinite materials, go through every type the gun takes.
	 */
	public static ResourceKey<AmmoDefinition> nextAmmo(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		List<ResourceKey<AmmoDefinition>> types = gun.ammo();
		ResourceKey<AmmoDefinition> current = selectedAmmo(gun, state)
			.or(() -> findAmmo(player, gun, state, registries).map(AmmoMatch::key))
			.orElse(types.getFirst());
		boolean anyAtHand = !player.hasInfiniteMaterials() && types.stream().anyMatch(key -> atHand(player, registries, key));
		int from = Math.max(0, types.indexOf(current));
		for (int step = 1; step <= types.size(); step++) {
			ResourceKey<AmmoDefinition> candidate = types.get((from + step) % types.size());
			if (TffRegistries.ammo(registries, candidate).isPresent() && (!anyAtHand || atHand(player, registries, candidate))) {
				return candidate;
			}
		}
		return current;
	}

	private static boolean atHand(Player player, HolderLookup.Provider registries, ResourceKey<AmmoDefinition> key) {
		return TffRegistries.ammo(registries, key).flatMap(ammo -> findStack(player.getInventory(), ammo)).isPresent();
	}

	/**
	 * Selects the ammo type reloads of the main-hand gun load first. Rounds already loaded stay;
	 * a round-by-round reload under way switches for the rounds still to come.
	 *
	 * @return whether the gun takes {@code ammo} (nothing changes if not)
	 */
	public static boolean selectAmmo(Player player, ResourceKey<AmmoDefinition> ammo) {
		if (!(player.level() instanceof ServerLevel level)) {
			return false;
		}
		ItemStack stack = player.getMainHandItem();
		Optional<GunDefinition> gun = GunItem.isGun(stack) ? GunItem.definition(stack, level.registryAccess()) : Optional.empty();
		if (gun.isEmpty() || !gun.get().ammo().contains(ammo) || player.isSpectator()) {
			return false;
		}
		GunState state = GunItem.state(stack);
		if (!state.selectedAmmo().equals(Optional.of(ammo))) {
			GunItem.setState(stack, state.withSelectedAmmo(Optional.of(ammo)));
		}
		return true;
	}

	private static void playCues(ServerLevel level, Player player, List<SoundCue> cues, long tick) {
		for (SoundCue cue : SoundCue.at(cues, tick)) {
			playToOthers(level, player, cue.sound(), cue.volume(), cue.pitch());
		}
	}

	/** Plays a sound at the player for everyone nearby except the player, whose client plays it already. */
	private static void playToOthers(ServerLevel level, Player player, Holder<SoundEvent> sound, float volume, float pitch) {
		level.playSound(player, player.getX(), player.getY(), player.getZ(), sound, SoundSource.PLAYERS, volume,
			pitch * (1.0f + Mth.randomBetween(player.getRandom(), -0.04f, 0.04f)));
	}
}
