package io.github.trini3.tff.client.render;

import io.github.trini3.tff.anim.GunAnimation;
import io.github.trini3.tff.anim.Pose;
import io.github.trini3.tff.client.gun.GunView;
import io.github.trini3.tff.data.GunState;
import java.util.Optional;

/**
 * Turns what a gun is doing ({@link GunView}) into a pose, by layering its animation's clips:
 * <ol>
 *   <li>held poses, blended by weight: {@code idle} (looping sway), {@code aim}, {@code sprint},
 *       {@code loaded} and {@code empty}. A looping clip plays on the clock; any other clip
 *       holds its last frame, so a one-keyframe clip is simply a pose</li>
 *   <li>one-shot clips from the moment they started: {@code fire} (or {@code fire_aim} while
 *       aiming), {@code dry_fire}</li>
 *   <li>{@code cycle}, working a manual action (a bolt), stretched over the action's length
 *       (or {@code cycle_aim} while aiming, if the animation has one)</li>
 *   <li>the reload clip, {@code reload} for the first step ({@code reload_empty} instead when the
 *       reload started with no round chambered, if the animation has one), {@code reload_round} for each
 *       further round and {@code reload_end} for the end step, stretched over the step's length.
 *       A step cut short fades out while the next one fades in</li>
 * </ol>
 * Clips add up, so a fire kick plays on top of whatever pose the gun is in.
 */
public final class GunPoser {
	/** How much of the idle sway is left while aiming. */
	private static final float AIM_IDLE_SHARE = 0.25f;
	/** Kick left while aiming, for guns without a {@code fire_aim} clip. */
	private static final float AIM_FIRE_SHARE = 0.6f;

	private GunPoser() {}

	/**
	 * Builds the pose for one frame. Does not compute the matrices, so callers can still offset
	 * bones (the aim-down-sights alignment) first.
	 *
	 * @param viewBones whether this is the first-person view (bones like the arms take part)
	 * @param now       seconds on the animation clock (for looping clips)
	 */
	public static void pose(Pose pose, GunView view, boolean viewBones, double now) {
		GunAnimation animation = pose.animation();
		pose.reset();
		hold(pose, animation, "idle", viewBones ? 1f - (1f - AIM_IDLE_SHARE) * view.aim : 1f, now, viewBones);
		hold(pose, animation, "aim", view.aim, now, viewBones);
		hold(pose, animation, "sprint", view.sprint, now, viewBones);
		hold(pose, animation, "loaded", 1f - view.empty, now, viewBones);
		hold(pose, animation, "empty", view.empty, now, viewBones);

		if (view.fireAge >= 0f) {
			Optional<GunAnimation.Bound> fire = animation.clip("fire");
			Optional<GunAnimation.Bound> fireAim = animation.clip("fire_aim");
			if (fireAim.isPresent()) {
				fire.ifPresent(clip -> once(pose, clip, view.fireAge, 1f - view.aim, viewBones));
				once(pose, fireAim.get(), view.fireAge, view.aim, viewBones);
			} else {
				fire.ifPresent(clip -> once(pose, clip, view.fireAge, 1f - (1f - AIM_FIRE_SHARE) * view.aim, viewBones));
			}
		}
		if (view.dryAge >= 0f) {
			animation.clip("dry_fire").ifPresent(clip -> once(pose, clip, view.dryAge, 1f, viewBones));
		}
		if (view.cycleWeight > 0f) {
			Optional<GunAnimation.Bound> cycle = animation.clip("cycle");
			Optional<GunAnimation.Bound> cycleAim = animation.clip("cycle_aim");
			float aimed = cycleAim.isPresent() ? view.aim : 0f;
			cycle.ifPresent(clip -> stretched(pose, clip, view.cycleProgress, view.cycleWeight * (1f - aimed), viewBones));
			cycleAim.ifPresent(clip -> stretched(pose, clip, view.cycleProgress, view.cycleWeight * aimed, viewBones));
		}
		if (view.fadingReloadWeight > 0f) {
			reloadClip(animation, view.fadingReloadStep, view.fadingReloadEmpty).ifPresent(reload ->
				pose.apply(reload, view.fadingReloadProgress * reload.length(), view.fadingReloadWeight, viewBones));
		}
		if (view.reloadWeight > 0f) {
			reloadClip(animation, view.reloadStep, view.reloadEmpty).ifPresent(reload ->
				pose.apply(reload, view.reloadProgress * reload.length(), view.reloadWeight, viewBones));
		}
	}

	/**
	 * The clip of reload step {@code step}. Without a {@code reload_round} clip, further rounds play
	 * {@code reload}; without a {@code reload_empty} clip, empty reloads play {@code reload} too.
	 */
	private static Optional<GunAnimation.Bound> reloadClip(GunAnimation animation, int step, boolean empty) {
		if (step == GunState.END_STEP) {
			return animation.clip("reload_end");
		}
		if (step == 0 && empty) {
			Optional<GunAnimation.Bound> clip = animation.clip("reload_empty");
			if (clip.isPresent()) {
				return clip;
			}
		}
		Optional<GunAnimation.Bound> clip = step > 0 ? animation.clip("reload_round") : Optional.empty();
		return clip.or(() -> animation.clip("reload"));
	}

	/** The pose the gun settles into when fully aimed, used to line the sights up. */
	public static void aimReference(Pose pose) {
		pose.reset();
		pose.animation().clip("aim").ifPresent(clip -> pose.apply(clip, clip.length(), 1f, true));
	}

	private static void hold(Pose pose, GunAnimation animation, String name, float weight, double now, boolean viewBones) {
		if (weight <= 0f) {
			return;
		}
		animation.clip(name).ifPresent(clip -> {
			float length = clip.length();
			float time = clip.clip().loop() && length > 0f ? (float) (now % length) : length;
			pose.apply(clip, time, weight, viewBones);
		});
	}

	private static void once(Pose pose, GunAnimation.Bound clip, float age, float weight, boolean viewBones) {
		if (weight > 0f && age <= clip.length()) {
			pose.apply(clip, age, weight, viewBones);
		}
	}

	/** Plays {@code clip} stretched over an action: {@code progress} 0 is its start, 1 its end. */
	private static void stretched(Pose pose, GunAnimation.Bound clip, float progress, float weight, boolean viewBones) {
		if (weight > 0f) {
			pose.apply(clip, progress * clip.length(), weight, viewBones);
		}
	}
}
