package io.github.trini3.tff.gun;

import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.LoadPlan;
import io.github.trini3.tff.data.MagazineContents;
import io.github.trini3.tff.data.MagazineDefinition;
import io.github.trini3.tff.data.Round;
import io.github.trini3.tff.registry.TffComponents;
import io.github.trini3.tff.registry.TffRegistries;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

/**
 * A detachable magazine (see {@link MagazineDefinition}). Its rounds live in the
 * {@code tff:magazine_contents} component. Players fill it two ways, both vanilla-like:
 * <ul>
 *   <li>holding use with it in hand pushes in one round every {@code fill_ticks}, by the load plan
 *       of a gun they carry that takes it (the one in the other hand first), so a plan of tracers
 *       every few rounds fills magazines that way</li>
 *   <li>like a bundle in the inventory: left click ammo onto the magazine (or the magazine onto
 *       ammo) to push in as many rounds as fit, right click to push in just one, so players can
 *       hand-load any order round by round, and right click the magazine with an empty cursor to
 *       take the top rounds of one kind back out</li>
 * </ul>
 */
public class MagazineItem extends Item {
	private static final int BAR_COLOR = 0xD8D8D8;
	/**
	 * Looks a magazine's capacity up for its item bar, which only the client draws. The client sets
	 * it to read the synced registries of the world it is in; 0 means unknown (no bar).
	 */
	public static ToIntFunction<ItemStack> capacityLookup = stack -> 0;

	public MagazineItem(Item.Properties properties) {
		super(properties);
	}

	public static MagazineContents contents(ItemStack stack) {
		return stack.getOrDefault(TffComponents.MAGAZINE_CONTENTS.get(), MagazineContents.EMPTY);
	}

	public static void setContents(ItemStack stack, MagazineContents contents) {
		stack.set(TffComponents.MAGAZINE_CONTENTS.get(), contents);
	}

	public static Optional<Holder.Reference<MagazineDefinition>> definition(ItemStack stack, HolderLookup.Provider registries) {
		return TffRegistries.magazineFor(registries, stack);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		Optional<Holder.Reference<MagazineDefinition>> magazine = definition(stack, level.registryAccess());
		if (magazine.isEmpty() || contents(stack).rounds() >= magazine.get().value().capacity()) {
			return InteractionResult.PASS;
		}
		if (nextRound(player, hand, magazine.get(), contents(stack), level.registryAccess()).isEmpty()) {
			return InteractionResult.FAIL;
		}
		player.startUsingItem(hand);
		return InteractionResult.CONSUME;
	}

	@Override
	public ItemUseAnimation getUseAnimation(ItemStack stack) {
		// Held still in the hand while rounds go in.
		return ItemUseAnimation.NONE;
	}

	@Override
	public int getUseDuration(ItemStack stack, LivingEntity user) {
		return 72000;
	}

