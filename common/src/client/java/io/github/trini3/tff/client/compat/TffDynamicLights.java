package io.github.trini3.tff.client.compat;

import dev.lambdaurora.lambdynlights.api.DynamicLightsContext;
import dev.lambdaurora.lambdynlights.api.DynamicLightsInitializer;
import dev.lambdaurora.lambdynlights.api.entity.luminance.EntityLuminance;
import dev.lambdaurora.lambdynlights.api.item.ItemLightSourceManager;
import io.github.trini3.tff.Tff;
import net.minecraft.world.entity.Entity;

/**
 * LambDynamicLights integration: tracers light up what they fly past. LambDynamicLights loads this
 * class itself (the {@code lambdynlights:initializer} entrypoint), so it never loads without it.
 * It registers the {@code tff:tracer} luminance, which
 * {@code assets/tff/dynamiclights/entity/tracer.json} gives to {@code tff:tracer} entities; the
 * level comes from {@link TracerLights}, so {@code tracer_lights} in {@code config/tff.json}
 * turns it off.
 */
public final class TffDynamicLights implements DynamicLightsInitializer {
	@Override
	public void onInitializeDynamicLights(DynamicLightsContext context) {
		Tracer.type = EntityLuminance.Type.registerSimple(Tff.id("tracer"), Tracer.INSTANCE);
		Tff.LOGGER.info("Tracers light up their surroundings with LambDynamicLights (tracer_lights in config/tff.json turns it off)");
	}

	/** The {@code tff:tracer} luminance: see {@link TracerLights#luminance}. */
	private enum Tracer implements EntityLuminance {
		INSTANCE;

		private static EntityLuminance.Type type;

		@Override
		public EntityLuminance.Type type() {
			return type;
		}

		@Override
		public int getLuminance(ItemLightSourceManager itemLightSourceManager, Entity entity) {
			return TracerLights.luminance(entity);
		}
	}
}
