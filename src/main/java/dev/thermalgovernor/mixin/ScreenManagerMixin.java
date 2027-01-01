package dev.thermalgovernor.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.thermalgovernor.gui.GovernorScreens;

/**
 * Adds the governor entry button to the title screen and to video settings screens.
 *
 * <p>Video settings are detected by class name rather than by a compile-time dependency, so the
 * vanilla screen, VulkanMod's {@code VOptionScreen} and other launcher or mod replacements are all
 * covered without a hard dependency on any of them.</p>
 */
@Mixin(MinecraftClient.class)
public abstract class ScreenManagerMixin {
	@Inject(method = "setScreen", at = @At("TAIL"))
	private void thermalGovernor$attachButton(Screen screen, CallbackInfo ci) {
		GovernorScreens.attachTo(screen);
	}
}
