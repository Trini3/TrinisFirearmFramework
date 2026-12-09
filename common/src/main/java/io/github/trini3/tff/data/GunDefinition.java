package io.github.trini3.tff.data;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.StringRepresentable;

/**
 * One gun's stats and behaviour, loaded from {@code data/<namespace>/tff/gun/<name>.json}. The gun
 * item points at its definition through the {@code tff:gun} component. Everything here is synced
 * to clients, so the shooter's client can predict shots, reloads and sounds without waiting.
 * How the gun looks and moves is a client asset instead: the {@code tff:gun} item model and its
 * animation file.
 *
 * @param ammo               accepted ammo types, in reload preference order
 * @param capacity           rounds held when fully loaded, when the gun is loaded straight from the
 *                           inventory (with magazines, the magazine's capacity counts instead)
 * @param feed               where reloads take rounds from: the inventory, or detachable magazines
 * @param fireMode           semi (one shot per click) or auto (hold to fire)
 * @param fireInterval       minimum ticks between shots (for a manual action, also between a shot
 *                           and working the action)
 * @param action             whether the gun works its own action or the shooter does (bolt action)
 * @param reload             reload timing and sounds
 * @param spread             cone half-angles in degrees
 * @param recoil             camera kick per shot in degrees
 * @param aim                aiming down sights
 * @param sounds             firing sounds
 * @param muzzle             muzzle smoke
 * @param damageMultiplier   multiplies the ammo's damage
 * @param velocityMultiplier multiplies the ammo's speed
 * @param attachments        attachments this gun accepts, per slot
 * @param loads              ready-made load plans the switch-ammo key offers (such as a tracer every
 *                           few rounds), using only ammo types from {@code ammo}
 */
