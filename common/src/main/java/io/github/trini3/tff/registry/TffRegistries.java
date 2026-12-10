package io.github.trini3.tff.registry;

import io.github.trini3.tff.Tff;
import io.github.trini3.tff.data.AmmoDefinition;
import io.github.trini3.tff.data.AttachmentDefinition;
import io.github.trini3.tff.data.GunDefinition;
import io.github.trini3.tff.data.HeadDefinition;
import io.github.trini3.tff.data.MagazineDefinition;
import io.github.trini3.tff.platform.TffPlatform;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;

/**
 * Datapack registries for gun, ammo, magazine, attachment and head definitions. Files live at
 * {@code data/<namespace>/tff/gun/<name>.json}, {@code .../tff/ammo/<name>.json},
 * {@code .../tff/magazine/<name>.json}, {@code .../tff/attachment/<name>.json} and
 * {@code .../tff/head/<name>.json} and are synced to clients.
 */
public final class TffRegistries {
	public static final ResourceKey<Registry<GunDefinition>> GUN = ResourceKey.createRegistryKey(Tff.id("gun"));
	public static final ResourceKey<Registry<AmmoDefinition>> AMMO = ResourceKey.createRegistryKey(Tff.id("ammo"));
	public static final ResourceKey<Registry<AttachmentDefinition>> ATTACHMENT = ResourceKey.createRegistryKey(Tff.id("attachment"));
	public static final ResourceKey<Registry<MagazineDefinition>> MAGAZINE = ResourceKey.createRegistryKey(Tff.id("magazine"));
	public static final ResourceKey<Registry<HeadDefinition>> HEAD = ResourceKey.createRegistryKey(Tff.id("head"));

	private TffRegistries() {}

	public static void init() {
		// Ammo, magazines and attachments first: guns refer to them by key.
		TffPlatform.INSTANCE.registerSyncedDataRegistry(AMMO, AmmoDefinition.CODEC);
		TffPlatform.INSTANCE.registerSyncedDataRegistry(MAGAZINE, MagazineDefinition.CODEC);
		TffPlatform.INSTANCE.registerSyncedDataRegistry(ATTACHMENT, AttachmentDefinition.CODEC);
		TffPlatform.INSTANCE.registerSyncedDataRegistry(GUN, GunDefinition.CODEC);
		TffPlatform.INSTANCE.registerSyncedDataRegistry(HEAD, HeadDefinition.CODEC);
	}

	public static Optional<GunDefinition> gun(HolderLookup.Provider registries, ResourceKey<GunDefinition> key) {
		return registries.lookup(GUN).flatMap(l -> l.get(key)).map(Holder::value);
	}

	public static Optional<AmmoDefinition> ammo(HolderLookup.Provider registries, ResourceKey<AmmoDefinition> key) {
		return registries.lookup(AMMO).flatMap(l -> l.get(key)).map(Holder::value);
	}

	public static Optional<MagazineDefinition> magazine(HolderLookup.Provider registries, ResourceKey<MagazineDefinition> key) {
		return registries.lookup(MAGAZINE).flatMap(l -> l.get(key)).map(Holder::value);
	}

	/** The magazine definition {@code stack} is an item of, if any (the first one, if several share the item). */
	public static Optional<Holder.Reference<MagazineDefinition>> magazineFor(HolderLookup.Provider registries, ItemStack stack) {
		if (stack.isEmpty()) {
			return Optional.empty();
		}
		return registries.lookup(MAGAZINE).flatMap(l -> l.listElements().filter(h -> h.value().matches(stack)).findFirst());
	}

	public static Optional<AttachmentDefinition> attachment(HolderLookup.Provider registries, ResourceKey<AttachmentDefinition> key) {
		return registries.lookup(ATTACHMENT).flatMap(l -> l.get(key)).map(Holder::value);
	}

	/** Every attachment {@code stack} can become. Several guns may share an item (a spyglass) with their own stats. */
	public static Stream<Holder.Reference<AttachmentDefinition>> attachmentsFor(HolderLookup.Provider registries, ItemStack stack) {
		if (stack.isEmpty()) {
			return Stream.empty();
		}
		return registries.lookup(ATTACHMENT).stream().flatMap(l -> l.listElements().filter(h -> h.value().matches(stack)));
	}
}
