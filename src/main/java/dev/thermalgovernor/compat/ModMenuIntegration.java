package dev.thermalgovernor.compat;

import net.minecraft.client.gui.screen.Screen;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import dev.thermalgovernor.gui.GovernorScreen;

/** Mod Menu integration: the same settings screen as the in-game buttons. */
public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new GovernorScreen(parent);
	}

	/** Keeps the parent reference out of the Mod Menu API on versions where it is absent. */
	public static Screen create(Screen parent) {
		return new GovernorScreen(parent);
	}
}
