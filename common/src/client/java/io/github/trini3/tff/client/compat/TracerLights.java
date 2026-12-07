package io.github.trini3.tff.client.compat;

import io.github.trini3.tff.config.TffConfig;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.projectile.BulletEntity;
import net.minecraft.world.entity.Entity;

/**
 * How much light a tracer casts on its surroundings. Used by the LambDynamicLights integration,
 * but has no dependency on it.
 */
public final class TracerLights {
	private TracerLights() {}

	/**
	 * The light level {@code entity} casts now: its ammo's {@code light} while a tracer burns in
	 * flight, 0 once it has hit something, for plain bullets and other entities, and when the
	 * player turned {@code tracer_lights} off (the tracer still glows then).
	 */
	public static int luminance(Entity entity) {
		if (!(entity instanceof BulletEntity bullet) || !TffConfig.get().tracerLights() || bullet.impacted() || !bullet.tracerBurning(0f)) {
			return 0;
		}
		return bullet.tracer().map(AmmoDefinition.Tracer::light).orElse(0);
	}
}
