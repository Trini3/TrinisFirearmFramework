package io.github.trini3.tff.fabric.client;

import io.github.trini3.tff.client.TffClient;
import io.github.trini3.tff.config.TffConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

public final class TffFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		TffClient.init();
		// The player's own settings (tracer_lights) pick up edits when they join a server too;
		// singleplayer worlds already read the file when their server starts.
		ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> {
			if (!client.isLocalServer()) {
				TffConfig.load();
			}
		});
	}
}
