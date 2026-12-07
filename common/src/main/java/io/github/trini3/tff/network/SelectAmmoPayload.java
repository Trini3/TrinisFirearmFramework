package io.github.trini3.tff.network;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.registry.TffRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;

/** Client picks the ammo type reloads of its main-hand gun load first (the switch-ammo key). */
public record SelectAmmoPayload(ResourceKey<AmmoDefinition> ammo) implements CustomPacketPayload {
	public static final Type<SelectAmmoPayload> TYPE = new Type<>(Tff.id("select_ammo"));
	public static final StreamCodec<RegistryFriendlyByteBuf, SelectAmmoPayload> CODEC = StreamCodec.composite(
		ResourceKey.streamCodec(TffRegistries.AMMO), SelectAmmoPayload::ammo,
		SelectAmmoPayload::new);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