	@Override
	public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remainingUseDuration) {
		if (!(level instanceof ServerLevel serverLevel) || !(entity instanceof Player player)) {
			return;
		}
		Optional<Holder.Reference<MagazineDefinition>> magazine = definition(stack, level.registryAccess());
		if (magazine.isEmpty()) {
			player.stopUsingItem();
			return;
		}
		int used = this.getUseDuration(stack, entity) - remainingUseDuration;
		if (used <= 0 || used % magazine.get().value().fillTicks() != 0) {
			return;
		}
		MagazineContents contents = contents(stack);
		InteractionHand hand = player.getUsedItemHand();
		Optional<GunLogic.AmmoMatch> match = contents.rounds() < magazine.get().value().capacity()
			? nextRound(player, hand, magazine.get(), contents, level.registryAccess())
			: Optional.empty();
		if (match.isEmpty()) {
			player.stopUsingItem();
			return;
		}
		match.get().take();
		setContents(stack, contents.with(match.get().round(), 1));
		float pitch = 0.9f + 0.3f * (contents.rounds() + 1) / magazine.get().value().capacity();
		serverLevel.playSound(null, player.getX(), player.getY(), player.getZ(),
			magazine.get().value().fillSound().map(Holder::value).orElse(SoundEvents.BUNDLE_INSERT), SoundSource.PLAYERS, 0.6f, pitch);
		if (contents.rounds() + 1 >= magazine.get().value().capacity()) {
			player.stopUsingItem();
		}
	}

	/**
	 * The round filling by hand pushes in next: what the load plan of a gun the player carries that
	 * takes this magazine wants at that place, or whatever ammo the magazine takes that they have.
	 */
	static Optional<GunLogic.AmmoMatch> nextRound(Player player, InteractionHand hand, Holder.Reference<MagazineDefinition> magazine,
												  MagazineContents contents, HolderLookup.Provider registries) {
		List<ResourceKey<AmmoDefinition>> accepted = magazine.value().ammo();
		LoadPlan plan = LoadPlan.DEFAULT;
		Optional<GunDefinition> gun = gunFor(player, hand, magazine.key(), registries);
		if (gun.isPresent()) {
			accepted = GunLogic.acceptedBy(gun.get(), magazine.value());
			plan = GunLogic.planFor(gun.get(), planOf(player, hand, magazine.key(), registries), registries);
		}
		return GunLogic.findAmmo(player, accepted, plan, contents.rounds(), magazine.value().capacity(), registries);
	}

	/**
	 * The load plan filling the magazine in {@code hand} by hand follows: that of a gun the player
	 * carries that takes it (see {@link #nextRound}), or the default plan.
	 */
	static LoadPlan fillPlan(Player player, InteractionHand hand, Holder.Reference<MagazineDefinition> magazine, HolderLookup.Provider registries) {
		Optional<ItemStack> gunStack = gunStack(player, hand, magazine.key(), registries);
		Optional<GunDefinition> gun = gunStack.flatMap(stack -> GunItem.definition(stack, registries));
		return gun.isPresent() ? GunLogic.planFor(gun.get(), GunItem.state(gunStack.get()).plan(), registries) : LoadPlan.DEFAULT;
	}

	/** The gun the player carries that takes this magazine: the one in the other hand first, then the first in the inventory. */
	private static Optional<GunDefinition> gunFor(Player player, InteractionHand hand, ResourceKey<MagazineDefinition> key,
												  HolderLookup.Provider registries) {
		return gunStack(player, hand, key, registries).flatMap(stack -> GunItem.definition(stack, registries));
	}

	private static LoadPlan planOf(Player player, InteractionHand hand, ResourceKey<MagazineDefinition> key, HolderLookup.Provider registries) {
		return gunStack(player, hand, key, registries).map(stack -> GunItem.state(stack).plan()).orElse(LoadPlan.DEFAULT);
	}

	private static Optional<ItemStack> gunStack(Player player, InteractionHand hand, ResourceKey<MagazineDefinition> key,
												HolderLookup.Provider registries) {
		ItemStack other = player.getItemInHand(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
		if (takes(other, key, registries)) {
			return Optional.of(other);
		}
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack candidate = inventory.getItem(slot);
			if (takes(candidate, key, registries)) {
				return Optional.of(candidate);
			}
		}
		return Optional.empty();
	}

	private static boolean takes(ItemStack gun, ResourceKey<MagazineDefinition> key, HolderLookup.Provider registries) {
		return GunItem.isGun(gun) && GunItem.definition(gun, registries).map(def -> def.feed().magazines().contains(key)).orElse(false);
	}

	// Bundle-style clicks in inventories.

	/**
	 * The magazine is on the cursor and clicked onto {@code slot}: left click loads as much of the
	 * slot's ammo as fits, right click one round of it.
	 */
	@Override
	public boolean overrideStackedOnOther(ItemStack stack, Slot slot, ClickAction action, Player player) {
		ItemStack other = slot.getItem();
		if (other.isEmpty() || !slot.allowModification(player)) {
			return false;
		}
		return loadFrom(stack, other, player, action == ClickAction.PRIMARY ? Integer.MAX_VALUE : 1);
	}

	/**
	 * Something on the cursor is clicked onto the magazine: left click with ammo loads as much as
	 * fits, right click with ammo loads one round, and right click with an empty cursor takes the
	 * top rounds of one kind out.
	 */
	@Override
	public boolean overrideOtherStackedOnMe(ItemStack stack, ItemStack other, Slot slot, ClickAction action, Player player, SlotAccess carried) {
		if (!slot.allowModification(player)) {
			return false;
		}
		if (!other.isEmpty()) {
			return loadFrom(stack, other, player, action == ClickAction.PRIMARY ? Integer.MAX_VALUE : 1);
		}
		if (action == ClickAction.SECONDARY) {
			return unloadTop(stack, player, carried);
		}
		return false;
	}

	/**
	 * Pushes up to {@code most} rounds from {@code ammoStack} into the magazine, as many as fit.
	 *
	 * @return false if the magazine doesn't take that ammo, so the click does what it does in vanilla
	 */
	private static boolean loadFrom(ItemStack stack, ItemStack ammoStack, Player player, int most) {
		HolderLookup.Provider registries = player.registryAccess();
		Optional<Holder.Reference<MagazineDefinition>> magazine = definition(stack, registries);
		if (magazine.isEmpty()) {
			return false;
		}
		Optional<Round> round = roundIn(magazine.get().value(), ammoStack, registries);
		if (round.isEmpty()) {
			return false;
		}
		MagazineContents contents = contents(stack);
		int room = magazine.get().value().capacity() - contents.rounds();
		int count = Math.min(Math.min(room, ammoStack.getCount()), most);
		if (count <= 0) {
			player.playSound(SoundEvents.BUNDLE_INSERT_FAIL, 0.8f, 1f);
			return true;
		}
		ammoStack.shrink(count);
		setContents(stack, contents.with(round.get(), count));
		player.playSound(SoundEvents.BUNDLE_INSERT, 0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
		return true;
	}

	/** Takes the top run of rounds (up to a stack) out onto the cursor. */
	private static boolean unloadTop(ItemStack stack, Player player, SlotAccess carried) {
		MagazineContents contents = contents(stack);
		Optional<Round> top = contents.top();
		if (top.isEmpty()) {
			return false;
		}
		ItemStack rounds = GunLogic.stackOf(player.registryAccess(), top.get());
		if (rounds.isEmpty()) {
			return false;
		}
		int count = Math.min(contents.topCount(), rounds.getMaxStackSize());
		rounds.setCount(count);
		setContents(stack, contents.withoutTop(count));
		carried.set(rounds);
		player.playSound(SoundEvents.BUNDLE_REMOVE_ONE, 0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
		return true;
	}

	/** The kind of round {@code ammoStack} is for this magazine, if it takes it. */
	private static Optional<Round> roundIn(MagazineDefinition magazine, ItemStack ammoStack, HolderLookup.Provider registries) {
		for (ResourceKey<AmmoDefinition> key : magazine.ammo()) {
			Optional<AmmoDefinition> ammo = TffRegistries.ammo(registries, key);
			if (ammo.isPresent() && ammo.get().matches(ammoStack)) {
				return Optional.of(GunLogic.roundOf(key, ammo.get(), ammoStack));
			}
		}
		return Optional.empty();
	}

	@Override
	@SuppressWarnings("deprecation")
	public void appendHoverText(ItemStack stack, Item.TooltipContext context, TooltipDisplay display, Consumer<Component> builder, TooltipFlag flag) {
		HolderLookup.Provider registries = context.registries();
		if (registries == null) {
			return;
		}
		// Just the count: the ammo display next to the hotbar shows the rounds, in order, while the
		// magazine is held.
		MagazineContents contents = contents(stack);
		definition(stack, registries).ifPresent(magazine -> builder.accept(
			Component.translatable("tooltip.tff.magazine_rounds", contents.rounds(), magazine.value().capacity()).withStyle(ChatFormatting.GRAY)));
	}

	@Override
	public boolean isBarVisible(ItemStack stack) {
		return !contents(stack).isEmpty();
	}

	@Override
	public int getBarWidth(ItemStack stack) {
		// Only the client draws bars; it knows the capacity from the synced registries.
		int capacity = capacityOnClient(stack);
		return capacity <= 0 ? 0 : Mth.clamp(Math.round(13f * contents(stack).rounds() / capacity), 0, 13);
	}

	@Override
	public int getBarColor(ItemStack stack) {
		return BAR_COLOR;
	}

	private static int capacityOnClient(ItemStack stack) {
		return capacityLookup.applyAsInt(stack);
	}
}
