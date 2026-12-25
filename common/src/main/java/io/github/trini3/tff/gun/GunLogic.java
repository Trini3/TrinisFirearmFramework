package io.github.trini3.tff.gun;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.api.ProjectileBehavior;
import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.MagazineDefinition;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.data.SoundCue;
import io.github.trini3.tff.projectile.BulletEntity;
import io.github.trini3.tff.registry.TffComponents;
import io.github.trini3.tff.registry.TffEntities;
import io.github.trini3.tff.registry.TffRegistries;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.ByIdMap;
import net.minecraft.util.Mth;
import net.minecraft.util.Prediction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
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
		Optional<Round> round = state.round();
		Optional<AmmoDefinition> ammo = round.flatMap(top -> TffRegistries.ammo(level.registryAccess(), top.ammo()));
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
		spawnProjectiles(level, player, stack, gun, round.get(), ammo.get(), yRot, xRot, aiming);
		gun.sounds().fire().ifPresent(sound -> playToOthers(level, player, sound, 1f, 1f));
		muzzleSmokeForOthers(level, player, gun, yRot, xRot, aiming);
		return FireResult.FIRED;
	}

	private static void spawnProjectiles(ServerLevel level, Player player, ItemStack stack, GunDefinition gun, Round round,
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
				spawnBullet(level, player, gun, round, ammo, behavior, origin, GunMath.spread(aim, spread, random.nextDouble(), random.nextDouble()), speed);
			}
			return;
		}
		// A pattern keeps its shape; the spread only moves where the whole pattern lands.
		Vec3 centre = GunMath.spread(aim, spread, random.nextDouble(), random.nextDouble());
		Vec3 right = GunMath.viewRight(yRot);
		Vec3 up = GunMath.viewUp(xRot, yRot);
		for (Vec2 point : pattern) {
			spawnBullet(level, player, gun, round, ammo, behavior, origin, GunMath.offset(centre, right, up, point.x, point.y), speed);
		}
	}

	private static void spawnBullet(ServerLevel level, Player player, GunDefinition gun, Round round, AmmoDefinition ammo,
									ProjectileBehavior behavior, Vec3 origin, Vec3 dir, float speed) {
		// Tracers are their own entity type: clients draw them, and track them from further away.
		BulletEntity bullet = new BulletEntity(ammo.tracer().isPresent() ? TffEntities.TRACER.get() : TffEntities.BULLET.get(), level);
		bullet.setOwner(player);
		bullet.configure(round.ammo(), ammo, behavior, gun.damageMultiplier(), origin);
		bullet.setTracerColor(round.color());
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
		GunState state = syncFeed(player, gun, GunItem.state(stack), level.registryAccess());
		long now = level.getGameTime();
		if (state.cycling() && now >= state.cycleEnd() - ACTION_TOLERANCE) {
			// The shooter's client finished working the action a moment before us.
			state = state.withSpent(false).withoutCycle();
		}
		ReloadResult check = checkReload(player, gun, state, level.registryAccess());
		if (check != ReloadResult.STARTED) {
			return check;
		}
		// An empty reload (nothing chambered) also has to chamber a round, so it can take longer.
		boolean empty = !chambered(gun, state);
		// Opening the action to load also throws out a spent case.
		GunItem.setState(stack, state.withSpent(false).withReload(now, now + gun.reload().ticksFor(empty), 0, empty));
		playCues(level, player, gun.reload().soundsFor(0, empty), 0);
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
		if (state.magazineFed()) {
			if (findMagazine(player, gun, state, registries).isPresent()) {
				return ReloadResult.STARTED;
			}
			int inMagazine = magazineRounds(gun, state);
			boolean full = state.magazine().flatMap(key -> TffRegistries.magazine(registries, key)).map(m -> inMagazine >= m.capacity()).orElse(false);
			return full ? ReloadResult.FULL : ReloadResult.NO_AMMO;
		}
		if (state.rounds() >= gun.capacity()) {
			return ReloadResult.FULL;
		}
		if (findAmmo(player, gun, state, registries).isEmpty()) {
			return ReloadResult.NO_AMMO;
		}
		return ReloadResult.STARTED;
	}

	/**
	 * Whether the server feeds {@code gun} from detachable magazines: its definition asks for them
	 * and the config ({@code magazines} in {@code config/tff.json}) allows them. Server side; the
	 * client reads {@link GunState#magazineFed()} instead.
	 */
	public static boolean usesMagazines(GunDefinition gun) {
		return gun.wantsMagazines() && TffConfig.get().magazines();
	}

	/**
	 * Rounds the gun holds when full right now. Loaded from the inventory, that is the definition's
	 * {@code capacity}; fed by magazines, the capacity of the magazine in it (0 with none) plus one
	 * for the chamber, if the gun has one.
	 */
	public static int capacity(GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		if (!state.magazineFed()) {
			return gun.capacity();
		}
		int magazine = state.magazine().flatMap(key -> TffRegistries.magazine(registries, key)).map(MagazineDefinition::capacity).orElse(0);
		return magazine + (gun.feed().chamber() ? 1 : 0);
	}

	/**
	 * Whether the gun has a live round chambered, ready to fire: it holds rounds and its manual
	 * action (if any) doesn't hold a spent case. A reload of a gun without one is an empty reload.
	 */
	public static boolean chambered(GunDefinition gun, GunState state) {
		return state.rounds() > 0 && !(state.spent() && gun.manualAction());
	}

	/**
	 * Rounds in the gun's magazine: all loaded rounds, less the chambered one for a gun fed by
	 * magazines that has a chamber. The top loaded round is the chambered one.
	 */
	public static int magazineRounds(GunDefinition gun, GunState state) {
		return state.rounds() - (state.magazineFed() && gun.feed().chamber() && chambered(gun, state) ? 1 : 0);
	}

	/**
	 * Places a load plan counts for: the gun's capacity, or for a gun fed by magazines the capacity of
	 * the magazine in it (else of its first magazine), since plans then say how magazines are filled.
	 */
	public static int planCapacity(GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		if (!state.magazineFed()) {
			return gun.capacity();
		}
		return state.magazine().or(() -> gun.feed().magazines().stream().findFirst())
			.flatMap(key -> TffRegistries.magazine(registries, key)).map(MagazineDefinition::capacity).orElse(gun.capacity());
	}

	/**
	 * {@code state} with the feed mode and capacity the server wants for {@code gun} now. When the
	 * feed changes (the config turned magazines on or off), rounds that no longer fit and a magazine
	 * the gun no longer uses go back to the player, so nothing is lost.
	 */
	private static GunState syncFeed(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		boolean fed = usesMagazines(gun);
		GunState next = state.withMagazineFed(fed);
		if (!fed && next.magazine().isPresent()) {
			// Magazines turned off: the rounds stay in the gun, the empty magazine goes back.
			next.magazine().flatMap(key -> TffRegistries.magazine(registries, key)).ifPresent(magazine -> give(player, new ItemStack(magazine.item())));
			next = next.withMagazine(Optional.empty());
		}
		int capacity = capacity(gun, next, registries);
		if (next.rounds() > capacity && state.magazineFed() != fed) {
			// Loose rounds that no fitted magazine holds go back as ammo.
			returnRounds(player, next.loaded(), next.rounds() - capacity, registries);
		}
		return next.withCapacity(capacity);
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
		if (state.capacity() != capacity(gun, state, level.registryAccess()) || state.spent() != spent || state.magazineFed() != usesMagazines(gun)
			|| (!state.magazineFed() && state.magazine().isPresent())) {
			// Keeps the client's ammo bar and feed mode right, also after a datapack changes the
			// capacity (or takes away a manual action that still held a case) or the config turns
			// magazines on or off.
			state = syncFeed(player, gun, state, level.registryAccess()).withSpent(spent);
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
			playCues(level, player, gun.reload().soundsFor(state.reloadStep(), state.reloadEmpty()), elapsed);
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
		if (state.magazineFed()) {
			GunItem.setState(stack, swapMagazine(player, gun, state, level).withoutReload());
			return;
		}
		boolean perRound = gun.reload().mode() == GunDefinition.ReloadMode.PER_ROUND;
		GunState next = loadRounds(player, gun, state, perRound ? 1 : gun.capacity() - state.rounds(), level.registryAccess());
		int loaded = next.rounds() - state.rounds();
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
	 * Loads up to {@code count} rounds on top of what {@code state} holds, each place getting the
	 * round the gun's load plan wants there (or what {@link #findAmmo} finds instead), taken one at
	 * a time from the player's inventory, so one reload can load rounds from several stacks.
	 *
	 * @return the state with the rounds loaded (unchanged if the player had none)
	 */
	private static GunState loadRounds(Player player, GunDefinition gun, GunState state, int count, HolderLookup.Provider registries) {
		LoadPlan plan = planFor(gun, state.plan(), registries);
		List<Round> loaded = new ArrayList<>(Math.max(0, count));
		for (int position = state.rounds(); loaded.size() < count && position < gun.capacity(); position++) {
			Optional<AmmoMatch> match = findAmmo(player, gun, plan, position, registries);
			if (match.isEmpty()) {
				break;
			}
			match.get().take();
			loaded.add(match.get().round());
		}
		return state.withRoundsLoaded(loaded);
	}

	/**
	 * A kind of round the player can load, and the stack it comes from (empty for players with
	 * infinite materials, who load for free).
	 */
	public record AmmoMatch(Round round, Optional<ItemStack> source) {
		public ResourceKey<AmmoDefinition> key() {
			return this.round.ammo();
		}

		/** Takes one round from the stack. */
		void take() {
			this.source.ifPresent(from -> from.shrink(1));
		}
	}

	/** Finds the round the next reload step loads first (see {@link #findAmmo(Player, GunDefinition, LoadPlan, int, HolderLookup.Provider)}). */
	public static Optional<AmmoMatch> findAmmo(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		return findAmmo(player, gun, planFor(gun, state.plan(), registries), state.rounds(), registries);
	}

	/**
	 * Finds ammo for place {@code position} of the gun (0 = the bottom). The load plan says which
	 * round goes there; when the player has none of it, the first of these that they have goes
	 * instead, so a reload never stops while they have ammo the gun takes:
	 * <ol>
	 *   <li>the round the plan wants</li>
	 *   <li>its ammo type in another colour (its own colour first)</li>
	 *   <li>the plan's other kinds of round, in plan order</li>
	 *   <li>their ammo types in any colour</li>
	 *   <li>any ammo type the gun takes, in the definition's order (each in its own colour first)</li>
	 * </ol>
	 * Players with infinite materials (creative) load exactly what the plan wants, for free; with
	 * the default plan they load what they carry, or else the gun's first ammo type.
	 */
	public static Optional<AmmoMatch> findAmmo(Player player, GunDefinition gun, LoadPlan plan, int position, HolderLookup.Provider registries) {
		return findAmmo(player, gun.ammo(), plan, position, gun.capacity(), registries);
	}

	/**
	 * Finds ammo for place {@code position} of something holding {@code capacity} rounds of the
	 * {@code accepted} ammo types (a gun, or a magazine being filled), as described for
	 * {@link #findAmmo(Player, GunDefinition, LoadPlan, int, HolderLookup.Provider)}. Rounds of the
	 * plan that aren't accepted are passed over, and so are ammo types that no installed pack
	 * brings: a gun may list those too (see {@code docs/SHARED_AMMO.md}).
	 */
	public static Optional<AmmoMatch> findAmmo(Player player, List<ResourceKey<AmmoDefinition>> accepted, LoadPlan plan, int position, int capacity,
											   HolderLookup.Provider registries) {
		List<ResourceKey<AmmoDefinition>> usable = accepted.stream().filter(key -> TffRegistries.ammo(registries, key).isPresent()).toList();
		if (usable.isEmpty()) {
			return Optional.empty();
		}
		Optional<Round> wanted = plan.at(position, capacity).filter(round -> usable.contains(round.ammo()));
		boolean free = player.hasInfiniteMaterials();
		if (free && wanted.isPresent()) {
			return Optional.of(new AmmoMatch(wanted.get(), Optional.empty()));
		}
		Optional<AmmoMatch> found = searchAmmo(player.getInventory(), usable, plan, wanted, registries);
		if (found.isPresent()) {
			return free ? Optional.of(new AmmoMatch(found.get().round(), Optional.empty())) : found;
		}
		return free ? Optional.of(new AmmoMatch(new Round(usable.getFirst()), Optional.empty())) : Optional.empty();
	}

	private static Optional<AmmoMatch> searchAmmo(Inventory inventory, List<ResourceKey<AmmoDefinition>> accepted, LoadPlan plan, Optional<Round> wanted,
												  HolderLookup.Provider registries) {
		if (wanted.isPresent()) {
			Optional<AmmoMatch> match = findExact(inventory, wanted.get(), registries).or(() -> findAnyColor(inventory, wanted.get().ammo(), registries));
			if (match.isPresent()) {
				return match;
			}
		}
		for (Round kind : plan.kinds()) {
			if (!accepted.contains(kind.ammo())) {
				continue;
			}
			Optional<AmmoMatch> match = findExact(inventory, kind, registries);
			if (match.isPresent()) {
				return match;
			}
		}
		for (ResourceKey<AmmoDefinition> key : plan.ammoTypes()) {
			if (!accepted.contains(key)) {
				continue;
			}
			Optional<AmmoMatch> match = findAnyColor(inventory, key, registries);
			if (match.isPresent()) {
				return match;
			}
		}
		for (ResourceKey<AmmoDefinition> key : accepted) {
			Optional<AmmoMatch> match = findAnyColor(inventory, key, registries);
			if (match.isPresent()) {
				return match;
			}
		}
		return Optional.empty();
	}

	/** A stack of exactly {@code round}. */
	private static Optional<AmmoMatch> findExact(Inventory inventory, Round round, HolderLookup.Provider registries) {
		Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, round.ammo());
		if (ammo.isEmpty()) {
			return Optional.empty();
		}
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			if (!candidate.isEmpty() && ammo.get().matches(candidate) && roundOf(round.ammo(), ammo.get(), candidate).equals(round)) {
				return Optional.of(new AmmoMatch(round, Optional.of(candidate)));
			}
		}
		return Optional.empty();
	}

	/** A stack of {@code key} in its own colour, or else in any colour. */
	private static Optional<AmmoMatch> findAnyColor(Inventory inventory, ResourceKey<AmmoDefinition> key, HolderLookup.Provider registries) {
		Optional<AmmoMatch> own = findExact(inventory, new Round(key), registries);
		if (own.isPresent()) {
			return own;
		}
		Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, key);
		if (ammo.isEmpty()) {
			return Optional.empty();
		}
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			if (!candidate.isEmpty() && ammo.get().matches(candidate)) {
				return Optional.of(new AmmoMatch(roundOf(key, ammo.get(), candidate), Optional.of(candidate)));
			}
		}
		return Optional.empty();
	}

	/**
	 * The kind of round {@code stack} holds as ammo {@code key}: tracer ammo burns in the colour of
	 * the stack's {@code minecraft:dyed_color} component, if it has one.
	 */
	public static Round roundOf(ResourceKey<AmmoDefinition> key, AmmoDefinition ammo, ItemStack stack) {
		DyedItemColor dyed = stack.get(DataComponents.DYED_COLOR);
		return new Round(key, ownColor(ammo, dyed == null ? Optional.empty() : Optional.of(dyed.rgb())));
	}

	/**
	 * {@code color} as the colour of a round of {@code ammo}: only tracer ammo has colours, and the
	 * ammo's own colour counts as none, so equal rounds compare equal.
	 */
	public static Optional<Integer> ownColor(AmmoDefinition ammo, Optional<Integer> color) {
		if (ammo.tracer().isEmpty()) {
			return Optional.empty();
		}
		int own = ammo.tracer().get().rgb();
		return color.map(rgb -> rgb & 0xFFFFFF).filter(rgb -> rgb != own);
	}

	/** An item stack of {@code round} (the ammo's item, coloured), for icons; empty if the ammo is unknown. */
	public static ItemStack stackOf(HolderLookup.Provider registries, Round round) {
		return TffRegistries.ammo(registries, round.ammo()).map(ammo -> {
			ItemStack stack = new ItemStack(ammo.item());
			round.color().ifPresent(rgb -> stack.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb)));
			return stack;
		}).orElse(ItemStack.EMPTY);
	}

	/**
	 * {@code plan} as far as {@code gun} can still load its rounds: rounds of ammo types the gun no
	 * longer takes (a datapack changed it) or that no longer exist (the pack that brought them was
	 * removed) are left out, and a plan left with none is the default.
	 */
	public static LoadPlan planFor(GunDefinition gun, LoadPlan plan, HolderLookup.Provider registries) {
		Predicate<Round> loads = round -> gun.ammo().contains(round.ammo()) && TffRegistries.ammo(registries, round.ammo()).isPresent();
		return plan.rounds().stream().allMatch(loads) ? plan : new LoadPlan(plan.rounds().stream().filter(loads).toList());
	}

	/**
	 * {@code plan} checked for {@code gun}, as the shooter's client sent it: every round must be of
	 * an ammo type the gun takes, and the plan no longer than the gun holds. Colours are tidied
	 * (see {@link #ownColor}) and a plan that repeats itself is shortened.
	 *
	 * @return the plan to use, or empty if the gun can't use it
	 */
	public static Optional<LoadPlan> checkPlan(GunDefinition gun, LoadPlan plan, HolderLookup.Provider registries) {
		if (plan.size() > gun.capacity()) {
			return Optional.empty();
		}
		List<Round> rounds = new ArrayList<>(plan.size());
		for (Round round : plan.rounds()) {
			Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, round.ammo());
			if (!gun.ammo().contains(round.ammo()) || ammo.isEmpty()) {
				return Optional.empty();
			}
			rounds.add(round.withColor(ownColor(ammo.get(), round.color())));
		}
		return Optional.of(new LoadPlan(rounds).simplified());
	}

	/**
	 * Sets the load plan of the main-hand gun. Rounds already loaded stay; a round-by-round reload
	 * under way loads the rest by the new plan.
	 *
	 * @param custom whether the plan is the shooter's own, from the load plan screen: it is then
	 *               also kept as the gun's {@linkplain GunState#customPlan() custom plan}
	 * @return whether the gun can use the plan (nothing changes if not)
	 */
	public static boolean setLoadPlan(Player player, LoadPlan plan, boolean custom) {
		if (!(player.level() instanceof ServerLevel level)) {
			return false;
		}
		ItemStack stack = player.getMainHandItem();
		Optional<GunDefinition> gun = GunItem.isGun(stack) ? GunItem.definition(stack, level.registryAccess()) : Optional.empty();
		if (gun.isEmpty() || player.isSpectator()) {
			return false;
		}
		Optional<LoadPlan> checked = checkPlan(gun.get(), plan, level.registryAccess());
		if (checked.isEmpty()) {
			return false;
		}
		GunState state = GunItem.state(stack);
		GunState next = state.withPlan(checked.get());
		if (custom) {
			next = next.withCustomPlan(checked.get());
		}
		if (!next.equals(state)) {
			GunItem.setState(stack, next);
		}
		return true;
	}

	/**
	 * A magazine a reload can swap in, and the stack it comes from (empty for players with infinite
	 * materials, who get a free magazine loaded by the gun's plan when they carry none).
	 */
	public record MagazineMatch(ResourceKey<MagazineDefinition> key, MagazineDefinition magazine, MagazineContents contents, Optional<ItemStack> source) {}

	/**
	 * Finds the magazine the next reload of {@code gun} swaps in: of the magazines in the player's
	 * inventory that the gun takes and that hold only ammo it fires, the one with the most rounds,
	 * as long as that is more than the magazine in the gun still holds (ties go to the earlier
	 * magazine in the gun's list, then the earlier inventory slot). Empty magazines are never
	 * swapped in.
	 */
	public static Optional<MagazineMatch> findMagazine(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		int inGun = state.magazine().isPresent() ? magazineRounds(gun, state) : 0;
		Inventory inventory = player.getInventory();
		Optional<MagazineMatch> best = Optional.empty();
		int bestRank = Integer.MAX_VALUE;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			Optional<Holder.Reference<MagazineDefinition>> magazine = TffRegistries.magazineFor(registries, candidate);
			if (magazine.isEmpty()) {
				continue;
			}
			ResourceKey<MagazineDefinition> key = magazine.get().key();
			int rank = gun.feed().magazines().indexOf(key);
			MagazineContents contents = candidate.getOrDefault(TffComponents.MAGAZINE_CONTENTS.get(), MagazineContents.EMPTY);
			if (rank < 0 || contents.rounds() <= inGun || !firesAll(gun, contents)) {
				continue;
			}
			int bestRounds = best.map(match -> match.contents().rounds()).orElse(0);
			if (contents.rounds() > bestRounds || (contents.rounds() == bestRounds && rank < bestRank)) {
				best = Optional.of(new MagazineMatch(key, magazine.get().value(), contents, Optional.of(candidate)));
				bestRank = rank;
			}
		}
		if (best.isPresent() || !player.hasInfiniteMaterials()) {
			return best;
		}
		// Creative: a free magazine of the gun's first type, loaded by its plan.
		ResourceKey<MagazineDefinition> key = gun.feed().magazines().getFirst();
		Optional<MagazineDefinition> magazine = TffRegistries.magazine(registries, key);
		if (magazine.isEmpty() || magazine.get().capacity() <= inGun) {
			return Optional.empty();
		}
		MagazineContents contents = fillFree(player, gun, state, magazine.get(), registries);
		return contents.rounds() > inGun ? Optional.of(new MagazineMatch(key, magazine.get(), contents, Optional.empty())) : Optional.empty();
	}

	/** Whether {@code gun} fires every round in {@code contents}. */
	static boolean firesAll(GunDefinition gun, MagazineContents contents) {
		for (GunState.Rounds run : contents.loaded()) {
			if (!gun.ammo().contains(run.ammo())) {
				return false;
			}
		}
		return true;
	}

	/** A full {@code magazine}, loaded by the gun's plan, for players with infinite materials. */
	private static MagazineContents fillFree(Player player, GunDefinition gun, GunState state, MagazineDefinition magazine, HolderLookup.Provider registries) {
		List<ResourceKey<AmmoDefinition>> accepted = acceptedBy(gun, magazine);
		LoadPlan plan = planFor(gun, state.plan(), registries);
		List<Round> rounds = new ArrayList<>(magazine.capacity());
		for (int position = 0; position < magazine.capacity(); position++) {
			Optional<AmmoMatch> match = findAmmo(player, accepted, plan, position, magazine.capacity(), registries);
			if (match.isEmpty()) {
				break;
			}
			rounds.add(match.get().round());
		}
		return MagazineContents.EMPTY.with(rounds);
	}

	/** Ammo types both {@code gun} and {@code magazine} take, in the magazine's order. */
	public static List<ResourceKey<AmmoDefinition>> acceptedBy(GunDefinition gun, MagazineDefinition magazine) {
		return magazine.ammo().stream().filter(gun.ammo()::contains).toList();
	}

	/**
	 * Ends a magazine reload: the magazine in the gun comes out (keeping the rounds it still holds)
	 * and the one {@link #findMagazine} finds goes in. A reload that started with a round chambered
	 * keeps it, on top of the new magazine; an empty reload chambers the new magazine's top round.
	 *
	 * @return the gun's state with the new magazine (unchanged if there is none to swap in)
	 */
	private static GunState swapMagazine(Player player, GunDefinition gun, GunState state, ServerLevel level) {
		HolderLookup.Provider registries = level.registryAccess();
		Optional<MagazineMatch> incoming = findMagazine(player, gun, state, registries);
		if (incoming.isEmpty()) {
			return state;
		}
		boolean keepChambered = gun.feed().chamber() && !state.reloadEmpty() && state.rounds() > 0;
		List<GunState.Rounds> outgoing = state.below(keepChambered ? 1 : 0);
		List<GunState.Rounds> next = new ArrayList<>(incoming.get().contents().loaded());
		if (keepChambered) {
			next.add(new GunState.Rounds(state.round().orElseThrow(), 1));
		}
		// Take the new magazine first, so the old one can go into the slot it leaves.
		boolean free = incoming.get().source().isEmpty();
		incoming.get().source().ifPresent(source -> source.shrink(1));
		Optional<MagazineDefinition> old = state.magazine().flatMap(key -> TffRegistries.magazine(registries, key));
		if (old.isPresent()) {
			if (!free) {
				ItemStack ejected = new ItemStack(old.get().item());
				ejected.set(TffComponents.MAGAZINE_CONTENTS.get(), new MagazineContents(outgoing));
				eject(player, gun, ejected);
			}
		} else if (!outgoing.isEmpty() && !free) {
			// Loose rounds without a magazine (the config just turned magazines on) go back as ammo.
			int count = 0;
			for (GunState.Rounds run : outgoing) {
				count += run.count();
			}
			returnRounds(player, outgoing, count, registries);
		}
		incoming.get().magazine().swapSound().ifPresent(sound -> level.playSound(null, player.getX(), player.getY(), player.getZ(), sound,
			SoundSource.PLAYERS, 0.8f, 1f));
		GunState swapped = state.withMagazine(Optional.of(incoming.get().key())).withLoadedRounds(next);
		return swapped.withCapacity(capacity(gun, swapped, registries));
	}

	/** Puts a magazine taken out of the gun where the gun's {@code feed.eject} says. */
	private static void eject(Player player, GunDefinition gun, ItemStack magazine) {
		if (gun.feed().eject() == GunDefinition.Eject.GROUND) {
			player.drop(magazine, false, Prediction.SERVER_ONLY);
		} else {
			give(player, magazine);
		}
	}

	/** Gives {@code stack} to the player, dropping it at their feet if their inventory is full. */
	private static void give(Player player, ItemStack stack) {
		if (!player.getInventory().add(stack) && !stack.isEmpty()) {
			player.drop(stack, false, Prediction.SERVER_ONLY);
		}
	}

	/** Gives back the top {@code count} rounds of {@code runs} (bottom first) as ammo items. */
	private static void returnRounds(Player player, List<GunState.Rounds> runs, int count, HolderLookup.Provider registries) {
		int left = count;
		for (int i = runs.size() - 1; i >= 0 && left > 0; i--) {
			GunState.Rounds run = runs.get(i);
			int n = Math.min(left, run.count());
			left -= n;
			ItemStack stack = stackOf(registries, run.round());
			if (stack.isEmpty()) {
				continue;
			}
			int max = stack.getMaxStackSize();
			for (int given = 0; given < n; given += max) {
				give(player, stack.copyWithCount(Math.min(max, n - given)));
			}
		}
	}

	/** Rounds of {@code ammo} in the player's inventory, in any colour. */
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

	/** Rounds of exactly {@code round} (ammo type and colour) in the player's inventory. */
	public static int countRounds(Player player, HolderLookup.Provider registries, Round round) {
		Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, round.ammo());
		if (ammo.isEmpty()) {
			return 0;
		}
		Inventory inventory = player.getInventory();
		int count = 0;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			if (!candidate.isEmpty() && ammo.get().matches(candidate) && roundOf(round.ammo(), ammo.get(), candidate).equals(round)) {
				count += candidate.getCount();
			}
		}
		return count;
	}

	/**
	 * The kinds of round the player carries that {@code gun} takes: each ammo type in the
	 * definition's order, its own colour first, then its other colours in inventory order.
	 */
	public static List<Round> kindsAtHand(Player player, GunDefinition gun, HolderLookup.Provider registries) {
		Inventory inventory = player.getInventory();
		List<Round> kinds = new ArrayList<>();
		for (ResourceKey<AmmoDefinition> key : gun.ammo()) {
			Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, key);
			if (ammo.isEmpty()) {
				continue;
			}
			List<Round> ofType = new ArrayList<>();
			for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
				ItemStack candidate = inventory.getItem(slot);
				if (!candidate.isEmpty() && ammo.get().matches(candidate)) {
					Round round = roundOf(key, ammo.get(), candidate);
					if (!ofType.contains(round)) {
						ofType.add(round);
					}
				}
			}
			ofType.sort(Comparator.comparing(round -> round.color().isPresent()));
			kinds.addAll(ofType);
		}
		return kinds;
	}

	/**
	 * Every kind of round {@code gun} offers: each ammo type in the definition's order, in its own
	 * colour, then (for tracer ammo) in each of its {@linkplain AmmoDefinition.Tracer#colors() colours}.
	 */
	public static List<Round> allKinds(GunDefinition gun, HolderLookup.Provider registries) {
		List<Round> kinds = new ArrayList<>();
		for (ResourceKey<AmmoDefinition> key : gun.ammo()) {
			Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, key);
			if (ammo.isEmpty()) {
				continue;
			}
			kinds.add(new Round(key));
			ammo.get().tracer().ifPresent(tracer -> {
				for (int rgb : tracer.colors()) {
					Round round = new Round(key, ownColor(ammo.get(), Optional.of(rgb)));
					if (!kinds.contains(round)) {
						kinds.add(round);
					}
				}
			});
		}
		return kinds;
	}

	/**
	 * The plans the switch-ammo key goes through, in order: one plan for each kind of round the
	 * player carries (see {@link #kindsAtHand}), then the gun's ready-made loads whose ammo types
	 * they all carry, then the player's custom plan, if they made one. Players who carry none of the
	 * gun's ammo, or have infinite materials, go through every kind the gun offers (see
	 * {@link #allKinds}) and every ready-made load whose ammo exists.
	 */
	public static List<LoadPlan> planOptions(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		List<Round> atHand = player.hasInfiniteMaterials() ? List.of() : kindsAtHand(player, gun, registries);
		boolean anyAtHand = !atHand.isEmpty();
		Set<ResourceKey<AmmoDefinition>> typesAtHand = new HashSet<>();
		atHand.forEach(round -> typesAtHand.add(round.ammo()));
		Set<LoadPlan> options = new LinkedHashSet<>();
		for (Round kind : anyAtHand ? atHand : allKinds(gun, registries)) {
			options.add(LoadPlan.of(kind));
		}
		for (LoadPlan.Preset load : gun.loads()) {
			Set<ResourceKey<AmmoDefinition>> types = load.plan().ammoTypes();
			if (anyAtHand ? typesAtHand.containsAll(types) : types.stream().allMatch(key -> TffRegistries.ammo(registries, key).isPresent())) {
				options.add(load.plan());
			}
		}
		LoadPlan custom = planFor(gun, state.customPlan(), registries);
		if (!custom.isDefault()) {
			options.add(custom);
		}
		return List.copyOf(options);
	}

	/**
	 * The plan the switch-ammo key moves to: the one after the gun's current plan in
	 * {@link #planOptions}. With the default plan, the current one is the kind of round the next
	 * reload would load.
	 */
	public static LoadPlan nextPlan(Player player, GunDefinition gun, GunState state, HolderLookup.Provider registries) {
		List<LoadPlan> options = planOptions(player, gun, state, registries);
		LoadPlan current = planFor(gun, state.plan(), registries);
		if (current.isDefault()) {
			current = findAmmo(player, gun, state, registries).map(match -> LoadPlan.of(match.round())).orElse(LoadPlan.DEFAULT);
		}
		if (options.isEmpty()) {
			return current;
		}
		return options.get((options.indexOf(current) + 1) % options.size());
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
