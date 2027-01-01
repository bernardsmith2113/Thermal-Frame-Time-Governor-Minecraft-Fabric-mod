package dev.thermalgovernor.gui;

import java.util.Locale;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Decides which screens get the governor entry button. */
public final class GovernorScreens {
	private static final String BUTTON_KEY = "thermal-frame-governor:entry";

	private GovernorScreens() {
	}

	public static void attachTo(Screen screen) {
		if (screen == null || screen instanceof GovernorScreen) {
			return;
		}
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			return;
		}
		if (!isEntryPoint(screen)) {
			return;
		}
		if (hasButton(screen)) {
			return;
		}

		boolean title = screen instanceof TitleScreen;
		int width = title ? 66 : 82;
		ButtonWidget button = ButtonWidget.builder(Text.literal(title ? "Thermal" : "Thermal Gov"),
				pressed -> MinecraftClient.getInstance().setScreen(new GovernorScreen(screen)))
				.position(4, 4)
				.size(width, 20)
				.build();
		screen.addDrawableChild(button);
	}

	private static boolean hasButton(Screen screen) {
		return screen.children.stream()
				.anyMatch(child -> child instanceof ButtonWidget button
						&& button.getMessage().getString().toLowerCase(Locale.ROOT).startsWith("thermal"));
	}

	private static boolean isEntryPoint(Screen screen) {
		if (screen instanceof TitleScreen) {
			return true;
		}
		String name = screen.getClass().getName();
		return name.endsWith("VideoOptionsScreen")
				|| name.endsWith("VideoSettingsScreen")
				|| name.endsWith("VOptionScreen")
				|| name.contains("VulkanMod")
				|| name.endsWith("GameOptionsScreen");
	}
}
