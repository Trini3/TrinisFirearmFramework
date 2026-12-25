package io.github.trini3.tff.fabric;

import com.mojang.serialization.Codec;
import io.github.trini3.tff.platform.TffPlatform;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.event.registry.DynamicRegistries;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

/** Fabric implementation of the loader services. */
public final class FabricPlatform implements TffPlatform {
	@Override
	public <R, T extends R> Supplier<T> register(Registry<R> registry, Identifier id, Supplier<T> factory) {
		T value = Registry.register(registry, id, factory.get());
		return () -> value;
	}

	@Override
	public <T> void registerSyncedDataRegistry(ResourceKey<? extends Registry<T>> key, Codec<T> codec) {
		DynamicRegistries.registerSynced(key, codec);
	}

	@Override
	public <T extends CustomPacketPayload> void registerServerbound(
		CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec, BiConsumer<T, ServerPlayer> handler) {
		PayloadTypeRegistry.serverboundPlay().register(type, codec);
		ServerPlayNetworking.registerGlobalReceiver(type, (payload, context) -> handler.accept(payload, context.player()));
	}

	@Override
	public CreativeModeTab createCreativeTab(Component title, Supplier<ItemStack> icon, Function<HolderLookup.Provider, List<ItemStack>> items) {
		return FabricCreativeModeTab.builder()
			.title(title)
			.icon(icon)
			.displayItems((parameters, output) -> items.apply(parameters.holders()).forEach(output::accept))
			.build();
	}

	@Override
	public <T extends AbstractContainerMenu> MenuType<T> createMenuType(BiFunction<Integer, Inventory, T> factory) {
		return new MenuType<>(factory::apply, FeatureFlags.VANILLA_SET);
	}

	@Override
	public Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public List<ModFile> modFiles(String folder) {
		List<ModFile> files = new ArrayList<>();
		for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
			mod.findPath(folder).filter(Files::isDirectory).ifPresent(dir -> {
				try (Stream<Path> paths = Files.list(dir)) {
					for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
						files.add(new ModFile(mod.getMetadata().getId(), folder + "/" + path.getFileName(), Files.readString(path)));
					}
				} catch (IOException e) {
					throw new UncheckedIOException("Can't read " + folder + " of mod " + mod.getMetadata().getId(), e);
				}
			});
		}
		return files;
	}
}
