package io.github.trini3.tff.projectile;

import io.github.trini3.tff.api.ProjectileBehavior;
import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.gun.GunMath;
import io.github.trini3.tff.registry.TffDamageTypes;
import io.github.trini3.tff.registry.TffEntities;
import io.github.trini3.tff.registry.TffRegistries;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.Optional;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * The projectile every gun fires. Flight and hit numbers come from the {@link AmmoDefinition};
 * what happens on impact comes from its {@link ProjectileBehavior}. Bullets are short-lived and
 * never saved. Plain bullets are not drawn (they move several blocks per tick); tracers
 * ({@link TffEntities#TRACER}) are drawn as a glowing streak. The ammo id and the point the
 * bullet was fired from are synced, so clients fly tracers with the same numbers as the server
 * and stop them where they hit a block.
 */
public class BulletEntity extends Projectile {
	private static final EntityDataAccessor<String> DATA_AMMO = SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.STRING);
	private static final EntityDataAccessor<Vector3fc> DATA_ORIGIN = SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.VECTOR3);
	/** The round's own tracer colour as {@code 0xRRGGBB}, or {@link #OWN_COLOR} for the ammo's colour. */
	private static final EntityDataAccessor<Integer> DATA_COLOR = SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.INT);
	private static final int OWN_COLOR = -1;

	private ProjectileBehavior behavior = ProjectileBehavior.BULLET;
	private float damage = 4f;
	private float minDamage = 4f;
	private float falloffStart = 16f;
	private float falloffEnd = 48f;
	private float gravity = 0.01f;
	private float drag = 0.99f;
	private int lifetime = 60;
	private int pierceLeft;
	private Vec3 origin = Vec3.ZERO;
	private final IntSet hitEntities = new IntOpenHashSet(2);
	/** The ammo's tracer look, and {@link #tracer} that look in the round's own colour. */
	private AmmoDefinition.@Nullable Tracer ammoTracer;
	private AmmoDefinition.@Nullable Tracer tracer;
	/** Client: the tick this bullet hit a block (or an entity it could not pierce), or -1 while in flight. */
	private int impactTick = -1;
	private float impactSpeed;
	private Vec3 direction = new Vec3(0.0, 0.0, 1.0);

	public BulletEntity(EntityType<? extends BulletEntity> type, Level level) {
		super(type, level);
	}

	/**
	 * Sets up a fresh bullet (server side) from its ammo, before it is added to the level.
	 *
	 * @param key              the ammo's id, synced to clients so they can draw tracers
	 * @param damageMultiplier the gun's damage multiplier
	 * @param origin           where it was fired from (the shooter's eye)
	 */
	public void configure(ResourceKey<AmmoDefinition> key, AmmoDefinition ammo, ProjectileBehavior behavior, float damageMultiplier, Vec3 origin) {
		this.behavior = behavior;
		this.damage = ammo.damage() * damageMultiplier;
		this.minDamage = ammo.minDamage() * damageMultiplier;
		this.falloffStart = ammo.falloffStart();
		this.falloffEnd = ammo.falloffEnd();
		this.applyFlight(ammo);
		this.origin = origin;
		this.entityData.set(DATA_AMMO, key.identifier().toString());
		this.entityData.set(DATA_ORIGIN, origin.toVector3f());
	}

	/** Flight numbers both sides use, so a client flies a tracer the way the server flies it. */
	private void applyFlight(AmmoDefinition ammo) {
		this.gravity = ammo.gravity();
		this.drag = ammo.drag();
		this.lifetime = ammo.lifetime();
		this.pierceLeft = ammo.pierce();
		this.ammoTracer = ammo.tracer().orElse(null);
		this.refreshTracer();
	}

	/**
	 * Makes a tracer burn in {@code color} ({@code 0xRRGGBB}) instead of its ammo's colour (server
	 * side, before the bullet is added to the level). Plain bullets ignore it.
	 *
	 * @param color the round's colour, or empty for the ammo's own
	 */
	public void setTracerColor(Optional<Integer> color) {
		this.entityData.set(DATA_COLOR, color.map(rgb -> rgb & 0xFFFFFF).orElse(OWN_COLOR));
		this.refreshTracer();
	}

	/** The round's own tracer colour ({@code 0xRRGGBB}), or empty when it burns in its ammo's colour. */
	public Optional<Integer> tracerColor() {
		int color = this.entityData.get(DATA_COLOR);
		return color == OWN_COLOR ? Optional.empty() : Optional.of(color);
	}

	private void refreshTracer() {
		int color = this.entityData.get(DATA_COLOR);
		this.tracer = this.ammoTracer == null || color == OWN_COLOR ? this.ammoTracer : this.ammoTracer.withColor(color);
	}

	@Override
	public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
		super.onSyncedDataUpdated(accessor);
		if (this.level().isClientSide() && DATA_AMMO.equals(accessor)) {
			this.ammo().flatMap(key -> TffRegistries.ammo(this.registryAccess(), key)).ifPresent(this::applyFlight);
		}
		if (this.level().isClientSide() && DATA_ORIGIN.equals(accessor)) {
			this.origin = new Vec3(this.entityData.get(DATA_ORIGIN));
		}
		if (this.level().isClientSide() && DATA_COLOR.equals(accessor)) {
			this.refreshTracer();
		}
	}

	/** The ammo this bullet was fired as (on both sides), or empty for a bullet that was never {@linkplain #configure configured}. */
	public Optional<ResourceKey<AmmoDefinition>> ammo() {
		String id = this.entityData.get(DATA_AMMO);
		return id.isEmpty() ? Optional.empty() : Optional.ofNullable(Identifier.tryParse(id)).map(parsed -> ResourceKey.create(TffRegistries.AMMO, parsed));
	}

	/**
	 * The tracer look of this bullet: its ammo's, in the round's own colour if it has one. Empty for
	 * a plain bullet (or a client that doesn't know the ammo).
	 */
	public Optional<AmmoDefinition.Tracer> tracer() {
		return Optional.ofNullable(this.tracer);
	}

	/** Where the bullet was fired from: the shooter's eye. */
	public Vec3 origin() {
		return this.origin;
	}

	/** Client: whether the bullet has hit something and stopped, waiting for the server to remove it. */
	public boolean impacted() {
		return this.impactTick >= 0;
	}

	/** Client: ticks since the bullet stopped where it hit, or -1 while in flight. */
	public int ticksSinceImpact() {
		return this.impactTick < 0 ? -1 : this.tickCount - this.impactTick;
	}

	/** Client: the speed in blocks per tick the bullet had when it stopped where it hit. */
	public float impactSpeed() {
		return this.impactSpeed;
	}

	/** The way the bullet is flying (or was flying when it stopped), as a unit vector. */
	public Vec3 direction() {
		return this.direction;
	}

	@Override
	public void setDeltaMovement(Vec3 movement) {
		super.setDeltaMovement(movement);
		// Also set from the spawn packet, so a tracer drawn before its first tick points the right way.
		if (movement.lengthSqr() > 1.0E-8) {
			this.direction = movement.normalize();
		}
	}

	/** Whether the tracer burns {@code partialTick} into the current tick (false for plain bullets). */
	public boolean tracerBurning(float partialTick) {
		return this.tracer != null && this.tracer.burning(this.tickCount + partialTick);
	}

	public void alignRotationToMovement() {
		Vec3 movement = this.getDeltaMovement();
		this.setYRot((float) (Mth.atan2(movement.x, movement.z) * Mth.RAD_TO_DEG));
		this.setXRot((float) (Mth.atan2(movement.y, movement.horizontalDistance()) * Mth.RAD_TO_DEG));
		this.yRotO = this.getYRot();
		this.xRotO = this.getXRot();
	}

	@Override
	public void tick() {
		if (this.level() instanceof ServerLevel server) {
			if (this.tickCount > this.lifetime) {
				this.discard();
				return;
			}
			this.behavior.tick(this, server);
			if (this.isRemoved()) {
				return;
			}
		} else if (this.impacted()) {
			// Client: stopped where it hit; the server removes it in a moment.
			super.tick();
			return;
		}

		Vec3 movement = this.getDeltaMovement();
		HitResult hit = this.findHit(movement);
		Vec3 next = hit.getType() == HitResult.Type.MISS ? this.position().add(movement) : hit.getLocation();
		this.setPos(next);
		this.updateRotation();
		super.tick();

		if (hit.getType() != HitResult.Type.MISS && this.isAlive()) {
			if (this.level().isClientSide()) {
				this.clientHit(hit);
			} else {
				this.hitTargetOrDeflectSelf(hit);
			}
		}
		if (this.impacted()) {
			return;
		}
		if (this.isInWater()) {
			this.setDeltaMovement(movement.scale(0.6));
		} else {
			this.setDeltaMovement(movement.scale(this.drag));
		}
		this.applyGravity();
	}

	/**
	 * The client's guess at what the server does with a hit, so a tracer stops at the wall it hits
	 * instead of flying on until the server's removal arrives: blocks stop it, entities only once
	 * its pierce is used up (as {@link ProjectileBehavior#BULLET} does).
	 */
	private void clientHit(HitResult hit) {
		if (hit instanceof EntityHitResult entityHit && this.pierceLeft > 0) {
			this.pierceLeft--;
			this.hitEntities.add(entityHit.getEntity().getId());
			return;
		}
		this.impactTick = this.tickCount;
		this.impactSpeed = (float) this.getDeltaMovement().length();
		this.setDeltaMovement(Vec3.ZERO);
	}

	/**
	 * What the bullet hits on its way through {@code movement}: blocks, then the nearest entity
	 * before them. Unlike vanilla's projectile test, which widens every target by up to 0.3 blocks
	 * once an arrow has flown a few ticks, this uses the exact hitboxes, so a shot pattern hits
	 * at range just as it is drawn up.
	 */
	private HitResult findHit(Vec3 movement) {
		Vec3 from = this.position();
		Vec3 to = from.add(movement);
		HitResult hit = this.level().clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
		if (hit.getType() != HitResult.Type.MISS) {
			to = hit.getLocation();
		}
		EntityHitResult entityHit = ProjectileUtil.getEntityHitResult(
			this.level(), this, from, to, this.getBoundingBox().expandTowards(movement).inflate(1.0), this::canHitEntity, 0f);
		return entityHit != null ? entityHit : hit;
	}

	@Override
	protected double getDefaultGravity() {
		return this.gravity;
	}

	@Override
	protected boolean canHitEntity(Entity entity) {
		return entity != this.getOwner() && !this.hitEntities.contains(entity.getId()) && super.canHitEntity(entity);
	}

	@Override
	protected void onHitEntity(EntityHitResult hit) {
		super.onHitEntity(hit);
		if (this.level() instanceof ServerLevel server) {
			this.behavior.onHitEntity(this, server, hit);
		}
	}

	@Override
	protected void onHitBlock(BlockHitResult hit) {
		super.onHitBlock(hit); // lets targets, bells, etc. react like they do to arrows
		if (this.level() instanceof ServerLevel server) {
			this.behavior.onHitBlock(this, server, hit);
		}
	}

	/** Damage at the current distance from the muzzle. */
	public float currentDamage() {
		return GunMath.falloff(this.position().distanceTo(this.origin), this.damage, this.minDamage, this.falloffStart, this.falloffEnd);
	}

	/**
	 * Deals this bullet's damage to the entity it hit, times the config's headshot multiplier when
	 * it hit a head ({@link Headshots}). With {@code headshot_sparks} on, a headshot throws a few
	 * critical-hit sparks.
	 */
	public boolean damage(ServerLevel level, EntityHitResult hit) {
		Entity target = hit.getEntity();
		TffConfig config = TffConfig.get();
		boolean headshot = Headshots.isHeadshot(level.registryAccess(), target, hit.getLocation());
		float amount = this.currentDamage() * (headshot ? config.headshotMultiplier() : 1f);
		boolean hurt = this.hurt(level, target, amount);
		if (hurt && headshot && config.headshotSparks()) {
			Vec3 at = hit.getLocation();
			level.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 6, 0.05, 0.05, 0.05, 0.25);
		}
		return hurt;
	}

	/** Deals this bullet's damage to {@code target}, with no headshot check (for behaviours that hurt things nearby). */
	public boolean damage(ServerLevel level, Entity target) {
		return this.hurt(level, target, this.currentDamage());
	}

	/** Bullet damage is tagged {@code minecraft:bypasses_cooldown}, so every pellet counts. */
	private boolean hurt(ServerLevel level, Entity target, float amount) {
		DamageSource source = new DamageSource(
			level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(TffDamageTypes.BULLET), this, this.getOwner());
		boolean hurt = target.hurtServer(level, source, amount);
		if (hurt) {
			EnchantmentHelper.doPostAttackEffects(level, target, source);
		}
		return hurt;
	}

	/** Lets the bullet continue through {@code target} if it has pierce left, otherwise removes it. */
	public void consumePierce(Entity target) {
		if (this.pierceLeft > 0) {
			this.pierceLeft--;
			this.hitEntities.add(target.getId());
		} else {
			this.discard();
		}
	}

	/**
	 * Small puff of block fragments at the impact point, and for a burning tracer a few sparks of
	 * its composition (vanilla particles, shader safe).
	 */
	public void impactEffects(ServerLevel level, BlockHitResult hit) {
		BlockState state = level.getBlockState(hit.getBlockPos());
		Vec3 at = hit.getLocation();
		if (!state.isAir()) {
			level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), at.x, at.y, at.z, 3, 0.02, 0.02, 0.02, 0.05);
		}
		level.sendParticles(ParticleTypes.SMOKE, at.x, at.y, at.z, 1, 0.0, 0.0, 0.0, 0.01);
		if (this.tracerBurning(0f)) {
			level.sendParticles(ParticleTypes.SMALL_FLAME, at.x, at.y, at.z, 4, 0.03, 0.03, 0.03, 0.05);
		}
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		builder.define(DATA_AMMO, "");
		builder.define(DATA_ORIGIN, new Vector3f());
		builder.define(DATA_COLOR, OWN_COLOR);
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		// Never saved (EntityType#noSave); nothing to write.
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
	}

	@Override
	public boolean shouldBeSaved() {
		return false;
	}

	@Override
	public boolean isPickable() {
		return false;
	}

	/** Tracers are drawn as far away as they are tracked (their tiny hitbox would otherwise cull them at 8 blocks). */
	@Override
	public boolean shouldRenderAtSqrDistance(double distance) {
		double range = 320.0 * getViewScale();
		return this.tracer != null ? distance < range * range : super.shouldRenderAtSqrDistance(distance);
	}
}
