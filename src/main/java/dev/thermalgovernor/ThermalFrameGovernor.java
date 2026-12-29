package dev.thermalgovernor;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.MinecraftClient;

import dev.thermalgovernor.config.GovernorConfig;
import dev.thermalgovernor.governor.GovernorService;

/** Client entrypoint of Thermal & Frame-Time Governor. */
public final class ThermalFrameGovernor implements ClientModInitializer {
	public static final String MOD_ID = "thermal-frame-governor";
	public static final String MOD_VERSION = "0.2.1";
	public static final String MINECRAFT_TARGET = "1.21.11";

	private static GovernorConfig config;

	@Override
	public void onInitializeClient() {
		config = GovernorConfig.load();

		MinecraftClient client = MinecraftClient.getInstance();
		GovernorService.create(client, config);

		ClientLifecycleEvents.CLIENT_STOPPING.register(ignored -> {
			GovernorService service = GovernorService.get();
			if (service != null) {
				service.shutdown();
			}
			if (config != null) {
				config.save();
			}
		});
	}

	public static GovernorConfig config() {
		if (config == null) {
			config = GovernorConfig.load();
		}
		return config;
	}
}
