package io.github.trini3.tff.gun;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.GunState;
import io.github.trini3.tff.registry.TffComponents;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * A gun. Left click fires (read on the client, checked by the server), right click aims down sights
 * by "using" the item, and the reload key reloads. All stats come from the {@link GunDefinition}
 * named by the {@code tff:gun} component; how it looks and moves comes from its item model.
 */
public class GunItem extends Item {
	private static final int AMMO_BAR_COLOR = 0xD8D8D8;

	public GunItem(Item.Properties properties) {
		super(properties);
	}

	public static boolean isGun(ItemStack stack) {
		return stack.getItem() instanceof GunItem && stack.has(TffComponents.GUN.get());
	}

	public static Optional<GunDefinition> definition(ItemStack stack, HolderLookup.Provider registries) {
		ResourceKey<GunDefinition> key = stack.get(TffComponents.GUN.get());
		return key == null ? Optional.empty() : TffRegistries.gun(registries, key);
	}

	public static GunState state(ItemStack stack) {
		return stack.getOrDefault(TffComponents.GUN_STATE.get(), GunState.EMPTY);
	}

	public static void setState(ItemStack stack, GunState state) {
		stack.set(TffComponents.GUN_STATE.get(), state);
	}

	/**
	 * True while {@code entity} aims down the sights of {@code stack}, its main-hand gun. Reloading
	 * lowers the sights. Compares items rather than stack instances, because a client briefly holds
	 * a fresh copy of the stack after each server update.
	 */
	public static boolean isAiming(@Nullable LivingEntity entity, ItemStack stack) {
		return entity != null && entity.isUsingItem() && entity.getUsedItemHand() == InteractionHand.MAIN_HAND
			&& ItemStack.isSameItem(entity.getUseItem(), stack) && !state(stack).reloading();
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (hand != InteractionHand.MAIN_HAND) {
			return InteractionResult.PASS;
		}
		player.startUsingItem(hand);
		return InteractionResult.CONSUME;
	}

	@Override
	public ItemUseAnimation getUseAnimation(ItemStack stack) {
		// NONE keeps vanilla from moving the first-person item; the gun model animates aiming itself.
		return ItemUseAnimation.NONE;
	}

	@Override
	public int getUseDuration(ItemStack stack, LivingEntity user) {
		return 72000;
	}

	@Override
	public boolean canDestroyBlock(ItemStack stack, BlockState state, Level level, BlockPos pos, LivingEntity user) {
		return false;
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
		if (owner instanceof Player player) {
			GunLogic.inventoryTick(player, stack, level, slot == EquipmentSlot.MAINHAND);
		}
	}

	/** The name shown for an ammo type: its item's name. */
	public static Component ammoName(AmmoDefinition ammo) {
		return new ItemStack(ammo.item()).getHoverName();
	}

	private static Component ammoName(HolderLookup.Provider registries, ResourceKey<AmmoDefinition> key) {
		return TffRegistries.ammo(registries, key).map(GunItem::ammoName).orElseGet(() -> Component.literal(key.identifier().toString()));
	}

	/**
	 * Lists the loaded rounds in the order they fire, and the ammo type the player picked for
	 * reloads. (Deprecated in favour of tooltip components, but still called for every item, and
	 * a component tooltip needs loader hooks.)
	 */
	@Override
	@SuppressWarnings("deprecation")
	public void appendHoverText(ItemStack stack, Item.TooltipContext context, TooltipDisplay display, Consumer<Component> builder, TooltipFlag flag) {
		HolderLookup.Provider registries = context.registries();
		if (registries == null) {
			return;
		}
		GunState state = state(stack);
		List<GunState.Rounds> loaded = state.loaded();
		for (int i = loaded.size() - 1; i >= 0; i--) {
			GunState.Rounds run = loaded.get(i);
			String key = i == loaded.size() - 1 ? "tooltip.tff.rounds_next" : "tooltip.tff.rounds_then";
			builder.accept(Component.translatable(key, run.count(), ammoName(registries, run.ammo())).withStyle(ChatFormatting.GRAY));
		}
		definition(stack, registries).flatMap(gun -> GunLogic.selectedAmmo(gun, state)).ifPresent(ammo ->
			builder.accept(Component.translatable("tooltip.tff.selected_ammo", ammoName(registries, ammo)).withStyle(ChatFormatting.DARK_GRAY)));
	}

	@Override
	public boolean isBarVisible(ItemStack stack) {
		return state(stack).capacity() > 0;
	}

	@Override
	public int getBarWidth(ItemStack stack) {
		GunState state = state(stack);
		return state.capacity() <= 0 ? 0 : Mth.clamp(Math.round(13f * state.rounds() / state.capacity()), 0, 13);
	}

	@Override
	public int getBarColor(ItemStack stack) {
		return AMMO_BAR_COLOR;
	}
}
