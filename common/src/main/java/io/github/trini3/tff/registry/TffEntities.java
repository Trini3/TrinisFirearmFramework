package io.github.trini3.tff.registry;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.platform.TffPlatform;
import io.github.trini3.tff.projectile.BulletEntity;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class TffEntities {
	public static final Supplier<EntityType<BulletEntity>> BULLET = TffPlatform.INSTANCE.register(
		BuiltInRegistries.ENTITY_TYPE, Tff.id("bullet"),
		() -> EntityType.Builder.<BulletEntity>of(BulletEntity::new, MobCategory.MISC)
			.noLootTable()
			.noSave()
			.sized(0.125f, 0.125f)
			.clientTrackingRange(4)
			.updateInterval(20)
			.build(ResourceKey.create(Registries.ENTITY_TYPE, Tff.id("bullet"))));

	/**
	 * A bullet from tracer ammo ({@code "tracer"} in the ammo file). The same entity as {@link #BULLET},
	 * but clients draw it as a glowing streak and track it from 16 chunks away (as far as the view
	 * distance allows), so a tracer is seen most of the way to where it lands.
	 */
	public static final Supplier<EntityType<BulletEntity>> TRACER = TffPlatform.INSTANCE.register(
		BuiltInRegistries.ENTITY_TYPE, Tff.id("tracer"),
		() -> EntityType.Builder.<BulletEntity>of(BulletEntity::new, MobCategory.MISC)
			.noLootTable()
			.noSave()
			.sized(0.125f, 0.125f)
			.clientTrackingRange(16)
			.updateInterval(20)
			.build(ResourceKey.create(Registries.ENTITY_TYPE, Tff.id("tracer"))));

	private TffEntities() {}

	public static void init() {}
}
