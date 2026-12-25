package io.github.trini3.tff.registry;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.api.TffApi;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.gun.GunItem;
import io.github.trini3.tff.platform.TffPlatform;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.ItemLike;

/** One "Firearms" tab holding every gun, ammo and attachment registered through {@link TffApi}. */
public final class TffCreativeTab {
	public static final Supplier<CreativeModeTab> FIREARMS = TffPlatform.INSTANCE.register(
		BuiltInRegistries.CREATIVE_MODE_TAB, Tff.id("firearms"),
		() -> TffPlatform.INSTANCE.createCreativeTab(
			Component.translatable("itemGroup.tff.firearms"),
			TffCreativeTab::icon,
			TffCreativeTab::items));

	private TffCreativeTab() {}

	/**
	 * The registered items, with {@linkplain SharedAmmo shared ammo} last since it is no one pack's.
	 * Each tracer ammo item is followed by a stack in each of its ammo's preset colours.
	 */
	public static List<ItemStack> items(HolderLookup.Provider registries) {
		List<AmmoDefinition> tracers = registries.lookup(TffRegistries.AMMO)
			.map(lookup -> lookup.listElements().map(Holder::value).filter(ammo -> ammo.tracer().isPresent()).toList())
			.orElse(List.of());
		List<ItemStack> stacks = new ArrayList<>();
		List<ItemStack> items = new ArrayList<>(TffApi.creativeTabItems().stream().map(item -> new ItemStack(item.get())).toList());
		items.sort(Comparator.comparing(stack -> SharedAmmo.isShared(BuiltInRegistries.ITEM.getKey(stack.getItem()))));
		for (ItemStack stack : items) {
			stacks.add(stack);
			Set<Integer> colors = new LinkedHashSet<>();
			for (AmmoDefinition ammo : tracers) {
				if (ammo.matches(stack)) {
					AmmoDefinition.Tracer tracer = ammo.tracer().orElseThrow();
					tracer.colors().stream().filter(rgb -> rgb != tracer.rgb()).forEach(colors::add);
				}
			}
			for (int rgb : colors) {
				ItemStack colored = stack.copy();
				colored.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb));
				stacks.add(colored);
			}
		}
		return stacks;
	}

	private static ItemStack icon() {
		return TffApi.creativeTabItems().stream()
			.map(item -> new ItemStack(item.get()))
			.filter(stack -> stack.getItem() instanceof GunItem)
			.findFirst()
			.orElseGet(() -> new ItemStack(TffBlocks.ATTACHMENT_BENCH_ITEM.get()));
	}

	public static void init() {}
}
