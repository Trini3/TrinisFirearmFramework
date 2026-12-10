package io.github.trini3.tff.client.gun;

import io.github.trini3.tff.anim.Easing;
import io.github.trini3.tff.client.ClientClock;
import io.github.trini3.tff.client.platform.TffClientPlatform;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.gun.GunLogic;
import io.github.trini3.tff.gun.GunStats;
import io.github.trini3.tff.gun.RoundNames;
import io.github.trini3.tff.network.FireGunPayload;
import io.github.trini3.tff.network.ReloadGunPayload;
import io.github.trini3.tff.network.SetLoadPlanPayload;
import io.github.trini3.tff.registry.TffComponents;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * The local player's gun, predicted. Shots, bolt work and reloads start here the moment the player
 * asks, with their sounds, smoke, recoil and animation, and the request goes to the server, which
 * decides for real. The synced gun state then confirms (or corrects) the prediction:
 * <ul>
 *   <li>shots: each confirmed shot lowers the server's round count; unconfirmed shots are
 *       forgotten after {@link #CONFIRM_TICKS}</li>
 *   <li>reloads: the server's reload start confirms ours; if none comes, or the server stops the
 *       reload early, ours fades out. If the server closes up a round-by-round reload sooner
 *       than we expected (it ran out of rounds to load), ours closes up too</li>
 *   <li>manual actions: whether a spent case is in the chamber follows our own prediction, and
 *       the server's state again once it has had {@link #CONFIRM_TICKS} to catch up</li>
 *   <li>load plans: the plan we asked for counts as the gun's until the server's state shows it,
 *       or {@link #CONFIRM_TICKS} pass</li>
 * </ul>
 * Animation times use {@link ClientClock}, so they never jump when the server corrects the
 * world time. Only the main-hand gun is tracked; switching slots resets everything.
 */
public final class LocalGun {
	/** Ticks to wait for the server to confirm a predicted shot or reload. */
	static final int CONFIRM_TICKS = 20;
	/** Ticks left on a reload step below which a server stop counts as the normal end. */
	private static final int END_SLACK = 3;
	private static final float AIM_SECONDS = 0.2f;
	private static final float SPRINT_SECONDS = 0.25f;
	private static final float CANCEL_FADE_SECONDS = 0.2f;
	private static final long NEVER = Long.MIN_VALUE / 4;

	private static int slot = -1;
	private static @Nullable ResourceKey<GunDefinition> gunKey;
	private static GunState server = GunState.EMPTY;

	private static int pendingShots;
	private static long lastShotTick = NEVER;
	private static long lastFireRequestTick = NEVER;
	private static double lastShotTime = Double.NEGATIVE_INFINITY;
	private static boolean lastShotAimed;
	private static long shotNumber;
	private static double lastDryTime = Double.NEGATIVE_INFINITY;
	private static long assumeFullUntil = NEVER;
	/** Rounds the gun should hold once the predicted magazine reload lands (see {@link #assumeFullUntil}). */
	private static int assumedRounds;

	private static boolean reloading;
	private static long reloadStartTick;
	private static int reloadTicks;
	private static int reloadStep;
	/** Whether the reload started with no round chambered (an empty reload). */
	private static boolean reloadEmpty;
	private static int roundsAtReloadStart;
	private static boolean awaitingReloadConfirm;
	private static long reloadRequestTick = NEVER;
	private static long lastReloadEndTick = NEVER;
	private static int lastReloadStep = Integer.MIN_VALUE;
	/** A reload step that was cut short, fading out (into the next step, if one started). */
	private static double cancelTime = Double.NEGATIVE_INFINITY;
	private static float cancelProgress;
	private static int cancelStep;
	private static boolean cancelEmpty;

	private static @Nullable LoadPlan pendingPlan;
	private static @Nullable LoadPlan pendingCustomPlan;
	private static long pendingPlanTick = NEVER;

	private static boolean spent;
	private static boolean cycling;
	private static long cycleStartTick;
	private static int cycleTicks = 1;
	private static long lastActionTick = NEVER;

	private static float aimRamp;
	private static float sprintRamp;
	private static float emptyRamp;
	private static double lastFrame = Double.NaN;

	private static final Vector3f MUZZLE_VIEW = new Vector3f();
	private static long muzzleFrameTick = NEVER;

	private LocalGun() {}

	private static void reset() {
		slot = -1;
		gunKey = null;
		server = GunState.EMPTY;
		pendingShots = 0;
		lastShotTick = NEVER;
		lastFireRequestTick = NEVER;
		lastShotTime = Double.NEGATIVE_INFINITY;
		lastDryTime = Double.NEGATIVE_INFINITY;
		assumeFullUntil = NEVER;
		reloading = false;
		awaitingReloadConfirm = false;
		lastReloadStep = Integer.MIN_VALUE;
		lastReloadEndTick = NEVER;
		cancelTime = Double.NEGATIVE_INFINITY;
		pendingPlan = null;
		pendingCustomPlan = null;
		pendingPlanTick = NEVER;
		spent = false;
		cycling = false;
		lastActionTick = NEVER;
		aimRamp = 0f;
		sprintRamp = 0f;
		emptyRamp = 0f;
		lastFrame = Double.NaN;
		muzzleFrameTick = NEVER;
	}

	/** Whether {@code stack} is the gun this class tracks (the local player's main-hand gun). */
	public static boolean tracks(ItemStack stack) {
		return gunKey != null && GunItem.isGun(stack) && gunKey.equals(stack.get(TffComponents.GUN.get()));
	}

	/** Called at the start of every client tick that isn't paused. */
	public static void tick(@Nullable LocalPlayer player) {
		if (player == null || player.isSpectator()) {
			if (gunKey != null) {
				reset();
			}
			return;
		}
		ItemStack stack = player.getMainHandItem();
		Optional<GunDefinition> maybeGun = GunItem.isGun(stack) ? GunItem.definition(stack, player.registryAccess()) : Optional.empty();
		if (maybeGun.isEmpty()) {
			if (gunKey != null) {
				reset();
			}
			return;
		}
		GunDefinition gun = maybeGun.get();
		ResourceKey<GunDefinition> key = Objects.requireNonNull(stack.get(TffComponents.GUN.get()));
		int selected = player.getInventory().getSelectedSlot();
		GunState state = GunItem.state(stack);
		if (selected != slot || !key.equals(gunKey)) {
			reset();
			slot = selected;
			gunKey = key;
			server = state;
			spent = state.spent() && gun.manualAction();
		}
		long now = ClientClock.ticks();
		reconcile(player, gun, state, now);
		advanceCycle(player, gun, now);
		advanceReload(player, gun, now);
	}

	/** Lines the prediction up with the server's latest state. */
	private static void reconcile(LocalPlayer player, GunDefinition gun, GunState state, long now) {
		if (state.rounds() < server.rounds()) {
			pendingShots = Math.max(0, pendingShots - (server.rounds() - state.rounds()));
		}
		if (state.rounds() > server.rounds()) {
			// A reload landed on the server.
			assumeFullUntil = NEVER;
		}
		if (pendingShots > 0 && now - lastShotTick > CONFIRM_TICKS) {
			// The server refused (or lost) a shot: show its count again.
			pendingShots = 0;
		}

		boolean serverStarted = state.reloading() && (state.reloadStart() != server.reloadStart() || !server.reloading());
		if (serverStarted) {
			int ticks = (int) Math.max(1L, state.reloadEnd() - state.reloadStart());
			if (awaitingReloadConfirm) {
				awaitingReloadConfirm = false;
			} else if (state.inEndStep() && reloading && reloadStep != GunState.END_STEP) {
				// The server ran out of rounds to load before we expected: close up now.
				cancelReload();
				startStep(player, gun, now, GunState.END_STEP, ticks, roundsAtReloadStart);
			} else if (!reloading && !(stepOrder(state.reloadStep()) <= stepOrder(lastReloadStep) && now - lastReloadEndTick <= CONFIRM_TICKS)) {
				// The server started a reload (or a further round) that we didn't predict: follow it.
				reloadEmpty = state.reloadEmpty();
				startStep(player, gun, now, state.reloadStep(), ticks, state.inEndStep() ? state.rounds() : state.rounds() - state.reloadStep());
			}
		}
		if (server.reloading() && !state.reloading() && reloading && !awaitingReloadConfirm) {
			// The server stopped. Near the end of our step that's the normal finish arriving;
			// otherwise it was cut short (out of ammo, or a datapack changed the gun).
			if (reloadStartTick + reloadTicks - now > END_SLACK) {
				cancelReload();
			}
		}
		if (awaitingReloadConfirm && now - reloadRequestTick > CONFIRM_TICKS) {
			awaitingReloadConfirm = false;
			if (reloading) {
				cancelReload();
			}
		}
		if (!cycling && now - lastActionTick > CONFIRM_TICKS) {
			// Our last shot, bolt work or reload has had time to land: show the server's chamber.
			spent = state.spent() && gun.manualAction();
		}
		if (pendingPlan != null && (state.plan().equals(pendingPlan) || now - pendingPlanTick > CONFIRM_TICKS)) {
			pendingPlan = null;
			pendingCustomPlan = null;
		}
		server = state;
	}

	/**
	 * {@code state} (the tracked gun's, from its stack) as the ammo display shows it: less the shots
	 * the server hasn't confirmed yet, with the load plan we asked for and the chamber we predict.
	 */
	public static GunState shownState(GunState state) {
		GunState shown = withPendingPlan(state);
		if (pendingShots > 0) {
			shown = shown.withLoadedRounds(shown.below(pendingShots));
		}
		return shown.withSpent(spent);
	}

	/** {@code state} with the load plan we asked for, if the server hasn't shown it yet. */
	public static GunState withPendingPlan(GunState state) {
		if (pendingPlan == null) {
			return state;
		}
		GunState pending = state.withPlan(pendingPlan);
		return pendingCustomPlan == null ? pending : pending.withCustomPlan(pendingCustomPlan);
	}

	/**
	 * Moves on to the next load plan (see {@link GunLogic#nextPlan}): the next kind of round, or
	 * ready-made or custom load, for the next reloads.
	 */
	public static void switchAmmo(LocalPlayer player, ItemStack stack, GunDefinition gun) {
		setPlan(player, gun, GunLogic.nextPlan(player, gun, withPendingPlan(GunItem.state(stack)), player.registryAccess()), false);
	}

	/**
	 * Sets the load plan of the main-hand gun: shows it above the hotbar and tells the server.
	 *
	 * @param custom whether the plan is the player's own, from the load plan screen
	 */
	public static void setPlan(LocalPlayer player, GunDefinition gun, LoadPlan plan, boolean custom) {
		Optional<LoadPlan> checked = GunLogic.checkPlan(gun, plan, player.registryAccess());
		if (checked.isEmpty()) {
			return;
		}
		pendingPlan = checked.get();
		if (custom) {
			pendingCustomPlan = checked.get();
		}
		pendingPlanTick = ClientClock.ticks();
		TffClientPlatform.INSTANCE.sendToServer(new SetLoadPlanPayload(checked.get(), custom));
		player.sendOverlayMessage(planMessage(player, gun, checked.get()));
	}

	/** "Loading" and the plan's name; for one kind of round, also how many of it the player has. */
	private static Component planMessage(LocalPlayer player, GunDefinition gun, LoadPlan plan) {
		Component name = RoundNames.planName(player.registryAccess(), gun, plan);
		if (plan.size() == 1 && !player.hasInfiniteMaterials()) {
			int count = GunLogic.countRounds(player, player.registryAccess(), plan.rounds().getFirst());
			return Component.translatable("message.tff.ammo_selected.count", name, count);
		}
		return Component.translatable("message.tff.ammo_selected", name);
	}

	/** Orders reload steps as they happen: the first, each further round, then the end step. */
	private static int stepOrder(int step) {
		return step == GunState.END_STEP ? Integer.MAX_VALUE : step;
	}

	private static void advanceCycle(LocalPlayer player, GunDefinition gun, long now) {
		if (!cycling) {
			return;
		}
		long elapsed = now - cycleStartTick;
		if (elapsed >= 1) {
			GunEffects.playCues(player, gun.action().sounds(), elapsed);
		}
		if (elapsed >= cycleTicks) {
			cycling = false;
			spent = false;
			lastActionTick = now;
		}
	}

	private static void startCycle(LocalPlayer player, GunDefinition gun, long now) {
		cycling = true;
		cycleStartTick = now;
		cycleTicks = Math.max(1, gun.action().ticks());
		lastActionTick = now;
		GunEffects.playCues(player, gun.action().sounds(), 0);
	}

	private static void advanceReload(LocalPlayer player, GunDefinition gun, long now) {
		if (!reloading) {
			return;
		}
		long elapsed = now - reloadStartTick;
		if (elapsed >= 1) {
			GunEffects.playCues(player, gun.reload().soundsFor(reloadStep, reloadEmpty), elapsed);
		}
		if (elapsed < reloadTicks) {
			return;
		}
		reloading = false;
		lastReloadEndTick = now;
		lastReloadStep = reloadStep;
		if (reloadStep == GunState.END_STEP) {
			return;
		}
		if (gun.reload().mode() == GunDefinition.ReloadMode.PER_ROUND) {
			int loaded = roundsAtReloadStart + reloadStep + 1;
			if (loaded < gun.capacity()) {
				startStep(player, gun, now, reloadStep + 1, gun.reload().roundTicks(), roundsAtReloadStart);
			} else if (gun.reloadEndsWithStep()) {
				startStep(player, gun, now, GunState.END_STEP, gun.reload().endTicks(), roundsAtReloadStart);
			}
		} else {
			assumeFullUntil = now + CONFIRM_TICKS;
		}
	}

	/** Starts a reload step. A step cut short just before keeps fading out, into this one. */
	private static void startStep(LocalPlayer player, GunDefinition gun, long now, int step, int ticks, int roundsAtStart) {
		reloading = true;
		reloadStartTick = now;
		reloadTicks = Math.max(1, ticks);
		reloadStep = step;
		roundsAtReloadStart = roundsAtStart;
		lastActionTick = now;
		GunEffects.playCues(player, gun.reload().soundsFor(step, reloadEmpty), 0);
	}

	private static void cancelReload() {
		cancelProgress = Mth.clamp((ClientClock.ticks() - reloadStartTick) / (float) reloadTicks, 0f, 1f);
		cancelStep = reloadStep;
		cancelEmpty = reloadEmpty;
		cancelTime = ClientClock.now();
		reloading = false;
		lastReloadEndTick = ClientClock.ticks();
		lastReloadStep = reloadStep;
	}

	/** Rounds the player should see: the server's count less shots it hasn't confirmed yet. */
	public static int rounds(GunDefinition gun) {
		int base = ClientClock.ticks() < assumeFullUntil ? assumedRounds : server.rounds();
		return Math.max(0, base - pendingShots);
	}

	public static boolean isReloading() {
		return reloading;
	}

	/** Whether the player is working the gun's manual action. */
	public static boolean isCycling() {
		return cycling;
	}

	/** Whether the gun's manual action holds a spent case, so the next click works it. */
	public static boolean isSpent() {
		return spent;
	}

	/** Whether the player is aiming down the sights of their main-hand gun (reloading lowers them). */
	public static boolean isAiming(LocalPlayer player) {
		return gunKey != null && !reloading && player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
			&& tracks(player.getUseItem());
	}

	/** The eased aim blend from the last frame drawn, 0 to 1. */
	public static float aimWeight() {
		return Easing.IN_OUT_SINE.apply(aimRamp);
	}

	/**
	 * Clicks: fires (or clicks, when empty) if the fire rate allows, works a manual action that
	 * holds a spent case, or closes up a round-by-round reload that has an end step, predicting the
	 * result. The request goes to the server, saying which of these it is.
	 */
	public static GunLogic.FireResult tryFire(LocalPlayer player, ItemStack stack, GunDefinition gun) {
		long now = ClientClock.ticks();
		if (now - lastFireRequestTick < gun.fireInterval()) {
			return GunLogic.FireResult.COOLDOWN;
		}
		if (cycling) {
			return GunLogic.FireResult.CYCLING;
		}
		boolean magazine = gun.reload().mode() == GunDefinition.ReloadMode.MAGAZINE;
		if (reloading && (magazine || reloadStep == GunState.END_STEP)) {
			return GunLogic.FireResult.RELOADING;
		}
		lastFireRequestTick = now;
		if (reloading && gun.reloadEndsWithStep()) {
			// Skip the rounds still to load and close up.
			send(player, GunLogic.Click.CLOSE);
			cancelReload();
			startStep(player, gun, now, GunState.END_STEP, gun.reload().endTicks(), roundsAtReloadStart);
			return GunLogic.FireResult.CLOSING;
		}
		if (spent && gun.manualAction()) {
			send(player, GunLogic.Click.CYCLE);
			startCycle(player, gun, now);
			return GunLogic.FireResult.CYCLED;
		}
		send(player, GunLogic.Click.FIRE);
		if (rounds(gun) <= 0) {
			lastDryTime = ClientClock.now();
			GunEffects.dryFire(player, gun);
			return GunLogic.FireResult.EMPTY;
		}
		boolean aiming = isAiming(player);
		if (reloading) {
			// Firing interrupts a per-round reload, on the server too.
			reloading = false;
			lastReloadEndTick = now;
			lastReloadStep = reloadStep;
		}
		pendingShots++;
		lastShotTick = now;
		lastShotTime = ClientClock.now();
		lastShotAimed = aiming;
		shotNumber++;
		if (gun.manualAction()) {
			spent = true;
			lastActionTick = now;
		}
		GunEffects.fire(player, gun, aiming);
		float factor = GunStats.recoilFactor(gun, stack, player.registryAccess(), aiming);
		float yaw = gun.recoil().yaw() * factor * (player.getRandom().nextFloat() * 2f - 1f);
		CameraRecoil.kick(gun.recoil().pitch() * factor, yaw, gun.recoil().recovery());
		return GunLogic.FireResult.FIRED;
	}

	private static void send(LocalPlayer player, GunLogic.Click click) {
		TffClientPlatform.INSTANCE.sendToServer(new FireGunPayload(player.getYRot(), player.getXRot(), click));
	}

	/** Starts a reload if one could start, predicting it, and asks the server. */
	public static boolean tryReload(LocalPlayer player, ItemStack stack, GunDefinition gun) {
		if (reloading || awaitingReloadConfirm || cycling) {
			return false;
		}
		int rounds = rounds(gun);
		GunState predicted = withPendingPlan(server).withoutReload().withoutCycle().withRounds(rounds, server.ammo())
			.withCapacity(server.magazineFed() ? Math.max(server.capacity(), rounds) : gun.capacity()).withSpent(spent && gun.manualAction());
		if (GunLogic.checkReload(player, gun, predicted, player.registryAccess()) != GunLogic.ReloadResult.STARTED) {
			return false;
		}
		long now = ClientClock.ticks();
		awaitingReloadConfirm = true;
		reloadRequestTick = now;
		boolean empty = !GunLogic.chambered(gun, predicted);
		assumedRounds = predictedRounds(player, gun, predicted, empty);
		// Opening the action to load throws out a spent case.
		spent = false;
		reloadEmpty = empty;
		startStep(player, gun, now, 0, gun.reload().ticksFor(empty), rounds);
		TffClientPlatform.INSTANCE.sendToServer(ReloadGunPayload.INSTANCE);
		return true;
	}

	/**
	 * Rounds the gun will hold after a magazine reload: for a gun fed by magazines, those of the
	 * magazine that goes in plus a round kept in the chamber; otherwise a full gun.
	 */
	private static int predictedRounds(LocalPlayer player, GunDefinition gun, GunState state, boolean empty) {
		if (!state.magazineFed()) {
			return gun.capacity();
		}
		int keep = gun.feed().chamber() && !empty ? 1 : 0;
		return GunLogic.findMagazine(player, gun, state, player.registryAccess()).map(match -> match.contents().rounds() + keep).orElse(state.rounds());
	}

	/** Fills {@code view} for the frame at {@code now} seconds, advancing the pose blends. */
	public static GunView fill(GunView view, LocalPlayer player, GunDefinition gun, double now) {
		float dt = Double.isNaN(lastFrame) ? 0f : (float) Math.clamp(now - lastFrame, 0.0, 0.25);
		lastFrame = now;
		boolean aiming = isAiming(player);
		boolean sprinting = player.isSprinting() && !aiming && !reloading && !cycling;
		boolean empty = rounds(gun) <= 0 && !reloading;
		aimRamp = approach(aimRamp, aiming ? 1f : 0f, dt / AIM_SECONDS);
		sprintRamp = approach(sprintRamp, sprinting ? 1f : 0f, dt / SPRINT_SECONDS);
		// The empty pose snaps in (a hammer falls at once) but eases out (it is drawn back).
		emptyRamp = empty ? 1f : approach(emptyRamp, 0f, dt / GunView.EMPTY_FADE_SECONDS);

		view.clear();
		view.aim = Easing.IN_OUT_SINE.apply(aimRamp);
		view.sprint = Easing.IN_OUT_SINE.apply(sprintRamp);
		view.empty = emptyRamp;
		if (lastShotTime > Double.NEGATIVE_INFINITY) {
			view.fireAge = (float) Math.max(0.0, now - lastShotTime);
			view.fireAimed = lastShotAimed;
			view.shotNumber = shotNumber;
		}
		if (lastDryTime > Double.NEGATIVE_INFINITY) {
			view.dryAge = (float) Math.max(0.0, now - lastDryTime);
		}
		// A step cut short fades out over CANCEL_FADE_SECONDS, and the step after it (if any) fades in.
		float fade = now - cancelTime < CANCEL_FADE_SECONDS ? (float) (now - cancelTime) / CANCEL_FADE_SECONDS : 1f;
		if (reloading) {
			float elapsed = (float) (now * 20.0 - reloadStartTick);
			view.reloadProgress = Mth.clamp(elapsed / reloadTicks, 0f, 1f);
			view.reloadWeight = fade;
			view.reloadStep = reloadStep;
			view.reloadEmpty = reloadEmpty;
		}
		if (fade < 1f) {
			view.fadingReloadProgress = cancelProgress;
			view.fadingReloadWeight = 1f - fade;
			view.fadingReloadStep = cancelStep;
			view.fadingReloadEmpty = cancelEmpty;
		}
		if (cycling) {
			float elapsed = (float) (now * 20.0 - cycleStartTick);
			view.cycleProgress = Mth.clamp(elapsed / cycleTicks, 0f, 1f);
			view.cycleWeight = 1f;
		}
		return view;
	}

	private static float approach(float value, float target, float step) {
		return value < target ? Math.min(target, value + step) : Math.max(target, value - step);
	}

	/** Remembers where the first-person muzzle was drawn, in the hand's view space. */
	public static void setMuzzleInView(Vector3fc position) {
		MUZZLE_VIEW.set(position);
		muzzleFrameTick = ClientClock.ticks();
	}

	/** Where the first-person muzzle was last drawn, if that was recent. */
	public static Optional<Vector3fc> muzzleInView() {
		return ClientClock.ticks() - muzzleFrameTick <= 2 ? Optional.of(new Vector3f(MUZZLE_VIEW)) : Optional.empty();
	}
}