public record GunDefinition(
	List<ResourceKey<AmmoDefinition>> ammo,
	int capacity,
	Feed feed,
	FireMode fireMode,
	int fireInterval,
	Action action,
	Reload reload,
	Spread spread,
	Recoil recoil,
	Aim aim,
	Sounds sounds,
	Muzzle muzzle,
	float damageMultiplier,
	float velocityMultiplier,
	Map<AttachmentSlot, List<ResourceKey<AttachmentDefinition>>> attachments,
	List<LoadPlan.Preset> loads
) {
	public static final Codec<GunDefinition> CODEC = RecordCodecBuilder.<GunDefinition>create(i -> i.group(
		ExtraCodecs.nonEmptyList(ResourceKey.codec(TffRegistries.AMMO).listOf()).fieldOf("ammo").forGetter(GunDefinition::ammo),
		ExtraCodecs.intRange(1, 1024).fieldOf("capacity").forGetter(GunDefinition::capacity),
		Feed.CODEC.optionalFieldOf("feed", Feed.DIRECT).forGetter(GunDefinition::feed),
		FireMode.CODEC.optionalFieldOf("fire_mode", FireMode.SEMI).forGetter(GunDefinition::fireMode),
		ExtraCodecs.intRange(1, 1200).optionalFieldOf("fire_interval", 10).forGetter(GunDefinition::fireInterval),
		Action.CODEC.optionalFieldOf("action", Action.AUTOMATIC).forGetter(GunDefinition::action),
		Reload.CODEC.fieldOf("reload").forGetter(GunDefinition::reload),
		Spread.CODEC.optionalFieldOf("spread", Spread.DEFAULT).forGetter(GunDefinition::spread),
		Recoil.CODEC.optionalFieldOf("recoil", Recoil.DEFAULT).forGetter(GunDefinition::recoil),
		Aim.CODEC.optionalFieldOf("aim", Aim.DEFAULT).forGetter(GunDefinition::aim),
		Sounds.CODEC.optionalFieldOf("sounds", Sounds.NONE).forGetter(GunDefinition::sounds),
		Muzzle.CODEC.optionalFieldOf("muzzle", Muzzle.DEFAULT).forGetter(GunDefinition::muzzle),
		ExtraCodecs.POSITIVE_FLOAT.optionalFieldOf("damage_multiplier", 1f).forGetter(GunDefinition::damageMultiplier),
		ExtraCodecs.POSITIVE_FLOAT.optionalFieldOf("velocity_multiplier", 1f).forGetter(GunDefinition::velocityMultiplier),
		Codec.unboundedMap(AttachmentSlot.CODEC, ResourceKey.codec(TffRegistries.ATTACHMENT).listOf())
			.optionalFieldOf("attachments", Map.of()).forGetter(GunDefinition::attachments),
		LoadPlan.Preset.CODEC.listOf().optionalFieldOf("loads", List.of()).forGetter(GunDefinition::loads)
	).apply(i, GunDefinition::new)).validate(GunDefinition::validate);

	private static DataResult<GunDefinition> validate(GunDefinition gun) {
		if (gun.feed().type() == FeedType.MAGAZINE) {
			if (gun.feed().magazines().isEmpty()) {
				return DataResult.error(() -> "a gun fed by magazines needs at least one in \"feed.magazines\"");
			}
			if (gun.reload().mode() != ReloadMode.MAGAZINE) {
				return DataResult.error(() -> "a gun fed by magazines needs \"reload.mode\": \"magazine\" (a magazine swap is one step)");
			}
		}
		for (LoadPlan.Preset load : gun.loads()) {
			for (ResourceKey<AmmoDefinition> ammo : load.plan().ammoTypes()) {
				if (!gun.ammo().contains(ammo)) {
					return DataResult.error(() -> "a load uses " + ammo.identifier() + ", which is not in the gun's \"ammo\" list");
				}
			}
			if (load.plan().size() > gun.capacity()) {
				return DataResult.error(() -> "a load has " + load.plan().size() + " rounds, more than the capacity of " + gun.capacity());
			}
		}
		return DataResult.success(gun);
	}

	public boolean accepts(AttachmentSlot slot, ResourceKey<AttachmentDefinition> attachment) {
		return this.attachments.getOrDefault(slot, List.of()).contains(attachment);
	}

	/** Whether the shooter works the action by hand after every shot (bolt, lever or pump action). */
	public boolean manualAction() {
		return this.action.mode() == ActionMode.MANUAL;
	}

	/** Whether the definition asks for detachable magazines (the server's config can still turn them off). */
	public boolean wantsMagazines() {
		return this.feed.type() == FeedType.MAGAZINE;
	}

	/** Whether a click during a round-by-round reload ends it with the {@code end} step instead of firing. */
	public boolean reloadEndsWithStep() {
		return this.reload.mode() == ReloadMode.PER_ROUND && this.reload.endTicks() > 0;
	}

	public enum FireMode implements StringRepresentable {
		SEMI("semi"),
		AUTO("auto");

		public static final Codec<FireMode> CODEC = StringRepresentable.fromEnum(FireMode::values);
		private final String name;

		FireMode(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	public enum FeedType implements StringRepresentable {
		/** Reloads take rounds straight from the shooter's inventory into the gun. */
		DIRECT("direct"),
		/** Reloads swap in a detachable magazine item, loaded beforehand. */
		MAGAZINE("magazine");

		public static final Codec<FeedType> CODEC = StringRepresentable.fromEnum(FeedType::values);
		private final String name;

		FeedType(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	/** Where a magazine taken out of the gun goes. */
	public enum Eject implements StringRepresentable {
		/** Into the shooter's inventory (dropped at their feet if it is full). */
		INVENTORY("inventory"),
		/** Dropped on the ground, like a speed reload. Its rounds stay in it. */
		GROUND("ground");

		public static final Codec<Eject> CODEC = StringRepresentable.fromEnum(Eject::values);
		private final String name;

		Eject(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	/**
	 * Where reloads take rounds from.
	 *
	 * @param type      {@code direct} (rounds from the inventory) or {@code magazine} (swap in a
	 *                  magazine item)
	 * @param magazines magazines the gun takes, best first (magazine feed only)
	 * @param chamber   whether the gun holds a round in its chamber on top of the magazine, so a
	 *                  reload with a round chambered ends with one more than the magazine holds.
	 *                  Also makes empty reloads chamber the top round of the new magazine
	 * @param eject     where the magazine taken out goes; one with rounds left keeps them
	 */
	public record Feed(FeedType type, List<ResourceKey<MagazineDefinition>> magazines, boolean chamber, Eject eject) {
		public static final Feed DIRECT = new Feed(FeedType.DIRECT, List.of(), false, Eject.INVENTORY);
		public static final Codec<Feed> CODEC = RecordCodecBuilder.create(i -> i.group(
			FeedType.CODEC.optionalFieldOf("type", FeedType.DIRECT).forGetter(Feed::type),
			ResourceKey.codec(TffRegistries.MAGAZINE).listOf().optionalFieldOf("magazines", List.of()).forGetter(Feed::magazines),
			Codec.BOOL.optionalFieldOf("chamber", true).forGetter(Feed::chamber),
			Eject.CODEC.optionalFieldOf("eject", Eject.INVENTORY).forGetter(Feed::eject)
		).apply(i, Feed::new));
	}

	public enum ActionMode implements StringRepresentable {
		/** The gun chambers the next round by itself: every click can fire. */
		AUTOMATIC("automatic"),
		/** After every shot the next click works the action (a bolt, lever or pump), and the click after that fires. */
		MANUAL("manual");

		public static final Codec<ActionMode> CODEC = StringRepresentable.fromEnum(ActionMode::values);
		private final String name;

		ActionMode(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	/**
	 * How the next round gets into the chamber after a shot.
	 *
	 * @param mode   automatic (the gun does it) or manual (the shooter clicks to work the action)
	 * @param ticks  how long working a manual action takes
	 * @param sounds sounds timed from the start of working the action
	 */
	public record Action(ActionMode mode, int ticks, List<SoundCue> sounds) {
		public static final Action AUTOMATIC = new Action(ActionMode.AUTOMATIC, 10, List.of());
		public static final Codec<Action> CODEC = RecordCodecBuilder.create(i -> i.group(
			ActionMode.CODEC.optionalFieldOf("mode", ActionMode.AUTOMATIC).forGetter(Action::mode),
			ExtraCodecs.intRange(1, 1200).optionalFieldOf("ticks", AUTOMATIC.ticks).forGetter(Action::ticks),
			SoundCue.LIST_CODEC.optionalFieldOf("sounds", List.of()).forGetter(Action::sounds)
		).apply(i, Action::new));
	}

	public enum ReloadMode implements StringRepresentable {
		/** Loads every missing round at once after {@code ticks} (magazines, break actions). */
		MAGAZINE("magazine"),
		/**
		 * Loads one round after {@code ticks}, then one every {@code round_ticks} (tube shotguns, bolt
		 * actions). Firing interrupts it, or, when it has an end step, a click skips to the end step.
		 */
		PER_ROUND("per_round");

		public static final Codec<ReloadMode> CODEC = StringRepresentable.fromEnum(ReloadMode::values);
		private final String name;

		ReloadMode(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	/**
	 * @param mode        how rounds go in
	 * @param ticks       length of the whole reload (magazine) or of the first round (per round)
	 * @param roundTicks  length of each further round (per round only)
	 * @param endTicks    length of a closing step after the last round, such as pushing a bolt home
	 *                    (per round only; 0 = none). The gun can't fire until it is over
	 * @param sounds      sounds timed from the start of the reload
	 * @param roundSounds sounds timed from the start of each further round (per round only)
	 * @param endSounds   sounds timed from the start of the end step
	 * @param empty       replaces {@code ticks} and {@code sounds} for a reload that starts with no
	 *                    round chambered (an empty reload: the gun was fired dry, so the reload also
	 *                    has to chamber a round). Its animation clip is {@code reload_empty}
	 */
	public record Reload(ReloadMode mode, int ticks, int roundTicks, int endTicks, List<SoundCue> sounds, List<SoundCue> roundSounds,
						 List<SoundCue> endSounds, Optional<Variant> empty) {
		public static final Codec<Reload> CODEC = RecordCodecBuilder.create(i -> i.group(
			ReloadMode.CODEC.optionalFieldOf("mode", ReloadMode.MAGAZINE).forGetter(Reload::mode),
			ExtraCodecs.intRange(1, 1200).fieldOf("ticks").forGetter(Reload::ticks),
			ExtraCodecs.intRange(1, 1200).optionalFieldOf("round_ticks", 10).forGetter(Reload::roundTicks),
			ExtraCodecs.intRange(0, 1200).optionalFieldOf("end_ticks", 0).forGetter(Reload::endTicks),
			SoundCue.LIST_CODEC.optionalFieldOf("sounds", List.of()).forGetter(Reload::sounds),
			SoundCue.LIST_CODEC.optionalFieldOf("round_sounds", List.of()).forGetter(Reload::roundSounds),
			SoundCue.LIST_CODEC.optionalFieldOf("end_sounds", List.of()).forGetter(Reload::endSounds),
			Variant.CODEC.optionalFieldOf("empty").forGetter(Reload::empty)
		).apply(i, Reload::new));

		/** The sounds of reload step {@code step} ({@link GunState#END_STEP} for the end step) of a reload with a round chambered. */
		public List<SoundCue> soundsFor(int step) {
			return this.soundsFor(step, false);
		}

		/**
		 * The sounds of reload step {@code step} ({@link GunState#END_STEP} for the end step).
		 *
		 * @param empty whether the reload started with no round chambered
		 */
		public List<SoundCue> soundsFor(int step, boolean empty) {
			if (step == 0 && empty && this.empty.isPresent()) {
				return this.empty.get().sounds();
			}
			return step == GunState.END_STEP ? this.endSounds : step == 0 ? this.sounds : this.roundSounds;
		}

		/** Length of the first reload step. */
		public int ticksFor(boolean empty) {
			return empty && this.empty.isPresent() ? this.empty.get().ticks() : this.ticks;
		}
	}

	/**
	 * Timing and sounds that replace the reload's own for one kind of reload.
	 *
	 * @param ticks  length of the first (or only) reload step
	 * @param sounds sounds timed from its start
	 */
	public record Variant(int ticks, List<SoundCue> sounds) {
		public static final Codec<Variant> CODEC = RecordCodecBuilder.create(i -> i.group(
			ExtraCodecs.intRange(1, 1200).fieldOf("ticks").forGetter(Variant::ticks),
			SoundCue.LIST_CODEC.optionalFieldOf("sounds", List.of()).forGetter(Variant::sounds)
		).apply(i, Variant::new));
	}

	public record Spread(float hip, float aim) {
		public static final Spread DEFAULT = new Spread(4f, 1f);
		public static final Codec<Spread> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.floatRange(0f, 45f).optionalFieldOf("hip", DEFAULT.hip).forGetter(Spread::hip),
			Codec.floatRange(0f, 45f).optionalFieldOf("aim", DEFAULT.aim).forGetter(Spread::aim)
		).apply(i, Spread::new));
	}

	/**
	 * Camera kick per shot. The view rises over a couple of frames rather than jumping, and a part
	 * of the kick settles back afterwards.
	 *
	 * @param pitch    upward kick in degrees
	 * @param yaw      largest sideways kick in degrees (random direction)
	 * @param recovery share of the upward kick that settles back on its own (0 to 1)
	 */
	public record Recoil(float pitch, float yaw, float recovery) {
		public static final Recoil DEFAULT = new Recoil(2f, 0.5f, 0.4f);
		public static final Codec<Recoil> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.floatRange(0f, 45f).optionalFieldOf("pitch", DEFAULT.pitch).forGetter(Recoil::pitch),
			Codec.floatRange(0f, 45f).optionalFieldOf("yaw", DEFAULT.yaw).forGetter(Recoil::yaw),
			Codec.floatRange(0f, 1f).optionalFieldOf("recovery", DEFAULT.recovery).forGetter(Recoil::recovery)
		).apply(i, Recoil::new));
	}

	/**
	 * @param zoom         field of view multiplier while aiming (1 = none, 0.5 = twice as close)
	 * @param recoilFactor recoil multiplier while aiming
	 */
	public record Aim(float zoom, float recoilFactor) {
		public static final Aim DEFAULT = new Aim(0.85f, 0.6f);
		public static final Codec<Aim> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.floatRange(0.05f, 1f).optionalFieldOf("zoom", DEFAULT.zoom).forGetter(Aim::zoom),
			Codec.floatRange(0f, 1f).optionalFieldOf("recoil_factor", DEFAULT.recoilFactor).forGetter(Aim::recoilFactor)
		).apply(i, Aim::new));
	}

	/**
	 * @param fire    played for every shot
	 * @param dryFire played when the trigger is pulled on an empty gun
	 */
	public record Sounds(Optional<Holder<SoundEvent>> fire, Optional<Holder<SoundEvent>> dryFire) {
		public static final Sounds NONE = new Sounds(Optional.empty(), Optional.empty());
		public static final Codec<Sounds> CODEC = RecordCodecBuilder.create(i -> i.group(
			SoundEvent.CODEC.optionalFieldOf("fire").forGetter(Sounds::fire),
			SoundEvent.CODEC.optionalFieldOf("dry_fire").forGetter(Sounds::dryFire)
		).apply(i, Sounds::new));
	}

	/**
	 * Muzzle smoke, made of vanilla particles so it works with shader packs. The flash itself is
	 * part of the gun's item model.
	 *
	 * @param particle any particle type, e.g. {@code {"type": "minecraft:smoke"}}
	 * @param count    particles per shot (0 turns it off)
	 * @param speed    particle drift speed
	 */
	public record Muzzle(ParticleOptions particle, int count, float speed) {
		public static final Muzzle DEFAULT = new Muzzle(ParticleTypes.SMOKE, 4, 0.02f);
		public static final Codec<Muzzle> CODEC = RecordCodecBuilder.create(i -> i.group(
			ParticleTypes.CODEC.optionalFieldOf("particle", DEFAULT.particle).forGetter(Muzzle::particle),
			ExtraCodecs.intRange(0, 64).optionalFieldOf("count", DEFAULT.count).forGetter(Muzzle::count),
			Codec.floatRange(0f, 1f).optionalFieldOf("speed", DEFAULT.speed).forGetter(Muzzle::speed)
		).apply(i, Muzzle::new));
	}
}
