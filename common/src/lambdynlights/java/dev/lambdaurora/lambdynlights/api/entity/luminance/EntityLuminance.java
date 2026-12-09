package dev.lambdaurora.lambdynlights.api.entity.luminance;

import com.mojang.serialization.MapCodec;
import dev.lambdaurora.lambdynlights.api.item.ItemLightSourceManager;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;

/** Stand-in for LambDynamicLights' entity luminance provider. */
public interface EntityLuminance {
	Type type();

	int getLuminance(ItemLightSourceManager itemLightSourceManager, Entity entity);

	record Type(Identifier id, MapCodec<? extends EntityLuminance> codec) {
		public static Type registerSimple(Identifier id, EntityLuminance singleton) {
			return new Type(id, MapCodec.unit(singleton));
		}
	}
}
