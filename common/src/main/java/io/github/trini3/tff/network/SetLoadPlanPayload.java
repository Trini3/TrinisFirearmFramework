package io.github.trini3.tff.network;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.data.LoadPlan;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Client sets the load plan of its main-hand gun: the switch-ammo key moving to the next plan, or
 * the load plan screen. The server checks the plan (see {@code GunLogic#setLoadPlan}).
 *
 * @param plan   the plan reloads follow from now on
 * @param custom whether the plan is the player's own from the load plan screen, to keep as the
 *               gun's custom plan
 */
public record SetLoadPlanPayload(LoadPlan plan, boolean custom) implements CustomPacketPayload {
	public static final Type<SetLoadPlanPayload> TYPE = new Type<>(Tff.id("set_load_plan"));
	public static final StreamCodec<RegistryFriendlyByteBuf, SetLoadPlanPayload> CODEC = StreamCodec.composite(
		LoadPlan.STREAM_CODEC, SetLoadPlanPayload::plan,
		ByteBufCodecs.BOOL, SetLoadPlanPayload::custom,
		SetLoadPlanPayload::new);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
